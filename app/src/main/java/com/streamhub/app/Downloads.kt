package com.streamhub.app

import android.app.Notification
import android.content.ContentUris
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import android.content.res.Configuration
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicInteger

internal data class DownloadItem(
    val id: Int,
    val title: String,
    val percent: Int = 0,
    val done: Boolean = false,
    val failed: Boolean = false,
) {
    val running: Boolean get() = !done && !failed
    val status: String
        get() = when {
            done -> "Selesai • Download/${AppSettings.folder}"
            failed -> "Gagal"
            percent >= 99 -> "Menyimpan..."
            percent > 0 -> "Mengunduh $percent%"
            else -> "Menyiapkan..."
        }
}

// Riwayat hanya selama aplikasi hidup; daftar diubah di main thread.
internal object DownloadTracker {
    val items = mutableStateListOf<DownloadItem>()
    private val ids = AtomicInteger(100)
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var appContext: Context? = null
    private val lastPost = HashMap<Int, Long>()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var slots = Semaphore(AppSettings.parallel)

    @UnstableApi
    fun enqueue(context: Context, videoId: String, title: String, choice: YouTubeDownloadChoice) {
        val app = context.applicationContext
        if (AppSettings.blocksDownload(app)) return
        scope.launch {
            val message = try {
                "Tersimpan: " + downloadYouTubeVideo(app, videoId, title, choice = choice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                youtubePlaybackErrorMessage(error)
            }
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        }
    }

    @UnstableApi
    fun enqueuePlaylist(context: Context, url: String) {
        val app = context.applicationContext
        Toast.makeText(app, "Memuat daftar playlist...", Toast.LENGTH_SHORT).show()
        scope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { YouTubePlaylistLoader.load(url) }
                if (entries.isEmpty()) {
                    Toast.makeText(app, "Playlist kosong.", Toast.LENGTH_LONG).show()
                }
                entries.forEach {
                    enqueue(app, it.videoId, it.title, AppSettings.defaultChoice())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(app, youtubePlaybackErrorMessage(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    // Buang notifikasi progres yang tertinggal dari proses sebelumnya.
    fun clearStale(context: Context) {
        if (items.isEmpty()) {
            context.getSystemService(NotificationManager::class.java).cancelAll()
        }
    }

    fun start(context: Context, title: String): Int {
        appContext = context
        val id = ids.incrementAndGet()
        main.post {
            val item = DownloadItem(id, title)
            items.add(0, item)
            notify(item)
        }
        return id
    }

    fun progress(id: Int, percent: Int) = update(id) { it.copy(percent = percent.coerceIn(0, 100)) }

    fun finish(id: Int, fileName: String?) = update(id) {
        if (fileName == null) it.copy(failed = true) else it.copy(title = fileName, done = true)
    }

    fun clearFinished() {
        items.removeAll { !it.running }
    }

    private fun update(id: Int, change: (DownloadItem) -> DownloadItem) {
        main.post {
            val index = items.indexOfFirst { it.id == id }
            if (index >= 0 && items[index].running) {
                val next = change(items[index])
                if (next != items[index]) {
                    items[index] = next
                    // Android membuang update yang terlalu rapat, termasuk status selesai.
                    val now = SystemClock.elapsedRealtime()
                    if (!next.running || now - (lastPost[id] ?: 0L) >= 1000L) {
                        lastPost[id] = now
                        notify(next)
                    }
                    if (!next.running) main.postDelayed({ notify(next) }, 1500L)
                }
            }
        }
    }

    private fun notify(item: DownloadItem) {
        val context = appContext ?: return
        if (Build.VERSION.SDK_INT < 26) return
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel("downloads", "Unduhan", NotificationManager.IMPORTANCE_LOW),
            )
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
            val icon = if (item.running) {
                android.R.drawable.stat_sys_download
            } else {
                android.R.drawable.stat_sys_download_done
            }
            val builder = Notification.Builder(context, "downloads")
                .setSmallIcon(icon)
                .setContentTitle(item.title)
                .setContentText(item.status)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(item.running)
            if (item.running) builder.setProgress(100, item.percent, item.percent == 0)
            manager.notify(item.id, builder.build())
        }
    }
}

// Balon unduhan yang bisa digeser; disembunyikan saat lanskap (layar penuh).
@Composable
internal fun DownloadBubble() {
    var drag by remember { mutableStateOf(Offset.Zero) }
    val items = DownloadTracker.items
    if (items.isEmpty()) return
    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) return
    var open by remember { mutableStateOf(false) }
    val running = items.filter { it.running }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val limitX = (constraints.maxWidth - with(density) { 84.dp.toPx() }).coerceAtLeast(0f)
        val limitY = (constraints.maxHeight / 2 - with(density) { 110.dp.toPx() }).coerceAtLeast(0f)
        Surface(
            onClick = { open = true },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 8.dp,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp)
                .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
                .pointerInput(limitX, limitY) {
                    detectDragGestures { change, amount ->
                        change.consume()
                        drag = Offset(
                            (drag.x + amount.x).coerceIn(-limitX, 0f),
                            (drag.y + amount.y).coerceIn(-limitY, limitY),
                        )
                    }
                },
        ) {
            Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                running.lastOrNull()?.let { item ->
                    CircularProgressIndicator(
                        progress = { item.percent / 100f },
                        modifier = Modifier.fillMaxSize().padding(3.dp),
                    )
                }
                Icon(
                    imageVector = when {
                        running.isNotEmpty() -> Icons.Default.Download
                        items.any { it.failed } -> Icons.Default.Close
                        else -> Icons.Default.Check
                    },
                    contentDescription = "Detail unduhan",
                )
            }
        }
    }

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Tutup") } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { DownloadList() }
            },
        )
    }
}

