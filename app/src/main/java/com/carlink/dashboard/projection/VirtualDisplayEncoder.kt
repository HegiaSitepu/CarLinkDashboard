package com.carlink.dashboard.projection

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import android.view.Surface
import com.carlink.dashboard.util.LocalLogBuffer
import java.util.concurrent.atomic.AtomicReference

/**
 * Creates a VirtualDisplay backed by an RGBA ImageReader so standard RFB/VNC
 * clients (or preview consumers) can read live frames rendered by [CarPresentation].
 */
class VirtualDisplayCapture(
    private val context: Context,
    val width: Int,
    val height: Int,
    private val dpi: Int
) {
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private val latestRgba = AtomicReference<ByteArray?>(null)

    fun start(): Display? {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
        val thread = HandlerThread("CarLink-VD-Capture").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = img.planes[0]
                val buf = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowBytes = width * pixelStride
                val out = ByteArray(width * height * 4)
                if (rowStride == rowBytes) {
                    buf.get(out, 0, out.size)
                } else {
                    for (row in 0 until height) {
                        buf.position(row * rowStride)
                        buf.get(out, row * rowBytes, rowBytes)
                    }
                }
                latestRgba.set(out)
            } finally {
                img.close()
            }
        }, handler)
        imageReader = reader

        val vd = dm.createVirtualDisplay(
            "CarLinkVirtualDisplay",
            width,
            height,
            dpi,
            reader.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        )
        virtualDisplay = vd
        LocalLogBuffer.log("VD", "VirtualDisplay started (${width}x${height} @ ${dpi}dpi)")
        return vd.display
    }

    fun getLatestRgbaFrame(): ByteArray? = latestRgba.get()

    fun stop() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        captureThread?.quitSafely()
        captureThread = null
        latestRgba.set(null)
        LocalLogBuffer.log("VD", "VirtualDisplay stopped")
    }
}

/**
 * Hardware H.264 (AVC) Surface encoder pipeline for custom low-latency video transports.
 */
class H264SurfaceEncoder(
    private val width: Int,
    private val height: Int,
    private val bitrateBps: Int = 2_500_000,
    private val fps: Int = 30,
    private val onNalUnit: (data: ByteArray, isKeyFrame: Boolean, ptsUs: Long) -> Unit
) {
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    @Volatile
    private var running = false
    private var drainThread: Thread? = null

    fun start(): Surface {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = enc.createInputSurface()
        enc.start()
        codec = enc
        inputSurface = surface
        running = true

        drainThread = Thread({
            val info = MediaCodec.BufferInfo()
            while (running) {
                val outIndex = enc.dequeueOutputBuffer(info, 10_000L)
                if (outIndex >= 0) {
                    val buf = enc.getOutputBuffer(outIndex)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        buf.get(bytes)
                        val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        onNalUnit(bytes, isKey, info.presentationTimeUs)
                    }
                    enc.releaseOutputBuffer(outIndex, false)
                }
            }
        }, "CarLink-H264-Drain").apply { start() }

        LocalLogBuffer.log("H264", "Hardware H.264 encoder started (${width}x${height} @ ${fps}fps)")
        return surface
    }

    fun stop() {
        running = false
        runCatching { drainThread?.join(500) }
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        inputSurface?.release()
        codec = null
        inputSurface = null
        LocalLogBuffer.log("H264", "Hardware H.264 encoder stopped")
    }
}
