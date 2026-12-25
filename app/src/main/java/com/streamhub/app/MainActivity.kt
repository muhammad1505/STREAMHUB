package com.streamhub.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import android.webkit.WebViewClient
import android.app.DownloadManager
import android.os.Environment
import android.content.Context

private val Bg = Color(0xFF08090D)
private val SurfaceDark = Color(0xFF151821)
private val Accent = Color(0xFF9B7BFF)
private val Muted = Color(0xFF9AA2B2)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { StreamHubApp() }
    }
}

@Composable
fun StreamHubApp() {
    var tab by remember { mutableStateOf("Home") }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var youtubeId by remember { mutableStateOf("") }
    var directUrl by remember { mutableStateOf("") }
    val context = LocalContext.current
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            selectedUri = it
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Bg, surface = SurfaceDark, primary = Accent,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Scaffold(
            containerColor = Bg,
            bottomBar = {
                NavigationBar(containerColor = Color(0xFF10131A), contentColor = Color.White) {
                    listOf("Home", "Explore", "Downloads", "Library", "Settings").forEach { item ->
                        val icon = when(item) {
                            "Home" -> Icons.Default.Home
                            "Explore" -> Icons.Default.Explore
                            "Downloads" -> Icons.Default.Download
                            "Library" -> Icons.Default.LibraryMusic
                            else -> Icons.Default.Settings
                        }
                        NavigationBarItem(
                            selected = tab == item, onClick = { tab = item },
                            icon = { Icon(icon, contentDescription = item) },
                            label = { Text(item, fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Accent, selectedTextColor = Accent,
                                indicatorColor = Accent.copy(alpha = .16f),
                                unselectedIconColor = Muted, unselectedTextColor = Muted
                            )
                        )
                    }
                }
            }
        ) { padding ->
            when(tab) {
                "Home" -> HomeScreen(
                    padding = padding,
                    onLocal = { pickMedia.launch(arrayOf("audio/*", "video/*")) },
                    onYoutube = { tab = "Explore" },
                    onDownloads = { tab = "Downloads" },
                    selectedUri = selectedUri,
                    onPlay = { selectedUri = it }
                )
                "Explore" -> ExploreScreen(
                    padding = padding,
                    youtubeId = youtubeId, onYoutubeId = { youtubeId = it },
                    directUrl = directUrl, onDirectUrl = { directUrl = it },
                    onPlayUrl = { selectedUri = Uri.parse(it) },
                    onDownload = { enqueueDownload(context, it) }
                )
                "Downloads" -> DownloadsScreen(padding)
                "Library" -> LibraryScreen(padding, onPick = { pickMedia.launch(arrayOf("audio/*", "video/*")) }, selectedUri = selectedUri, onPlay = { selectedUri = it })
                else -> SettingsScreen(padding)
            }
        }
        selectedUri?.let { uri ->
            MediaOverlay(uri = uri, onClose = { selectedUri = null })
        }
    }
}

@Composable
private fun Header(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Text(title, fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Color.White)
        if (subtitle != null) Text(subtitle, color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(SurfaceDark, RoundedCornerShape(20.dp)).padding(16.dp), content = content)
}

@Composable
private fun HomeScreen(
    padding: PaddingValues, onLocal: () -> Unit, onYoutube: () -> Unit,
    onDownloads: () -> Unit, selectedUri: Uri?, onPlay: (Uri) -> Unit
) {
    LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 26.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Header("STREAMHUB", "Semua media dalam satu tempat") }
        item {
            Panel {
                Text("Nikmati media favoritmu", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Putar file lokal, buka YouTube resmi, atau unduh media dari tautan yang mengizinkan.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onLocal, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Pilih audio / video dari perangkat")
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickTile("YouTube", "Pemutar resmi", Icons.Default.PlayCircle, Modifier.weight(1f), onYoutube)
                QuickTile("Downloads", "Unduhan legal", Icons.Default.Download, Modifier.weight(1f), onDownloads)
            }
        }
        item { Text("Fitur utama", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp) }
        item {
            Panel {
                FeatureRow(Icons.Default.Headphones, "Music Player", "Putar file audio lokal")
                DividerLine()
                FeatureRow(Icons.Default.OndemandVideo, "Video Player", "Pemutaran file lokal dan URL media")
                DividerLine()
                FeatureRow(Icons.Default.CloudDownload, "Download Manager", "Unduh tautan langsung yang diizinkan")
                DividerLine()
                FeatureRow(Icons.Default.Web, "YouTube", "Putar melalui YouTube Embedded Player resmi")
            }
        }
        if (selectedUri != null) item { Text("Media terakhir dipilih: ${selectedUri.lastPathSegment ?: "Media"}", color = Muted) }
    }
}

