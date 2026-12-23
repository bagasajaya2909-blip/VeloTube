package app.velotube.player

import app.velotube.player.core.model.HomeCategory
import app.velotube.player.core.network.YouTubeRepository
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class YouTubeRepositoryCacheTest {

    private fun fakeSearchPayload(videoIdPrefix: String, batch: Int): String = """
        {
          "items": [
            {
              "type": "stream",
              "url": "/watch?v=${videoIdPrefix}${batch}000001",
              "title": "Video Batch $batch #1",
              "uploaderName": "Channel A",
              "uploaderUrl": "/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw",
              "duration": 120,
              "views": 1000
            },
            {
              "type": "stream",
              "url": "/watch?v=${videoIdPrefix}${batch}000002",
              "title": "Video Batch $batch #2",
              "uploaderName": "Channel B",
              "uploaderUrl": "/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw",
              "duration": 240,
              "views": 5000
            }
          ]
        }
    """.trimIndent()

    @Test
    fun forceRefreshBypassesCacheAndSendsNoCacheHeader() = runBlocking {
        val hitCount = AtomicInteger(0)
        val recordedUrls = CopyOnWriteArrayList<String>()
        val recordedCacheControls = CopyOnWriteArrayList<String?>()

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val batch = hitCount.incrementAndGet()
                recordedUrls.add(req.url.toString())
                recordedCacheControls.add(req.header("Cache-Control"))
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeSearchPayload("vid_", batch).toResponseBody("application/json".toMediaType()))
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

        // forceRefresh bypasses cache, sends no-cache header, rotates query suffix
        val refreshed = repo.getHomeFeed(category = HomeCategory.ALL, topic = "musik", forceRefresh = true)
        assertEquals(2, hitCount.get())
        assertTrue(
            "Expected Cache-Control header to contain no-cache",
            recordedCacheControls.last()?.contains("no-cache") == true
        )
        assertNotEquals("Expected rotated discovery query URL on forceRefresh", recordedUrls[0], recordedUrls[1])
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
                    .body(fakeSearchPayload("srch", batch).toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = YouTubeRepository(
            httpClient = fakeClient,
            pipedMirrors = listOf("https://mirror.test"),
            cacheTtlMs = 60_000L,
            random = Random(7)
        )

        val r1 = repo.search("kotlin compose", forceRefresh = false)
        val r2 = repo.search("kotlin compose", forceRefresh = false)
        assertEquals(1, hitCount.get())
        assertEquals(r1, r2)

        val r3 = repo.search("kotlin compose", forceRefresh = true)
        assertEquals(2, hitCount.get())
        assertNotEquals(r1.map { it.videoId }.toSet(), r3.map { it.videoId }.toSet())
    }
}
