package app.velotube.player.core.network

import app.velotube.player.core.model.SponsorSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class SponsorBlockClient(
    private val httpClient: OkHttpClient = defaultClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val cacheTtlMs: Long = 30 * 60 * 1000L
) {
    private data class CacheEntry(
        val segments: List<SponsorSegment>,
        val savedAtMs: Long
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    suspend fun getSegments(
        videoId: String,
        categories: List<String> = DEFAULT_CATEGORIES,
        forceRefresh: Boolean = false
    ): List<SponsorSegment> = withContext(Dispatchers.IO) {
        if (!YouTubeUrlParser.isValidVideoId(videoId)) return@withContext emptyList()

        val cacheKey = "$videoId:${categories.sorted().joinToString(",")}"
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cache[cacheKey]?.let { entry ->
                if (now - entry.savedAtMs < cacheTtlMs) {
                    return@withContext entry.segments
                }
            }
        } else {
            cache.remove(cacheKey)
        }

        val prefix = sha256Prefix4(videoId)
        val categoriesParam = categories.joinToString(",") { "\"$it\"" }
        val url = "https://sponsor.ajay.app/api/skipSegments/$prefix" +
            "?categories=[$categoriesParam]&actionType=skip"

        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
        if (forceRefresh) {
            requestBuilder.cacheControl(CacheControl.FORCE_NETWORK)
            requestBuilder.header("Cache-Control", "no-cache")
        }

        val segments = runCatching {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use emptyList<SponsorSegment>()
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use emptyList<SponsorSegment>()
                parseResponse(body, videoId)
            }
        }.getOrDefault(emptyList())

        cache[cacheKey] = CacheEntry(segments = segments, savedAtMs = now)
        segments
    }

    fun clearCache() {
        cache.clear()
    }

    private fun parseResponse(body: String, targetVideoId: String): List<SponsorSegment> {
        val root = json.parseToJsonElement(body).jsonArray
        val result = mutableListOf<SponsorSegment>()
        for (item in root) {
            val obj = item.jsonObject
            val id = obj["videoID"]?.jsonPrimitive?.content ?: continue
            if (id != targetVideoId) continue
            val segs = obj["segments"]?.jsonArray ?: continue
            for (segEl in segs) {
                val segObj = segEl.jsonObject
                val uuid = segObj["UUID"]?.jsonPrimitive?.content.orEmpty()
                val category = segObj["category"]?.jsonPrimitive?.content ?: "sponsor"
                val range = segObj["segment"]?.jsonArray ?: continue
                if (range.size < 2) continue
                val start = range[0].jsonPrimitive.doubleOrNull ?: continue
                val end = range[1].jsonPrimitive.doubleOrNull ?: continue
                if (end > start && start >= 0.0) {
                    result.add(
                        SponsorSegment(
                            uuid = uuid,
                            category = category,
                            startSec = start,
                            endSec = end
                        )
                    )
                }
            }
        }
        return result.sortedBy { it.startSec }
    }

    private fun sha256Prefix4(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(4) {
            for (i in 0 until 2) {
                append(String.format("%02x", digest[i]))
            }
        }
    }

    companion object {
        private const val USER_AGENT = "VeloTube/1.0 (Android; Privacy-First SponsorBlock)"
        val DEFAULT_CATEGORIES = listOf("sponsor", "selfpromo", "interaction", "intro", "outro", "music_offtopic")

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
