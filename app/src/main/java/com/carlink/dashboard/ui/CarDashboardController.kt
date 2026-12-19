package com.carlink.dashboard.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.LinearLayoutManager
import com.carlink.dashboard.data.IptvRepository
import com.carlink.dashboard.data.LocalMediaRepository
import com.carlink.dashboard.data.MediaEntry
import com.carlink.dashboard.data.RadioRepository
import com.carlink.dashboard.data.WeatherRepository
import com.carlink.dashboard.databinding.ViewCarDashboardBinding
import com.carlink.dashboard.util.AppPreferences
import com.carlink.dashboard.util.LocalLogBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Shared dashboard controller used by BOTH:
 * - [CarDashboardActivity] (full-screen landscape on phone / tablet / Android Head Unit)
 * - [com.carlink.dashboard.projection.CarPresentation] (rendered onto VirtualDisplay / HDMI)
 */
class CarDashboardController(
    private val context: Context,
    private val binding: ViewCarDashboardBinding,
    private val onExitRequested: () -> Unit,
    private val onVoiceSearchRequested: (() -> Unit)? = null
) {
    private enum class MediaMode { RADIO, IPTV, LOCAL }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = AppPreferences(context)

    private var player: ExoPlayer? = null
    private var currentMode: MediaMode = MediaMode.RADIO
    private var currentIndex: Int = -1
    private var manualDimmer: Boolean? = null
    private var weatherFetched = false

    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val dateFmt = SimpleDateFormat("EEEE, MMM d", Locale("id", "ID"))

    private val adapter = MediaEntryAdapter { index, entry ->
        playEntry(index, entry)
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            updateClockAndDimmer()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val kmh = (location.speed * 3.6f).toInt().coerceAtLeast(0)
            binding.tvSpeedKmh.text = kmh.toString()
            if (!weatherFetched) {
                weatherFetched = true
                scope.launch {
                    val summary = WeatherRepository.fetchCurrentWeather(location.latitude, location.longitude)
                    if (summary != null) {
                        binding.tvWeatherSummary.text = summary
                    }
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    fun start() {
        setupLauncher()
        setupYoutube()
        setupMediaPanel()
        startClock()
        startGps()
        LocalLogBuffer.log("DASHBOARD", "CarDashboardController started")
    }

    fun stop() {
        mainHandler.removeCallbacks(clockTicker)
        stopGps()
        player?.release()
        player = null
        binding.webViewYoutube.destroy()
        scope.cancel()
        LocalLogBuffer.log("DASHBOARD", "CarDashboardController stopped")
    }

    fun applyVoiceQuery(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        val lower = clean.lowercase(Locale.ROOT)
        when {
            lower.contains("kembali") || lower.contains("home") -> showLauncher()
            lower.contains("radio") -> openMediaMode(MediaMode.RADIO)
            lower.contains("tv") || lower.contains("iptv") -> openMediaMode(MediaMode.IPTV)
            lower.contains("offline") || lower.contains("musik") -> openMediaMode(MediaMode.LOCAL)
            else -> {
                showYoutube()
                val encoded = URLEncoder.encode(clean, "UTF-8")
                binding.webViewYoutube.loadUrl("https://m.youtube.com/results?search_query=$encoded")
            }
        }
    }

    private fun setupLauncher() {
        binding.tileYoutube.setOnClickListener { showYoutube() }
        binding.tileRadio.setOnClickListener { openMediaMode(MediaMode.RADIO) }
        binding.tileIptv.setOnClickListener { openMediaMode(MediaMode.IPTV) }
        binding.tileLocalMedia.setOnClickListener { openMediaMode(MediaMode.LOCAL) }

        binding.btnNightToggle.setOnClickListener {
            val currentlyDimmed = binding.nightDimmerOverlay.visibility == View.VISIBLE
            manualDimmer = !currentlyDimmed
            updateClockAndDimmer()
        }

        binding.btnExitDashboard.setOnClickListener { onExitRequested() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYoutube() {
        val wv = binding.webViewYoutube
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        }
        wv.webViewClient = WebViewClient()
        wv.webChromeClient = WebChromeClient()

        binding.btnYtHome.setOnClickListener {
            wv.onPause()
            showLauncher()
        }
        binding.btnYtBack.setOnClickListener {
            if (wv.canGoBack()) wv.goBack() else showLauncher()
        }
        binding.btnYtReload.setOnClickListener { wv.reload() }
        binding.btnYtVoice.setOnClickListener {
            onVoiceSearchRequested?.invoke()
                ?: showSimpleSearchDialog()
        }
    }

    private fun setupMediaPanel() {
        binding.rvMediaList.layoutManager = LinearLayoutManager(context)
        binding.rvMediaList.adapter = adapter

        binding.btnMediaHome.setOnClickListener { showLauncher() }
        binding.btnMediaPrev.setOnClickListener { stepTrack(-1) }
        binding.btnMediaNext.setOnClickListener { stepTrack(+1) }
        binding.btnMediaPlayPause.setOnClickListener {
            val p = ensurePlayer()
            if (p.isPlaying) p.pause() else p.play()
        }
        binding.btnMediaAction.setOnClickListener {
            when (currentMode) {
                MediaMode.RADIO -> loadRadioList()
                MediaMode.IPTV -> showEditIptvDialog()
                MediaMode.LOCAL -> loadLocalMediaList()
            }
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val exo = ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    val title = adapter.getItemAt(currentIndex)?.title ?: "Audio"
                    binding.tvNowPlayingTicker.text =
                        if (isPlaying) "▶ $title" else "⏸ $title"
                }
            })
        }
        binding.playerView.player = exo
        player = exo
        return exo
    }

    private fun showLauncher() {
        binding.panelLauncher.visibility = View.VISIBLE
        binding.panelYoutube.visibility = View.GONE
        binding.panelMedia.visibility = View.GONE
    }

    private fun showYoutube() {
        player?.pause()
        binding.panelLauncher.visibility = View.GONE
        binding.panelMedia.visibility = View.GONE
        binding.panelYoutube.visibility = View.VISIBLE
        val wv = binding.webViewYoutube
        wv.onResume()
        if (wv.url.isNullOrBlank()) {
            wv.loadUrl("https://m.youtube.com/")
        }
    }

    private fun openMediaMode(mode: MediaMode) {
        binding.webViewYoutube.onPause()
        currentMode = mode
        currentIndex = -1
        binding.panelLauncher.visibility = View.GONE
        binding.panelYoutube.visibility = View.GONE
        binding.panelMedia.visibility = View.VISIBLE

        when (mode) {
            MediaMode.RADIO -> {
                binding.tvMediaPanelTitle.text = "Radio Indonesia"
                binding.btnMediaAction.text = "Refresh"
                loadRadioList()
            }
            MediaMode.IPTV -> {
                binding.tvMediaPanelTitle.text = "TV / IPTV (M3U8)"
                binding.btnMediaAction.text = "+ Playlist M3U"
                loadIptvList()
            }
            MediaMode.LOCAL -> {
                binding.tvMediaPanelTitle.text = "Media Offline"
                binding.btnMediaAction.text = "Scan Ulang"
                loadLocalMediaList()
            }
        }
    }

    private fun loadRadioList() {
        binding.tvNowPlayingSubtitle.text = "Memuat daftar radio Indonesia…"
        scope.launch {
            val list = RadioRepository.fetchStations()
            adapter.submitList(list)
            binding.tvNowPlayingSubtitle.text = "${list.size} stasiun tersedia"
        }
    }

    private fun loadIptvList() {
        val list = IptvRepository.parseM3uText(prefs.getCustomIptvM3u())
        adapter.submitList(list)
        binding.tvNowPlayingSubtitle.text = "${list.size} saluran IPTV siap diputar"
    }

    private fun loadLocalMediaList() {
        binding.tvNowPlayingSubtitle.text = "Memindai file audio & video di perangkat…"
        scope.launch {
            val list = LocalMediaRepository.scanDeviceMedia(context)
            adapter.submitList(list)
            binding.tvNowPlayingSubtitle.text = if (list.isEmpty()) {
                "Tidak ada media ditemukan (cek izin penyimpanan)"
            } else {
                "${list.size} file media lokal ditemukan"
            }
        }
    }

    private fun playEntry(index: Int, entry: MediaEntry) {
        currentIndex = index
        binding.tvNowPlayingTitle.text = entry.title
        binding.tvNowPlayingSubtitle.text = entry.subtitle
        val exo = ensurePlayer()
        exo.setMediaItem(MediaItem.fromUri(entry.streamUri))
        exo.prepare()
        exo.play()
        LocalLogBuffer.log("PLAYER", "Playing: ${entry.title}")
    }

    private fun stepTrack(delta: Int) {
        val count = adapter.itemCountValue()
        if (count <= 0) return
        val next = ((currentIndex + delta) % count + count) % count
        val item = adapter.getItemAt(next) ?: return
        playEntry(next, item)
    }

    private fun showEditIptvDialog() {
        val input = EditText(context).apply {
            hint = "#EXTINF:-1,Nama Saluran\nhttps://example.com/stream.m3u8"
            setText(prefs.getCustomIptvM3u())
            minLines = 5
        }
        AlertDialog.Builder(context)
            .setTitle("Edit Playlist IPTV (M3U8)")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                prefs.saveCustomIptvM3u(input.text.toString())
                loadIptvList()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showSimpleSearchDialog() {
        val input = EditText(context).apply {
            hint = "Ketik pencarian YouTube…"
        }
        AlertDialog.Builder(context)
            .setTitle("Cari di YouTube")
            .setView(input)
            .setPositiveButton("Cari") { _, _ -> applyVoiceQuery(input.text.toString()) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun startClock() {
        updateClockAndDimmer()
        mainHandler.postDelayed(clockTicker, 1000L)
    }

    private fun updateClockAndDimmer() {
        val now = Date()
        binding.tvDashboardClock.text = clockFmt.format(now)
        binding.tvDashboardDate.text = dateFmt.format(now).uppercase(Locale.ROOT)

        val autoNight = prefs.getDisplayConfig().autoNightMode
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isNightHour = hour >= 18 || hour < 6
        val shouldDim = manualDimmer ?: (autoNight && isNightHour)

        binding.nightDimmerOverlay.visibility = if (shouldDim) View.VISIBLE else View.GONE
        binding.btnNightToggle.text = if (shouldDim) "Dimmer: ON" else "Dimmer: OFF"
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) {
            binding.tvNowPlayingTicker.text = "Izin lokasi belum aktif"
            return
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, locationListener, Looper.getMainLooper())
            }
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) {
                locationListener.onLocationChanged(last)
            }
        }
    }

    private fun stopGps() {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching { lm.removeUpdates(locationListener) }
    }
}
