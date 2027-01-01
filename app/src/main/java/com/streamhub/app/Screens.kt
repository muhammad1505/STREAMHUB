package com.streamhub.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

@Composable
internal fun Page(
    padding: PaddingValues,
    title: String,
    subtitle: String,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = ColorTextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = ColorMuted, fontSize = 13.sp)
            }
            action()
        }
        content()
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotEmpty()) Text(title, color = ColorMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ColorSurface).padding(16.dp),
            Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
internal fun IconTile(icon: ImageVector) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(ColorAccent.copy(alpha = 0.14f)),
        Alignment.Center,
    ) { Icon(icon, null, tint = ColorAccent) }
}

@Composable
internal fun EmptyState(icon: ImageVector, title: String, hint: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 32.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterHorizontally,
    ) {
        IconTile(icon)
        Text(title, color = ColorTextPrimary, fontWeight = FontWeight.SemiBold)
        Text(hint, color = ColorMuted, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Choices(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(option) })
        }
    }
}

@Composable
private fun SettingLine(icon: ImageVector, title: String, hint: String, trailing: @Composable () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(title, color = ColorTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = ColorMuted, fontSize = 12.sp)
        }
        trailing()
    }
}

@Composable
internal fun DownloadsScreen(
    padding: PaddingValues,
    onPlayUrl: (String) -> Unit,
    onDownload: (String) -> Unit,
    onDownloadYouTubeVideo: (String) -> Unit,
    onDownloadYouTubePlaylist: (String) -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    val target = parseYouTubeDownloadTarget(url)
    val direct = target == null && isAllowedHttpsMediaUrl(url)
    val clipboard = LocalClipboardManager.current

    Page(padding, "Downloads", "Video, playlist, atau file media") {
        Group("") {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = { Text("Tautan YouTube atau media") },
                leadingIcon = { Icon(Icons.Default.Link, null) },
                trailingIcon = {
                    if (url.isEmpty()) {
                        TextButton(onClick = { url = clipboard.getText()?.text?.trim().orEmpty() }) { Text("Tempel") }
                    } else {
                        IconButton(onClick = { url = "" }) { Icon(Icons.Default.Close, "Hapus") }
                    }
                },
            )
            if (url.isNotBlank() && target == null && !direct) {
                Text("Tautan belum dikenali.", color = ColorAccent, fontSize = 12.sp)
            }
            Button(
                onClick = {
                    when (target) {
                        is YouTubeDownloadTarget.Playlist -> onDownloadYouTubePlaylist(target.url)
                        is YouTubeDownloadTarget.Video -> onDownloadYouTubeVideo(target.videoId)
                        null -> onDownload(url.trim())
                    }
                    url = ""
                },
                enabled = target != null || direct,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Icon(Icons.Default.Download, null)
                Spacer(Modifier.width(8.dp))
                Text("Unduh", fontWeight = FontWeight.SemiBold)
            }
            if (direct) {
                TextButton(onClick = { onPlayUrl(url.trim()) }) { Text("Putar tanpa mengunduh") }
            }
        }
        DownloadList()
        Text("Unduh hanya media yang kamu miliki atau yang diizinkan.", color = ColorMuted, fontSize = 11.sp)
    }
}

private data class LocalFile(val uri: Uri, val name: String, val size: Long, val mime: String) {
    val audio: Boolean get() = mime.startsWith("audio/")
}

private fun queryDownloads(context: Context): List<LocalFile> = runCatching {
    val files = ArrayList<LocalFile>()
    val base = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    context.contentResolver.query(
        base,
        arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
        ),
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
        arrayOf("Download/${AppSettings.folder}/"),
        "${MediaStore.MediaColumns.DATE_ADDED} DESC",
    )?.use { cursor ->
        while (cursor.moveToNext()) {
            val uri = ContentUris.withAppendedId(base, cursor.getLong(0))
            files.add(LocalFile(uri, cursor.getString(1).orEmpty(), cursor.getLong(2), cursor.getString(3).orEmpty()))
        }
    }
    files
}.getOrDefault(emptyList())

private fun megabytes(bytes: Long): String = "%.1f MB".format(bytes / 1048576.0)

