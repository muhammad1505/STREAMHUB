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
    private const val ALBUM_QUERY = "album musik indonesia"
    private const val MIX_QUERY = "mix lagu indonesia"
    private val RECOMMENDATION_QUERIES = listOf(
        "hiburan indonesia",
        "teknologi indonesia",
        "olahraga indonesia",
        "film trailer indonesia",
        "komedi indonesia",
    )

    suspend fun loadRecommendations(): YoutubeHomeFeed =
        withContext(Dispatchers.IO) {
            YouTubeStreamResolver.ensureInitialized()
            coroutineScope {
                val videoTasks = RECOMMENDATION_QUERIES.map { query ->
                    async { safeVideos(query, MAX_VIDEOS_PER_QUERY) }
                }
                val albums = async { safePlaylists(ALBUM_QUERY, mixOnly = false) }
                val mixes = async { safePlaylists(MIX_QUERY, mixOnly = true) }
                val lists = videoTasks.map { it.await() }
                YoutubeHomeFeed(
                    videos = interleaveVideos(lists, MAX_VIDEOS),
                    albums = albums.await(),
                    mixes = mixes.await(),
                )
            }
        }

    suspend fun load(query: String, withShelves: Boolean): YoutubeHomeFeed =
        withContext(Dispatchers.IO) {
            YouTubeStreamResolver.ensureInitialized()
            coroutineScope {
                val videos = async { searchVideos(query, MAX_VIDEOS) }
                val playlists = async { safePlaylists(query, mixOnly = false) }
                if (!withShelves) {
                    YoutubeHomeFeed(
                        videos = videos.await(),
                        playlists = playlists.await(),
                    )
                } else {
                    val albums = async { safePlaylists(ALBUM_QUERY, mixOnly = false) }
                    val mixes = async { safePlaylists(MIX_QUERY, mixOnly = true) }
                    YoutubeHomeFeed(
                        videos = videos.await(),
                        albums = albums.await(),
                        mixes = mixes.await(),
                        playlists = playlists.await(),
                    )
                }
            }
        }

    private fun safeVideos(query: String, limit: Int): List<YoutubeVideo> =
        try {
            searchVideos(query, limit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }

    private fun safePlaylists(query: String, mixOnly: Boolean): List<YoutubePlaylist> =
        try {
            searchPlaylists(query, mixOnly)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }

    private fun searchVideos(query: String, limit: Int): List<YoutubeVideo> {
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
        return if (filtered.size >= MIN_FILTERED_VIDEOS) filtered else raw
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
