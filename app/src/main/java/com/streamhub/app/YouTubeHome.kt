package com.streamhub.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem

data class YoutubePlaylist(
    val url: String,
    val title: String,
    val channel: String,
    val videoCount: String,
    val thumbnailUrl: String,
)

internal data class YoutubeHomeFeed(
    val videos: List<YoutubeVideo> = emptyList(),
    val albums: List<YoutubePlaylist> = emptyList(),
    val mixes: List<YoutubePlaylist> = emptyList(),
    val playlists: List<YoutubePlaylist> = emptyList(),
)

internal object YouTubeHomeLoader {
    private const val MAX_VIDEOS = 30
    private const val MAX_VIDEOS_PER_QUERY = 10
    private const val MAX_PLAYLISTS = 12
    private const val MIN_FILTERED_VIDEOS = 4
    private const val MAX_VIDEO_DURATION_SECONDS = 30 * 60L
    private val ALBUM_QUERIES = listOf("album musik indonesia", "full album pop indonesia", "album lagu terbaru", "album akustik indonesia")
    private val MIX_QUERIES = listOf("mix lagu indonesia", "mix lagu santai", "mix lagu galau", "dj mix indonesia")
    private val TOPICS = listOf(
        "hiburan indonesia", "teknologi indonesia", "olahraga indonesia",
        "film trailer indonesia", "komedi indonesia", "kuliner indonesia",
        "traveling indonesia", "podcast indonesia", "sains populer",
        "game indonesia", "otomotif indonesia", "berita hari ini",
        "dokumenter indonesia", "tutorial kreatif", "musik terbaru",
    )

    // Topik diacak tiap muat; pencarian terakhir pengguna ikut jadi bahan.
    suspend fun loadRecommendations(recent: List<String> = emptyList()): YoutubeHomeFeed =
        withContext(Dispatchers.IO) {
            YouTubeStreamResolver.ensureInitialized()
            coroutineScope {
                val queries = (recent.shuffled().take(2) + TOPICS.shuffled()).distinct().take(6)
                val videoTasks = queries.map { query ->
                    async { safeVideos(query, MAX_VIDEOS_PER_QUERY) }
                }
                val albums = async { safePlaylists(ALBUM_QUERIES.random(), mixOnly = false) }
                val mixes = async { safePlaylists(MIX_QUERIES.random(), mixOnly = true) }
                val lists = videoTasks.map { it.await() }
                YoutubeHomeFeed(
                    videos = interleaveVideos(lists, MAX_VIDEOS),
                    albums = albums.await().shuffled(),
                    mixes = mixes.await().shuffled(),
                )
            }
        }

    suspend fun load(query: String, withShelves: Boolean, isSearch: Boolean = false): YoutubeHomeFeed =
        withContext(Dispatchers.IO) {
            YouTubeStreamResolver.ensureInitialized()
            coroutineScope {
                // Pencarian pengguna tidak dibatasi durasi agar kompilasi panjang ikut tampil.
                val videos = async { searchVideos(query, MAX_VIDEOS, shortOnly = !isSearch) }
                val playlists = async { safePlaylists(query, mixOnly = false) }
                val albumQuery = if (isSearch) "$query full album" else ALBUM_QUERIES.first()
                val mixQuery = if (isSearch) "$query mix" else MIX_QUERIES.first()
                val shelves = withShelves || isSearch
                val albums = async { if (shelves) safePlaylists(albumQuery, mixOnly = false) else emptyList() }
                val mixes = async { if (shelves) safePlaylists(mixQuery, mixOnly = true) else emptyList() }
                val found = playlists.await()
                val seen = found.mapTo(HashSet()) { it.url }
                val uniqueMixes = mixes.await().filter { seen.add(it.url) }
                val uniqueAlbums = albums.await().filter { seen.add(it.url) }
                YoutubeHomeFeed(
                    videos = videos.await(),
                    albums = uniqueAlbums,
                    mixes = uniqueMixes,
                    playlists = found,
                )
            }
        }

