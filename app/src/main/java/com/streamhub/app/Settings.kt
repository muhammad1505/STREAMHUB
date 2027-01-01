package com.streamhub.app

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.os.Environment
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Semaphore

internal object AppSettings {
    private var prefs: SharedPreferences? = null
    var theme by mutableStateOf("Gelap")
    var folder by mutableStateOf("STREAMHUB")
    var parallel by mutableStateOf(3)
    var quality by mutableStateOf("Otomatis")
    var wifiOnly by mutableStateOf(false)

    val downloadPath: String get() = "${Environment.DIRECTORY_DOWNLOADS}/$folder"

    fun load(context: Context) {
        val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs = stored
        theme = stored.getString("theme", null) ?: theme
        folder = stored.getString("folder", null) ?: folder
        parallel = stored.getInt("parallel", parallel)
        quality = stored.getString("quality", null) ?: quality
        wifiOnly = stored.getBoolean("wifiOnly", wifiOnly)
    }

    fun save() {
        prefs?.edit()
            ?.putString("theme", theme)
            ?.putString("folder", folder)
            ?.putInt("parallel", parallel)
            ?.putString("quality", quality)
            ?.putBoolean("wifiOnly", wifiOnly)
            ?.apply()
    }

    fun cleanFolder(input: String): String =
        input.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(40).ifBlank { "STREAMHUB" }

    fun defaultChoice(): YouTubeDownloadChoice = when (quality) {
        "2160p" -> YouTubeDownloadChoice.Merged(2160)
        "1440p" -> YouTubeDownloadChoice.Merged(1440)
        "1080p" -> YouTubeDownloadChoice.Merged(1080)
        "720p" -> YouTubeDownloadChoice.Merged(720)
        "480p" -> YouTubeDownloadChoice.Merged(480)
        "360p" -> YouTubeDownloadChoice.VideoWithAudio(360)
        "240p" -> YouTubeDownloadChoice.Merged(240)
        "144p" -> YouTubeDownloadChoice.Merged(144)
        "Audio" -> YouTubeDownloadChoice.AudioOnly()
        else -> YouTubeDownloadChoice.VideoWithAudio()
    }

    fun blocksDownload(context: Context): Boolean {
        val blocked = wifiOnly &&
            context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        if (blocked) {
            Toast.makeText(context, "Unduhan dibatasi ke Wi-Fi (ubah di Settings).", Toast.LENGTH_LONG).show()
        }
        return blocked
    }
}
