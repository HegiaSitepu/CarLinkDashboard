package com.carlink.dashboard.util

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 100% local in-memory diagnostic ring buffer. Never uploaded to any remote server.
 */
object LocalLogBuffer {
    private const val MAX_LINES = 250
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun log(tag: String, message: String) {
        if (lines.size >= MAX_LINES) {
            lines.removeFirst()
        }
        lines.addLast("${fmt.format(Date())} [$tag] $message")
    }

    @Synchronized
    fun dump(): String = if (lines.isEmpty()) "Belum ada log." else lines.joinToString("\n")
}

data class DisplayConfig(
    val width: Int = 800,
    val height: Int = 480,
    val dpi: Int = 160,
    val autoNightMode: Boolean = true
)

class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("carlink_prefs", Context.MODE_PRIVATE)

    fun getDisplayConfig(): DisplayConfig {
        val w = prefs.getInt("disp_w", 800)
        val h = prefs.getInt("disp_h", 480)
        val dpi = prefs.getInt("disp_dpi", 160)
        val autoNight = prefs.getBoolean("auto_night", true)
        return DisplayConfig(w, h, dpi, autoNight)
    }

    fun saveDisplayConfig(cfg: DisplayConfig) {
        prefs.edit()
            .putInt("disp_w", cfg.width)
            .putInt("disp_h", cfg.height)
            .putInt("disp_dpi", cfg.dpi)
            .putBoolean("auto_night", cfg.autoNightMode)
            .apply()
    }

    fun getCustomIptvM3u(): String = prefs.getString("custom_iptv_m3u", "") ?: ""

    fun saveCustomIptvM3u(raw: String) {
        prefs.edit().putString("custom_iptv_m3u", raw).apply()
    }
}