@Composable
internal fun LibraryScreen(
    padding: PaddingValues,
    onPick: () -> Unit,
    lastLocalUri: Uri?,
    onPlay: (Uri) -> Unit,
) {
    val context = LocalContext.current
    var version by remember { mutableStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("Semua") }
    val finished = DownloadTracker.items.count { it.done }
    val files by produceState(emptyList<LocalFile>(), finished, version, AppSettings.folder) {
        value = withContext(Dispatchers.IO) { queryDownloads(context) }
    }
    val shown = files.filter { filter == "Semua" || it.audio == (filter == "Audio") }

    Page(
        padding,
        "Library",
        "${files.size} file • ${megabytes(files.sumOf { it.size })}",
        action = { IconButton(onClick = onPick) { Icon(Icons.Default.FolderOpen, "Buka file lain", tint = ColorAccent) } },
    ) {
        Choices(listOf("Semua", "Video", "Audio"), filter) { filter = it }
        if (shown.isEmpty()) {
            EmptyState(Icons.Default.LibraryMusic, "Belum ada file", "Hasil unduhan di ${AppSettings.downloadPath} muncul di sini.")
        }
        shown.forEach { file ->
            key(file.uri) { FileRow(file, onPlay = { onPlay(file.uri) }, onDeleted = { version++ }) }
        }
        if (lastLocalUri != null) {
            TextButton(onClick = { onPlay(lastLocalUri) }) { Text("Putar lagi file terakhir dibuka") }
        }
    }
}

@Composable
private fun FileRow(file: LocalFile, onPlay: () -> Unit, onDeleted: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val thumbnail by produceState<ImageBitmap?>(null, file.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(file.uri, Size(320, 240), null).asImageBitmap()
            }.getOrNull()
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ColorSurface)
            .clickable(onClick = onPlay).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(84.dp, 60.dp).clip(RoundedCornerShape(12.dp))
                .background(ColorAccent.copy(alpha = 0.14f)),
            Alignment.Center,
        ) {
            val image = thumbnail
            if (image != null) {
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(if (file.audio) Icons.Default.MusicNote else Icons.Default.Movie, null, tint = ColorAccent)
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp), Arrangement.spacedBy(4.dp)) {
            Text(
                file.name.substringBeforeLast('.').removeSuffix(" (audio)"),
                color = ColorTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val kind = if (file.audio) "Audio" else "Video"
            Text(
                "$kind • ${file.name.substringAfterLast('.').uppercase()} • ${megabytes(file.size)}",
                color = ColorMuted,
                fontSize = 12.sp,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Opsi", tint = ColorMuted) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Bagikan") },
                    onClick = {
                        menu = false
                        val send = Intent(Intent.ACTION_SEND)
                            .setType(file.mime)
                            .putExtra(Intent.EXTRA_STREAM, file.uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(send, "Bagikan"))
                    },
                )
                DropdownMenuItem(
                    text = { Text("Hapus") },
                    onClick = {
                        menu = false
                        confirm = true
                    },
                )
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Hapus file?") },
            text = { Text(file.name) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        val deleted = runCatching { context.contentResolver.delete(file.uri, null, null) }
                        deleted.exceptionOrNull()?.let { error ->
                            AppLog.warn("library", "gagal menghapus file=${file.name}", error)
                        }
                        if (deleted.getOrDefault(0) > 0) {
                            onDeleted()
                        } else {
                            Toast.makeText(context, "File tidak bisa dihapus.", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Batal") } },
        )
    }
}

