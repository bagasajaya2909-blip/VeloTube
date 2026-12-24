package app.velotube.player.core.network

import app.velotube.player.core.model.ChannelSubscription
import app.velotube.player.core.model.FeedPage
import app.velotube.player.core.model.HomeCategory
import app.velotube.player.core.model.StreamCandidate
import app.velotube.player.core.model.VideoChapter
import app.velotube.player.core.model.VideoDetail
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.VideoQualityOption
import app.velotube.player.core.model.YouTubeComment
import app.velotube.player.core.model.formatCompactCount
import app.velotube.player.core.model.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.CacheControl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.random.Random

class YouTubeRepository(
    private val httpClient: OkHttpClient = defaultClient(),
    private val pipedMirrors: List<String> = DEFAULT_PIPED_MIRRORS,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val random: Random = Random.Default,
    private val invidiousMirrors: List<String> = DEFAULT_INVIDIOUS_MIRRORS,
    private val streamProbe: (suspend (String, String) -> Boolean)? = null,
) {
    private data class CacheEntry<T>(
        val value: T,
        val savedAtMs: Long
    )

    private val pageCache = ConcurrentHashMap<String, CacheEntry<FeedPage>>()
    private val listCache = ConcurrentHashMap<String, CacheEntry<List<VideoItem>>>()
    private val detailCache = ConcurrentHashMap<String, CacheEntry<VideoDetail>>()
    private val commentsCache = ConcurrentHashMap<String, CacheEntry<List<YouTubeComment>>>()

    private val homeRotationCounter = AtomicInteger(0)
    private val shortsRotationCounter = AtomicInteger(0)

    fun homeBaseQuery(category: HomeCategory, topic: String): String {
        val normalizedTopic = topic.trim().ifEmpty { "trending indonesia" }
        return when (category) {
            HomeCategory.ALL -> normalizedTopic
            HomeCategory.TRENDING -> "trending indonesia hari ini"
            HomeCategory.MUSIC -> "musik indonesia terbaru"
            HomeCategory.GAMING -> "gaming indonesia terbaru"
            HomeCategory.LIVE -> "live streaming indonesia"
            HomeCategory.PODCAST -> "podcast indonesia"
            HomeCategory.TECH -> "teknologi review indonesia"
            HomeCategory.NEWS -> "berita terkini indonesia"
        }
    }

    suspend fun getHomeFeed(
        category: HomeCategory = HomeCategory.ALL,
        topic: String = "trending indonesia",
        forceRefresh: Boolean = false
    ): List<VideoItem> = getHomeFeedPage(
        category = category,
        topic = topic,
        continuationToken = null,
        forceRefresh = forceRefresh,
    ).items

    suspend fun getHomeFeedPage(
        category: HomeCategory = HomeCategory.ALL,
        topic: String = "trending indonesia",
        continuationToken: String? = null,
        pageIndex: Int = 0,
        forceRefresh: Boolean = false
    ): FeedPage = withContext(Dispatchers.IO) {
        val normalizedTopic = topic.trim().ifEmpty { "trending indonesia" }
        val isFirstPage = continuationToken.isNullOrBlank() && pageIndex == 0
        val cacheKey = "home:${category.id}:$normalizedTopic"

        if (isFirstPage) {
            if (forceRefresh) {
                pageCache.remove(cacheKey)
            } else {
                getCached(pageCache, cacheKey)?.let { return@withContext it }
            }
        }

        val baseQuery = homeBaseQuery(category, normalizedTopic)
        val effectiveQuery = when {
            !continuationToken.isNullOrBlank() -> baseQuery
            forceRefresh && pageIndex == 0 -> {
                val suffix = HOME_REFRESH_SUFFIXES[
                    Math.floorMod(homeRotationCounter.getAndIncrement(), HOME_REFRESH_SUFFIXES.size)
                ]
                "$baseQuery $suffix".trim()
            }
            pageIndex > 0 -> {
                val suffix = HOME_INFINITE_TOPICS[
                    Math.floorMod(pageIndex - 1, HOME_INFINITE_TOPICS.size)
                ]
                "$baseQuery $suffix".trim()
            }
            else -> baseQuery
        }

        val page = fetchSearchPage(
            query = effectiveQuery,
            continuationToken = continuationToken,
            videosOnly = true,
            forceRefresh = forceRefresh || !isFirstPage,
        )

        val deduped = page.items.distinctBy { it.videoId }
        val finalItems = if (isFirstPage && forceRefresh && deduped.size > 1) {
            deduped.shuffled(random)
        } else {
            deduped
        }

        val result = FeedPage(items = finalItems, nextToken = page.nextToken)
        if (isFirstPage && result.items.isNotEmpty()) {
            pageCache[cacheKey] = CacheEntry(result, System.currentTimeMillis())
        }
        result
    }

    suspend fun search(
        query: String,
        forceRefresh: Boolean = false
    ): List<VideoItem> = searchPage(query = query, continuationToken = null, forceRefresh = forceRefresh).items

    suspend fun searchPage(
        query: String,
        continuationToken: String? = null,
        forceRefresh: Boolean = false
    ): FeedPage = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty() && continuationToken.isNullOrBlank()) {
            return@withContext FeedPage()
        }

        val isFirstPage = continuationToken.isNullOrBlank()
        val cacheKey = "search:${cleanQuery.lowercase()}"
        if (isFirstPage) {
            if (forceRefresh) {
                pageCache.remove(cacheKey)
            } else {
                getCached(pageCache, cacheKey)?.let { return@withContext it }
            }
        }

        val page = fetchSearchPage(
            query = cleanQuery,
            continuationToken = continuationToken,
            videosOnly = true,
            forceRefresh = forceRefresh || !isFirstPage,
        )
        val deduped = page.items.distinctBy { it.videoId }
        val result = FeedPage(items = deduped, nextToken = page.nextToken)

        if (isFirstPage && result.items.isNotEmpty()) {
            pageCache[cacheKey] = CacheEntry(result, System.currentTimeMillis())
        }
        result
    }

    suspend fun getShortsFeed(
        topic: String = "shorts indonesia",
        forceRefresh: Boolean = false
    ): List<VideoItem> = getShortsFeedPage(topic = topic, continuationToken = null, forceRefresh = forceRefresh).items

    suspend fun getShortsFeedPage(
        topic: String = "shorts indonesia",
        continuationToken: String? = null,
        pageIndex: Int = 0,
        forceRefresh: Boolean = false
    ): FeedPage = withContext(Dispatchers.IO) {
        val cleanTopic = topic.trim().ifEmpty { "shorts indonesia" }
        val isFirstPage = continuationToken.isNullOrBlank() && pageIndex == 0
        val cacheKey = "shorts:${cleanTopic.lowercase()}"
        if (isFirstPage) {
            if (forceRefresh) {
                pageCache.remove(cacheKey)
            } else {
                getCached(pageCache, cacheKey)?.let { return@withContext it }
            }
        }

        val query = when {
            !continuationToken.isNullOrBlank() -> cleanTopic
            forceRefresh && pageIndex == 0 -> {
                val suffix = SHORTS_REFRESH_SUFFIXES[
                    Math.floorMod(shortsRotationCounter.getAndIncrement(), SHORTS_REFRESH_SUFFIXES.size)
                ]
                "$cleanTopic $suffix".trim()
            }
            pageIndex > 0 -> {
                val suffix = SHORTS_REFRESH_SUFFIXES[
                    Math.floorMod(pageIndex, SHORTS_REFRESH_SUFFIXES.size)
                ]
                "$cleanTopic $suffix".trim()
            }
            else -> cleanTopic
        }

        val page = fetchSearchPage(
            query = query,
            continuationToken = continuationToken,
            videosOnly = false,
            forceRefresh = forceRefresh || !isFirstPage,
        )
        val normalized = page.items
            .distinctBy { it.videoId }
            .map { item -> if (item.durationSec in 1..90) item.copy(isShort = true) else item }
        val preferred = normalized.filter { it.isShort || it.durationSec == 0 }
        val finalBase = if (preferred.isNotEmpty()) preferred else normalized
        val finalItems = if (isFirstPage && forceRefresh && finalBase.size > 1) {
            finalBase.shuffled(random)
        } else {
            finalBase
        }

        val result = FeedPage(items = finalItems, nextToken = page.nextToken)
        if (isFirstPage && result.items.isNotEmpty()) {
            pageCache[cacheKey] = CacheEntry(result, System.currentTimeMillis())
        }
        result
    }

    suspend fun getSubscriptionsFeed(
        subscriptions: List<ChannelSubscription>,
        forceRefresh: Boolean = false
    ): List<VideoItem> = withContext(Dispatchers.IO) {
        if (subscriptions.isEmpty()) return@withContext emptyList()

        val idsKey = subscriptions.map { it.channelId }.sorted().joinToString(",")
        val cacheKey = "subs:$idsKey"
        if (forceRefresh) {
            listCache.remove(cacheKey)
        } else {
            getCached(listCache, cacheKey)?.let { return@withContext it }
        }

        val allItems = subscriptions.take(25).map { sub ->
            async {
                fetchChannelRss(sub, forceRefresh = forceRefresh)
            }
        }.awaitAll().flatten()

        val sorted = allItems
            .distinctBy { it.videoId }
            .sortedByDescending { it.publishedAtMs }

        if (sorted.isNotEmpty()) {
            listCache[cacheKey] = CacheEntry(sorted, System.currentTimeMillis())
        }
        sorted
    }

    suspend fun getVideoDetail(
        videoId: String,
        forceRefresh: Boolean = false
    ): VideoDetail? = withContext(Dispatchers.IO) {
        val cleanId = YouTubeUrlParser.extractVideoId(videoId) ?: return@withContext null
        val cacheKey = "detail:$cleanId"
        if (forceRefresh) {
            detailCache.remove(cacheKey)
        } else {
            getCached(detailCache, cacheKey)?.let { return@withContext it }
        }

        // 1) PRIMARY: Direct YouTube InnerTube player (parallel IOS + ANDROID_VR + ANDROID + TVHTML5_SIMPLY_EMBEDDED_PLAYER)
        val innerTubeDetail = fetchInnerTubeVideoDetail(cleanId)
        if (innerTubeDetail != null && hasPlayableStream(innerTubeDetail)) {
            // Enrich with related videos & chapters from InnerTube /next if missing
            val enriched = if (innerTubeDetail.related.isEmpty()) {
                val related = runCatching { fetchInnerTubeRelated(cleanId) }.getOrDefault(emptyList())
                innerTubeDetail.copy(related = related)
            } else {
                innerTubeDetail
            }
            detailCache[cacheKey] = CacheEntry(enriched, System.currentTimeMillis())
            return@withContext enriched
        }

        // 2) SECONDARY: Working Piped & Invidious mirrors in parallel (5s timeout per mirror)
        val mirrorDetail = coroutineScope {
            val pipedDeferreds = pipedMirrors.map { mirror ->
                async {
                    withTimeoutOrNull(5_000L) {
                        val url = "${mirror.trimEnd('/')}/streams/$cleanId"
                        val body = executeGet(url, forceRefresh = forceRefresh) ?: return@withTimeoutOrNull null
                        val parsed = parsePipedStreamDetail(cleanId, body) ?: return@withTimeoutOrNull null
                        val verified = filterVerifiedCandidates(parsed.streamCandidates)
                        if (verified.isEmpty()) return@withTimeoutOrNull null
                        applyVerifiedCandidates(parsed, verified)
                    }
                }
            }
            val invidiousDeferreds = invidiousMirrors.map { mirror ->
                async {
                    withTimeoutOrNull(5_000L) {
                        val url = "${mirror.trimEnd('/')}/api/v1/videos/$cleanId"
                        val body = executeGet(url, forceRefresh = forceRefresh) ?: return@withTimeoutOrNull null
                        val parsed = parseInvidiousVideoDetail(cleanId, body) ?: return@withTimeoutOrNull null
                        val verified = filterVerifiedCandidates(parsed.streamCandidates)
                        if (verified.isEmpty()) return@withTimeoutOrNull null
                        applyVerifiedCandidates(parsed, verified)
                    }
                }
            }
            (pipedDeferreds + invidiousDeferreds).awaitAll().firstOrNull { it != null }
        }
        if (mirrorDetail != null) {
            detailCache[cacheKey] = CacheEntry(mirrorDetail, System.currentTimeMillis())
            return@withContext mirrorDetail
        }

        // 3) LAST RESORT: oEmbed metadata (player will automatically use WebView fallback!)
        // Do NOT cache metadata-only fallbacks so subsequent retries can resolve real streams.
        val oembed = fetchOEmbed(cleanId, forceRefresh = forceRefresh)
        if (oembed != null) {
            val related = runCatching { fetchInnerTubeRelated(cleanId) }.getOrDefault(emptyList())
            val result = oembed.copy(related = related)
            if (hasPlayableStream(result)) {
                detailCache[cacheKey] = CacheEntry(result, System.currentTimeMillis())
            }
            return@withContext result
        }

        null
    }

    private fun hasPlayableStream(detail: VideoDetail): Boolean {
        return !detail.streamUrl.isNullOrBlank() ||
            !detail.hlsUrl.isNullOrBlank() ||
            detail.streamCandidates.isNotEmpty()
    }

    suspend fun resolveDownloadCandidate(
        videoId: String,
        preferAudio: Boolean,
    ): StreamCandidate? = withContext(Dispatchers.IO) {
        val cleanId = YouTubeUrlParser.extractVideoId(videoId) ?: return@withContext null
        val detail = getVideoDetail(cleanId, forceRefresh = false)
        val probeFn: suspend (String, String) -> Boolean = streamProbe
            ?: { url, ua -> defaultProbeStreamUrl(url, ua) }

        if (detail != null) {
            if (preferAudio) {
                val audioCandidates = buildList {
                    val primaryUa = detail.streamUserAgent?.takeIf { it.isNotBlank() } ?: VISIONOS_USER_AGENT
                    detail.audioUrl?.takeIf { it.isNotBlank() }?.let { url ->
                        add(StreamCandidate(url = url, userAgent = primaryUa, label = "Audio M4A"))
                    }
                    detail.streamCandidates.forEach { candidate ->
                        candidate.audioUrl?.takeIf { it.isNotBlank() }?.let { url ->
                            add(StreamCandidate(url = url, userAgent = candidate.userAgent, label = "Audio M4A"))
                        }
                    }
                }.distinctBy { it.url }

                for (candidate in audioCandidates) {
                    val ok = withTimeoutOrNull(2_500L) { probeFn(candidate.url, candidate.userAgent) } == true
                    if (ok) return@withContext candidate
                }
            } else {
                val progressiveCandidates = detail.streamCandidates.filter { candidate ->
                    !candidate.isHls && !candidate.isDash && candidate.audioUrl == null && candidate.url.isNotBlank()
                }
                for (candidate in progressiveCandidates) {
                    val ok = withTimeoutOrNull(2_500L) { probeFn(candidate.url, candidate.userAgent) } == true
                    if (ok) return@withContext candidate
                }
            }
        }

        fetchCobaltDownloadCandidate(cleanId, preferAudio)
    }

    private suspend fun fetchCobaltDownloadCandidate(
        videoId: String,
        preferAudio: Boolean,
    ): StreamCandidate? = coroutineScope {
        val payload = buildJsonObject {
            put("url", "https://www.youtube.com/watch?v=$videoId")
            put("downloadMode", if (preferAudio) "audio" else "auto")
            put("videoQuality", "720")
            put("audioFormat", "mp3")
        }.toString()

        val deferreds = DEFAULT_COBALT_INSTANCES.map { instanceUrl ->
            async {
                withTimeoutOrNull(6_000L) {
                    runCatching {
                        val request = Request.Builder()
                            .url(instanceUrl)
                            .header("Accept", "application/json")
                            .header("Content-Type", "application/json")
                            .header("User-Agent", WEB_USER_AGENT)
                            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                            .build()
                        httpClient.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) return@use null
                            val body = response.body?.string().orEmpty()
                            val downloadUrl = parseCobaltDownloadUrl(body) ?: return@use null
                            StreamCandidate(
                                url = downloadUrl,
                                userAgent = WEB_USER_AGENT,
                                label = if (preferAudio) "Audio MP3" else "MP4 720p",
                            )
                        }
                    }.getOrNull()
                }
            }
        }
        deferreds.awaitAll().firstOrNull { it != null }
    }

    internal fun parseCobaltDownloadUrl(rawJson: String): String? {
        return runCatching {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val status = root["status"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: return@runCatching null
            if (status != "tunnel" && status != "redirect" && status != "stream") {
                return@runCatching null
            }
            val url = root["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            url.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }.getOrNull()
    }

    suspend fun getComments(
        videoId: String,
        forceRefresh: Boolean = false
    ): List<YouTubeComment> = withContext(Dispatchers.IO) {
        val cleanId = YouTubeUrlParser.extractVideoId(videoId) ?: return@withContext emptyList()
        val cacheKey = "comments:$cleanId"
        if (forceRefresh) {
            commentsCache.remove(cacheKey)
        } else {
            getCached(commentsCache, cacheKey)?.let { return@withContext it }
        }

        for (mirror in pipedMirrors) {
            val url = "${mirror.trimEnd('/')}/comments/$cleanId"
            val body = executeGet(url, forceRefresh = forceRefresh) ?: continue
            val parsed = parsePipedComments(body)
            if (parsed.isNotEmpty()) {
                commentsCache[cacheKey] = CacheEntry(parsed, System.currentTimeMillis())
                return@withContext parsed
            }
        }

        emptyList()
    }

    fun clearAllCaches() {
        pageCache.clear()
        listCache.clear()
        detailCache.clear()
        commentsCache.clear()
    }

    private fun <T> getCached(cache: ConcurrentHashMap<String, CacheEntry<T>>, key: String): T? {
        val entry = cache[key] ?: return null
        val age = System.currentTimeMillis() - entry.savedAtMs
        return if (age < cacheTtlMs) entry.value else {
            cache.remove(key)
            null
        }
    }

    // region InnerTube Player (Direct Adaptive HLS & Progressive MP4)
    private suspend fun fetchInnerTubeVideoDetail(videoId: String): VideoDetail? = coroutineScope {
        val visionOsDeferred = async {
            withTimeoutOrNull(7_000L) {
                queryInnerTubePlayer(
                    videoId = videoId,
                    client = buildJsonObject {
                        put("clientName", "VISIONOS")
                        put("clientVersion", "1.02")
                        put("deviceMake", "Apple")
                        put("deviceModel", "RealityDevice14,1")
                        put("osName", "visionOS")
                        put("osVersion", "2.0")
                        put("hl", "id")
                        put("gl", "ID")
                    },
                    userAgent = VISIONOS_USER_AGENT,
                    clientNameHeader = "101",
                    clientVersionHeader = "1.02",
                )
            }
        }

        val tvHtml5Deferred = async {
            withTimeoutOrNull(7_000L) {
                queryInnerTubePlayer(
                    videoId = videoId,
                    client = buildJsonObject {
                        put("clientName", "TVHTML5")
                        put("clientVersion", "7.20260114.12.00")
                        put("hl", "id")
                        put("gl", "ID")
                    },
                    userAgent = TVHTML5_SIMPLY_EMBEDDED_PLAYER_USER_AGENT,
                    clientNameHeader = "7",
                    clientVersionHeader = "7.20260114.12.00",
                )
            }
        }

        val vrDeferred = async {
            withTimeoutOrNull(7_000L) {
                queryInnerTubePlayer(
                    videoId = videoId,
                    client = buildJsonObject {
                        put("clientName", "ANDROID_VR")
                        put("clientVersion", "1.65.10")
                        put("deviceMake", "Oculus")
                        put("deviceModel", "Quest 3")
                        put("osName", "Android")
                        put("osVersion", "12L")
                        put("hl", "id")
                        put("gl", "ID")
                    },
                    userAgent = ANDROID_VR_USER_AGENT,
                    clientNameHeader = "28",
                    clientVersionHeader = "1.65.10",
                )
            }
        }

        val iosDeferred = async {
            withTimeoutOrNull(7_000L) {
                queryInnerTubePlayer(
                    videoId = videoId,
                    client = buildJsonObject {
                        put("clientName", "IOS")
                        put("clientVersion", "20.10.4")
                        put("deviceMake", "Apple")
                        put("deviceModel", "iPhone16,2")
                        put("osName", "iPhone")
                        put("osVersion", "18.3.2.22D82")
                        put("hl", "id")
                        put("gl", "ID")
                    },
                    userAgent = IOS_USER_AGENT,
                    clientNameHeader = "5",
                    clientVersionHeader = "20.10.4",
                )
            }
        }

        val tvEmbedDeferred = async {
            withTimeoutOrNull(7_000L) {
                queryInnerTubePlayer(
                    videoId = videoId,
                    client = buildJsonObject {
                        put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER")
                        put("clientVersion", "2.0")
                        put("hl", "id")
                        put("gl", "ID")
                    },
                    userAgent = TVHTML5_SIMPLY_EMBEDDED_PLAYER_USER_AGENT,
                    clientNameHeader = "85",
                    clientVersionHeader = "2.0",
                )
            }
        }

        val results = listOfNotNull(
            visionOsDeferred.await(),
            tvHtml5Deferred.await(),
            vrDeferred.await(),
            iosDeferred.await(),
            tvEmbedDeferred.await(),
        )
        val primary = results.firstOrNull() ?: return@coroutineScope null

        val mergedQualities = results
            .flatMap { it.qualities }
            .distinctBy { "${it.label}_${it.isVideoOnly}_${it.url}" }
            .sortedWith(compareBy<VideoQualityOption> { it.isVideoOnly }.thenByDescending { it.height })

        val allCandidates = results.flatMap { it.streamCandidates }
        val prioritized = prioritizeStreamCandidates(allCandidates)

        // Pre-flight parallel HTTP Range probe to drop 403 Forbidden URLs before handing to ExoPlayer
        val verifiedCandidates = filterVerifiedCandidates(prioritized)
        if (verifiedCandidates.isEmpty()) return@coroutineScope null

        val primaryCandidate = verifiedCandidates.first()
        val verifiedHlsUrl = verifiedCandidates.firstOrNull { it.isHls }?.url
        val verifiedAudio = verifiedCandidates.firstNotNullOfOrNull { it.audioUrl }
            ?: results.firstNotNullOfOrNull { it.audioUrl }

        val fallbacks = verifiedCandidates.drop(1).map { it.url }.distinct()

        primary.copy(
            streamUrl = primaryCandidate.url,
            audioUrl = verifiedAudio,
            hlsUrl = verifiedHlsUrl,
            streamUserAgent = primaryCandidate.userAgent,
            fallbackStreamUrls = fallbacks,
            qualities = mergedQualities,
            streamCandidates = verifiedCandidates,
        )
    }

    internal suspend fun filterVerifiedCandidates(
        candidates: List<StreamCandidate>,
        maxProbes: Int = 6,
    ): List<StreamCandidate> = coroutineScope {
        val toProbe = candidates.filter { it.url.isNotBlank() }.distinctBy { it.url }.take(maxProbes)
        if (toProbe.isEmpty()) return@coroutineScope emptyList()
        val probeFn: suspend (String, String) -> Boolean = streamProbe
            ?: { url, ua -> defaultProbeStreamUrl(url, ua) }

        toProbe.map { candidate ->
            async {
                val mainOk = withTimeoutOrNull(2_500L) { probeFn(candidate.url, candidate.userAgent) } == true
                if (!mainOk) return@async null
                val audio = candidate.audioUrl?.takeIf { it.isNotBlank() }
                if (audio != null) {
                    val audioOk = withTimeoutOrNull(2_500L) { probeFn(audio, candidate.userAgent) } == true
                    if (!audioOk) return@async null
                }
                candidate
            }
        }.awaitAll().filterNotNull()
    }

    private fun applyVerifiedCandidates(detail: VideoDetail, verified: List<StreamCandidate>): VideoDetail {
        val primary = verified.first()
        return detail.copy(
            streamUrl = primary.url,
            hlsUrl = verified.firstOrNull { it.isHls }?.url ?: detail.hlsUrl,
            audioUrl = verified.firstNotNullOfOrNull { it.audioUrl } ?: detail.audioUrl,
            streamUserAgent = primary.userAgent,
            fallbackStreamUrls = verified.drop(1).map { it.url }.distinct(),
            streamCandidates = verified,
        )
    }

    private fun defaultProbeStreamUrl(url: String, userAgent: String): Boolean {
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent.ifBlank { VISIONOS_USER_AGENT })
                .header("Accept", "*/*")
            if (!url.contains(".m3u8", ignoreCase = true) && !url.contains("manifest", ignoreCase = true)) {
                reqBuilder.header("Range", "bytes=0-0")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                response.code in 200..299
            }
        }.getOrDefault(false)
    }

    internal fun parseInvidiousVideoDetail(videoId: String, rawJson: String): VideoDetail? {
        return runCatching {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val title = root["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "YouTube Video"
            val author = root["author"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val authorId = root["authorId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val durationSec = root["lengthSeconds"]?.jsonPrimitive?.intOrNull ?: 0
            val views = root["viewCount"]?.jsonPrimitive?.longOrNull ?: 0L
            val description = root["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val hlsUrl = root["hlsUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val dashUrl = root["dashUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

            val thumb = root["videoThumbnails"]?.jsonArray
                ?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

            val qualities = mutableListOf<VideoQualityOption>()
            val candidates = mutableListOf<StreamCandidate>()

            root["formatStreams"]?.jsonArray?.forEach { elem ->
                val obj = elem.jsonObject
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
                val label = obj["qualityLabel"]?.jsonPrimitive?.contentOrNull ?: "360p"
                val height = Regex("""(\d+)""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 360
                qualities.add(
                    VideoQualityOption(
                        label = label,
                        height = height,
                        url = url,
                        isVideoOnly = false,
                        userAgent = WEB_USER_AGENT,
                    ),
                )
                candidates.add(
                    StreamCandidate(
                        url = url,
                        userAgent = WEB_USER_AGENT,
                        label = label,
                    ),
                )
            }

            val adaptive = root["adaptiveFormats"]?.jsonArray.orEmpty()
            val bestAudioUrl = adaptive.firstNotNullOfOrNull { elem ->
                val obj = elem.jsonObject
                val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (type.startsWith("audio/")) {
                    obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                } else null
            }

            adaptive.forEach { elem ->
                val obj = elem.jsonObject
                val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (!type.startsWith("video/")) return@forEach
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
                val label = obj["qualityLabel"]?.jsonPrimitive?.contentOrNull ?: "720p"
                val height = Regex("""(\d+)""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 720
                qualities.add(
                    VideoQualityOption(
                        label = label,
                        height = height,
                        url = url,
                        isVideoOnly = true,
                        userAgent = WEB_USER_AGENT,
                    ),
                )
                if (!bestAudioUrl.isNullOrBlank()) {
                    candidates.add(
                        StreamCandidate(
                            url = url,
                            userAgent = WEB_USER_AGENT,
                            audioUrl = bestAudioUrl,
                            label = label,
                        ),
                    )
                }
            }

            if (!hlsUrl.isNullOrBlank()) {
                candidates.add(StreamCandidate(url = hlsUrl, userAgent = WEB_USER_AGENT, isHls = true, label = "HLS"))
            }
            if (!dashUrl.isNullOrBlank()) {
                candidates.add(StreamCandidate(url = dashUrl, userAgent = WEB_USER_AGENT, isDash = true, label = "DASH"))
            }

            val prioritized = prioritizeStreamCandidates(candidates)
            val primaryUrl = prioritized.firstOrNull()?.url ?: return@runCatching null

            VideoDetail(
                video = VideoItem(
                    videoId = videoId,
                    title = title,
                    channelName = author.ifBlank { "YouTube" },
                    channelId = authorId,
                    thumbnail = thumb,
                    durationLabel = formatTime(durationSec),
                    durationSec = durationSec,
                    views = views,
                    viewsLabel = if (views > 0) "${formatCompactCount(views)} ditonton" else "",
                    description = description,
                ),
                streamUrl = primaryUrl,
                audioUrl = bestAudioUrl,
                hlsUrl = hlsUrl,
                streamUserAgent = WEB_USER_AGENT,
                fallbackStreamUrls = prioritized.drop(1).map { it.url },
                qualities = qualities.sortedWith(compareBy<VideoQualityOption> { it.isVideoOnly }.thenByDescending { it.height }),
                streamCandidates = prioritized,
            )
        }.getOrNull()
    }

    private fun prioritizeStreamCandidates(candidates: List<StreamCandidate>): List<StreamCandidate> {
        val progressive = mutableListOf<StreamCandidate>()
        val hls = mutableListOf<StreamCandidate>()
        val adaptiveWithAudio = mutableListOf<StreamCandidate>()
        val dash = mutableListOf<StreamCandidate>()

        for (c in candidates) {
            if (c.url.isBlank()) continue
            when {
                !c.isHls && !c.isDash && c.audioUrl == null -> progressive.add(c)
                c.isHls -> hls.add(c)
                !c.isHls && !c.isDash && !c.audioUrl.isNullOrBlank() -> adaptiveWithAudio.add(c)
                c.isDash -> dash.add(c)
            }
        }

        return (progressive + hls + adaptiveWithAudio + dash).distinctBy { it.url }
    }

    private fun queryInnerTubePlayer(
        videoId: String,
        client: JsonObject,
        userAgent: String,
        clientNameHeader: String,
        clientVersionHeader: String,
    ): VideoDetail? {
        val payload = buildJsonObject {
            put("context", buildJsonObject { put("client", client) })
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val body = executePostJson(
            url = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            jsonBody = payload.toString(),
            userAgent = userAgent,
            clientNameHeader = clientNameHeader,
            clientVersionHeader = clientVersionHeader,
        ) ?: return null
        return parseInnerTubePlayerResponse(videoId, body, userAgent)
    }

    internal fun parseInnerTubePlayerResponse(
        videoId: String,
        rawJson: String,
        userAgent: String = IOS_USER_AGENT,
    ): VideoDetail? {
        return runCatching {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val status = root["playabilityStatus"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
            if (status != "OK") return@runCatching null

            val streamingData = root["streamingData"]?.jsonObject ?: return@runCatching null
            val hlsUrl = streamingData["hlsManifestUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val dashUrl = streamingData["dashManifestUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

            val videoDetails = root["videoDetails"]?.jsonObject
            val title = videoDetails?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
                .ifBlank { "YouTube Video" }
            val channelName = videoDetails?.get("author")?.jsonPrimitive?.contentOrNull.orEmpty()
            val channelId = videoDetails?.get("channelId")?.jsonPrimitive?.contentOrNull.orEmpty()
            val durationSec = videoDetails?.get("lengthSeconds")?.jsonPrimitive?.intOrNull ?: 0
            val views = videoDetails?.get("viewCount")?.jsonPrimitive?.longOrNull ?: 0L
            val description = videoDetails?.get("shortDescription")?.jsonPrimitive?.contentOrNull.orEmpty()
            val isLive = videoDetails?.get("isLive")?.jsonPrimitive?.booleanOrNull == true
            val thumb = videoDetails?.get("thumbnail")?.jsonObject
                ?.get("thumbnails")?.jsonArray
                ?.lastOrNull()?.jsonObject
                ?.get("url")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

            val qualities = mutableListOf<VideoQualityOption>()
            val progressiveUrls = mutableListOf<String>()

            // Progressive muxed formats (video + audio together)
            val formats = streamingData["formats"]?.jsonArray.orEmpty()
            for (el in formats) {
                val f = el.jsonObject
                val url = f["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") } ?: continue
                val mimeFull = f["mimeType"]?.jsonPrimitive?.contentOrNull ?: "video/mp4"
                val mime = mimeFull.substringBefore(';').trim()
                val height = f["height"]?.jsonPrimitive?.intOrNull ?: 360
                val width = f["width"]?.jsonPrimitive?.intOrNull ?: 0
                val label = f["qualityLabel"]?.jsonPrimitive?.contentOrNull ?: "${height}p"
                progressiveUrls.add(url)
                qualities.add(
                    VideoQualityOption(
                        label = label,
                        url = url,
                        mimeType = mime,
                        width = width,
                        height = height,
                        isVideoOnly = false,
                        userAgent = userAgent,
                    ),
                )
            }

            // Adaptive formats (best audio M4A/Opus + high-res video)
            val adaptiveFormats = streamingData["adaptiveFormats"]?.jsonArray.orEmpty()
            var bestAudioUrl: String? = null
            var bestAudioScore = -1L

            for (el in adaptiveFormats) {
                val f = el.jsonObject
                val url = f["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") } ?: continue
                val mimeFull = f["mimeType"]?.jsonPrimitive?.contentOrNull ?: continue
                val mime = mimeFull.substringBefore(';').trim()
                val bitrate = f["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L

                if (mime.startsWith("audio/")) {
                    // Prefer AAC/M4A (broadest Android hardware decoder compatibility)
                    val score = bitrate + if (mime.contains("mp4")) 1_000_000L else 0L
                    if (score > bestAudioScore) {
                        bestAudioScore = score
                        bestAudioUrl = url
                    }
                } else if (mime.startsWith("video/mp4")) {
                    val height = f["height"]?.jsonPrimitive?.intOrNull ?: continue
                    if (height < 360) continue
                    val width = f["width"]?.jsonPrimitive?.intOrNull ?: 0
                    val label = f["qualityLabel"]?.jsonPrimitive?.contentOrNull ?: "${height}p"
                    qualities.add(
                        VideoQualityOption(
                            label = label,
                            url = url,
                            mimeType = mime,
                            width = width,
                            height = height,
                            isVideoOnly = true,
                            userAgent = userAgent,
                        ),
                    )
                }
            }

            val dedupedQualities = qualities
                .distinctBy { "${it.label}_${it.isVideoOnly}" }
                .sortedWith(compareBy<VideoQualityOption> { it.isVideoOnly }.thenByDescending { it.height })

            val candidates = prioritizeStreamCandidates(
                buildList {
                    dedupedQualities.filter { !it.isVideoOnly }.forEach { q ->
                        add(
                            StreamCandidate(
                                url = q.url,
                                userAgent = userAgent,
                                isHls = false,
                                isDash = false,
                                label = q.label,
                            )
                        )
                    }
                    if (!hlsUrl.isNullOrBlank()) {
                        add(
                            StreamCandidate(
                                url = hlsUrl,
                                userAgent = userAgent,
                                isHls = true,
                                isDash = false,
                                label = "HLS",
                            )
                        )
                    }
                    if (!bestAudioUrl.isNullOrBlank()) {
                        dedupedQualities.filter { it.isVideoOnly }.forEach { q ->
                            add(
                                StreamCandidate(
                                    url = q.url,
                                    userAgent = userAgent,
                                    audioUrl = bestAudioUrl,
                                    isHls = false,
                                    isDash = false,
                                    label = q.label,
                                )
                            )
                        }
                    }
                    if (!dashUrl.isNullOrBlank()) {
                        add(
                            StreamCandidate(
                                url = dashUrl,
                                userAgent = userAgent,
                                isHls = false,
                                isDash = true,
                                label = "DASH",
                            )
                        )
                    }
                }
            )

            val primaryStream = candidates.firstOrNull()?.url
                ?: hlsUrl
                ?: progressiveUrls.firstOrNull()
                ?: bestAudioUrl
                ?: dashUrl
                ?: return@runCatching null

            val fallbacks = buildList {
                candidates.forEach { add(it.url) }
                progressiveUrls.forEach { add(it) }
                if (!hlsUrl.isNullOrBlank()) add(hlsUrl)
                if (!dashUrl.isNullOrBlank()) add(dashUrl)
            }.distinct().filter { it != primaryStream }

            VideoDetail(
                video = VideoItem(
                    videoId = videoId,
                    title = title,
                    channelName = channelName,
                    channelId = channelId,
                    channelUrl = if (channelId.isNotBlank()) "https://www.youtube.com/channel/$channelId" else "",
                    thumbnail = thumb,
                    durationSec = durationSec.coerceAtLeast(0),
                    durationLabel = if (isLive) "LIVE" else if (durationSec > 0) formatTime(durationSec) else "",
                    views = views.coerceAtLeast(0L),
                    viewsLabel = if (views > 0) "${formatCompactCount(views)} x ditonton" else "",
                    description = description,
                    isLive = isLive,
                ),
                streamUrl = primaryStream,
                audioUrl = bestAudioUrl,
                hlsUrl = hlsUrl,
                streamUserAgent = userAgent,
                fallbackStreamUrls = fallbacks,
                qualities = dedupedQualities,
                chapters = parseChaptersFromDescription(description),
                streamCandidates = candidates,
            )
        }.getOrNull()
    }

    private fun parseChaptersFromDescription(description: String): List<VideoChapter> {
        if (description.isBlank()) return emptyList()
        val regex = Regex("(?m)^\\s*(?:\\[?((?:\\d{1,2}:)?\\d{1,2}:\\d{2})\\]?)\\s*[-–•:|]?\\s*(.{2,64})$")
        val matches = regex.findAll(description).take(24).mapNotNull { m ->
            val ts = m.groupValues[1]
            val title = m.groupValues[2].trim()
            if (title.isBlank()) return@mapNotNull null
            VideoChapter(title = title, timeSec = parseDurationLabel(ts))
        }.toList()
        return if (matches.size >= 2) matches else emptyList()
    }
    // endregion

    // region InnerTube Search + Continuation Pagination
    private fun fetchSearchPage(
        query: String,
        continuationToken: String?,
        videosOnly: Boolean,
        forceRefresh: Boolean,
    ): FeedPage {
        // 1) PRIMARY: Direct YouTube InnerTube /search (supports real continuation tokens!)
        val innerTubePage = fetchInnerTubeSearchPage(
            query = query,
            continuationToken = continuationToken,
            videosOnly = videosOnly,
        )
        if (innerTubePage.items.isNotEmpty()) return innerTubePage

        // 2) SECONDARY: Piped mirrors (first page only)
        if (continuationToken.isNullOrBlank()) {
            val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
            for (mirror in pipedMirrors) {
                val url = "${mirror.trimEnd('/')}/search?q=$encoded&filter=videos"
                val body = executeGet(url, forceRefresh = forceRefresh) ?: continue
                val items = parsePipedSearch(body)
                if (items.isNotEmpty()) return FeedPage(items = items, nextToken = null)
            }

            // 3) TERTIARY: YouTube HTML ytInitialData search
            val htmlUrl = "https://www.youtube.com/results?search_query=$encoded"
            val html = executeGet(htmlUrl, forceRefresh = forceRefresh)
            if (!html.isNullOrBlank()) {
                return FeedPage(items = parseYtInitialDataSearch(html), nextToken = null)
            }
        }

        return FeedPage()
    }

    private fun fetchInnerTubeSearchPage(
        query: String,
        continuationToken: String?,
        videosOnly: Boolean,
    ): FeedPage {
        val payload = buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", "WEB")
                            put("clientVersion", "2.20250312.04.00")
                            put("hl", "id")
                            put("gl", "ID")
                        },
                    )
                },
            )
            if (!continuationToken.isNullOrBlank()) {
                put("continuation", continuationToken)
            } else {
                put("query", query)
                if (videosOnly) {
                    put("params", "EgIQAQ%3D%3D")
                }
            }
        }
        val body = executePostJson(
            url = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false",
            jsonBody = payload.toString(),
            userAgent = WEB_USER_AGENT,
            clientNameHeader = "1",
            clientVersionHeader = "2.20250312.04.00",
        ) ?: return FeedPage()

        return parseInnerTubeSearchResponse(body)
    }

    internal fun parseInnerTubeSearchResponse(rawJson: String): FeedPage {
        return runCatching {
            val root = json.parseToJsonElement(rawJson)
            val collected = mutableListOf<VideoItem>()
            val tokens = mutableListOf<String>()
            collectVideoRenderersAndTokens(root, collected, tokens)
            FeedPage(
                items = collected.distinctBy { it.videoId },
                nextToken = tokens.lastOrNull(),
            )
        }.getOrDefault(FeedPage())
    }

    private fun fetchInnerTubeRelated(videoId: String): List<VideoItem> {
        val payload = buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", "WEB")
                            put("clientVersion", "2.20250312.04.00")
                            put("hl", "id")
                            put("gl", "ID")
                        },
                    )
                },
            )
            put("videoId", videoId)
        }
        val body = executePostJson(
            url = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false",
            jsonBody = payload.toString(),
            userAgent = WEB_USER_AGENT,
            clientNameHeader = "1",
            clientVersionHeader = "2.20250312.04.00",
        ) ?: return emptyList()

        return runCatching {
            val root = json.parseToJsonElement(body)
            val collected = mutableListOf<VideoItem>()
            collectVideoRenderersAndTokens(root, collected, mutableListOf(), maxItems = 20)
            collected.distinctBy { it.videoId }.filter { it.videoId != videoId }
        }.getOrDefault(emptyList())
    }
    // endregion

    private fun fetchChannelRss(sub: ChannelSubscription, forceRefresh: Boolean): List<VideoItem> {
        if (!YouTubeUrlParser.isValidChannelId(sub.channelId)) return emptyList()
        val url = "https://www.youtube.com/feeds/videos.xml?channel_id=${sub.channelId}"
        val xml = executeGet(url, forceRefresh = forceRefresh) ?: return emptyList()
        return runCatching { parseRssXml(xml, sub) }.getOrDefault(emptyList())
    }

    private fun fetchOEmbed(videoId: String, forceRefresh: Boolean): VideoDetail? {
        val target = URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", StandardCharsets.UTF_8.name())
        val url = "https://www.youtube.com/oembed?url=$target&format=json"
        val body = executeGet(url, forceRefresh = forceRefresh) ?: return null
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "YouTube Video" }
            val author = obj["author_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val authorUrl = obj["author_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val thumb = obj["thumbnail_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
            VideoDetail(
                video = VideoItem(
                    videoId = videoId,
                    title = title,
                    channelName = author,
                    channelUrl = authorUrl,
                    thumbnail = thumb
                )
            )
        }.getOrNull()
    }

    private fun executeGet(url: String, forceRefresh: Boolean): String? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
        if (forceRefresh) {
            builder.cacheControl(CacheControl.FORCE_NETWORK)
            builder.header("Cache-Control", "no-cache")
            builder.header("Pragma", "no-cache")
        }
        return runCatching {
            httpClient.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()
            }
        }.getOrNull()
    }

    private fun executePostJson(
        url: String,
        jsonBody: String,
        userAgent: String,
        clientNameHeader: String? = null,
        clientVersionHeader: String? = null,
    ): String? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
            .header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
        if (!clientNameHeader.isNullOrBlank()) {
            builder.header("X-YouTube-Client-Name", clientNameHeader)
        }
        if (!clientVersionHeader.isNullOrBlank()) {
            builder.header("X-YouTube-Client-Version", clientVersionHeader)
        }
        return runCatching {
            httpClient.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()
            }
        }.getOrNull()
    }

    internal fun parsePipedSearch(body: String): List<VideoItem> {
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val items = root["items"]?.jsonArray ?: return@runCatching emptyList()
            items.mapNotNull { el ->
                val obj = el.jsonObject
                val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: "stream"
                if (type != "stream") return@mapNotNull null
                val rawUrl = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val videoId = extractVideoIdFromPipedUrl(rawUrl) ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (title.isBlank()) return@mapNotNull null
                val uploaderName = obj["uploaderName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val uploaderUrl = obj["uploaderUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val channelId = uploaderUrl.substringAfter("/channel/", "").substringBefore("?").substringBefore("/")
                val uploaderAvatar = obj["uploaderAvatar"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val thumbnail = obj["thumbnail"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
                val duration = obj["duration"]?.jsonPrimitive?.intOrNull ?: 0
                val views = obj["views"]?.jsonPrimitive?.longOrNull ?: 0L
                val uploadedDate = obj["uploadedDate"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val uploadedMs = obj["uploaded"]?.jsonPrimitive?.longOrNull ?: 0L
                val isShort = obj["isShort"]?.jsonPrimitive?.booleanOrNull ?: (duration in 1..60 && rawUrl.contains("/shorts/"))
                val isLive = duration < 0 || obj["duration"]?.jsonPrimitive?.longOrNull == -1L

                VideoItem(
                    videoId = videoId,
                    title = title,
                    channelName = uploaderName,
                    channelId = channelId,
                    channelUrl = if (uploaderUrl.startsWith("/")) "https://www.youtube.com$uploaderUrl" else uploaderUrl,
                    channelAvatar = uploaderAvatar,
                    thumbnail = thumbnail,
                    durationSec = duration.coerceAtLeast(0),
                    durationLabel = if (isLive) "LIVE" else if (duration > 0) formatTime(duration) else "",
                    views = views.coerceAtLeast(0L),
                    viewsLabel = if (views > 0) "${formatCompactCount(views)} x ditonton" else "",
                    publishedLabel = uploadedDate,
                    publishedAtMs = uploadedMs,
                    isShort = isShort,
                    isLive = isLive
                )
            }
        }.getOrDefault(emptyList())
    }

    internal fun parsePipedStreamDetail(videoId: String, body: String): VideoDetail? {
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (title.isBlank()) return@runCatching null

            val uploader = obj["uploader"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val uploaderUrl = obj["uploaderUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val channelId = uploaderUrl.substringAfter("/channel/", "").substringBefore("?").substringBefore("/")
            val uploaderAvatar = obj["uploaderAvatar"]?.jsonPrimitive?.contentOrNull
            val subCountText = obj["uploaderSubscriberCount"]?.jsonPrimitive?.longOrNull?.let {
                if (it > 0) "${formatCompactCount(it)} subscriber" else null
            }
            val thumbnail = obj["thumbnailUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
            val duration = obj["duration"]?.jsonPrimitive?.intOrNull ?: 0
            val views = obj["views"]?.jsonPrimitive?.longOrNull ?: 0L
            val description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val uploadDate = obj["uploadDate"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val hlsUrl = obj["hls"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val dashUrl = obj["dash"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val isLive = obj["livestream"]?.jsonPrimitive?.booleanOrNull ?: (duration < 0)

            val videoStreams = obj["videoStreams"]?.jsonArray.orEmpty()
            val qualities = videoStreams.mapNotNull { el ->
                val s = el.jsonObject
                val url = s["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val quality = s["quality"]?.jsonPrimitive?.contentOrNull ?: "Auto"
                val mime = s["mimeType"]?.jsonPrimitive?.contentOrNull ?: "video/mp4"
                val width = s["width"]?.jsonPrimitive?.intOrNull ?: 0
                val height = s["height"]?.jsonPrimitive?.intOrNull ?: 0
                val videoOnly = s["videoOnly"]?.jsonPrimitive?.booleanOrNull ?: false
                VideoQualityOption(
                    label = quality,
                    url = url,
                    mimeType = mime,
                    width = width,
                    height = height,
                    isVideoOnly = videoOnly,
                    userAgent = WEB_USER_AGENT
                )
            }

            val audioStreams = obj["audioStreams"]?.jsonArray.orEmpty()
            val audioUrl = audioStreams
                .mapNotNull { el ->
                    val s = el.jsonObject
                    val url = s["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val bitrate = s["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
                    url to bitrate
                }
                .maxByOrNull { it.second }
                ?.first

            val candidates = prioritizeStreamCandidates(
                buildList {
                    qualities.filter { !it.isVideoOnly }.forEach { q ->
                        add(
                            StreamCandidate(
                                url = q.url,
                                userAgent = WEB_USER_AGENT,
                                isHls = false,
                                isDash = false,
                                label = q.label,
                            )
                        )
                    }
                    if (!hlsUrl.isNullOrBlank()) {
                        add(
                            StreamCandidate(
                                url = hlsUrl,
                                userAgent = WEB_USER_AGENT,
                                isHls = true,
                                isDash = false,
                                label = "HLS",
                            )
                        )
                    }
                    if (!audioUrl.isNullOrBlank()) {
                        qualities.filter { it.isVideoOnly }.forEach { q ->
                            add(
                                StreamCandidate(
                                    url = q.url,
                                    userAgent = WEB_USER_AGENT,
                                    audioUrl = audioUrl,
                                    isHls = false,
                                    isDash = false,
                                    label = q.label,
                                )
                            )
                        }
                    }
                    if (!dashUrl.isNullOrBlank()) {
                        add(
                            StreamCandidate(
                                url = dashUrl,
                                userAgent = WEB_USER_AGENT,
                                isHls = false,
                                isDash = true,
                                label = "DASH",
                            )
                        )
                    }
                }
            )

            val bestProgressive = qualities
                .filter { !it.isVideoOnly }
                .maxByOrNull { it.height }
                ?.url
            val streamUrl = candidates.firstOrNull()?.url ?: hlsUrl ?: bestProgressive ?: qualities.firstOrNull()?.url

            val chapters = obj["chapters"]?.jsonArray.orEmpty().mapNotNull { el ->
                val c = el.jsonObject
                val cTitle = c["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val start = c["start"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                VideoChapter(title = cTitle, timeSec = start.coerceAtLeast(0))
            }

            val related = obj["relatedStreams"]?.jsonArray.orEmpty().mapNotNull { el ->
                val r = el.jsonObject
                val rUrl = r["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val rId = extractVideoIdFromPipedUrl(rUrl) ?: return@mapNotNull null
                val rTitle = r["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (rTitle.isBlank()) return@mapNotNull null
                val rDuration = r["duration"]?.jsonPrimitive?.intOrNull ?: 0
                val rViews = r["views"]?.jsonPrimitive?.longOrNull ?: 0L
                VideoItem(
                    videoId = rId,
                    title = rTitle,
                    channelName = r["uploaderName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    thumbnail = r["thumbnail"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        .ifBlank { "https://i.ytimg.com/vi/$rId/hqdefault.jpg" },
                    durationSec = rDuration.coerceAtLeast(0),
                    durationLabel = if (rDuration > 0) formatTime(rDuration) else "",
                    views = rViews.coerceAtLeast(0L),
                    viewsLabel = if (rViews > 0) "${formatCompactCount(rViews)} x ditonton" else "",
                    publishedLabel = r["uploadedDate"]?.jsonPrimitive?.contentOrNull.orEmpty()
                )
            }

            VideoDetail(
                video = VideoItem(
                    videoId = videoId,
                    title = title,
                    channelName = uploader,
                    channelId = channelId,
                    channelUrl = if (uploaderUrl.startsWith("/")) "https://www.youtube.com$uploaderUrl" else uploaderUrl,
                    channelAvatar = uploaderAvatar.orEmpty(),
                    thumbnail = thumbnail,
                    durationSec = duration.coerceAtLeast(0),
                    durationLabel = if (isLive) "LIVE" else if (duration > 0) formatTime(duration) else "",
                    views = views.coerceAtLeast(0L),
                    viewsLabel = if (views > 0) "${formatCompactCount(views)} x ditonton" else "",
                    publishedLabel = uploadDate,
                    description = description,
                    isLive = isLive
                ),
                streamUrl = streamUrl,
                audioUrl = audioUrl,
                hlsUrl = hlsUrl,
                streamUserAgent = WEB_USER_AGENT,
                fallbackStreamUrls = candidates.map { it.url }.distinct().filter { it != streamUrl },
                qualities = qualities,
                chapters = chapters,
                related = related,
                channelAvatar = uploaderAvatar,
                subscriberCount = subCountText,
                streamCandidates = candidates
            )
        }.getOrNull()
    }

    internal fun parsePipedComments(body: String): List<YouTubeComment> {
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            val comments = obj["comments"]?.jsonArray ?: return@runCatching emptyList()
            comments.mapIndexedNotNull { idx, el ->
                val c = el.jsonObject
                val id = c["commentId"]?.jsonPrimitive?.contentOrNull ?: "c_$idx"
                val author = c["author"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val avatar = c["thumbnail"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val text = c["commentText"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (text.isBlank()) return@mapIndexedNotNull null
                val likes = c["likeCount"]?.jsonPrimitive?.longOrNull ?: 0L
                val commentedTime = c["commentedTime"]?.jsonPrimitive?.contentOrNull.orEmpty()
                YouTubeComment(
                    id = id,
                    author = author,
                    authorAvatar = avatar,
                    text = text,
                    likes = likes,
                    likesLabel = if (likes > 0) formatCompactCount(likes) else "",
                    publishedLabel = commentedTime
                )
            }
        }.getOrDefault(emptyList())
    }

    internal fun parseRssXml(xml: String, sub: ChannelSubscription): List<VideoItem> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream(Charsets.UTF_8))
        val entries = doc.getElementsByTagName("entry")
        val items = mutableListOf<VideoItem>()
        for (i in 0 until entries.length) {
            val node = entries.item(i)
            val children = node.childNodes
            var videoId = ""
            var title = ""
            var published = ""
            var author = sub.name
            for (j in 0 until children.length) {
                val child = children.item(j)
                when (child.nodeName) {
                    "yt:videoId" -> videoId = child.textContent.trim()
                    "title" -> title = child.textContent.trim()
                    "published" -> published = child.textContent.trim()
                    "author" -> {
                        val aChildren = child.childNodes
                        for (k in 0 until aChildren.length) {
                            if (aChildren.item(k).nodeName == "name") {
                                author = aChildren.item(k).textContent.trim().ifBlank { sub.name }
                            }
                        }
                    }
                }
            }
            if (YouTubeUrlParser.isValidVideoId(videoId) && title.isNotBlank()) {
                val publishedAtMs = runCatching { Instant.parse(published).toEpochMilli() }.getOrDefault(0L)
                items.add(
                    VideoItem(
                        videoId = videoId,
                        title = title,
                        channelName = author,
                        channelId = sub.channelId,
                        channelUrl = sub.url.ifBlank { "https://www.youtube.com/channel/${sub.channelId}" },
                        channelAvatar = sub.thumbnail,
                        thumbnail = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                        publishedLabel = published.take(10),
                        publishedAtMs = publishedAtMs
                    )
                )
            }
        }
        return items
    }

    internal fun parseYtInitialDataSearch(html: String): List<VideoItem> {
        val marker = "var ytInitialData = "
        val startIdx = html.indexOf(marker)
        if (startIdx == -1) return emptyList()
        val jsonStart = startIdx + marker.length
        val endIdx = html.indexOf(";</script>", jsonStart)
        if (endIdx == -1) return emptyList()
        val rawJson = html.substring(jsonStart, endIdx)

        return runCatching {
            val root = json.parseToJsonElement(rawJson)
            val collected = mutableListOf<VideoItem>()
            collectVideoRenderersAndTokens(root, collected, mutableListOf())
            collected.distinctBy { it.videoId }
        }.getOrDefault(emptyList())
    }

    private fun collectVideoRenderersAndTokens(
        element: JsonElement,
        out: MutableList<VideoItem>,
        tokens: MutableList<String>,
        maxItems: Int = 40,
    ) {
        when (element) {
            is JsonObject -> {
                if (out.size < maxItems) {
                    element["videoRenderer"]?.jsonObject?.let { renderer ->
                        parseVideoRenderer(renderer)?.let { out.add(it) }
                    }
                    element["compactVideoRenderer"]?.jsonObject?.let { renderer ->
                        parseVideoRenderer(renderer)?.let { out.add(it) }
                    }
                }
                element["continuationItemRenderer"]?.jsonObject
                    ?.get("continuationEndpoint")?.jsonObject
                    ?.get("continuationCommand")?.jsonObject
                    ?.get("token")?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?.let { tokens.add(it) }

                for ((_, value) in element) {
                    collectVideoRenderersAndTokens(value, out, tokens, maxItems)
                }
            }
            is JsonArray -> {
                for (item in element) {
                    collectVideoRenderersAndTokens(item, out, tokens, maxItems)
                }
            }
            else -> Unit
        }
    }

    private fun parseVideoRenderer(obj: JsonObject): VideoItem? {
        val videoId = obj["videoId"]?.jsonPrimitive?.contentOrNull ?: return null
        if (!YouTubeUrlParser.isValidVideoId(videoId)) return null
        val title = readTextRuns(obj["title"]?.jsonObject) ?: return null
        val ownerObj = obj["ownerText"]?.jsonObject ?: obj["longBylineText"]?.jsonObject
            ?: obj["shortBylineText"]?.jsonObject
        val channelName = readTextRuns(ownerObj).orEmpty()
        val channelId = ownerObj?.get("runs")?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("navigationEndpoint")?.jsonObject
            ?.get("browseEndpoint")?.jsonObject
            ?.get("browseId")?.jsonPrimitive?.contentOrNull
            .orEmpty()
        val channelAvatar = obj["channelThumbnailSupportedRenderers"]?.jsonObject
            ?.get("channelThumbnailWithLinkRenderer")?.jsonObject
            ?.get("thumbnail")?.jsonObject
            ?.get("thumbnails")?.jsonArray?.lastOrNull()?.jsonObject
            ?.get("url")?.jsonPrimitive?.contentOrNull
            .orEmpty()

        val durationText = obj["lengthText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.contentOrNull
            ?: readTextRuns(obj["lengthText"]?.jsonObject).orEmpty()
        val viewsText = obj["shortViewCountText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.contentOrNull
            ?: obj["viewCountText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.contentOrNull
            ?: readTextRuns(obj["shortViewCountText"]?.jsonObject).orEmpty()
        val publishedText = obj["publishedTimeText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.contentOrNull
            .orEmpty()
        val thumb = obj["thumbnail"]?.jsonObject
            ?.get("thumbnails")?.jsonArray
            ?.lastOrNull()?.jsonObject
            ?.get("url")?.jsonPrimitive?.contentOrNull
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val durationSec = parseDurationLabel(durationText)
        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            channelUrl = if (channelId.isNotBlank()) "https://www.youtube.com/channel/$channelId" else "",
            channelAvatar = channelAvatar,
            thumbnail = thumb,
            durationSec = durationSec,
            durationLabel = durationText,
            viewsLabel = viewsText,
            publishedLabel = publishedText,
            isLive = durationText.equals("LIVE", ignoreCase = true)
        )
    }

    private fun readTextRuns(obj: JsonObject?): String? {
        if (obj == null) return null
        obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { if (it.isNotBlank()) return it }
        val runs = obj["runs"]?.jsonArray ?: return null
        val combined = runs.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.joinToString("")
        return combined.takeIf { it.isNotBlank() }
    }

    private fun parseDurationLabel(label: String): Int {
        if (label.isBlank() || label.equals("LIVE", ignoreCase = true)) return 0
        val parts = label.split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    private fun extractVideoIdFromPipedUrl(rawUrl: String): String? {
        val full = if (rawUrl.startsWith("/")) "https://www.youtube.com$rawUrl" else rawUrl
        return YouTubeUrlParser.extractVideoId(full)
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val VISIONOS_USER_AGENT =
            "com.google.ios.youtube/1.02 (RealityDevice14,1; U; CPU visionOS 2_0 like Mac OS X;)"
        const val IOS_USER_AGENT =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        const val ANDROID_VR_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        const val ANDROID_USER_AGENT =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip"
        const val TVHTML5_SIMPLY_EMBEDDED_PLAYER_USER_AGENT =
            "Mozilla/5.0 (SMART-TV; LINUX; Tizen 7.0) AppleWebKit/537.36 (KHTML, like Gecko) 94.0.4606.31/7.0 TV Safari/537.36"

        const val DEFAULT_CACHE_TTL_MS = 5 * 60 * 1000L

        val DEFAULT_PIPED_MIRRORS = listOf(
            "https://api.piped.private.coffee",
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.nosebs.ru"
        )

        val DEFAULT_INVIDIOUS_MIRRORS = listOf(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://yewtu.be"
        )

        val DEFAULT_COBALT_INSTANCES = listOf(
            "https://cobalt-api.meowing.de",
            "https://cobalt-backend.canine.tools",
            "https://api.cobalt.best"
        )

        private val HOME_REFRESH_SUFFIXES = listOf(
            "terbaru",
            "hari ini",
            "viral",
            "populer",
            "minggu ini",
            "pilihan"
        )

        private val HOME_INFINITE_TOPICS = listOf(
            "2026 terbaru",
            "populer minggu ini",
            "rekomendasi",
            "viral indonesia",
            "vlog terbaru",
            "review terbaik",
            "kompilasi seru",
            "diskusi menarik"
        )

        private val SHORTS_REFRESH_SUFFIXES = listOf(
            "terbaru",
            "viral",
            "lucu",
            "seru",
            "hari ini",
            "menarik"
        )

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }
}
