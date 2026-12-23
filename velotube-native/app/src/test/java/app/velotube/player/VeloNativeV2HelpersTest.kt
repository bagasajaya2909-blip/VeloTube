package app.velotube.player

import app.velotube.player.core.download.DownloadRepository
import app.velotube.player.core.network.YouTubeAccountApiClient
import app.velotube.player.core.update.AppUpdateChecker
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VeloNativeV2HelpersTest {

    @Test
    fun `compareSemver compares major minor patch accurately`() {
        assertTrue(AppUpdateChecker.compareSemver("2.1.0", "2.0.0") > 0)
        assertTrue(AppUpdateChecker.compareSemver("v2.0.1", "2.0.0") > 0)
        assertEquals(0, AppUpdateChecker.compareSemver("v2.0.0", "2.0.0"))
        assertTrue(AppUpdateChecker.compareSemver("1.2.0", "2.0.0") < 0)
    }

    @Test
    fun `parseReleasePayload extracts APK asset and detects newer release`() {
        val checker = AppUpdateChecker(OkHttpClient())
        val json = """
            {
              "tag_name": "v2.1.0",
              "name": "VeloTube v2.1.0",
              "body": "Perbaikan performa & fitur baru",
              "html_url": "https://github.com/bagasajaya2909-blip/VeloTube/releases/tag/v2.1.0",
              "assets": [
                {
                  "name": "VeloTube-release.apk",
                  "browser_download_url": "https://github.com/bagasajaya2909-blip/VeloTube/releases/download/v2.1.0/VeloTube-release.apk",
                  "size": 8500000
                }
              ]
            }
        """.trimIndent()

        val newer = checker.parseReleasePayload(json, "2.0.0")
        assertTrue(newer.hasUpdate)
        assertEquals("v2.1.0", newer.tagName)
        assertEquals(8500000L, newer.apkSizeBytes)
        assertTrue(newer.apkUrl!!.endsWith("VeloTube-release.apk"))

        val upToDate = checker.parseReleasePayload(json, "2.1.0")
        assertFalse(upToDate.hasUpdate)
    }

    @Test
    fun `parseIsoDurationToSeconds and sanitizeFilename handle edge cases`() {
        assertEquals(3723, YouTubeAccountApiClient.parseIsoDurationToSeconds("PT1H2M3S"))
        assertEquals(195, YouTubeAccountApiClient.parseIsoDurationToSeconds("PT3M15S"))
        assertEquals(42, YouTubeAccountApiClient.parseIsoDurationToSeconds("PT42S"))
        assertEquals(0, YouTubeAccountApiClient.parseIsoDurationToSeconds("invalid"))

        assertEquals(
            "Podcast Malam Episode 1.mp4",
            DownloadRepository.sanitizeFilename("Podcast Malam: Episode 1", "mp4"),
        )
        assertTrue(DownloadRepository.sanitizeFilename("Lagu/Santai*2026?", "m4a").endsWith(".m4a"))
    }
}