@Composable
private fun QuickTile(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Panel(modifier.clickable(onClick = onClick)) {
        Icon(icon, null, tint = Accent, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(sub, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun FeatureRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
        Icon(icon, null, tint = Accent, modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(12.dp))
        Column { Text(title, fontWeight = FontWeight.Medium); Text(subtitle, color = Muted, fontSize = 12.sp) }
    }
}
@Composable private fun DividerLine() { HorizontalDivider(color = Color.White.copy(alpha = .07f)) }

@Composable
private fun ExploreScreen(
    padding: PaddingValues, youtubeId: String, onYoutubeId: (String) -> Unit,
    directUrl: String, onDirectUrl: (String) -> Unit, onPlayUrl: (String) -> Unit,
    onDownload: (String) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(padding).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Header("Explore", "Sumber media dan tautan")
        Panel {
            Text("YouTube", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Text("Masukkan ID video untuk memutar melalui YouTube IFrame Player resmi. Iklan dan aturan akun tetap mengikuti YouTube.", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(youtubeId, onYoutubeId, label = { Text("YouTube Video ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Button(onClick = { if (youtubeId.isNotBlank()) onPlayUrl("https://www.youtube-nocookie.com/embed/${youtubeId.trim()}") }, modifier = Modifier.fillMaxWidth()) { Text("Putar YouTube") }
        }
        Panel {
            Text("Direct Media URL", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Text("Gunakan URL file media yang kamu miliki atau yang secara eksplisit mengizinkan streaming dan pengunduhan.", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(directUrl, onDirectUrl, label = { Text("https://.../video.mp4 atau audio.mp3") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { if (isAllowedHttpsMediaUrl(directUrl)) onPlayUrl(directUrl.trim()) }, modifier = Modifier.weight(1f)) { Text("Putar") }
                OutlinedButton(onClick = { if (isAllowedHttpsMediaUrl(directUrl)) onDownload(directUrl.trim()) }, modifier = Modifier.weight(1f)) { Text("Download") }
            }
        }
        Text("STREAMHUB tidak menghapus iklan, melewati DRM, atau mengunduh stream tersembunyi dari platform.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun DownloadsScreen(padding: PaddingValues) {
    Column(Modifier.fillMaxSize().padding(padding).padding(18.dp)) {
        Header("Downloads", "Unduhan yang dimulai dari aplikasi")
        Panel {
            Icon(Icons.Default.DownloadDone, null, tint = Accent, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(8.dp))
            Text("Download Manager Android", fontWeight = FontWeight.SemiBold)
            Text("Unduhan langsung ditangani oleh DownloadManager sistem. Status dan file dapat dipantau melalui notifikasi serta folder Downloads perangkat.", color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun LibraryScreen(padding: PaddingValues, onPick: () -> Unit, selectedUri: Uri?, onPlay: (Uri) -> Unit) {
    Column(Modifier.fillMaxSize().padding(padding).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Header("Library", "Koleksi media lokal")
        Panel {
            Text("Pilih file dari perangkat", fontWeight = FontWeight.SemiBold)
            Text("Gunakan pemilih file Android untuk membuka audio atau video tanpa meminta akses penyimpanan luas.", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Jelajahi file") }
        }
        selectedUri?.let {
            Panel(Modifier.clickable { onPlay(it) }) {
                Text(it.lastPathSegment ?: "Media terpilih", fontWeight = FontWeight.Medium)
                Text("Ketuk untuk putar", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SettingsScreen(padding: PaddingValues) {
    Column(Modifier.fillMaxSize().padding(padding).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Header("Settings", "Pengaturan aplikasi")
        Panel {
            FeatureRow(Icons.Default.DarkMode, "Dark AMOLED", "Tema gelap aktif")
            DividerLine()
            FeatureRow(Icons.Default.Security, "Privasi", "File dibuka melalui pemilih dokumen Android")
            DividerLine()
            FeatureRow(Icons.Default.Info, "Tentang", "STREAMHUB v${BuildConfig.VERSION_NAME} • Android 10+")
        }
    }
}

@Composable
private fun MediaOverlay(uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    val isYoutube = uri.host?.contains("youtube") == true
    val player = remember(uri) {
        if (!isYoutube) ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri)); prepare(); playWhenReady = true
        } else null
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.62f).background(Color.Black, RoundedCornerShape(18.dp)).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (isYoutube) "YouTube Player" else "Media Player", color = Color.White, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, null, tint = Color.White) }
            }
            if (isYoutube) {
                AndroidView(factory = { ctx ->
                    WebView(ctx).apply {
                        webViewClient = WebViewClient()
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        loadUrl(uri.toString())
                    }
                }, modifier = Modifier.fillMaxWidth().weight(1f))
            } else {
                AndroidView(factory = { ctx -> PlayerView(ctx).apply { this.player = player } }, modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

private fun enqueueDownload(context: Context, url: String) {
    try {
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(Uri.parse(url).lastPathSegment ?: "STREAMHUB download")
            .setDescription("Diunduh oleh STREAMHUB")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, Uri.parse(url).lastPathSegment ?: "streamhub_media")
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.enqueue(request)
    } catch (_: Exception) { }
}
