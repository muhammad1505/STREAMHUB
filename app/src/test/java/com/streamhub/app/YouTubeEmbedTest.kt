package com.streamhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeEmbedTest {
    @Test
    fun referrerUsesHttpsApplicationIdDomain() {
        assertEquals("https://${BuildConfig.APPLICATION_ID.lowercase()}/", youTubeEmbedReferrer())
        assertTrue(youTubeEmbedReferrer().startsWith("https://"))
    }

    @Test
    fun embedRequestIncludesYoutubeRequiredReferer() {
        val headers = youTubeEmbedHeaders()

        assertEquals(youTubeEmbedReferrer(), headers["Referer"])
        assertEquals(1, headers.size)
    }

    @Test
    fun embedUrlUsesPrivacyEnhancedPlayer() {
        val url = youTubeEmbedUrl("abcDEF12345")

        assertEquals(
            "https://www.youtube-nocookie.com/embed/abcDEF12345?autoplay=1&playsinline=1&rel=0&hl=id",
            url,
        )
    }
}
