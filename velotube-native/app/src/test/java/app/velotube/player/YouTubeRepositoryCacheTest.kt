package app.velotube.player

import app.velotube.player.core.model.HomeCategory
import app.velotube.player.core.network.YouTubeRepository
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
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
}
