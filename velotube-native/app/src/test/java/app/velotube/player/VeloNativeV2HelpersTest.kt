package app.velotube.player

import app.velotube.player.core.download.DownloadRepository
import app.velotube.player.core.network.YouTubeAccountApiClient
import app.velotube.player.core.network.YouTubeRepository
import app.velotube.player.core.update.AppUpdateChecker
import app.velotube.player.feature.player.PlayerController
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @Test
    fun `parseInnerTubePlayerResponse extracts IOS HLS and ANDROID_VR MP4 streams`() {
        val repo = YouTubeRepository()
        val iosJson = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": {
                "videoId": "abc12345678",
                "title": "Demo Video IOS",
                "author": "Velo Channel",
                "channelId": "UC1234567890123456789012",
                "lengthSeconds": "125",
                "viewCount": "5400",
                "shortDescription": "0:00 Intro\n1:00 Demo"
              },
              "streamingData": {
                "hlsManifestUrl": "https://manifest.googlevideo.com/api/manifest/hls_variant/id/abc/index.m3u8",
                "adaptiveFormats": [
                  {
                    "url": "https://rr1.googlevideo.com/videoplayback?c=IOS&itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000
                  }
                ]
              }
            }
        """.trimIndent()

        val iosDetail = repo.parseInnerTubePlayerResponse("abc12345678", iosJson, YouTubeRepository.IOS_USER_AGENT)
        assertNotNull(iosDetail)
        assertTrue(iosDetail!!.hlsUrl!!.contains("hls_variant"))
        assertEquals(YouTubeRepository.IOS_USER_AGENT, iosDetail.streamUserAgent)
        assertTrue(PlayerController.isHlsUrl(iosDetail.hlsUrl!!))
        assertEquals(2, iosDetail.chapters.size)

        val vrJson = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": {
                "videoId": "xyz12345678",
                "title": "Demo Video VR",
                "author": "VR Channel",
                "lengthSeconds": "60"
              },
              "streamingData": {
                "formats": [
                  {
                    "url": "https://rr2.googlevideo.com/videoplayback?c=ANDROID_VR&itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E\"",
                    "width": 640,
                    "height": 360,
                    "qualityLabel": "360p"
                  }
                ]
              }
            }
        """.trimIndent()

        val vrDetail = repo.parseInnerTubePlayerResponse("xyz12345678", vrJson, YouTubeRepository.ANDROID_VR_USER_AGENT)
        assertNotNull(vrDetail)
        assertEquals(
            "https://rr2.googlevideo.com/videoplayback?c=ANDROID_VR&itag=18",
            vrDetail!!.streamUrl,
        )
        assertEquals(
            YouTubeRepository.ANDROID_VR_USER_AGENT,
            PlayerController.resolveUserAgentForUrl(vrDetail.streamUrl!!, null),
        )
        assertFalse(PlayerController.isHlsUrl(vrDetail.streamUrl!!))
    }

    @Test
    fun `parseInnerTubeSearchResponse extracts videos and continuation token`() {
        val repo = YouTubeRepository()
        val searchJson = """
            {
              "contents": {
                "twoColumnSearchResultsRenderer": {
                  "primaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "itemSectionRenderer": {
                            "contents": [
                              {
                                "videoRenderer": {
                                  "videoId": "vid00000001",
                                  "title": { "runs": [ { "text": "Video Pertama" } ] },
                                  "ownerText": {
                                    "runs": [
                                      {
                                        "text": "Channel Satu",
                                        "navigationEndpoint": {
                                          "browseEndpoint": { "browseId": "UC1111111111111111111111" }
                                        }
                                      }
                                    ]
                                  },
                                  "lengthText": { "simpleText": "5:10" }
                                }
                              }
                            ]
                          }
                        },
                        {
                          "continuationItemRenderer": {
                            "continuationEndpoint": {
                              "continuationCommand": { "token": "TOKEN_PAGE_2" }
                            }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val page = repo.parseInnerTubeSearchResponse(searchJson)
        assertEquals(1, page.items.size)
        assertEquals("vid00000001", page.items[0].videoId)
        assertEquals("UC1111111111111111111111", page.items[0].channelId)
        assertEquals("TOKEN_PAGE_2", page.nextToken)
    }
}
