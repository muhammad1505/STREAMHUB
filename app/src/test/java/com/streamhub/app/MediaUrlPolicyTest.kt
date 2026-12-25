package com.streamhub.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaUrlPolicyTest {
    @Test
    fun acceptsHttpsUrlsWithWhitespace() {
        assertTrue(isAllowedHttpsMediaUrl("  https://example.com/media/video.mp4  "))
    }

    @Test
    fun rejectsNonHttpsAndEmptyUrls() {
        assertFalse(isAllowedHttpsMediaUrl(""))
        assertFalse(isAllowedHttpsMediaUrl("https://"))
        assertFalse(isAllowedHttpsMediaUrl("http://example.com/video.mp4"))
        assertFalse(isAllowedHttpsMediaUrl("ftp://example.com/video.mp4"))
    }
}
