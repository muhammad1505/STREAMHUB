package com.streamhub.app

import android.app.DownloadManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Page

private data class FeedCategory(
    val label: String,
    val query: String,
    val icon: ImageVector,
)

private val FeedCategories = listOf(
    FeedCategory("Rekomendasi", "viral hari ini", Icons.Default.Whatshot),
    FeedCategory("Musik", "musik populer indonesia", Icons.Default.MusicNote),
    FeedCategory("Gaming", "gameplay indonesia", Icons.Default.SportsEsports),
    FeedCategory("Berita", "berita indonesia hari ini", Icons.Default.Newspaper),
    FeedCategory("Film", "trailer film indonesia", Icons.Default.Movie),
    FeedCategory("Teknologi", "teknologi indonesia", Icons.Default.Memory),
    FeedCategory("Olahraga", "olahraga indonesia", Icons.Default.SportsSoccer),
    FeedCategory("Komedi", "video lucu indonesia", Icons.Default.Mood),
    FeedCategory("Edukasi", "edukasi indonesia", Icons.Default.School),
)

private enum class PlayerMenuPage { Menu, Quality, Speed, Subtitles, SleepTimer }

private val PlaybackSpeedOptions = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private val SleepTimerOptions = listOf(5, 10, 15, 30, 60)

internal fun formatPlaybackSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    val text = if (rounded % 1f == 0f) {
        rounded.toInt().toString()
    } else {
        rounded.toString().replace('.', ',')
    }
    return "${text}x"
}

