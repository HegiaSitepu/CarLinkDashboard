package com.carlink.dashboard.transport

import com.carlink.dashboard.util.LocalLogBuffer
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket

/**
 * Pluggable transport interface so different display sinks (Standard RFB 3.8, USB AOA,
 * or an officially licensed OEM SDK adapter) can connect to the same CarPresentation engine.
 */
interface DisplayTransport {
    val name: String
    fun start()
    fun stop()
}

/**
 * Clean-room open standard RFB 3.8 (RFC 6143) server for testing CarPresentation over LAN/USB-ADB
 * with any standard VNC viewer (RealVNC Viewer, TigerVNC, TightVNC, etc.).
 *
 * NOTE: Implements only the open RFC 6143 specification (RFB 003.008) — does NOT implement
 * any proprietary OEM / VNC Automotive license handshake.
 */
class StandardRfbServer(
    private val port: Int = 5900,
    private val width: Int,
    private val height: Int,
    private val frameProvider: () -> ByteArray?,
    private val onTouch: (x: Float, y: Float, pressed: Boolean) -> Unit,
    private val onClientStateChanged: (connected: Boolean, info: String) -> Unit
) : DisplayTransport {

    override val name: String = "Standard RFB 3.8 (Port $port)"

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    override fun start() {
        if (running) return
        running = true
        acceptThread = Thread({
            try {
                val ss = ServerSocket(port)
                serverSocket = ss
                LocalLogBuffer.log("RFB", "Listening on TCP port $port (RFC 6143 / RFB 003.008)")
                onClientStateChanged(false, "Listening on $port")
                while (running) {
                    val client = ss.accept()
                    handleClient(client)
                }
            } catch (e: Exception) {
                if (running) {
                    LocalLogBuffer.log("RFB", "Server error: ${e.message}")
                    onClientStateChanged(false, "Stopped (${e.message})")
                }
            }
        }, "CarLink-RFB-Server").apply { start() }
    }

    override fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        LocalLogBuffer.log("RFB", "RFB server stopped")
        onClientStateChanged(false, "Idle (Port $port)")
    }

    private fun handleClient(socket: Socket) {
        val remote = socket.remoteSocketAddress?.toString() ?: "client"
        LocalLogBuffer.log("RFB", "Client connected: $remote")
        onClientStateChanged(true, "Connected: $remote")

        try {
            socket.tcpNoDelay = true
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

            // 1. ProtocolVersion handshake (RFC 6143 §7.1.1)
            out.writeBytes("RFB 003.008\n")
            out.flush()
            val clientVer = ByteArray(12)
            input.readFully(clientVer)

            // 2. Security handshake: 1 security type -> None (1)
            out.writeByte(1)
            out.writeByte(1)
            out.flush()
            val chosenSec = input.readUnsignedByte()
            if (chosenSec != 1) {
                out.writeInt(1) // failed
                out.flush()
                return
            }
            out.writeInt(0) // SecurityResult OK
            out.flush()

            // 3. ClientInit (shared flag)
            input.readUnsignedByte()

            // 4. ServerInit (width, height, 32-bit RGBX pixel format, desktop name)
            out.writeShort(width)
            out.writeShort(height)
            out.writeByte(32) // bits-per-pixel
            out.writeByte(24) // depth
            out.writeByte(0)  // big-endian-flag (little endian)
            out.writeByte(1)  // true-colour-flag
            out.writeShort(255); out.writeShort(255); out.writeShort(255) // R, G, B max
            out.writeByte(0); out.writeByte(8); out.writeByte(16) // R, G, B shifts (RGBA)
            out.write(ByteArray(3)) // padding
            val desktopName = "CarLink Dashboard".toByteArray(Charsets.UTF_8)
            out.writeInt(desktopName.size)
            out.write(desktopName)
            out.flush()

            // 5. Client-to-Server message loop
            while (running && !socket.isClosed) {
                val msgType = input.readUnsignedByte()
                when (msgType) {
                    0 -> { // SetPixelFormat (19 bytes payload)
                        input.skipBytes(19)
                    }
                    2 -> { // SetEncodings
                        input.readUnsignedByte() // padding
                        val count = input.readUnsignedShort()
                        input.skipBytes(count * 4)
                    }
                    3 -> { // FramebufferUpdateRequest
                        input.readUnsignedByte() // incremental
                        input.readUnsignedShort() // x
                        input.readUnsignedShort() // y
                        input.readUnsignedShort() // w
                        input.readUnsignedShort() // h
                        sendFramebufferUpdate(out)
                    }
                    4 -> { // KeyEvent (7 bytes payload)
                        input.skipBytes(7)
                    }
                    5 -> { // PointerEvent -> forward to CarPresentation touch
                        val buttonMask = input.readUnsignedByte()
                        val x = input.readUnsignedShort()
                        val y = input.readUnsignedShort()
                        val pressed = (buttonMask and 1) != 0
                        onTouch(x.toFloat(), y.toFloat(), pressed)
                    }
                    6 -> { // ClientCutText
                        input.skipBytes(3)
                        val len = input.readInt()
                        if (len > 0) input.skipBytes(len)
                    }
                    else -> {
                        LocalLogBuffer.log("RFB", "Unknown RFB message type $msgType, closing session")
                        break
                    }
                }
            }
        } catch (e: Exception) {
            LocalLogBuffer.log("RFB", "Client disconnected: ${e.message}")
        } finally {
            runCatching { socket.close() }
            if (running) {
                onClientStateChanged(false, "Listening on $port")
            }
        }
    }

    private fun sendFramebufferUpdate(out: DataOutputStream) {
        val frame = frameProvider() ?: ByteArray(width * height * 4)
        out.writeByte(0) // FramebufferUpdate
        out.writeByte(0) // padding
        out.writeShort(1) // number of rectangles
        out.writeShort(0) // x
        out.writeShort(0) // y
        out.writeShort(width)
        out.writeShort(height)
        out.writeInt(0) // Raw encoding (RFC 6143 §7.7.1)
        out.write(frame, 0, minOf(frame.size, width * height * 4))
        out.flush()
    }
}
