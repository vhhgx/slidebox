package com.local.slidebox

import com.local.slidebox.data.screenshots.ScreenshotPolicy
import org.junit.Assert.*
import org.junit.Test

class ScreenshotPolicyTest {
    @Test fun identifiesOnlyNewSystemScreenshotCandidates() {
        assertTrue(ScreenshotPolicy.matches("Pictures/Screenshots/", "Screenshot_20261217-180010.png"))
        assertTrue(ScreenshotPolicy.matches("DCIM/Screenshots/", "Screenshot 2026-12-17.png"))
        assertTrue(ScreenshotPolicy.matches("Pictures/截屏/", "截屏_2026.png"))
        assertFalse(ScreenshotPolicy.matches("DCIM/Camera/", "Screenshot_123.jpg"))
        assertFalse(ScreenshotPolicy.matches("Pictures/Screenshots/", "private.jpg"))
        assertFalse(ScreenshotPolicy.matches(null, "Screenshot_123.jpg"))
    }

    @Test fun archivedNamesDoNotFeedBackIntoClassification() {
        val name = ScreenshotPolicy.archiveName(123, "a".repeat(64), "image/png")
        assertFalse(ScreenshotPolicy.matches("Pictures/Screenshots/", name))
        assertTrue(name.endsWith(".png"))
        assertNotEquals(name, ScreenshotPolicy.archiveName(123, "b".repeat(64), "image/png"))
    }

    @Test fun onlyExactPositiveAnswerCanArchive() {
        assertTrue(ScreenshotPolicy.shouldArchive(" ARCHIVE\n"))
        for (answer in listOf("KEEP", "archive", "NOT ARCHIVE", "", "ARCHIVE or KEEP", "ARCHIVE\nhttp://example.com")) {
            assertFalse(ScreenshotPolicy.shouldArchive(answer))
        }
    }

    @Test fun endpointRejectsCleartextAndEmbeddedSecrets() {
        val url = "https://example.org/v1/chat/completions"
        assertEquals("https://example.org", ScreenshotPolicy.endpoint("https://example.org", customApi = true))
        assertEquals("https://example.org/api/chat", ScreenshotPolicy.endpoint("https://example.org/api/chat", customApi = true))
        assertEquals(url, ScreenshotPolicy.endpoint("https://example.org"))
        assertEquals(url, ScreenshotPolicy.endpoint("https://example.org/v1/"))
        assertEquals(url, ScreenshotPolicy.endpoint(url))
        for (endpoint in listOf("", "http://example.org", "https://a:b@example.org", "$url?key=abc", "$url#data")) {
            assertTrue(runCatching { ScreenshotPolicy.endpoint(endpoint) }.isFailure)
        }
    }
}
