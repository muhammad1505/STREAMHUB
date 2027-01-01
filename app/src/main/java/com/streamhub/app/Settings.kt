package com.streamhub.app

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.os.Environment
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
        "1080p" -> YouTubeDownloadChoice.Merged(1080)
        "720p" -> YouTubeDownloadChoice.Merged(720)
        "480p" -> YouTubeDownloadChoice.Merged(480)
        "360p" -> YouTubeDownloadChoice.VideoWithAudio(360)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Choices(title: String, options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(option) },
                )
            }
        }
    }
}

@Composable
internal fun SettingsPanel() {
    val context = LocalContext.current
    var folderInput by remember { mutableStateOf(AppSettings.folder) }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Choices("Tema", listOf("Gelap", "AMOLED", "Terang"), AppSettings.theme) {
            AppSettings.theme = it
            AppSettings.save()
        }
        Choices("Unduhan paralel", listOf("1", "2", "3", "4", "5"), AppSettings.parallel.toString()) {
            AppSettings.parallel = it.toInt()
            DownloadTracker.slots = Semaphore(AppSettings.parallel)
            AppSettings.save()
        }
        Choices(
            "Kualitas unduhan cepat (tautan & playlist)",
            listOf("Otomatis", "1080p", "720p", "480p", "360p", "Audio"),
            AppSettings.quality,
        ) {
            AppSettings.quality = it
            AppSettings.save()
        }
        OutlinedTextField(
            value = folderInput,
            onValueChange = {
                folderInput = it
                AppSettings.folder = AppSettings.cleanFolder(it)
                AppSettings.save()
            },
            label = { Text("Nama folder di Download/") },
            supportingText = { Text("Tersimpan di ${AppSettings.downloadPath}") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Unduh hanya lewat Wi-Fi")
            Switch(
                checked = AppSettings.wifiOnly,
                onCheckedChange = {
                    AppSettings.wifiOnly = it
                    AppSettings.save()
                },
            )
        }
        TextButton(
            onClick = {
                context.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().apply()
                Toast.makeText(context, "Riwayat pencarian dihapus", Toast.LENGTH_SHORT).show()
            },
        ) { Text("Hapus riwayat pencarian") }
    }
}