internal fun qualitySummaryLabel(height: Int?, qualities: List<Int>): String {
    if (height != null) return "${height}p"
    val best = qualities.firstOrNull()
    return if (best != null) "Otomatis (${best}p)" else "Otomatis"
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

private fun applyPlayerFullscreen(
    activity: ComponentActivity?,
    fullscreen: Boolean,
    dialogWindow: android.view.Window? = null,
) {
    if (activity == null) return
    activity.requestedOrientation = if (fullscreen) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    val window = dialogWindow ?: activity.window
    dialogWindow?.setLayout(-1, -1) // MATCH_PARENT
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        // 1 = SHORT_EDGES (isi sampai area notch), 0 = bawaan
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = if (fullscreen) 1 else 0 }
    }
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (fullscreen) {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

private sealed interface PlaybackRequest {
    data class Local(val uri: Uri) : PlaybackRequest
    data class Direct(val url: String) : PlaybackRequest
    data class YouTube(val video: YoutubeVideo) : PlaybackRequest
    data class YouTubePlaylist(val playlist: YoutubePlaylist) : PlaybackRequest
}

private data class YouTubeTaskState(
    val videoId: String? = null,
    val label: String,
    val percent: Int? = null,
)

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
    var youtubeTask by remember { mutableStateOf<YouTubeTaskState?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feedQuery = if (submittedQuery.isNotBlank()) {
        submittedQuery
    } else {
        FeedCategories[categoryIndex].query
    }
    var feed by remember { mutableStateOf(YoutubeHomeFeed()) }
    var feedLoading by remember { mutableStateOf(true) }
    var feedError by remember { mutableStateOf<String?>(null) }
    val isDefaultHome = submittedQuery.isBlank() && categoryIndex == 0
    val showHomeShelves = submittedQuery.isBlank() &&
        (categoryIndex == 0 || FeedCategories[categoryIndex].label == "Musik")

    LaunchedEffect(feedQuery, showHomeShelves, isDefaultHome, feedReload) {
        feedLoading = true
        feedError = null
        feed = YoutubeHomeFeed()
        try {
            val prefs = context.getSharedPreferences("home", android.content.Context.MODE_PRIVATE)
            val recent = prefs.getString("recent", "").orEmpty().split('\n').filter { it.isNotBlank() }
            if (submittedQuery.isNotBlank()) {
                val updated = (listOf(submittedQuery.trim()) + recent).distinct().take(6)
                prefs.edit().putString("recent", updated.joinToString("\n")).apply()
            }
            val result = if (isDefaultHome) {
                YouTubeHomeLoader.loadRecommendations(recent)
            } else {
                YouTubeHomeLoader.load(feedQuery, showHomeShelves, submittedQuery.isNotBlank())
            }
            feed = result
            if (result.videos.isEmpty() &&
                result.albums.isEmpty() &&
                result.mixes.isEmpty() &&
                result.playlists.isEmpty()
            ) {
                feedError = "Tidak ada video yang ditemukan."
            }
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

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    LaunchedEffect(DownloadTracker.items.isNotEmpty()) {
        if (DownloadTracker.items.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= 33) {
            notificationPermission.launch("android.permission.POST_NOTIFICATIONS")
        }
    }
    var downloadPick by remember { mutableStateOf<Pair<YoutubeVideo, ResolvedYouTubePlayback>?>(null) }
    val startYouTubeVideoDownload: (String, String, YouTubeDownloadChoice) -> Unit = { videoId, title, choice ->
        if (youtubeTask != null) {
            Toast.makeText(context, "Tunggu unduhan sebelumnya selesai", Toast.LENGTH_SHORT).show()
        } else {
            youtubeTask = YouTubeTaskState(videoId = videoId, label = "Menyiapkan unduhan...")
            scope.launch {
                try {
                    val fileName = downloadYouTubeVideo(
                        context = context,
                        videoId = videoId,
                        fallbackTitle = title,
                        choice = choice,
                    ) { percent ->
                        scope.launch {
                            val current = youtubeTask
                            if (current != null && current.videoId == videoId) {
                                youtubeTask = current.copy(percent = percent)
                            }
                        }
                    }
                    Toast.makeText(
                        context,
                        "Tersimpan di Downloads/STREAMHUB: $fileName",
                        Toast.LENGTH_LONG,
                    ).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Toast.makeText(
                        context,
                        youtubePlaybackErrorMessage(error),
                        Toast.LENGTH_LONG,
                    ).show()
                } finally {
                    youtubeTask = null
                }
            }
        }
    }

    val startYouTubePlaylistDownload: (String) -> Unit = { playlistUrl ->
        if (youtubeTask != null) {
            Toast.makeText(context, "Tunggu unduhan sebelumnya selesai", Toast.LENGTH_SHORT).show()
        } else {
            youtubeTask = YouTubeTaskState(label = "Memuat daftar playlist...")
            scope.launch {
                try {
                    val entries = withContext(Dispatchers.IO) {
                        YouTubePlaylistLoader.load(playlistUrl)
                    }
                    if (entries.isEmpty()) {
                        Toast.makeText(
                            context,
                            "Playlist tidak berisi video yang dapat diunduh.",
                            Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        var downloaded = 0
                        entries.forEachIndexed { index, entry ->
                            val label = "Mengunduh ${index + 1}/${entries.size}: ${entry.title}"
                            youtubeTask = YouTubeTaskState(
                                videoId = entry.videoId,
                                label = label,
                                percent = 0,
                            )
                            downloadYouTubeVideo(
                                context = context,
                                videoId = entry.videoId,
                                fallbackTitle = entry.title,
                            ) { percent ->
                                scope.launch {
                                    val current = youtubeTask
                                    if (current != null) {
                                        youtubeTask = current.copy(percent = percent)
                                    }
                                }
                            }
                            downloaded++
                        }
                        Toast.makeText(
                            context,
                            "Selesai: $downloaded video diunduh ke Downloads/STREAMHUB",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Toast.makeText(
                        context,
                        youtubePlaybackErrorMessage(error),
                        Toast.LENGTH_LONG,
                    ).show()
                } finally {
                    youtubeTask = null
                }
            }
        }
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
                Column {
                    if (tab != "Downloads") DownloadMiniBar(onClick = { tab = "Downloads" })
                    BottomBar(selectedTab = tab, onSelect = { tab = it })
                }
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
                    feed = feed,
                    loading = feedLoading,
                    errorMessage = feedError,
                    onReload = { feedReload++ },
                    onOpenVideo = { video -> activePlayback = PlaybackRequest.YouTube(video) },
                    onOpenPlaylist = { playlist -> activePlayback = PlaybackRequest.YouTubePlaylist(playlist) },
                    downloadingVideoId = youtubeTask?.videoId,
                    onDownloadVideo = { video ->
                        Toast.makeText(context, "Memuat opsi unduhan...", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            try {
                                val playback = withContext(Dispatchers.IO) {
                                    YouTubeStreamResolver.resolve(video.id)
                                }
                                downloadPick = video to playback
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                Toast.makeText(context, youtubePlaybackErrorMessage(error), Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                )
                "Explore" -> ExploreScreen(
                    padding = padding,
                    onOpenCategory = openCategory,
                )
                "Downloads" -> DownloadsScreen(
                    padding = padding,
                    onPlayUrl = { url -> activePlayback = PlaybackRequest.Direct(url) },
                    onDownload = { url -> enqueueDownload(context, url) },
                    youtubeTask = youtubeTask,
                    onDownloadYouTubeVideo = { videoId ->
                        startYouTubeVideoDownload(videoId, "", YouTubeDownloadChoice.VideoWithAudio())
                    },
                    onDownloadYouTubePlaylist = { url ->
                        startYouTubePlaylistDownload(url)
                    },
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
        downloadPick?.let { (video, playback) ->
            DownloadOptionsSheet(
                options = buildYouTubeDownloadOptions(playback),
                onSelect = { choice ->
                    downloadPick = null
                    startYouTubeVideoDownload(video.id, video.title, choice)
                },
                onDismiss = { downloadPick = null },
            )
        }
        activePlayback?.let { request ->
            PlayerDialog(
                request = request,
                onClose = { activePlayback = null },
                onDownloadPlaylist = { url -> startYouTubePlaylistDownload(url) },
            )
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
    feed: YoutubeHomeFeed,
    loading: Boolean,
    errorMessage: String?,
    onReload: () -> Unit,
    onOpenVideo: (YoutubeVideo) -> Unit,
    onOpenPlaylist: (YoutubePlaylist) -> Unit,
    downloadingVideoId: String?,
    onDownloadVideo: (YoutubeVideo) -> Unit,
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
                                FeedCategories[selectedCategoryIndex].label == "Rekomendasi" ->
                                    "Rekomendasi video harian"
                                else -> "Rekomendasi ${FeedCategories[selectedCategoryIndex].label}"
                            }
                            SectionHeader(title)
                        }
                        if (submittedQuery.isNotBlank() && feed.playlists.isNotEmpty()) {
                            item { SectionHeader("Playlist") }
                            item {
                                PlaylistShelf(
                                    playlists = feed.playlists,
                                    onOpenPlaylist = onOpenPlaylist,
                                )
                            }
                        }
                        if (feed.mixes.isNotEmpty()) {
                            item { SectionHeader("Mix playlist") }
                            item {
                                PlaylistShelf(
                                    playlists = feed.mixes,
                                    onOpenPlaylist = onOpenPlaylist,
                                )
                            }
                        }
                        if (feed.albums.isNotEmpty()) {
                            item { SectionHeader("Album") }
                            item {
                                PlaylistShelf(
                                    playlists = feed.albums,
                                    onOpenPlaylist = onOpenPlaylist,
                                )
                            }
                        }
                        if (submittedQuery.isBlank() && feed.playlists.isNotEmpty()) {
                            item { SectionHeader("Playlist") }
                            item {
                                PlaylistShelf(
                                    playlists = feed.playlists,
                                    onOpenPlaylist = onOpenPlaylist,
                                )
                            }
                        }
                        val hasPlaylistSections = feed.playlists.isNotEmpty() ||
                            feed.mixes.isNotEmpty() || feed.albums.isNotEmpty()
                        if (feed.videos.isNotEmpty() && hasPlaylistSections) {
                            item { SectionHeader("Video") }
                        }
                        items(feed.videos, key = { it.id }) { video ->
                            VideoCard(
                                video = video,
                                onClick = { onOpenVideo(video) },
                                downloading = downloadingVideoId == video.id,
                                onDownload = { onDownloadVideo(video) },
                            )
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
private fun SectionHeader(text: String) {
    Text(
        text = text,
        color = ColorTextPrimary,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun PlaylistShelf(
    playlists: List<YoutubePlaylist>,
    onOpenPlaylist: (YoutubePlaylist) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(playlists, key = { it.url }) { playlist ->
            PlaylistCard(playlist = playlist, onClick = { onOpenPlaylist(playlist) })
        }
    }
}

@Composable
private fun PlaylistCard(playlist: YoutubePlaylist, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(190.dp)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(ColorSurfaceVariant),
        ) {
            RemoteThumbnail(
                url = playlist.thumbnailUrl,
                contentDescription = playlist.title,
                modifier = Modifier.fillMaxSize(),
            )
            if (playlist.videoCount.isNotBlank()) {
                Text(
                    text = playlist.videoCount,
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
        Spacer(Modifier.height(6.dp))
        Text(
            text = playlist.title,
            color = ColorTextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 17.sp,
        )
        if (playlist.channel.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = playlist.channel,
                color = ColorMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ChannelAvatar(channel: String, avatarUrl: String) {
    var image by remember(avatarUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(avatarUrl) {
        if (avatarUrl.isNotBlank() && image == null) {
            image = loadRemoteImage(avatarUrl)
        }
    }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(ColorSurfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = image
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = channel.trim().take(1).uppercase().ifBlank { "?" },
                color = ColorAccent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun VideoCard(
    video: YoutubeVideo,
    onClick: () -> Unit,
    downloading: Boolean,
    onDownload: () -> Unit,
) {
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
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(34.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(17.dp))
                    .clickable(enabled = !downloading, onClick = onDownload),
                contentAlignment = Alignment.Center,
            ) {
                if (downloading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = ColorAccent,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Unduh video",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            ChannelAvatar(channel = video.channel, avatarUrl = video.channelAvatarUrl)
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
    youtubeTask: YouTubeTaskState?,
    onDownloadYouTubeVideo: (String) -> Unit,
    onDownloadYouTubePlaylist: (String) -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    val valid = isAllowedHttpsMediaUrl(url)
    var youtubeUrl by rememberSaveable { mutableStateOf("") }
    val youtubeTarget = parseYouTubeDownloadTarget(youtubeUrl)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader("Downloads", "Unduh video YouTube, playlist, atau tautan media HTTPS yang diizinkan")
        DownloadList()
        FlatPanel {
            Text(
                text = "Video atau playlist YouTube",
                color = ColorTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Tempel tautan video (youtu.be/... atau watch?v=...) atau tautan playlist (playlist?list=...). Unduhan YouTube memakai stream gabungan audio+video ke Downloads/STREAMHUB.",
                color = ColorMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            FlatInput(
                value = youtubeUrl,
                onValueChange = { youtubeUrl = it },
                placeholder = "https://www.youtube.com/watch?v=...",
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            )
            Spacer(Modifier.height(12.dp))
            val youtubeButtonText = when (youtubeTarget) {
                is YouTubeDownloadTarget.Playlist -> "Unduh playlist"
                is YouTubeDownloadTarget.Video -> "Unduh video"
                null -> "Unduh YouTube"
            }
            FlatButton(
                text = youtubeButtonText,
                primary = true,
                enabled = youtubeTarget != null && youtubeTask == null,
                icon = Icons.Default.Download,
                onClick = {
                    when (val target = youtubeTarget) {
                        is YouTubeDownloadTarget.Playlist -> onDownloadYouTubePlaylist(target.url)
                        is YouTubeDownloadTarget.Video -> onDownloadYouTubeVideo(target.videoId)
                        null -> Unit
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (youtubeTask != null) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = ColorAccent,
                    trackColor = ColorSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                val progressText = if (youtubeTask.percent != null) {
                    "${youtubeTask.label} • ${youtubeTask.percent}%"
                } else {
                    youtubeTask.label
                }
                Text(
                    text = progressText,
                    color = ColorMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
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
private fun PlayerDialog(
    request: PlaybackRequest,
    onClose: () -> Unit,
    onDownloadPlaylist: (String) -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        when (request) {
            is PlaybackRequest.YouTube -> YouTubePlayerScreen(video = request.video, onClose = onClose)
            is PlaybackRequest.YouTubePlaylist -> YouTubePlaylistScreen(
                playlist = request.playlist,
                onClose = onClose,
                onDownloadPlaylist = onDownloadPlaylist,
            )
            else -> DirectMediaScreen(request = request, onClose = onClose)
        }
    }
}

@Composable
private fun PlayerTopBar(title: String, onClose: () -> Unit) {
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
            text = title,
            color = ColorTextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DirectMediaScreen(request: PlaybackRequest, onClose: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        PlayerTopBar(title = "Pemutar", onClose = onClose)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black),
        ) {
            DirectMediaPane(request)
        }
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

@UnstableApi
private fun createPlayerView(context: Context): PlayerView =
    (LayoutInflater.from(context).inflate(R.layout.view_media_player, null) as PlayerView).apply {
        hideBuiltInSettings(this)
    }

private fun hideBuiltInSettings(view: PlayerView) {
    view.findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.visibility = View.GONE
}

@UnstableApi
@Composable
private fun DirectMediaPane(request: PlaybackRequest) {
    val context = LocalContext.current
    val mediaUri: Uri = when (request) {
        is PlaybackRequest.Local -> request.uri
        is PlaybackRequest.Direct -> Uri.parse(request.url)
        is PlaybackRequest.YouTube, is PlaybackRequest.YouTubePlaylist -> return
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
        factory = { ctx -> createPlayerView(ctx).apply { player = exoPlayer } },
        update = { view ->
            if (view.player !== exoPlayer) view.player = exoPlayer
            hideBuiltInSettings(view)
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private sealed interface YouTubePlaybackUi {
    data object Loading : YouTubePlaybackUi
    data object Ready : YouTubePlaybackUi
    data class Error(val message: String) : YouTubePlaybackUi
}

private data class YouTubeCommentsState(
    val loading: Boolean = true,
    val comments: List<YouTubeComment> = emptyList(),
    val totalCount: Int = 0,
    val disabled: Boolean = false,
    val nextPage: Page? = null,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

private sealed interface YouTubeDownloadUi {
    data object Idle : YouTubeDownloadUi
    data class Running(val percent: Int?) : YouTubeDownloadUi
    data class Done(val fileName: String) : YouTubeDownloadUi
    data class Error(val message: String) : YouTubeDownloadUi
}

@UnstableApi
@Composable
private fun YouTubePlayerScreen(
    video: YoutubeVideo,
    onClose: () -> Unit,
    onVideoEnded: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onPrevious: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attempt by remember(video.id) { mutableIntStateOf(0) }
    var commentsAttempt by remember(video.id) { mutableIntStateOf(0) }
    var status by remember(video.id) { mutableStateOf<YouTubePlaybackUi>(YouTubePlaybackUi.Loading) }
    var resolved by remember(video.id) { mutableStateOf<ResolvedYouTubePlayback?>(null) }
    var selectedHeight by remember(video.id) { mutableStateOf<Int?>(null) }
    var qualities by remember(video.id) { mutableStateOf<List<Int>>(emptyList()) }
    var selectedSubtitle by remember(video.id) { mutableStateOf<YouTubeSubtitle?>(null) }
    var subtitleCues by remember(video.id) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var playerPosition by remember(video.id) { mutableLongStateOf(0L) }
    var playbackSpeed by remember(video.id) { mutableStateOf(1f) }
    var loopVideo by remember(video.id) { mutableStateOf(false) }
    var sleepTimerMinutes by remember(video.id) { mutableStateOf<Int?>(null) }
    var controlsLocked by remember(video.id) { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var menuPage by remember(video.id) { mutableStateOf<PlayerMenuPage?>(null) }
    var showDownloadSheet by remember(video.id) { mutableStateOf(false) }
    var comments by remember(video.id) { mutableStateOf(YouTubeCommentsState()) }
    var download by remember(video.id) { mutableStateOf<YouTubeDownloadUi>(YouTubeDownloadUi.Idle) }

    val endCallbackState = rememberUpdatedState(onVideoEnded)
    val exoPlayer = remember(video.id) {
        ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    status = YouTubePlaybackUi.Error(youtubePlaybackErrorMessage(error))
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        endCallbackState.value?.invoke()
                    }
                }
            })
        }
    }
    val nextState = rememberUpdatedState(onNext)
    val previousState = rememberUpdatedState(onPrevious)
    val viewPlayer = remember(exoPlayer) {
        QueuePlayer(exoPlayer, { nextState.value }, { previousState.value })
    }
    DisposableEffect(video.id) {
        onDispose { exoPlayer.release() }
    }
    val dialogWindow = (androidx.compose.ui.platform.LocalView.current.parent
        as? androidx.compose.ui.window.DialogWindowProvider)?.window
    androidx.activity.compose.BackHandler(enabled = fullscreen) { fullscreen = false }
    DisposableEffect(video.id, fullscreen) {
        val activity = context.findComponentActivity()
        applyPlayerFullscreen(activity, fullscreen, dialogWindow)
        onDispose {
            if (fullscreen) applyPlayerFullscreen(activity, false, dialogWindow)
        }
    }

    LaunchedEffect(playbackSpeed) {
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }
    LaunchedEffect(loopVideo) {
        exoPlayer.repeatMode = if (loopVideo) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }
    LaunchedEffect(sleepTimerMinutes) {
        val minutes = sleepTimerMinutes ?: return@LaunchedEffect
        delay(minutes * 60_000L)
        exoPlayer.pause()
        sleepTimerMinutes = null
        Toast.makeText(context, "Timer tidur selesai", Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(video.id, attempt) {
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        resolved = null
        status = YouTubePlaybackUi.Loading
        selectedHeight = null
        selectedSubtitle = null
        subtitleCues = emptyList()
        qualities = emptyList()
        download = YouTubeDownloadUi.Idle
        showDownloadSheet = false
        try {
            val playback = withContext(Dispatchers.IO) {
                val resolvedPlayback = YouTubeStreamResolver.resolve(video.id)
                resolvedPlayback to YouTubePlaybackBuilder.buildMediaSource(resolvedPlayback, null)
            }
            resolved = playback.first
            qualities = availableQualityHeights(playback.first)
            exoPlayer.setMediaSource(playback.second)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            status = YouTubePlaybackUi.Ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            status = YouTubePlaybackUi.Error(youtubePlaybackErrorMessage(error))
        }
    }

    LaunchedEffect(video.id, commentsAttempt) {
        comments = YouTubeCommentsState()
        try {
            val page = withContext(Dispatchers.IO) { YouTubeCommentsLoader.loadFirst(video.id) }
            comments = YouTubeCommentsState(
                loading = false,
                comments = page.comments,
                totalCount = page.totalCount,
                disabled = page.disabled,
                nextPage = page.nextPage,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            comments = YouTubeCommentsState(
                loading = false,
                error = "Komentar tidak dapat dimuat.",
            )
        }
    }

    val switchSource: (ResolvedYouTubePlayback, Int?, () -> Unit) -> Unit =
        { currentResolved, height, onError ->
            scope.launch {
                try {
                    val source = withContext(Dispatchers.IO) {
                        YouTubePlaybackBuilder.buildMediaSource(currentResolved, height)
                    }
                    val position = exoPlayer.currentPosition
                    val wasPlaying = exoPlayer.playWhenReady
                    exoPlayer.setMediaSource(source, position)
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = wasPlaying
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onError()
                    Toast.makeText(context, youtubePlaybackErrorMessage(error), Toast.LENGTH_SHORT).show()
                }
            }
        }

    val onSelectQuality: (Int?) -> Unit = { height ->
        val currentResolved = resolved
        if (height != selectedHeight && currentResolved != null && status is YouTubePlaybackUi.Ready) {
            val previous = selectedHeight
            selectedHeight = height
            switchSource(currentResolved, height) { selectedHeight = previous }
        }
    }

    val onSelectSubtitle: (YouTubeSubtitle?) -> Unit = { subtitle ->
        if (subtitle == null) {
            selectedSubtitle = null
            subtitleCues = emptyList()
        } else if (subtitle.url != selectedSubtitle?.url) {
            scope.launch {
                try {
                    val cues = withContext(Dispatchers.IO) {
                        fetchYouTubeSubtitle(subtitle.url)
                    }
                    if (cues.isEmpty()) {
                        Toast.makeText(
                            context,
                            "Teks untuk video ini tidak dapat dimuat.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        subtitleCues = cues
                        selectedSubtitle = subtitle
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(
                        context,
                        "Teks untuk video ini tidak dapat dimuat.",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(selectedSubtitle, subtitleCues) {
        if (selectedSubtitle == null || subtitleCues.isEmpty()) return@LaunchedEffect
        while (true) {
            playerPosition = exoPlayer.currentPosition
            delay(120)
        }
    }

    val startDownload: (YouTubeDownloadChoice) -> Unit = { choice ->
        if (download !is YouTubeDownloadUi.Running) {
            download = YouTubeDownloadUi.Running(null)
            scope.launch {
                try {
                    val fileName = downloadYouTubeVideo(
                        context = context,
                        videoId = video.id,
                        fallbackTitle = video.title,
                        choice = choice,
                    ) { percent ->
                        scope.launch {
                            if (download is YouTubeDownloadUi.Running) {
                                download = YouTubeDownloadUi.Running(percent)
                            }
                        }
                    }
                    download = YouTubeDownloadUi.Done(fileName)
                    Toast.makeText(
                        context,
                        "Tersimpan di Downloads/STREAMHUB: $fileName",
                        Toast.LENGTH_LONG,
                    ).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val message = youtubePlaybackErrorMessage(error)
                    download = YouTubeDownloadUi.Error(message)
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val loadMoreComments: () -> Unit = {
        val page = comments.nextPage
        if (page != null && !comments.loadingMore) {
            comments = comments.copy(loadingMore = true, error = null)
            scope.launch {
                try {
                    val more = withContext(Dispatchers.IO) {
                        YouTubeCommentsLoader.loadMore(video.id, page)
                    }
                    comments = comments.copy(
                        comments = comments.comments + more.comments,
                        nextPage = more.nextPage,
                        loadingMore = false,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    comments = comments.copy(
                        loadingMore = false,
                        error = "Gagal memuat komentar berikutnya.",
                    )
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (fullscreen) Color.Black else ColorBackground)
            .then(
                if (fullscreen) {
                    Modifier
                } else {
                    Modifier.statusBarsPadding().navigationBarsPadding()
                },
            ),
    ) {
        if (!fullscreen) {
            PlayerTopBar(title = "YouTube", onClose = onClose)
        }
        Box(
            modifier = Modifier
                .then(
                    if (fullscreen) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    },
                )
                .background(Color.Black),
        ) {
            AndroidView(
                factory = { ctx -> createPlayerView(ctx).apply { player = viewPlayer } },
                update = { view ->
                    if (view.player !== viewPlayer) view.player = viewPlayer
                    view.useController = !controlsLocked
                    hideBuiltInSettings(view)
                },
                modifier = Modifier.fillMaxSize(),
            )
            val cueText = if (selectedSubtitle != null && subtitleCues.isNotEmpty()) {
                activeSubtitleCue(subtitleCues, playerPosition)
            } else {
                null
            }
            if (!cueText.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            horizontal = 16.dp,
                            vertical = if (fullscreen) 28.dp else 40.dp,
                        )
                        .background(Color(0xB3000000), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = cueText,
                        color = Color.White,
                        fontSize = if (fullscreen) 18.sp else 14.sp,
                        lineHeight = if (fullscreen) 24.sp else 19.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            when (val current = status) {
                is YouTubePlaybackUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize().background(Color(0x99000000)),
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
                        color = ColorTextPrimary,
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
            if (!controlsLocked) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OverlayCircleButton(
                        onClick = { fullscreen = !fullscreen },
                        enabled = true,
                    ) {
                        Icon(
                            imageVector = if (fullscreen) {
                                Icons.Default.FullscreenExit
                            } else {
                                Icons.Default.Fullscreen
                            },
                            contentDescription = if (fullscreen) {
                                "Keluar layar penuh"
                            } else {
                                "Layar penuh"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    OverlayCircleButton(
                        onClick = { showDownloadSheet = true },
                        enabled = status is YouTubePlaybackUi.Ready &&
                            resolved != null && download !is YouTubeDownloadUi.Running,
                    ) {
                        if (download is YouTubeDownloadUi.Running) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = ColorAccent,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Unduh video",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    OverlayCircleButton(
                        onClick = { menuPage = PlayerMenuPage.Menu },
                        enabled = status is YouTubePlaybackUi.Ready,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Menu pemutar",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            if (controlsLocked) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x33000000))
                        .clickable { controlsLocked = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Buka kunci layar",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Ketuk untuk membuka kunci",
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
        val availableSubtitles = resolved?.subtitles.orEmpty()
        val qualitySummary = qualitySummaryLabel(selectedHeight, qualities)
        val subtitleSummary = selectedSubtitle?.label
            ?: if (availableSubtitles.isEmpty()) "Tidak tersedia" else "Nonaktif"
        val sleepSummary = sleepTimerMinutes?.let { "$it menit" } ?: "Nonaktif"
        menuPage?.let { page ->
            PlayerMenuSheet(
                page = page,
                onPageChange = { menuPage = it },
                onDismiss = { menuPage = null },
                qualitySummary = qualitySummary,
                qualities = qualities,
                selectedHeight = selectedHeight,
                onSelectQuality = { height ->
                    menuPage = null
                    onSelectQuality(height)
                },
                speedSummary = formatPlaybackSpeed(playbackSpeed),
                playbackSpeed = playbackSpeed,
                onSelectSpeed = { speed ->
                    playbackSpeed = speed
                    menuPage = null
                },
                subtitleSummary = subtitleSummary,
                subtitles = availableSubtitles,
                selectedSubtitle = selectedSubtitle,
                onSelectSubtitle = { subtitle ->
                    menuPage = null
                    onSelectSubtitle(subtitle)
                },
                loopVideo = loopVideo,
                onToggleLoop = { loopVideo = !loopVideo },
                sleepTimerSummary = sleepSummary,
                sleepTimerMinutes = sleepTimerMinutes,
                onSelectSleepTimer = { minutes ->
                    sleepTimerMinutes = minutes
                    menuPage = null
                },
                onLockScreen = {
                    controlsLocked = true
                    menuPage = null
                },
                fullscreen = fullscreen,
                onToggleFullscreen = {
                    menuPage = null
                    fullscreen = !fullscreen
                },
            )
        }
        val downloadResolved = resolved
        if (showDownloadSheet && downloadResolved != null) {
            DownloadOptionsSheet(
                options = buildYouTubeDownloadOptions(downloadResolved),
                onSelect = { choice ->
                    showDownloadSheet = false
                    startDownload(choice)
                },
                onDismiss = { showDownloadSheet = false },
            )
        }
        if (!fullscreen) Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                text = video.title.ifBlank { resolved?.title.orEmpty() },
                color = ColorTextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 22.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            val channel = video.channel.ifBlank { resolved?.uploader.orEmpty() }
            if (channel.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = channel,
                    color = ColorTextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            val resolvedInfo = resolved
            val metaParts = mutableListOf<String>()
            if (video.views.isNotBlank()) {
                metaParts.add(video.views)
            } else if (resolvedInfo != null && resolvedInfo.viewCount > 0) {
                metaParts.add("${formatCount(resolvedInfo.viewCount)} x ditonton")
            }
            if (video.published.isNotBlank()) metaParts.add(video.published)
            if (video.duration.isNotBlank()) {
                metaParts.add(video.duration)
            } else if (resolvedInfo != null && resolvedInfo.durationSeconds > 0) {
                metaParts.add(formatDuration(resolvedInfo.durationSeconds))
            }
            val meta = metaParts.joinToString(" • ")
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(text = meta, color = ColorMuted, fontSize = 12.sp)
            }

            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val likeCount = resolved?.likeCount ?: -1L
                StatChip(
                    icon = Icons.Default.ThumbUp,
                    text = if (likeCount >= 0) "${formatCount(likeCount)} suka" else "Suka tidak tersedia",
                    modifier = Modifier.weight(1f),
                )
                StatChip(
                    icon = Icons.Default.ThumbDown,
                    text = "Dislike disembunyikan YouTube",
                    modifier = Modifier.weight(1f),
                )
            }

            when (val current = download) {
                is YouTubeDownloadUi.Running -> {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = ColorAccent,
                        trackColor = ColorSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    val progressText = if (current.percent != null) {
                        "Mengunduh ${current.percent}% (stream gabungan audio+video)"
                    } else {
                        "Menyiapkan unduhan..."
                    }
                    Text(text = progressText, color = ColorMuted, fontSize = 12.sp)
                }
                is YouTubeDownloadUi.Done -> {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Tersimpan di Downloads/STREAMHUB: ${current.fileName}",
                        color = ColorMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                is YouTubeDownloadUi.Error -> {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = current.message,
                        color = ColorAccent,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                is YouTubeDownloadUi.Idle -> Unit
            }

            val description = resolvedInfo?.description.orEmpty()
            if (description.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                DescriptionPanel(description)
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = ColorDivider)
            Spacer(Modifier.height(14.dp))
            val commentTitle = if (comments.totalCount > 0) {
                "Komentar (${formatCount(comments.totalCount.toLong())})"
            } else {
                "Komentar"
            }
            Text(
                text = commentTitle,
                color = ColorTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            val commentsError = comments.error
            when {
                comments.loading -> Text(
                    text = "Memuat komentar...",
                    color = ColorMuted,
                    fontSize = 13.sp,
                )
                comments.disabled -> Text(
                    text = "Komentar dinonaktifkan untuk video ini.",
                    color = ColorMuted,
                    fontSize = 13.sp,
                )
                commentsError != null && comments.comments.isEmpty() -> Column {
                    Text(
                        text = commentsError,
                        color = ColorMuted,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    FlatButton(
                        text = "Coba lagi",
                        primary = false,
                        onClick = { commentsAttempt++ },
                        modifier = Modifier.width(140.dp),
                    )
                }
                comments.comments.isEmpty() -> Text(
                    text = "Belum ada komentar.",
                    color = ColorMuted,
                    fontSize = 13.sp,
                )
                else -> {
                    comments.comments.forEach { comment ->
                        CommentRow(comment)
                    }
                    if (comments.nextPage != null) {
                        Spacer(Modifier.height(6.dp))
                        FlatButton(
                            text = if (comments.loadingMore) "Memuat..." else "Muat lebih banyak komentar",
                            primary = false,
                            enabled = !comments.loadingMore,
                            onClick = loadMoreComments,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    comments.error?.let { message ->
                        Spacer(Modifier.height(6.dp))
                        Text(text = message, color = ColorAccent, fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = "Video diputar lewat extractor pihak ketiga tanpa iklan. Ini bukan pemutar resmi YouTube dan bisa gagal bila YouTube mengubah sistemnya. Jumlah dislike kini disembunyikan oleh YouTube.",
                color = ColorMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun DescriptionPanel(description: String) {
    var expanded by remember(description) { mutableStateOf(false) }
    val expandable = description.length > 140
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ColorSurface, RoundedCornerShape(8.dp))
            .then(if (expandable) Modifier.clickable { expanded = !expanded } else Modifier)
            .padding(12.dp),
    ) {
        Text(
            text = description,
            color = ColorTextPrimary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (expandable) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (expanded) "Sembunyikan" else "Selengkapnya",
                color = ColorMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun OverlayCircleButton(
    onClick: () -> Unit,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Color(0x99000000))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun DownloadOptionsSheet(
    options: List<YouTubeDownloadOption>,
    onSelect: (YouTubeDownloadChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        ColorSurface,
                        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .navigationBarsPadding()
                    .padding(vertical = 8.dp),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .background(ColorDivider, RoundedCornerShape(2.dp)),
                    )
                }
                Text(
                    text = "Unduh video",
                    color = ColorTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (options.isEmpty()) {
                    Text(
                        text = "Tidak ada pilihan unduhan untuk video ini.",
                        color = ColorMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        options.forEach { option ->
                            val icon = when (option.choice) {
                                is YouTubeDownloadChoice.VideoWithAudio -> Icons.Default.Download
                                is YouTubeDownloadChoice.VideoOnly -> Icons.Default.PlayArrow
                                is YouTubeDownloadChoice.AudioOnly -> Icons.Default.LibraryMusic
                                is YouTubeDownloadChoice.Merged -> Icons.Default.Download
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(option.choice) }
                                    .padding(horizontal = 20.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = ColorTextPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = option.label,
                                        color = ColorTextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = option.detail,
                                        color = ColorMuted,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun PlayerMenuSheet(
    page: PlayerMenuPage,
    onPageChange: (PlayerMenuPage) -> Unit,
    onDismiss: () -> Unit,
    qualitySummary: String,
    qualities: List<Int>,
    selectedHeight: Int?,
    onSelectQuality: (Int?) -> Unit,
    speedSummary: String,
    playbackSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    subtitleSummary: String,
    subtitles: List<YouTubeSubtitle>,
    selectedSubtitle: YouTubeSubtitle?,
    onSelectSubtitle: (YouTubeSubtitle?) -> Unit,
    loopVideo: Boolean,
    onToggleLoop: () -> Unit,
    sleepTimerSummary: String,
    sleepTimerMinutes: Int?,
    onSelectSleepTimer: (Int?) -> Unit,
    onLockScreen: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        ColorSurface,
                        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .navigationBarsPadding()
                    .padding(vertical = 8.dp),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .background(ColorDivider, RoundedCornerShape(2.dp)),
                    )
                }
                when (page) {
                    PlayerMenuPage.Menu -> {
                        PlayerMenuRow(
                            icon = Icons.Default.Tune,
                            title = "Kualitas video",
                            subtitle = qualitySummary,
                            showChevron = true,
                            onClick = { onPageChange(PlayerMenuPage.Quality) },
                        )
                        PlayerMenuRow(
                            icon = Icons.Default.Speed,
                            title = "Kecepatan pemutaran",
                            subtitle = speedSummary,
                            showChevron = true,
                            onClick = { onPageChange(PlayerMenuPage.Speed) },
                        )
                        PlayerMenuRow(
                            icon = Icons.Default.ClosedCaption,
                            title = "Teks (CC)",
                            subtitle = subtitleSummary,
                            showChevron = true,
                            onClick = { onPageChange(PlayerMenuPage.Subtitles) },
                        )
                        PlayerMenuRow(
                            icon = if (fullscreen) {
                                Icons.Default.FullscreenExit
                            } else {
                                Icons.Default.Fullscreen
                            },
                            title = if (fullscreen) "Keluar layar penuh" else "Layar penuh",
                            onClick = onToggleFullscreen,
                        )
                        PlayerMenuRow(
                            icon = Icons.Default.Lock,
                            title = "Kunci layar",
                            onClick = onLockScreen,
                        )
                        PlayerMenuRow(
                            icon = Icons.Default.Timer,
                            title = "Timer tidur",
                            subtitle = sleepTimerSummary,
                            showChevron = true,
                            onClick = { onPageChange(PlayerMenuPage.SleepTimer) },
                        )
                        PlayerMenuRow(
                            icon = Icons.Default.RepeatOne,
                            title = "Ulang video",
                            trailing = {
                                Switch(
                                    checked = loopVideo,
                                    onCheckedChange = { onToggleLoop() },
                                )
                            },
                            onClick = onToggleLoop,
                        )
                    }
                    PlayerMenuPage.Quality -> {
                        PlayerMenuHeader(
                            title = "Kualitas video",
                            onBack = { onPageChange(PlayerMenuPage.Menu) },
                        )
                        PlayerMenuOptionRow(
                            label = "Otomatis",
                            selected = selectedHeight == null,
                            onClick = { onSelectQuality(null) },
                        )
                        qualities.forEach { height ->
                            PlayerMenuOptionRow(
                                label = "${height}p",
                                selected = selectedHeight == height,
                                onClick = { onSelectQuality(height) },
                            )
                        }
                    }
                    PlayerMenuPage.Speed -> {
                        PlayerMenuHeader(
                            title = "Kecepatan pemutaran",
                            onBack = { onPageChange(PlayerMenuPage.Menu) },
                        )
                        PlaybackSpeedOptions.forEach { speed ->
                            PlayerMenuOptionRow(
                                label = formatPlaybackSpeed(speed),
                                selected = kotlin.math.abs(speed - playbackSpeed) < 0.001f,
                                onClick = { onSelectSpeed(speed) },
                            )
                        }
                    }
                    PlayerMenuPage.Subtitles -> {
                        PlayerMenuHeader(
                            title = "Teks (CC)",
                            onBack = { onPageChange(PlayerMenuPage.Menu) },
                        )
                        if (subtitles.isEmpty()) {
                            Text(
                                text = "Tidak ada teks untuk video ini.",
                                color = ColorMuted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                            )
                        } else {
                            PlayerMenuOptionRow(
                                label = "Nonaktif",
                                selected = selectedSubtitle == null,
                                onClick = { onSelectSubtitle(null) },
                            )
                            subtitles.forEach { subtitle ->
                                PlayerMenuOptionRow(
                                    label = subtitle.label,
                                    selected = selectedSubtitle?.url == subtitle.url,
                                    onClick = { onSelectSubtitle(subtitle) },
                                )
                            }
                        }
                    }
                    PlayerMenuPage.SleepTimer -> {
                        PlayerMenuHeader(
                            title = "Timer tidur",
                            onBack = { onPageChange(PlayerMenuPage.Menu) },
                        )
                        PlayerMenuOptionRow(
                            label = "Nonaktif",
                            selected = sleepTimerMinutes == null,
                            onClick = { onSelectSleepTimer(null) },
                        )
                        SleepTimerOptions.forEach { minutes ->
                            PlayerMenuOptionRow(
                                label = "$minutes menit",
                                selected = sleepTimerMinutes == minutes,
                                onClick = { onSelectSleepTimer(minutes) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun PlayerMenuHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
            Icon(
                imageVector = Icons.Default.ArrowBack,
                contentDescription = "Kembali",
                tint = ColorTextPrimary,
            )
        }
        Text(title, color = ColorTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PlayerMenuOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (selected) ColorAccent else ColorTextPrimary,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Dipilih",
                tint = ColorAccent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PlayerMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    showChevron: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ColorTextPrimary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = ColorTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(text = subtitle, color = ColorMuted, fontSize = 12.sp)
            }
        }
        if (trailing != null) {
            trailing()
        } else if (showChevron) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = ColorMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun YouTubePlaylistScreen(
    playlist: YoutubePlaylist,
    onClose: () -> Unit,
    onDownloadPlaylist: (String) -> Unit,
) {
    var attempt by remember(playlist.url) { mutableIntStateOf(0) }
    var loading by remember(playlist.url) { mutableStateOf(true) }
    var error by remember(playlist.url) { mutableStateOf<String?>(null) }
    var entries by remember(playlist.url) { mutableStateOf<List<YouTubePlaylistEntry>>(emptyList()) }
    var queue by remember(playlist.url) { mutableStateOf<List<YouTubePlaylistEntry>>(emptyList()) }
    var currentIndex by remember(playlist.url) { mutableStateOf<Int?>(null) }

    LaunchedEffect(playlist.url, attempt) {
        loading = true
        error = null
        entries = emptyList()
        try {
            entries = withContext(Dispatchers.IO) { YouTubePlaylistLoader.load(playlist.url) }
            if (entries.isEmpty()) error = "Playlist ini tidak berisi video yang dapat diputar."
            loading = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "Gagal memuat playlist. Periksa koneksi internet lalu coba lagi."
            loading = false
        }
    }

    val playFrom: (List<YouTubePlaylistEntry>, Int) -> Unit = { order, index ->
        if (order.isNotEmpty()) {
            queue = order
            currentIndex = index.coerceIn(0, order.lastIndex)
        }
    }

    val current = currentIndex?.let { index -> queue.getOrNull(index) }
    if (current != null) {
        YouTubePlayerScreen(
            video = YoutubeVideo(
                id = current.videoId,
                title = current.title,
                channel = playlist.channel,
                views = "",
                published = "",
                duration = "",
            ),
            onClose = { currentIndex = null },
            onNext = currentIndex?.takeIf { it < queue.lastIndex }?.let { index ->
                { currentIndex = index + 1 }
            },
            onPrevious = currentIndex?.takeIf { it > 0 }?.let { index ->
                { currentIndex = index - 1 }
            },
            onVideoEnded = {
                val next = currentIndex?.plus(1)
                if (next != null && next < queue.size) {
                    currentIndex = next
                } else {
                    currentIndex = null
                }
            },
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        PlayerTopBar(title = playlist.title, onClose = onClose)
        if (playlist.channel.isNotBlank()) {
            Text(
                text = playlist.channel,
                color = ColorMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (!loading && error == null && entries.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlatButton(
                    text = "Putar semua",
                    primary = true,
                    icon = Icons.Default.PlayArrow,
                    onClick = { playFrom(entries, 0) },
                )
                FlatButton(
                    text = "Acak",
                    primary = false,
                    icon = Icons.Default.Shuffle,
                    onClick = { playFrom(entries.shuffled(), 0) },
                )
                FlatButton(
                    text = "Unduh",
                    primary = false,
                    icon = Icons.Default.Download,
                    onClick = { onDownloadPlaylist(playlist.url) },
                )
            }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Memuat playlist...", color = ColorMuted, fontSize = 13.sp)
            }
            error != null -> Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = error.orEmpty(),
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
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 20.dp),
            ) {
                itemsIndexed(
                    entries,
                    key = { index, entry -> "${entry.videoId}_$index" },
                ) { index, entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { playFrom(entries, index) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = (index + 1).toString(),
                            color = ColorMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.width(28.dp),
                        )
                        Text(
                            text = entry.title.ifBlank { "Video ${index + 1}" },
                            color = ColorTextPrimary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Putar",
                            tint = ColorMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    HorizontalDivider(color = ColorDivider)
                }
            }
        }
    }
}

@Composable
private fun StatChip(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(ColorSurfaceVariant, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ColorMuted,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            color = ColorTextPrimary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val AvatarColors = listOf(
    Color(0xFF5C6BC0),
    Color(0xFF26A69A),
    Color(0xFFEF5350),
    Color(0xFFAB47BC),
    Color(0xFF42A5F5),
    Color(0xFFFF7043),
    Color(0xFF66BB6A),
    Color(0xFFEC407A),
)

@Composable
private fun CommentAvatar(author: String, avatarUrl: String) {
    var image by remember(avatarUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(avatarUrl) {
        if (avatarUrl.isNotBlank()) {
            image = loadRemoteImage(avatarUrl)
        }
    }
    val background = AvatarColors[(author.hashCode() and Int.MAX_VALUE) % AvatarColors.size]
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = commentInitial(author),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun CommentRow(comment: YouTubeComment) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        CommentAvatar(author = comment.author, avatarUrl = comment.avatarUrl)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = comment.author,
                    color = ColorTextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (comment.pinned) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Disematkan",
                        color = ColorAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = comment.text,
                color = ColorTextPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(3.dp))
            val details = mutableListOf<String>()
            if (comment.published.isNotBlank()) details.add(comment.published)
            if (comment.likeCount > 0) details.add("${formatCount(comment.likeCount.toLong())} suka")
            if (details.isNotEmpty()) {
                Text(
                    text = details.joinToString(" • "),
                    color = ColorMuted,
                    fontSize = 11.sp,
                )
            }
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
