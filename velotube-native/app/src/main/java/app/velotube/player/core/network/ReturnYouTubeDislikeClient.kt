package app.velotube.player.core.network

import app.velotube.player.core.model.DislikeStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class ReturnYouTubeDislikeClient(
    private val httpClient: OkHttpClient = defaultClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val cacheTtlMs: Long = 15 * 60 * 1000L
) {
    private data class CacheEntry(
        val stats: DislikeStats,
        val savedAtMs: Long
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    suspend fun getDislikes(
        videoId: String,
        forceRefresh: Boolean = false
    ): DislikeStats = withContext(Dispatchers.IO) {
        if (!YouTubeUrlParser.isValidVideoId(videoId)) return@withContext DislikeStats(available = false)

        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cache[videoId]?.let { entry ->
                if (now - entry.savedAtMs < cacheTtlMs) {
                    return@withContext entry.stats
                }
            }
        } else {
            cache.remove(videoId)
        }

        val url = "https://returnyoutubedislikeapi.com/votes?videoId=$videoId"
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
        if (forceRefresh) {
            requestBuilder.cacheControl(CacheControl.FORCE_NETWORK)
            requestBuilder.header("Cache-Control", "no-cache")
        }

        val stats = runCatching {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use DislikeStats(available = false)
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use DislikeStats(available = false)
                val obj = json.parseToJsonElement(body).jsonObject
                DislikeStats(
                    available = true,
                    likes = obj["likes"]?.jsonPrimitive?.longOrNull ?: 0L,
                    dislikes = obj["dislikes"]?.jsonPrimitive?.longOrNull ?: 0L,
                    rating = obj["rating"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    viewCount = obj["viewCount"]?.jsonPrimitive?.longOrNull ?: 0L
                )
            }
        }.getOrDefault(DislikeStats(available = false))

        if (stats.available) {
            cache[videoId] = CacheEntry(stats = stats, savedAtMs = now)
        }
        stats
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        private const val USER_AGENT = "VeloTube/1.0 (Android)"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
