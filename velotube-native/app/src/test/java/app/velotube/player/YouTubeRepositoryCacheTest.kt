package app.velotube.player

import app.velotube.player.core.model.HomeCategory
import app.velotube.player.core.model.StreamCandidate
import app.velotube.player.core.network.YouTubeRepository
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class YouTubeRepositoryCacheTest {

    private fun fakeInnerTubeSearchPayload(videoIdPrefix: String, batch: Int): String = """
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
                              "videoId": "${videoIdPrefix}${batch}000001",
                              "title": { "runs": [ { "text": "Video Batch $batch #1" } ] },
                              "ownerText": {
                                "runs": [
                                  {
                                    "text": "Channel A",
                                    "navigationEndpoint": {
                                      "browseEndpoint": { "browseId": "UC_x5XG1OV2P6uZZ5FSM9Ttw" }
                                    }
                                  }
                                ]
                              },
                              "lengthText": { "simpleText": "2:00" },
                              "viewCountText": { "simpleText": "1.000 x ditonton" }
                            }
                          },
                          {
                            "videoRenderer": {
                              "videoId": "${videoIdPrefix}${batch}000002",
                              "title": { "runs": [ { "text": "Video Batch $batch #2" } ] },
                              "ownerText": {
                                "runs": [
                                  {
                                    "text": "Channel B",
                                    "navigationEndpoint": {
                                      "browseEndpoint": { "browseId": "UC_x5XG1OV2P6uZZ5FSM9Ttw" }
                                    }
                                  }
                                ]
                              },
                              "lengthText": { "simpleText": "4:00" },
                              "viewCountText": { "simpleText": "5.000 x ditonton" }
                            }
                          }
                        ]
                      }
                    },
                    {
                      "continuationItemRenderer": {
                        "continuationEndpoint": {
                          "continuationCommand": { "token": "CONT_TOKEN_$batch" }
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

    @Test
    fun forceRefreshBypassesCacheAndRotatesQuery() = runBlocking {
        val hitCount = AtomicInteger(0)
        val recordedBodies = CopyOnWriteArrayList<String>()

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val batch = hitCount.incrementAndGet()
                val bodyBuf = Buffer()
                req.body?.writeTo(bodyBuf)
                recordedBodies.add(bodyBuf.readUtf8())
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeInnerTubeSearchPayload("vid_", batch).toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = YouTubeRepository(
            httpClient = fakeClient,
            pipedMirrors = listOf("https://mirror.test"),
            cacheTtlMs = 60_000L,
            random = Random(42)
        )

        val first = repo.getHomeFeed(category = HomeCategory.ALL, topic = "musik", forceRefresh = false)
        assertEquals(1, hitCount.get())
        assertEquals(2, first.size)

        // Normal call hits cache
        val cached = repo.getHomeFeed(category = HomeCategory.ALL, topic = "musik", forceRefresh = false)
        assertEquals(1, hitCount.get())
        assertEquals(first, cached)

        // forceRefresh bypasses cache and rotates discovery query suffix
        val refreshed = repo.getHomeFeed(category = HomeCategory.ALL, topic = "musik", forceRefresh = true)
        assertEquals(2, hitCount.get())
        assertNotEquals("Expected rotated discovery query body on forceRefresh", recordedBodies[0], recordedBodies[1])
        assertNotEquals("Expected fresh batch of videos after forceRefresh", first.map { it.videoId }.toSet(), refreshed.map { it.videoId }.toSet())
    }

    @Test
    fun searchForceRefreshBypassesCache() = runBlocking {
        val hitCount = AtomicInteger(0)
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val batch = hitCount.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeInnerTubeSearchPayload("srch", batch).toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = YouTubeRepository(
            httpClient = fakeClient,
            pipedMirrors = listOf("https://mirror.test"),
            cacheTtlMs = 60_000L,
            random = Random(7)
        )

        val r1 = repo.searchPage("kotlin compose", forceRefresh = false)
        val r2 = repo.searchPage("kotlin compose", forceRefresh = false)
        assertEquals(1, hitCount.get())
        assertEquals(r1.items, r2.items)
        assertEquals("CONT_TOKEN_1", r1.nextToken)

        val r3 = repo.searchPage("kotlin compose", forceRefresh = true)
        assertEquals(2, hitCount.get())
        assertNotEquals(r1.items.map { it.videoId }.toSet(), r3.items.map { it.videoId }.toSet())
        assertTrue(r3.nextToken == "CONT_TOKEN_2")
    }

    @Test
    fun emptyOEmbedFallbackIsNotCachedInDetailCache() = runBlocking {
        val oembedHits = AtomicInteger(0)
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("/oembed") -> {
                        val hit = oembedHits.incrementAndGet()
                        val body = """
                            {
                              "title": "Fallback Title $hit",
                              "author_name": "Test Channel",
                              "author_url": "https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw",
                              "thumbnail_url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(500)
                        .message("Error")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo = YouTubeRepository(
            httpClient = fakeClient,
            pipedMirrors = listOf("https://mirror.test"),
            cacheTtlMs = 60_000L
        )

        val first = repo.getVideoDetail("dQw4w9WgXcQ", forceRefresh = false)
        assertTrue(first != null)
        assertTrue(first?.streamUrl == null)
        assertTrue(first?.hlsUrl == null)
        assertTrue(first?.streamCandidates.isNullOrEmpty())
        assertEquals(1, oembedHits.get())

        val second = repo.getVideoDetail("dQw4w9WgXcQ", forceRefresh = false)
        assertTrue(second != null)
        assertEquals("Empty oEmbed fallback must not be cached in detailCache", 2, oembedHits.get())
    }

    @Test
    fun playableVideoDetailIsCachedAndPreservesPerClientUserAgent() = runBlocking {
        val playerHits = AtomicInteger(0)
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                if (url.contains("/youtubei/v1/player")) {
                    playerHits.incrementAndGet()
                    val clientName = req.header("X-YouTube-Client-Name")
                    val payload = when (clientName) {
                        "5" -> """
                            {
                              "playabilityStatus": { "status": "OK" },
                              "videoDetails": { "title": "Playable Test", "author": "Channel", "channelId": "UC_x5XG1OV2P6uZZ5FSM9Ttw", "lengthSeconds": "120" },
                              "streamingData": {
                                "hlsManifestUrl": "https://example.com/ios.m3u8"
                              }
                            }
                        """.trimIndent()
                        "28" -> """
                            {
                              "playabilityStatus": { "status": "OK" },
                              "videoDetails": { "title": "Playable Test", "author": "Channel", "channelId": "UC_x5XG1OV2P6uZZ5FSM9Ttw", "lengthSeconds": "120" },
                              "streamingData": {
                                "formats": [
                                  { "url": "https://example.com/vr_360.mp4", "mimeType": "video/mp4", "width": 640, "height": 360, "qualityLabel": "360p" }
                                ]
                              }
                            }
                        """.trimIndent()
                        else -> """{ "playabilityStatus": { "status": "ERROR" } }"""
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(payload.toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo = YouTubeRepository(
            httpClient = fakeClient,
            pipedMirrors = listOf("https://mirror.test"),
            cacheTtlMs = 60_000L
        )

        val first = repo.getVideoDetail("dQw4w9WgXcQ", forceRefresh = false)
        assertTrue(first != null)
        assertTrue(first!!.streamCandidates.isNotEmpty())
        val firstHits = playerHits.get()
        assertTrue(firstHits >= 1)

        val vrCandidate = first.streamCandidates.firstOrNull { it.url == "https://example.com/vr_360.mp4" }
        val iosCandidate = first.streamCandidates.firstOrNull { it.url == "https://example.com/ios.m3u8" }
        assertEquals(YouTubeRepository.ANDROID_VR_USER_AGENT, vrCandidate?.userAgent)
        assertEquals(YouTubeRepository.IOS_USER_AGENT, iosCandidate?.userAgent)
        assertTrue(iosCandidate?.isHls == true)

        // Second call must hit detailCache without firing additional player requests
        val cached = repo.getVideoDetail("dQw4w9WgXcQ", forceRefresh = false)
        assertEquals(first, cached)
        assertEquals(firstHits, playerHits.get())
    }

    @Test
    fun filterVerifiedCandidatesDrops403AndKeepsPlayableStream() = runBlocking {
        val repo = YouTubeRepository(
            streamProbe = { url, _ -> url.contains("ok-visionos") },
        )
        val candidates = listOf(
            StreamCandidate(
                url = "https://rr1.googlevideo.com/videoplayback?id=403-ios",
                userAgent = YouTubeRepository.IOS_USER_AGENT,
                label = "360p",
            ),
            StreamCandidate(
                url = "https://rr2.googlevideo.com/videoplayback?id=ok-visionos",
                userAgent = YouTubeRepository.VISIONOS_USER_AGENT,
                label = "720p",
            ),
        )
        val verified = repo.filterVerifiedCandidates(candidates)
        assertEquals(1, verified.size)
        assertEquals(YouTubeRepository.VISIONOS_USER_AGENT, verified.first().userAgent)
        assertTrue(verified.first().url.contains("ok-visionos"))
    }

    @Test
    fun parseInvidiousVideoDetailExtractsProgressiveAndAdaptiveStreams() {
        val repo = YouTubeRepository()
        val raw = """
            {
              "title": "Test Invidious Video",
              "author": "Test Channel",
              "authorId": "UC123",
              "lengthSeconds": 120,
              "viewCount": 5000,
              "formatStreams": [
                {"url": "https://inv.example/prog360.mp4", "qualityLabel": "360p"}
              ],
              "adaptiveFormats": [
                {"url": "https://inv.example/vid1080.mp4", "type": "video/mp4", "qualityLabel": "1080p"},
                {"url": "https://inv.example/aud.m4a", "type": "audio/mp4"}
              ]
            }
        """.trimIndent()
        val detail = repo.parseInvidiousVideoDetail("dQw4w9WgXcQ", raw)
        assertNotNull(detail)
        assertEquals("https://inv.example/prog360.mp4", detail!!.streamUrl)
        assertEquals(2, detail.streamCandidates.size)
        assertEquals("https://inv.example/aud.m4a", detail.streamCandidates[1].audioUrl)
    }

    @Test
    fun parseCobaltDownloadUrlHandlesTunnelRedirectStreamAndRejectsError() {
        val repo = YouTubeRepository()
        val tunnelJson = """{"status":"tunnel","url":"https://cobalt.example/tunnel/123","filename":"video.mp4"}"""
        val redirectJson = """{"status":"redirect","url":"https://cdn.example/video.mp4"}"""
        val streamJson = """{"status":"stream","url":"https://cdn.example/audio.mp3"}"""
        val errorJson = """{"status":"error","error":{"code":"error.api.link.invalid"}}"""

        assertEquals("https://cobalt.example/tunnel/123", repo.parseCobaltDownloadUrl(tunnelJson))
        assertEquals("https://cdn.example/video.mp4", repo.parseCobaltDownloadUrl(redirectJson))
        assertEquals("https://cdn.example/audio.mp3", repo.parseCobaltDownloadUrl(streamJson))
        org.junit.Assert.assertNull(repo.parseCobaltDownloadUrl(errorJson))
        org.junit.Assert.assertNull(repo.parseCobaltDownloadUrl("""{"status":"tunnel","url":""}"""))
        org.junit.Assert.assertNull(repo.parseCobaltDownloadUrl("not-json"))
    }
}
