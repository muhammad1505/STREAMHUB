package com.streamhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeFeedParserTest {
    @Test
    fun parsesEscapedMobileSearchResponseAndDeduplicates() {
        val json = """{"contents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"videoWithContextRenderer":{"videoId":"abcDEF12345","headline":{"runs":[{"text":"Judul Video Pertama"}]},"shortBylineText":{"runs":[{"text":"Channel Satu"}]},"publishedTimeText":{"runs":[{"text":"2 hari yang lalu"}]},"shortViewCountText":{"runs":[{"text":"1,2 rb\u00a0x ditonton"}]},"lengthText":{"runs":[{"text":"10.05"}]}}},{"videoWithContextRenderer":{"videoId":"abcDEF12345","headline":{"runs":[{"text":"Duplikat"}]}}},{"videoWithContextRenderer":{"videoId":"xyz98765432","headline":{"runs":[{"text":"Judul &amp; Kedua"}]},"shortBylineText":{"runs":[{"text":"Channel Dua"}]},"shortViewCountText":{"runs":[{"text":"5 rb x ditonton"}]},"lengthText":{"runs":[{"text":"1.02.03"}]}}}]}}]}}}"""
        val html = """<html><script>var ytInitialData = ${jsSingleQuoted(json)};</script></html>"""

        val videos = parseSearchHtml(html)

        assertEquals(2, videos.size)
        assertEquals("abcDEF12345", videos[0].id)
        assertEquals("Judul Video Pertama", videos[0].title)
        assertEquals("Channel Satu", videos[0].channel)
        assertEquals("1,2 rb x ditonton", videos[0].views)
        assertEquals("2 hari yang lalu", videos[0].published)
        assertEquals("10.05", videos[0].duration)
        assertEquals("https://i.ytimg.com/vi/abcDEF12345/mqdefault.jpg", videos[0].thumbnailUrl)
        assertEquals("xyz98765432", videos[1].id)
        assertEquals("Judul & Kedua", videos[1].title)
        assertEquals("Channel Dua", videos[1].channel)
    }

    @Test
    fun parsesRawDesktopSearchResponse() {
        val html = """<html><script>var ytInitialData = {"contents":{"videoRenderer":{"videoId":"rawJSON1234","title":{"runs":[{"text":"Raw JSON Video"}]},"ownerText":{"runs":[{"text":"Channel Raw"}]},"viewCountText":{"simpleText":"12.345 x ditonton"},"publishedTimeText":{"simpleText":"1 tahun yang lalu"},"lengthText":{"simpleText":"3.21"}}}};</script></html>"""

        val videos = parseSearchHtml(html)

        assertEquals(1, videos.size)
        assertEquals("rawJSON1234", videos[0].id)
        assertEquals("Raw JSON Video", videos[0].title)
        assertEquals("Channel Raw", videos[0].channel)
        assertEquals("12.345 x ditonton", videos[0].views)
        assertEquals("1 tahun yang lalu", videos[0].published)
        assertEquals("3.21", videos[0].duration)
    }

    @Test
    fun returnsEmptyWhenHtmlHasNoUsableVideoData() {
        assertTrue(parseSearchHtml("<html><body>tidak ada data</body></html>").isEmpty())
        assertTrue(parseSearchHtml("var ytInitialData = '{bukan json';").isEmpty())
    }

    private fun jsSingleQuoted(json: String): String = buildString {
        append('\'')
        for (char in json) {
            when {
                char == '\\' -> append("\\\\")
                char == '\'' -> append("\\'")
                char.code < 128 -> append("\\x").append(char.code.toString(16).padStart(2, '0'))
                else -> append(char)
            }
        }
        append('\'')
    }
}
