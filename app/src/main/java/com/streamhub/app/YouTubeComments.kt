package com.streamhub.app

import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

internal data class YouTubeComment(
    val author: String,
    val text: String,
    val likeCount: Int,
    val pinned: Boolean,
    val published: String,
    val avatarUrl: String,
)

internal data class YouTubeCommentsPage(
    val comments: List<YouTubeComment>,
    val totalCount: Int,
    val disabled: Boolean,
    val nextPage: Page?,
)

internal data class YouTubePlaylistEntry(
    val videoId: String,
    val title: String,
)

internal object YouTubeCommentsLoader {
    private fun watchUrl(videoId: String) = "https://www.youtube.com/watch?v=$videoId"

    fun loadFirst(videoId: String): YouTubeCommentsPage {
        YouTubeStreamResolver.ensureInitialized()
        val info = CommentsInfo.getInfo(ServiceList.YouTube, watchUrl(videoId))
            ?: return YouTubeCommentsPage(emptyList(), 0, true, null)
        return YouTubeCommentsPage(
            comments = info.relatedItems.orEmpty().mapNotNull { it.toComment() },
            totalCount = info.commentsCount,
            disabled = info.isCommentsDisabled,
            nextPage = info.nextPage,
        )
    }

    fun loadMore(videoId: String, page: Page): YouTubeCommentsPage {
        YouTubeStreamResolver.ensureInitialized()
        val itemsPage = CommentsInfo.getMoreItems(ServiceList.YouTube, watchUrl(videoId), page)
        return YouTubeCommentsPage(
            comments = itemsPage.items.orEmpty().mapNotNull { it.toComment() },
            totalCount = 0,
            disabled = false,
            nextPage = itemsPage.nextPage,
        )
    }
}

private fun CommentsInfoItem.toComment(): YouTubeComment? {
    val body = commentText?.content()?.trim().orEmpty()
    if (body.isEmpty()) return null
    return YouTubeComment(
        author = uploaderName.orEmpty().trim().ifBlank { "Pengguna YouTube" },
        text = body,
        likeCount = likeCount,
        pinned = isPinned,
        published = textualUploadDate.orEmpty().trim(),
        avatarUrl = pickThumbnailUrl(uploaderAvatars.orEmpty()),
    )
}

internal fun commentInitial(author: String): String {
    val cleaned = author.trim().trimStart('@').trim()
    val first = cleaned.firstOrNull { it.isLetterOrDigit() }
    return first?.uppercaseChar()?.toString() ?: "?"
}

internal object YouTubePlaylistLoader {
    private const val MAX_PAGES = 20

    fun load(url: String): List<YouTubePlaylistEntry> {
        YouTubeStreamResolver.ensureInitialized()
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, url)
        val entries = ArrayList<YouTubePlaylistEntry>()
        collectEntries(info.relatedItems.orEmpty(), entries)
        var next = info.nextPage
        var pages = 1
        while (next != null && pages < MAX_PAGES) {
            val more = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next)
            collectEntries(more.items.orEmpty(), entries)
            next = more.nextPage
            pages++
        }
        return entries
    }

    private fun collectEntries(
        items: List<StreamInfoItem>,
        output: MutableList<YouTubePlaylistEntry>,
    ) {
        items.forEach { item ->
            val target = parseYouTubeDownloadTarget(item.url.orEmpty())
            if (target is YouTubeDownloadTarget.Video) {
                output.add(YouTubePlaylistEntry(target.videoId, item.name.orEmpty()))
            }
        }
    }
}
