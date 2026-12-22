package io.github.uid000000001.sugardashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogicTest {

    @Test
    fun sanitizeDeviceId_normalizesSpacesAndUppercase() {
        assertEquals("samsung-s25-ultra", SecurePrefs.sanitizeDeviceId("Samsung S25 Ultra"))
        assertEquals("pixel-9-pro", SecurePrefs.sanitizeDeviceId("  Pixel_9 Pro! "))
        assertEquals("android-phone", SecurePrefs.sanitizeDeviceId("中文设备"))
        assertTrue(SecurePrefs.sanitizeDeviceId("a".repeat(60)).length <= 40)
    }

    @Test
    fun deriveRepoFromUrl_parsesGitHubPagesUrls() {
        assertEquals(
            "uid000000001/sugar-dashboard",
            SecurePrefs.deriveRepoFromUrl(
                "https://uid000000001.github.io/sugar-dashboard/assets/live.enc.json"
            )
        )
        assertEquals("", SecurePrefs.deriveRepoFromUrl("https://example.com/live.enc.json"))
    }

    @Test
    fun isValidHttpUrl_acceptsOnlyHttpAndHttpsWithHost() {
        assertTrue(SecurePrefs.isValidHttpUrl(SecurePrefs.DEFAULT_LIVE_DATA_URL))
        assertTrue(SecurePrefs.isValidHttpUrl("http://192.168.1.10:4173/assets/live.enc.json"))
        assertFalse(SecurePrefs.isValidHttpUrl("javascript:alert(1)"))
        assertFalse(SecurePrefs.isValidHttpUrl("file:///etc/passwd"))
        assertFalse(SecurePrefs.isValidHttpUrl("not a url"))
    }

    @Test
    fun buildTargetUrl_appendsQuerySafely() {
        assertEquals(
            "https://example.com/live.enc.json?t=123",
            LiveDataProxy.buildTargetUrl("https://example.com/live.enc.json", "t=123")
        )
        assertEquals(
            "https://example.com/live.enc.json?v=2&t=123",
            LiveDataProxy.buildTargetUrl("https://example.com/live.enc.json?v=2", "t=123")
        )
    }
}
