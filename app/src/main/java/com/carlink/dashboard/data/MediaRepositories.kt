package com.carlink.dashboard.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.carlink.dashboard.util.LocalLogBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class MediaEntry(
    val title: String,
    val subtitle: String,
    val streamUri: Uri,
    val isVideo: Boolean = false
)

/**
 * Fetches live Indonesian radio stations from radio-browser.info with offline fallback list.
 */
object RadioRepository {
    private const val ENDPOINT =
        "https://de1.api.radio-browser.info/json/stations/bycountry/Indonesia?hidebroken=true&order=clickcount&reverse=true&limit=60"

    private val fallbackStations = listOf(
        MediaEntry("Prambors FM Jakarta", "Fallback · Pop / Hits", Uri.parse("https://22283.live.streamtheworld.com/PRAMBORS_FM.mp3")),
        MediaEntry("Elshinta Jakarta", "Fallback · News & Traffic", Uri.parse("https://stream-ssl.arenastreaming.com:8000/jakarta")),
        MediaEntry("Delta FM", "Fallback · Adult Contemporary", Uri.parse("https://s1.cloudmu.id/listen/delta_fm/radio.mp3")),
        MediaEntry("Gen FM 98.7", "Fallback · Indonesia Hits", Uri.parse("https://streaming.genfm.co.id:8000/genfm"))
    )

    suspend fun fetchStations(): List<MediaEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("User-Agent", "CarLinkDashboard/1.0")
            }
            conn.inputStream.bufferedReader().use { reader ->
                val arr = JSONArray(reader.readText())
                val out = ArrayList<MediaEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val name = obj.optString("name").trim()
                    val url = obj.optString("url_resolved").ifBlank { obj.optString("url") }.trim()
                    val tags = obj.optString("tags").ifBlank { "Radio Indonesia" }
                    val bitrate = obj.optInt("bitrate", 0)
                    if (name.isNotEmpty() && (url.startsWith("http://") || url.startsWith("https://"))) {
                        val sub = if (bitrate > 0) "${bitrate} kbps · $tags" else tags
                        out.add(MediaEntry(name, sub, Uri.parse(url), isVideo = false))
                    }
                }
                LocalLogBuffer.log("RADIO", "Loaded ${out.size} Indonesian radio stations")
                if (out.isNotEmpty()) out else fallbackStations
            }
        }.getOrElse { err ->
            LocalLogBuffer.log("RADIO", "Fetch failed (${err.message}); using fallback list")
            fallbackStations
        }
    }
}

/**
 * Manages user-provided M3U/M3U8 IPTV streams (free-to-air / non-DRM HLS channels).
 */
object IptvRepository {
    private val defaultSampleChannels = listOf(
        MediaEntry(
            title = "Big Buck Bunny (Demo HLS)",
            subtitle = "Public Test Stream · 1080p",
            streamUri = Uri.parse("https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"),
            isVideo = true
        ),
        MediaEntry(
            title = "Tears of Steel (Demo HLS)",
            subtitle = "Public Test Stream · HLS",
            streamUri = Uri.parse("https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8"),
            isVideo = true
        )
    )

    fun parseM3uText(rawM3u: String): List<MediaEntry> {
        if (rawM3u.isBlank()) return defaultSampleChannels
        val result = mutableListOf<MediaEntry>()
        var pendingName = "Custom Channel"
        for (rawLine in rawM3u.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                val comma = line.indexOf(',')
                pendingName = if (comma >= 0 && comma + 1 < line.length) {
                    line.substring(comma + 1).trim()
                } else {
                    "IPTV Channel"
                }
            } else if (line.startsWith("http://") || line.startsWith("https://")) {
                result.add(MediaEntry(pendingName, "Custom M3U8", Uri.parse(line), isVideo = true))
                pendingName = "IPTV Channel"
            }
        }
        return if (result.isEmpty()) defaultSampleChannels else result
    }
}

/**
 * Scans offline audio & video files stored on device MediaStore.
 */
object LocalMediaRepository {
    suspend fun scanDeviceMedia(context: Context): List<MediaEntry> = withContext(Dispatchers.IO) {
        val entries = mutableListOf<MediaEntry>()
        val cr = context.contentResolver

        // Scan Audio
        runCatching {
            val audioProjection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST
            )
            cr.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                audioProjection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                while (c.moveToNext() && entries.size < 100) {
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(idCol))
                    val title = c.getString(titleCol) ?: "Audio Track"
                    val artist = c.getString(artistCol) ?: "Offline Audio"
                    entries.add(MediaEntry(title, "🎵 $artist", uri, isVideo = false))
                }
            }
        }

        // Scan Video
        runCatching {
            val videoProjection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME
            )
            cr.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                videoProjection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                val bucketCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                while (c.moveToNext() && entries.size < 150) {
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(idCol))
                    val title = c.getString(titleCol) ?: "Offline Video"
                    val folder = c.getString(bucketCol) ?: "Video"
                    entries.add(MediaEntry(title, "🎬 $folder", uri, isVideo = true))
                }
            }
        }

        LocalLogBuffer.log("MEDIA", "Scanned ${entries.size} offline media items")
        entries
    }
}

/**
 * Fetches current weather from Open-Meteo (free, no API key required).
 */
object WeatherRepository {
    suspend fun fetchCurrentWeather(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
            }
            conn.inputStream.bufferedReader().use { reader ->
                val json = JSONObject(reader.readText())
                val cw = json.getJSONObject("current_weather")
                val temp = cw.optDouble("temperature", Double.NaN)
                val wind = cw.optDouble("windspeed", Double.NaN)
                if (!temp.isNaN()) {
                    "Cuaca: ${"%.1f".format(temp)}°C · Angin ${"%.0f".format(wind)} km/j"
                } else null
            }
        }.getOrNull()
    }
}