    private fun safeVideos(query: String, limit: Int): List<YoutubeVideo> =
        try {
            searchVideos(query, 20).shuffled().take(limit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.warn("feed", "pencarian video gagal query=$query", error)
            emptyList()
        }

    private fun safePlaylists(query: String, mixOnly: Boolean): List<YoutubePlaylist> =
        try {
            searchPlaylists(query, mixOnly)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.warn("feed", "pencarian playlist gagal query=$query mix=$mixOnly", error)
            emptyList()
        }

    private fun searchVideos(query: String, limit: Int, shortOnly: Boolean = true): List<YoutubeVideo> {
        val handler = YoutubeSearchQueryHandlerFactory.getInstance().fromQuery(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            "",
        )
        val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
        val raw = info.relatedItems.orEmpty()
            .mapNotNull { item ->
                val stream = item as? StreamInfoItem ?: return@mapNotNull null
                stream.toYoutubeVideo()
            }
            .distinctBy { it.id }
            .take(limit)
        val filtered = raw.filter {
            it.durationSeconds in 1L..MAX_VIDEO_DURATION_SECONDS
        }
        return if (shortOnly && filtered.size >= MIN_FILTERED_VIDEOS) filtered else raw
    }

    private fun searchPlaylists(query: String, mixOnly: Boolean): List<YoutubePlaylist> {
        val handler = YoutubeSearchQueryHandlerFactory.getInstance().fromQuery(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.PLAYLISTS),
            "",
        )
        val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
        val raw = info.relatedItems.orEmpty()
            .mapNotNull { item ->
                val playlist = item as? PlaylistInfoItem ?: return@mapNotNull null
                playlist.toYoutubePlaylist()
            }
            .distinctBy { it.url }
            .take(MAX_PLAYLISTS)
        if (!mixOnly) return raw
        val mixes = raw.filter { it.title.contains("mix", ignoreCase = true) }
        return if (mixes.size >= MIN_FILTERED_VIDEOS) mixes else raw
    }
}

internal fun interleaveVideos(lists: List<List<YoutubeVideo>>, limit: Int): List<YoutubeVideo> {
    val result = ArrayList<YoutubeVideo>()
    val seen = HashSet<String>()
    val maxSize = lists.maxOfOrNull { it.size } ?: 0
    var index = 0
    while (result.size < limit && index < maxSize) {
        for (list in lists) {
            val item = list.getOrNull(index) ?: continue
            if (seen.add(item.id)) result.add(item)
            if (result.size >= limit) break
        }
        index++
    }
    return result
}

internal fun StreamInfoItem.toYoutubeVideo(): YoutubeVideo? {
    val target = parseYouTubeDownloadTarget(url.orEmpty()) as? YouTubeDownloadTarget.Video
        ?: return null
    val videoTitle = name.orEmpty().trim()
    if (videoTitle.isBlank()) return null
    val seconds = duration
    return YoutubeVideo(
        id = target.videoId,
        title = videoTitle,
        channel = uploaderName.orEmpty().trim(),
        views = if (viewCount > 0) "${formatCount(viewCount)} x ditonton" else "",
        published = localizeUploadDate(textualUploadDate.orEmpty()),
        duration = if (seconds > 0) formatDuration(seconds) else "",
        durationSeconds = seconds,
        channelAvatarUrl = pickChannelAvatarUrl(uploaderAvatars.orEmpty()),
    )
}

private fun PlaylistInfoItem.toYoutubePlaylist(): YoutubePlaylist? {
    val playlistUrl = url.orEmpty().trim()
    val playlistTitle = name.orEmpty().trim()
    if (playlistUrl.isBlank() || playlistTitle.isBlank()) return null
    return YoutubePlaylist(
        url = playlistUrl,
        title = playlistTitle,
        channel = uploaderName.orEmpty().trim(),
        videoCount = if (streamCount > 0) "${formatCount(streamCount)} video" else "",
        thumbnailUrl = pickThumbnailUrl(thumbnails.orEmpty()),
    )
}

internal fun pickThumbnailUrl(images: List<Image>): String =
    images
        .filter { it.url.isNotBlank() }
        .maxByOrNull { if (it.width > 0) it.width else it.height }
        ?.url
        .orEmpty()

internal fun pickChannelAvatarUrl(images: List<Image>): String {
    val valid = images.filter { it.url.isNotBlank() }
    if (valid.isEmpty()) return ""
    return valid
        .filter { it.width >= 64 || it.height >= 64 }
        .minByOrNull { if (it.width > 0) it.width else it.height }
        ?.url
        ?: valid.maxByOrNull { if (it.width > 0) it.width else it.height }?.url.orEmpty()
}

internal fun formatDuration(seconds: Long): String {
    if (seconds < 0) return ""
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val rest = seconds % 60
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${rest.toString().padStart(2, '0')}"
    } else {
        "$minutes:${rest.toString().padStart(2, '0')}"
    }
}

private val AgoPattern = Regex(
    "(\\d+)\\s+(second|minute|hour|day|week|month|year)s?\\s+ago",
    RegexOption.IGNORE_CASE,
)

internal fun localizeUploadDate(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val localized = AgoPattern.replace(trimmed) { match ->
        val unit = when (match.groupValues[2].lowercase()) {
            "second" -> "detik"
            "minute" -> "menit"
            "hour" -> "jam"
            "day" -> "hari"
            "week" -> "minggu"
            "month" -> "bulan"
            else -> "tahun"
        }
        "${match.groupValues[1]} $unit lalu"
    }
    return localized
        .replace("Streamed ", "Disiarkan ")
        .replace("Premiered ", "Tayang perdana ")
}