@Composable
internal fun SettingsScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var folderInput by remember { mutableStateOf(AppSettings.folder) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    fun setParallel(value: Int) {
        AppSettings.parallel = value.coerceIn(1, 5)
        DownloadTracker.slots = Semaphore(AppSettings.parallel)
        AppSettings.save()
    }

    Page(padding, "Settings", "Sesuaikan STREAMHUB") {
        Group("Tampilan") {
            SettingLine(Icons.Default.Palette, "Tema", "Warna seluruh aplikasi")
            Choices(listOf("Gelap", "AMOLED", "Terang"), AppSettings.theme) {
                AppSettings.theme = it
                AppSettings.save()
            }
        }
        Group("Unduhan") {
            SettingLine(Icons.Default.Download, "Unduhan paralel", "Berjalan bersamaan") {
                IconButton(onClick = { setParallel(AppSettings.parallel - 1) }) { Icon(Icons.Default.Remove, "Kurangi") }
                Text("${AppSettings.parallel}", color = ColorTextPrimary, fontWeight = FontWeight.Bold)
                IconButton(onClick = { setParallel(AppSettings.parallel + 1) }) { Icon(Icons.Default.Add, "Tambah") }
            }
            HorizontalDivider()
            SettingLine(Icons.Default.HighQuality, "Kualitas cepat", "Tautan & playlist; mengikuti yang tersedia di video")
            Choices(listOf("Otomatis", "2160p", "1440p", "1080p", "720p", "480p", "360p", "240p", "144p", "Audio"), AppSettings.quality) {
                AppSettings.quality = it
                AppSettings.save()
            }
            HorizontalDivider()
            SettingLine(Icons.Default.Wifi, "Hanya Wi-Fi", "Hemat kuota data") {
                Switch(
                    checked = AppSettings.wifiOnly,
                    onCheckedChange = {
                        AppSettings.wifiOnly = it
                        AppSettings.save()
                    },
                )
            }
        }
        Group("Penyimpanan") {
            SettingLine(Icons.Default.Folder, "Folder unduhan", AppSettings.downloadPath)
            OutlinedTextField(
                value = folderInput,
                onValueChange = {
                    folderInput = it
                    AppSettings.folder = AppSettings.cleanFolder(it)
                    AppSettings.save()
                },
                label = { Text("Nama folder") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Group("Privasi") {
            Box(
                Modifier.clickable {
                    context.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().apply()
                    Toast.makeText(context, "Riwayat pencarian dihapus", Toast.LENGTH_SHORT).show()
                },
            ) { SettingLine(Icons.Default.History, "Hapus riwayat pencarian", "Dipakai untuk rekomendasi beranda") }
        }
        Group("Diagnostik") {
            Box(
                Modifier.clickable {
                    logText = AppLog.snapshot()
                    showLog = true
                },
            ) {
                SettingLine(
                    Icons.Default.BugReport,
                    "Log diagnostik",
                    "Catatan aktivitas dan kegagalan (URL dan token disamarkan)",
                )
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_streamhub_logo), null, Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text("STREAMHUB", color = ColorMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    if (showLog) {
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("Log diagnostik") },
            text = {
                Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(logText, color = ColorTextPrimary, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showLog = false }) { Text("Tutup") } },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(logText))
                            Toast.makeText(context, "Log disalin", Toast.LENGTH_SHORT).show()
                        },
                    ) { Text("Salin") }
                    TextButton(
                        onClick = {
                            AppLog.clear()
                            logText = AppLog.snapshot()
                            Toast.makeText(context, "Log dihapus", Toast.LENGTH_SHORT).show()
                        },
                    ) { Text("Hapus") }
                }
            },
        )
    }
}

@Composable
internal fun AudioConvertPicker(onSelect: (YouTubeDownloadChoice) -> Unit) {
    var format by rememberSaveable { mutableStateOf("MP3") }
    var bitrate by rememberSaveable { mutableStateOf("192") }
    // Format ini tidak memakai pilihan bitrate.
    val fixed = format in listOf("FLAC", "WAV", "Vorbis")

    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        Text("Konversi audio", color = ColorTextPrimary, fontWeight = FontWeight.Bold)
        Choices(listOf("MP3", "M4A", "AAC", "Opus", "FLAC", "WAV", "Vorbis"), format) { format = it }
        if (!fixed) {
            Text("Bitrate (kbps)", color = ColorMuted, fontSize = 13.sp)
            Choices(listOf("Otomatis", "64", "96", "128", "160", "192", "256", "320"), bitrate) { bitrate = it }
        }
        Button(
            onClick = {
                val kbps = if (fixed) 0 else bitrate.toIntOrNull() ?: 0
                onSelect(YouTubeDownloadChoice.Converted(format.lowercase(), kbps))
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) { Text("Unduh $format") }
        HorizontalDivider()
        Text("Format asli tanpa konversi", color = ColorMuted, fontSize = 13.sp)
    }
}