@Composable
internal fun DownloadList() {
    val items = DownloadTracker.items
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Aktivitas unduhan", style = MaterialTheme.typography.titleMedium)
            if (items.any { !it.running }) {
                TextButton(onClick = DownloadTracker::clearFinished) { Text("Bersihkan") }
            }
        }
        if (items.isEmpty()) {
            Text("Belum ada unduhan.", style = MaterialTheme.typography.bodySmall)
        }
        items.forEach { item ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(6.dp)) {
                    Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        item.status,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (item.failed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                    if (item.running) {
                        LinearProgressIndicator(
                            progress = { item.percent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

private data class LocalFile(val uri: Uri, val name: String, val size: Long)

private fun queryDownloads(context: Context): List<LocalFile> = runCatching {
    val files = ArrayList<LocalFile>()
    val base = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    context.contentResolver.query(
        base,
        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
        arrayOf("Download/${AppSettings.folder}/"),
        "${MediaStore.MediaColumns.DATE_ADDED} DESC",
    )?.use { cursor ->
        while (cursor.moveToNext()) {
            val uri = ContentUris.withAppendedId(base, cursor.getLong(0))
            files.add(LocalFile(uri, cursor.getString(1).orEmpty(), cursor.getLong(2)))
        }
    }
    files
}.getOrDefault(emptyList())

@Composable
internal fun LibraryFiles(onPlay: (Uri) -> Unit) {
    val context = LocalContext.current
    val finished = DownloadTracker.items.count { it.done }
    val files by produceState(emptyList<LocalFile>(), finished, AppSettings.folder) {
        value = withContext(Dispatchers.IO) { queryDownloads(context) }
    }
    if (files.isEmpty()) {
        Text("Belum ada file di Download/${AppSettings.folder}.", style = MaterialTheme.typography.bodySmall)
    }
    files.forEach { file ->
        Surface(
            onClick = { onPlay(file.uri) },
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("%.1f MB".format(file.size / 1048576.0), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
