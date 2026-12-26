package com.streamhub.app

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class FeedCategory(
    val label: String,
    val query: String,
    val icon: ImageVector,
)

private val FeedCategories = listOf(
    FeedCategory("Rekomendasi", "trending indonesia", Icons.Default.Whatshot),
    FeedCategory("Musik", "musik populer indonesia", Icons.Default.MusicNote),
    FeedCategory("Gaming", "gameplay indonesia", Icons.Default.SportsEsports),
    FeedCategory("Berita", "berita indonesia hari ini", Icons.Default.Newspaper),
    FeedCategory("Film", "trailer film indonesia", Icons.Default.Movie),
    FeedCategory("Teknologi", "teknologi indonesia", Icons.Default.Memory),
    FeedCategory("Olahraga", "olahraga indonesia", Icons.Default.SportsSoccer),
    FeedCategory("Komedi", "video lucu indonesia", Icons.Default.Mood),
    FeedCategory("Edukasi", "edukasi indonesia", Icons.Default.School),
)

private sealed interface PlaybackRequest {
    data class Local(val uri: Uri) : PlaybackRequest
    data class Direct(val url: String) : PlaybackRequest
    data class YouTube(val video: YoutubeVideo) : PlaybackRequest
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        setContent { StreamHubApp() }
    }
}

@Composable
fun StreamHubApp() {
    var tab by rememberSaveable { mutableStateOf("Home") }
    var searchText by rememberSaveable { mutableStateOf("") }
    var submittedQuery by rememberSaveable { mutableStateOf("") }
    var categoryIndex by rememberSaveable { mutableIntStateOf(0) }
    var feedReload by remember { mutableIntStateOf(0) }
    var lastLocalUri by remember { mutableStateOf<Uri?>(null) }
    var activePlayback by remember { mutableStateOf<PlaybackRequest?>(null) }
    val context = LocalContext.current
    val feedQuery = if (submittedQuery.isNotBlank()) {
        submittedQuery
    } else {
        FeedCategories[categoryIndex].query
    }
    var videos by remember { mutableStateOf<List<YoutubeVideo>>(emptyList()) }
    var feedLoading by remember { mutableStateOf(true) }
    var feedError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(feedQuery, feedReload) {
        feedLoading = true
        feedError = null
        videos = emptyList()
        try {
            val result = withContext(Dispatchers.IO) { YouTubeBrowser.search(feedQuery) }
            videos = result
            if (result.isEmpty()) feedError = "Tidak ada video yang ditemukan."
            feedLoading = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            feedError = "Gagal memuat video. Periksa koneksi internet lalu coba lagi."
            feedLoading = false
        }
    }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            try {
                context.contentResolver.takePersistableUriPermission(
                    it,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
            }
            lastLocalUri = it
            activePlayback = PlaybackRequest.Local(it)
        }
    }

    val openCategory: (Int) -> Unit = { index ->
        categoryIndex = index
        submittedQuery = ""
        searchText = ""
        feedReload++
        tab = "Home"
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = ColorAccent,
            onPrimary = Color.White,
            background = ColorBackground,
            onBackground = ColorTextPrimary,
            surface = ColorSurface,
            onSurface = ColorTextPrimary,
            surfaceVariant = ColorSurfaceVariant,
            onSurfaceVariant = ColorMuted,
            outline = ColorDivider,
        ),
    ) {
        Scaffold(
            containerColor = ColorBackground,
            bottomBar = {
                BottomBar(selectedTab = tab, onSelect = { tab = it })
            },
        ) { padding ->
            when (tab) {
                "Home" -> HomeScreen(
                    padding = padding,
                    searchText = searchText,
                    onSearchTextChange = { value ->
                        searchText = value
                        if (value.isBlank() && submittedQuery.isNotBlank()) {
                            submittedQuery = ""
                            feedReload++
                        }
                    },
                    onSearch = {
                        val query = searchText.trim()
                        if (query.isNotBlank()) {
                            submittedQuery = query
                            feedReload++
                        }
                    },
                    selectedCategoryIndex = categoryIndex,
                    onSelectCategory = openCategory,
                    submittedQuery = submittedQuery,
                    feedQuery = feedQuery,
                    feedReload = feedReload,
                    videos = videos,
                    loading = feedLoading,
                    errorMessage = feedError,
                    onReload = {
                        YouTubeBrowser.invalidate(feedQuery)
                        feedReload++
                    },
                    onOpenVideo = { video -> activePlayback = PlaybackRequest.YouTube(video) },
                )
                "Explore" -> ExploreScreen(
                    padding = padding,
                    onOpenCategory = openCategory,
                )
                "Downloads" -> DownloadsScreen(
                    padding = padding,
                    onPlayUrl = { url -> activePlayback = PlaybackRequest.Direct(url) },
                    onDownload = { url -> enqueueDownload(context, url) },
                )
                "Library" -> LibraryScreen(
                    padding = padding,
                    onPick = { pickMedia.launch(arrayOf("audio/*", "video/*")) },
                    lastLocalUri = lastLocalUri,
                    onPlay = { uri -> activePlayback = PlaybackRequest.Local(uri) },
                )
                else -> SettingsScreen(padding = padding)
            }
        }
        activePlayback?.let { request ->
            PlayerDialog(request = request, onClose = { activePlayback = null })
        }
    }
}

