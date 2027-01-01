package com.streamhub.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AppLogTest {
    @Test
    fun redactLogTextRemovesUrlsTokensAndSensitiveHeaders() {
        val raw = "\u001B[31mERROR https://www.youtube.com/watch?v=abc&token=secret&sig=xyz " +
            "Authorization: Bearer abc.def Cookie: SID=rahasia\u001B[0m"
        val redacted = redactLogText(raw)

        assertTrue(redacted.contains("https://www.youtube.com/watch"))
        assertFalse(redacted.contains("secret"))
        assertFalse(redacted.contains("sig=xyz"))
        assertFalse(redacted.contains("abc.def"))
        assertFalse(redacted.contains("rahasia"))
        assertFalse(redacted.contains("\u001B"))
    }

    @Test
    fun redactLogTextTruncatesLongMessages() {
        val redacted = redactLogText("x".repeat(2000), maxLength = 50)

        assertTrue(redacted.length <= 50)
        assertTrue(redacted.endsWith("…"))
    }

    @Test
    fun summarizeCommandErrorKeepsRelevantLineAndDropsProgress() {
        val raw = """
            [download]  12.3% of 10MiB at 1MiB/s ETA 00:09
            [download]  50.0% of 10MiB at 1MiB/s ETA 00:05
            ERROR: Sign in to confirm you're not a bot. See https://example.com/help?token=secret
        """.trimIndent()
        val summary = summarizeCommandError(raw)

        assertTrue(summary.contains("Sign in to confirm"))
        assertFalse(summary.contains("50.0%"))
        assertTrue(summary.contains("https://example.com/help"))
        assertFalse(summary.contains("secret"))
    }

    @Test
    fun summarizeCommandErrorHandlesEmptyOutput() {
        assertTrue(summarizeCommandError("   \n  ").contains("tanpa keluaran"))
    }

    @Test
    fun describeThrowableIncludesCauseAndClassName() {
        val error = IOException("luar", IllegalStateException("akar"))
        val description = describeThrowable(error)

        assertTrue(description.contains("java.io.IOException"))
        assertTrue(description.contains("luar"))
        assertTrue(description.contains("IllegalStateException"))
        assertTrue(description.contains("akar"))
    }
}
