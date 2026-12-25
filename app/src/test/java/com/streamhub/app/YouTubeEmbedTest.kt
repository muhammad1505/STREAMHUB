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
    fun embedHtmlUsesPrivacyEnhancedPlayerAndSendsReferrer() {
        val html = youTubeEmbedHtml("abcDEF12345")

        assertTrue(html.contains("https://www.youtube-nocookie.com/embed/abcDEF12345"))
        assertTrue(html.contains("autoplay=1&amp;playsinline=1&amp;rel=0&amp;hl=id"))
        assertTrue(html.contains("<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"))
        assertTrue(html.contains("referrerpolicy=\"strict-origin-when-cross-origin\""))
        assertTrue(html.contains("allow=\"autoplay; encrypted-media; picture-in-picture; fullscreen\""))
    }
}