@Composable
private fun BottomBar(selectedTab: String, onSelect: (String) -> Unit) {
    val items = listOf(
        Triple("Home", "Home", Icons.Default.Home),
        Triple("Explore", "Explore", Icons.Default.Explore),
        Triple("Downloads", "Downloads", Icons.Default.Download),
        Triple("Library", "Library", Icons.Default.LibraryMusic),
        Triple("Settings", "Settings", Icons.Default.Settings),
    )
    Column(Modifier.fillMaxWidth().background(ColorSurface)) {
        HorizontalDivider(color = ColorDivider)
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { (key, label, icon) ->
                val selected = selectedTab == key
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().clickable { onSelect(key) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = if (selected) ColorAccent else ColorMuted,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        color = if (selected) ColorAccent else ColorMuted,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    padding: PaddingValues,
    searchText: String,
    onSearchTextChange: (String) -> Unit,
    onSearch: () -> Unit,
    selectedCategoryIndex: Int,
    onSelectCategory: (Int) -> Unit,
    submittedQuery: String,
    feedQuery: String,
    feedReload: Int,
    videos: List<YoutubeVideo>,
    loading: Boolean,
    errorMessage: String?,
    onReload: () -> Unit,
    onOpenVideo: (YoutubeVideo) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(padding)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_streamhub_logo),
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "STREAMHUB",
                    color = ColorAccent,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onReload,
                    enabled = !loading,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Muat ulang",
                        tint = if (loading) ColorMuted else ColorTextPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            SearchBar(
                value = searchText,
                onValueChange = onSearchTextChange,
                onSearch = onSearch,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FeedCategories.forEachIndexed { index, category ->
                    val selected = submittedQuery.isBlank() && selectedCategoryIndex == index
                    CategoryChip(
                        label = category.label,
                        selected = selected,
                        onClick = { onSelectCategory(index) },
                    )
                }
            }
        }
        HorizontalDivider(color = ColorDivider)
        if (loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = ColorAccent,
                trackColor = ColorSurfaceVariant,
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            val error = errorMessage
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Memuat video...", color = ColorMuted, fontSize = 13.sp)
                }
                error != null -> Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = error,
                        color = ColorMuted,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    FlatButton(
                        text = "Coba lagi",
                        primary = true,
                        onClick = onReload,
                        modifier = Modifier.width(160.dp),
                    )
                }
                else -> key(feedQuery, feedReload) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                    ) {
                        item {
                            val title = when {
                                submittedQuery.isNotBlank() -> "Hasil untuk \"$submittedQuery\""
                                FeedCategories[selectedCategoryIndex].label == "Rekomendasi" -> "Rekomendasi video"
                                else -> "Rekomendasi ${FeedCategories[selectedCategoryIndex].label}"
                            }
                            Text(
                                text = title,
                                color = ColorTextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                        items(videos, key = { it.id }) { video ->
                            VideoCard(video = video, onClick = { onOpenVideo(video) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(ColorSurface, RoundedCornerShape(8.dp))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = ColorMuted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text("Telusuri judul video", color = ColorMuted, fontSize = 14.sp)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = ColorTextPrimary, fontSize = 14.sp),
                cursorBrush = SolidColor(ColorAccent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Hapus pencarian",
                    tint = ColorMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        IconButton(onClick = onSearch, modifier = Modifier.size(44.dp)) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Cari",
                tint = ColorTextPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(
                color = if (selected) ColorTextPrimary else ColorSurfaceVariant,
                shape = RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = if (selected) ColorBackground else ColorTextPrimary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun VideoCard(video: YoutubeVideo, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(ColorSurfaceVariant),
        ) {
            RemoteThumbnail(
                url = video.thumbnailUrl,
                contentDescription = video.title,
                modifier = Modifier.fillMaxSize(),
            )
            if (video.duration.isNotBlank()) {
                Text(
                    text = video.duration,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(ColorSurfaceVariant, RoundedCornerShape(17.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = video.channel.trim().take(1).uppercase().ifBlank { "?" },
                    color = ColorAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    color = ColorTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(3.dp))
                val meta = listOf(video.channel, video.views, video.published)
                    .filter { it.isNotBlank() }
                    .joinToString(" • ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        color = ColorMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        HorizontalDivider(color = ColorDivider, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
private fun ExploreScreen(padding: PaddingValues, onOpenCategory: (Int) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        ScreenHeader("Jelajahi", "Pilih kategori untuk melihat rekomendasi di Beranda")
        FeedCategories.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { category ->
                    val index = FeedCategories.indexOf(category)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(96.dp)
                            .background(ColorSurface, RoundedCornerShape(8.dp))
                            .clickable { onOpenCategory(index) }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Icon(
                            imageVector = category.icon,
                            contentDescription = null,
                            tint = ColorAccent,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = category.label,
                            color = ColorTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Feed diambil dari hasil pencarian publik YouTube. Pemutaran video memakai extractor pihak ketiga tanpa iklan.",
            color = ColorMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun DownloadsScreen(
    padding: PaddingValues,
    onPlayUrl: (String) -> Unit,
    onDownload: (String) -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    val valid = isAllowedHttpsMediaUrl(url)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader("Downloads", "Putar atau unduh media dari tautan HTTPS yang diizinkan")
        FlatPanel {
            Text(
                text = "Tautan media langsung",
                color = ColorTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Tempel URL file media HTTPS yang kamu miliki atau yang diizinkan untuk diunduh.",
                color = ColorMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            FlatInput(
                value = url,
                onValueChange = { url = it },
                placeholder = "https://contoh.com/video.mp4",
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FlatButton(
                    text = "Putar",
                    primary = false,
                    enabled = valid,
                    icon = Icons.Default.PlayArrow,
                    onClick = { if (valid) onPlayUrl(url.trim()) },
                    modifier = Modifier.weight(1f),
                )
                FlatButton(
                    text = "Unduh",
                    primary = true,
                    enabled = valid,
                    icon = Icons.Default.Download,
                    onClick = { if (valid) onDownload(url.trim()) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        FlatPanel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.DownloadDone,
                    contentDescription = null,
                    tint = ColorAccent,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Download Manager Android",
                    color = ColorTextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Unduhan ditangani DownloadManager sistem. Pantau progres dan file di notifikasi atau folder Downloads perangkat.",
                color = ColorMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
        Text(
            text = "Gunakan hanya tautan media yang kamu miliki atau yang secara eksplisit mengizinkan pengunduhan.",
            color = ColorMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun LibraryScreen(
    padding: PaddingValues,
    onPick: () -> Unit,
    lastLocalUri: Uri?,
    onPlay: (Uri) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader("Library", "Koleksi media lokal di perangkat")
        FlatPanel {
            Text(
                text = "Pilih file dari perangkat",
                color = ColorTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Gunakan pemilih dokumen Android untuk membuka audio atau video tanpa meminta akses penyimpanan luas.",
                color = ColorMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            FlatButton(
                text = "Jelajahi file",
                primary = true,
                icon = Icons.Default.FolderOpen,
                onClick = onPick,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (lastLocalUri != null) {
            FlatPanel(Modifier.clickable { onPlay(lastLocalUri) }) {
                Text(
                    text = lastLocalUri.lastPathSegment ?: "Media lokal",
                    color = ColorTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text("Ketuk untuk memutar", color = ColorMuted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SettingsScreen(padding: PaddingValues) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader("Settings", "Pengaturan aplikasi")
        FlatPanel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_streamhub_logo),
                    contentDescription = "Logo STREAMHUB",
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "STREAMHUB",
                        color = ColorTextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Pemutar video & pengunduh media ringan",
                        color = ColorMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
        }
        FlatPanel {
            SettingRow(
                icon = Icons.Default.DarkMode,
                title = "Tema gelap flat",
                subtitle = "Warna solid tanpa shadow dan gradient berat",
            )
            HorizontalDivider(color = ColorDivider, modifier = Modifier.padding(vertical = 4.dp))
            SettingRow(
                icon = Icons.Default.Security,
                title = "Privasi",
                subtitle = "File lokal dibuka melalui pemilih dokumen Android",
            )
            HorizontalDivider(color = ColorDivider, modifier = Modifier.padding(vertical = 4.dp))
            SettingRow(
                icon = Icons.Default.Info,
                title = "Tentang",
                subtitle = "STREAMHUB v${BuildConfig.VERSION_NAME} • Android 10+",
            )
        }
    }
}

@Composable
private fun ScreenHeader(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = ColorTextPrimary)
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = ColorMuted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun FlatPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(ColorSurface, RoundedCornerShape(8.dp))
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ColorAccent,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = ColorTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = ColorMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun FlatInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(ColorSurfaceVariant, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = ColorMuted, fontSize = 14.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = ColorTextPrimary, fontSize = 14.sp),
            cursorBrush = SolidColor(ColorAccent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FlatButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val background = if (enabled && primary) ColorAccent else ColorSurfaceVariant
    Row(
        modifier = modifier
            .height(44.dp)
            .background(background, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) ColorTextPrimary else ColorMuted,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = if (enabled) ColorTextPrimary else ColorMuted,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun PlayerDialog(request: PlaybackRequest, onClose: () -> Unit) {
    val context = LocalContext.current
    val isYouTube = request is PlaybackRequest.YouTube

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ColorBackground)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Kembali",
                        tint = ColorTextPrimary,
                    )
                }
                Text(
                    text = if (isYouTube) "YouTube" else "Pemutar",
                    color = ColorTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
            ) {
                when (request) {
                    is PlaybackRequest.YouTube -> YouTubeVideoPane(request.video)
                    else -> DirectMediaPane(request)
                }
            }
            if (request is PlaybackRequest.YouTube) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        text = request.video.title,
                        color = ColorTextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 22.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (request.video.channel.isNotBlank()) {
                        Text(
                            text = request.video.channel,
                            color = ColorTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    val meta = listOf(request.video.views, request.video.published)
                        .filter { it.isNotBlank() }
                        .joinToString(" • ")
                    if (meta.isNotBlank()) {
                        Text(text = meta, color = ColorMuted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = ColorDivider)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Video diputar lewat extractor pihak ketiga tanpa iklan. Ini bukan pemutar resmi YouTube dan bisa gagal bila YouTube mengubah sistemnya.",
                        color = ColorMuted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    FlatButton(
                        text = "Buka di YouTube",
                        primary = false,
                        icon = Icons.Default.OpenInNew,
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://www.youtube.com/watch?v=${request.video.id}"),
                                    ),
                                )
                                onClose()
                            } catch (_: Exception) {
                                Toast.makeText(context, "Tidak dapat membuka YouTube", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    val title = when (request) {
                        is PlaybackRequest.Local -> request.uri.lastPathSegment ?: "Media lokal"
                        is PlaybackRequest.Direct -> request.url
                            .substringAfterLast('/')
                            .substringBefore('?')
                            .ifBlank { request.url }
                        else -> ""
                    }
                    Text(
                        text = title,
                        color = ColorTextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (request is PlaybackRequest.Local) "File lokal" else "Tautan media langsung",
                        color = ColorMuted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun DirectMediaPane(request: PlaybackRequest) {
    val context = LocalContext.current
    val mediaUri: Uri = when (request) {
        is PlaybackRequest.Local -> request.uri
        is PlaybackRequest.Direct -> Uri.parse(request.url)
        is PlaybackRequest.YouTube -> return
    }
    val exoPlayer = remember(request) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(mediaUri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(request) {
        onDispose { exoPlayer.release() }
    }
    AndroidView(
        factory = { ctx -> PlayerView(ctx).apply { player = exoPlayer } },
        modifier = Modifier.fillMaxSize(),
    )
}

private sealed interface YouTubePlaybackUi {
    data object Loading : YouTubePlaybackUi
    data object Ready : YouTubePlaybackUi
    data class Error(val message: String) : YouTubePlaybackUi
}

@UnstableApi
@Composable
private fun YouTubeVideoPane(video: YoutubeVideo) {
    val context = LocalContext.current
    var attempt by remember(video.id) { mutableIntStateOf(0) }
    var status by remember(video.id) { mutableStateOf<YouTubePlaybackUi>(YouTubePlaybackUi.Loading) }
    var player by remember(video.id) { mutableStateOf<ExoPlayer?>(null) }

    DisposableEffect(video.id) {
        onDispose {
            player?.release()
            player = null
        }
    }

    LaunchedEffect(video.id, attempt) {
        player?.release()
        player = null
        status = YouTubePlaybackUi.Loading
        try {
            val mediaSource = withContext(Dispatchers.IO) {
                val resolved = YouTubeStreamResolver.resolve(video.id)
                YouTubePlaybackBuilder.buildMediaSource(resolved)
            }
            val exoPlayer = ExoPlayer.Builder(context).build().apply {
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        status = YouTubePlaybackUi.Error(youtubePlaybackErrorMessage(error))
                    }
                })
                setMediaSource(mediaSource)
                prepare()
                playWhenReady = true
            }
            player = exoPlayer
            status = YouTubePlaybackUi.Ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            status = YouTubePlaybackUi.Error(youtubePlaybackErrorMessage(error))
        }
    }

    LaunchedEffect(status) {
        if (status is YouTubePlaybackUi.Error) {
            player?.release()
            player = null
        }
    }

    val activePlayer = player
    if (activePlayer != null && status is YouTubePlaybackUi.Ready) {
        AndroidView(
            factory = { ctx -> PlayerView(ctx).apply { player = activePlayer } },
            update = { view -> view.player = activePlayer },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        when (val current = status) {
            is YouTubePlaybackUi.Loading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text("Menyiapkan video...", color = ColorMuted, fontSize = 13.sp)
            }
            is YouTubePlaybackUi.Error -> Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = current.message,
                    color = ColorMuted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(12.dp))
                FlatButton(
                    text = "Coba lagi",
                    primary = true,
                    onClick = { attempt++ },
                    modifier = Modifier.width(150.dp),
                )
            }
            is YouTubePlaybackUi.Ready -> Unit
        }
    }
}

private fun enqueueDownload(context: Context, url: String) {
    try {
        val uri = Uri.parse(url)
        val fileName = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "streamhub_media"
        val request = DownloadManager.Request(uri)
            .setTitle(fileName)
            .setDescription("Diunduh oleh STREAMHUB")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.enqueue(request)
        Toast.makeText(context, "Unduhan dimulai", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "Gagal memulai unduhan", Toast.LENGTH_SHORT).show()
    }
}
