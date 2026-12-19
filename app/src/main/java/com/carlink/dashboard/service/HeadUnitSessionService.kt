package com.carlink.dashboard.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.carlink.dashboard.MainActivity
import com.carlink.dashboard.R
import com.carlink.dashboard.projection.CarPresentation
import com.carlink.dashboard.projection.VirtualDisplayCapture
import com.carlink.dashboard.transport.StandardRfbServer
import com.carlink.dashboard.transport.UsbAoaManager
import com.carlink.dashboard.util.AppPreferences
import com.carlink.dashboard.util.LocalLogBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SessionState(
    val active: Boolean = false,
    val rfbStatus: String = "Idle (Port 5900)",
    val rfbConnected: Boolean = false,
    val usbAoaStatus: String = "No accessory attached"
)

/**
 * Foreground service hosting the VirtualDisplay, CarPresentation, Standard RFB 3.8 server,
 * and standard USB AOA monitor while the phone screen is off or in background.
 */
class HeadUnitSessionService : Service() {

    companion object {
        private const val CHANNEL_ID = "carlink_session"
        private const val NOTIF_ID = 1001
        const val ACTION_START = "com.carlink.dashboard.ACTION_START_SESSION"
        const val ACTION_STOP = "com.carlink.dashboard.ACTION_STOP_SESSION"

        private val _state = MutableStateFlow(SessionState())
        val state: StateFlow<SessionState> = _state.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, HeadUnitSessionService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, HeadUnitSessionService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    private var vdCapture: VirtualDisplayCapture? = null
    private var presentation: CarPresentation? = null
    private var rfbServer: StandardRfbServer? = null
    private var usbAoaManager: UsbAoaManager? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> startSession()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopSession()
        super.onDestroy()
    }

    private fun startSession() {
        if (_state.value.active) return

        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Projection session aktif (Port 5900)"))

        val cfg = AppPreferences(this).getDisplayConfig()
        val capture = VirtualDisplayCapture(this, cfg.width, cfg.height, cfg.dpi)
        val display = capture.start()
        vdCapture = capture

        if (display != null) {
            val pres = CarPresentation(this, display) {
                stopSession()
                stopSelf()
            }
            pres.show()
            presentation = pres

            val rfb = StandardRfbServer(
                port = 5900,
                width = cfg.width,
                height = cfg.height,
                frameProvider = { capture.getLatestRgbaFrame() },
                onTouch = { x, y, pressed -> pres.injectTouch(x, y, pressed) },
                onClientStateChanged = { connected, info ->
                    _state.value = _state.value.copy(rfbConnected = connected, rfbStatus = info)
                }
            )
            rfb.start()
            rfbServer = rfb
        } else {
            LocalLogBuffer.log("SERVICE", "Failed to create VirtualDisplay")
        }

        val aoa = UsbAoaManager(
            context = this,
            onStatusChanged = { status ->
                _state.value = _state.value.copy(usbAoaStatus = status)
            }
        )
        aoa.startMonitoring()
        usbAoaManager = aoa

        _state.value = _state.value.copy(active = true)
        LocalLogBuffer.log("SERVICE", "HeadUnitSessionService started")
    }

    private fun stopSession() {
        rfbServer?.stop()
        rfbServer = null
        presentation?.dismiss()
        presentation = null
        vdCapture?.stop()
        vdCapture = null
        usbAoaManager?.stopMonitoring()
        usbAoaManager = null
        _state.value = SessionState(active = false)
        LocalLogBuffer.log("SERVICE", "HeadUnitSessionService stopped")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "CarLink Projection Session",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_carlink_logo)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openPi)
            .build()
    }
}
