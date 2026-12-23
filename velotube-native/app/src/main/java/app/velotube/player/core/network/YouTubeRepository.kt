package app.velotube.player.core.network

import app.velotube.player.core.model.ChannelSubscription
import app.velotube.player.core.model.HomeCategory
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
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
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val random: Random = Random.Default
) {
    private data class CacheEntry<T>(
        val value: T,
        val savedAtMs: Long
    )

    private val listCache = ConcurrentHashMap<String, CacheEntry<List<VideoItem>>>()
    private val detailCache = ConcurrentHashMap<String, CacheEntry<VideoDetail>>()
    private val commentsCache = ConcurrentHashMap<String, CacheEntry<List<YouTubeComment>>>()

    private val homeRotationCounter = AtomicInteger(0)
    private val shortsRotationCounter = AtomicInteger(0)

    suspend fun getHomeFeed(
        category: HomeCategory = HomeCategory.ALL,
        topic: String = "trending indonesia",
        forceRefresh: Boolean = false
    ): List<VideoItem> = withContext(Dispatchers.IO) {
        val normalizedTopic = topic.trim().ifEmpty { "trending indonesia" }
        val cacheKey = "home:${category.id}:$normalizedTopic"
        if (forceRefresh) {
            listCache.remove(cacheKey)
        } else {
            getCached(listCache, cacheKey)?.let { return@withContext it }
        }

        val baseQuery = when (category) {
            HomeCategory.ALL -> normalizedTopic
            HomeCategory.TRENDING -> "trending indonesia hari ini"
            HomeCategory.MUSIC -> "musik indonesia terbaru"
            HomeCategory.GAMING -> "gaming indonesia terbaru"
            HomeCategory.LIVE -> "live streaming indonesia"
            HomeCategory.PODCAST -> "podcast indonesia"
            HomeCategory.TECH -> "teknologi review indonesia"
            HomeCategory.NEWS -> "berita terkini indonesia"
        }

        val query = if (forceRefresh) {
            val suffix = HOME_REFRESH_SUFFIXES[
                Math.floorMod(homeRotationCounter.getAndIncrement(), HOME_REFRESH_SUFFIXES.size)
            ]
            "$baseQuery $suffix".trim()
        } else {
            baseQuery
        }

        val rawItems = fetchSearchItems(query = query, forceRefresh = forceRefresh)
        val filtered = rawItems.distinctBy { it.videoId }
        val result = if (forceRefresh && filtered.size > 1) {
            filtered.shuffled(random)
        } else {
            filtered
        }

        if (result.isNotEmpty()) {
            listCache[cacheKey] = CacheEntry(result, System.currentTimeMillis())
        }
        result
    }

    suspend fun search(
        query: String,
        forceRefresh: Boolean = false
    ): List<VideoItem> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return@withContext emptyList()

        val cacheKey = "search:${cleanQuery.lowercase()}"
        if (forceRefresh) {
            listCache.remove(cacheKey)
        } else {
            getCached(listCache, cacheKey)?.let { return@withContext it }
        }

        val items = fetchSearchItems(query = cleanQuery, forceRefresh = forceRefresh)
            .distinctBy { it.videoId }

        val result = if (forceRefresh && items.size > 1) {
            // Keep top 2 relevant matches steady, gently shuffle the rest
            val head = items.take(2)
            val tail = items.drop(2).shuffled(random)
            head + tail
        } else {
            items
        }

        if (result.isNotEmpty()) {
            listCache[cacheKey] = CacheEntry(result, System.currentTimeMillis())
        }
        result
    }

    suspend fun getShortsFeed(
        topic: String = "shorts indonesia",
        forceRefresh: Boolean = false
    ): List<VideoItem> = withContext(Dispatchers.IO) {
        val cleanTopic = topic.trim().ifEmpty { "shorts indonesia" }
        val cacheKey = "shorts:${cleanTopic.lowercase()}"
        if (forceRefresh) {
            listCache.remove(cacheKey)
        } else {
            getCached(listCache, cacheKey)?.let { return@withContext it }
        }

        val query = if (forceRefresh) {
            val suffix = SHORTS_REFRESH_SUFFIXES[
                Math.floorMod(shortsRotationCounter.getAndIncrement(), SHORTS_REFRESH_SUFFIXES.size)
            ]
            "$cleanTopic $suffix".trim()
        } else {
            cleanTopic
        }

        val raw = fetchSearchItems(query = query, forceRefresh = forceRefresh)
            .distinctBy { it.videoId }
            .map { item ->
                if (item.durationSec in 1..90) item.copy(isShort = true) else item
            }

        val shortsPreferred = raw.filter { it.isShort || it.durationSec == 0 }
        val finalBase = if (shortsPreferred.isNotEmpty()) shortsPreferred else raw
        val result = if (forceRefresh && finalBase.size > 1) {
            finalBase.shuffled(random)
        } else {
            finalBase
        }

        if (result.isNotEmpty()) {
            listCache[cacheKey] = CacheEntry(result, System.currentTimeMillis())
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

        val allItems = subscriptions.take(20).map { sub ->
            async {
                fetchChannelRss(sub, forceRefresh = forceRefresh)
            }
        }.awaitAll().flatten()

        // Never shuffle subscriptions feed; keep strict reverse-chronological order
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

        // Try Piped mirrors first for playable streams, qualities, chapters, related
        for (mirror in pipedMirrors) {
            val url = "${mirror.trimEnd('/')}/streams/$cleanId"
            val body = executeGet(url, forceRefresh = forceRefresh) ?: continue
            val parsed = parsePipedStreamDetail(cleanId, body)
            if (parsed != null) {
                detailCache[cacheKey] = CacheEntry(parsed, System.currentTimeMillis())
                return@withContext parsed
            }
        }

        // Fallback to oEmbed metadata when mirrors are unavailable
        val oembed = fetchOEmbed(cleanId, forceRefresh = forceRefresh)
        if (oembed != null) {
            detailCache[cacheKey] = CacheEntry(oembed, System.currentTimeMillis())
            return@withContext oembed
        }

        null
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

    private fun fetchSearchItems(query: String, forceRefresh: Boolean): List<VideoItem> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())

        // 1) Try Piped mirrors
        for (mirror in pipedMirrors) {
            val url = "${mirror.trimEnd('/')}/search?q=$encoded&filter=videos"
            val body = executeGet(url, forceRefresh = forceRefresh) ?: continue
            val items = parsePipedSearch(body)
            if (items.isNotEmpty()) return items
        }

        // 2) Fallback: YouTube HTML ytInitialData search
        val htmlUrl = "https://www.youtube.com/results?search_query=$encoded"
        val html = executeGet(htmlUrl, forceRefresh = forceRefresh) ?: return emptyList()
        return parseYtInitialDataSearch(html)
    }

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
            val title = obj["title"]?.jsonPrimitive?.content.orEmpty().ifBlank { "YouTube Video" }
            val author = obj["author_name"]?.jsonPrimitive?.content.orEmpty()
            val authorUrl = obj["author_url"]?.jsonPrimitive?.content.orEmpty()
            val thumb = obj["thumbnail_url"]?.jsonPrimitive?.content.orEmpty()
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
            .header("User-Agent", USER_AGENT)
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

    internal fun parsePipedSearch(body: String): List<VideoItem> {
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val items = root["items"]?.jsonArray ?: return@runCatching emptyList()
            items.mapNotNull { el ->
                val obj = el.jsonObject
                val type = obj["type"]?.jsonPrimitive?.content ?: "stream"
                if (type != "stream") return@mapNotNull null
                val rawUrl = obj["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val videoId = extractVideoIdFromPipedUrl(rawUrl) ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.content.orEmpty()
                if (title.isBlank()) return@mapNotNull null
                val uploaderName = obj["uploaderName"]?.jsonPrimitive?.content.orEmpty()
                val uploaderUrl = obj["uploaderUrl"]?.jsonPrimitive?.content.orEmpty()
                val channelId = uploaderUrl.substringAfter("/channel/", "").substringBefore("?").substringBefore("/")
                val uploaderAvatar = obj["uploaderAvatar"]?.jsonPrimitive?.content.orEmpty()
                val thumbnail = obj["thumbnail"]?.jsonPrimitive?.content.orEmpty()
                    .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
                val duration = obj["duration"]?.jsonPrimitive?.intOrNull ?: 0
                val views = obj["views"]?.jsonPrimitive?.longOrNull ?: 0L
                val uploadedDate = obj["uploadedDate"]?.jsonPrimitive?.content.orEmpty()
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
            val title = obj["title"]?.jsonPrimitive?.content.orEmpty()
            if (title.isBlank()) return@runCatching null

            val uploader = obj["uploader"]?.jsonPrimitive?.content.orEmpty()
            val uploaderUrl = obj["uploaderUrl"]?.jsonPrimitive?.content.orEmpty()
            val channelId = uploaderUrl.substringAfter("/channel/", "").substringBefore("?").substringBefore("/")
            val uploaderAvatar = obj["uploaderAvatar"]?.jsonPrimitive?.content
            val subCountText = obj["uploaderSubscriberCount"]?.jsonPrimitive?.longOrNull?.let {
                if (it > 0) "${formatCompactCount(it)} subscriber" else null
            }
            val thumbnail = obj["thumbnailUrl"]?.jsonPrimitive?.content.orEmpty()
                .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
            val duration = obj["duration"]?.jsonPrimitive?.intOrNull ?: 0
            val views = obj["views"]?.jsonPrimitive?.longOrNull ?: 0L
            val description = obj["description"]?.jsonPrimitive?.content.orEmpty()
            val uploadDate = obj["uploadDate"]?.jsonPrimitive?.content.orEmpty()
            val hlsUrl = obj["hls"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            val isLive = obj["livestream"]?.jsonPrimitive?.booleanOrNull ?: (duration < 0)

            val videoStreams = obj["videoStreams"]?.jsonArray.orEmpty()
            val qualities = videoStreams.mapNotNull { el ->
                val s = el.jsonObject
                val url = s["url"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val quality = s["quality"]?.jsonPrimitive?.content ?: "Auto"
                val mime = s["mimeType"]?.jsonPrimitive?.content ?: "video/mp4"
                val width = s["width"]?.jsonPrimitive?.intOrNull ?: 0
                val height = s["height"]?.jsonPrimitive?.intOrNull ?: 0
                val videoOnly = s["videoOnly"]?.jsonPrimitive?.booleanOrNull ?: false
                VideoQualityOption(
                    label = quality,
                    url = url,
                    mimeType = mime,
                    width = width,
                    height = height,
                    isVideoOnly = videoOnly
                )
            }

            val audioStreams = obj["audioStreams"]?.jsonArray.orEmpty()
            val audioUrl = audioStreams
                .mapNotNull { el ->
                    val s = el.jsonObject
                    val url = s["url"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val bitrate = s["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
                    url to bitrate
                }
                .maxByOrNull { it.second }
                ?.first

            val bestProgressive = qualities
                .filter { !it.isVideoOnly }
                .maxByOrNull { it.height }
                ?.url
            val streamUrl = hlsUrl ?: bestProgressive ?: qualities.firstOrNull()?.url

            val chapters = obj["chapters"]?.jsonArray.orEmpty().mapNotNull { el ->
                val c = el.jsonObject
                val cTitle = c["title"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val start = c["start"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                VideoChapter(title = cTitle, timeSec = start.coerceAtLeast(0))
            }

            val related = obj["relatedStreams"]?.jsonArray.orEmpty().mapNotNull { el ->
                val r = el.jsonObject
                val rUrl = r["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val rId = extractVideoIdFromPipedUrl(rUrl) ?: return@mapNotNull null
                val rTitle = r["title"]?.jsonPrimitive?.content.orEmpty()
                if (rTitle.isBlank()) return@mapNotNull null
                val rDuration = r["duration"]?.jsonPrimitive?.intOrNull ?: 0
                val rViews = r["views"]?.jsonPrimitive?.longOrNull ?: 0L
                VideoItem(
                    videoId = rId,
                    title = rTitle,
                    channelName = r["uploaderName"]?.jsonPrimitive?.content.orEmpty(),
                    thumbnail = r["thumbnail"]?.jsonPrimitive?.content.orEmpty()
                        .ifBlank { "https://i.ytimg.com/vi/$rId/hqdefault.jpg" },
                    durationSec = rDuration.coerceAtLeast(0),
                    durationLabel = if (rDuration > 0) formatTime(rDuration) else "",
                    views = rViews.coerceAtLeast(0L),
                    viewsLabel = if (rViews > 0) "${formatCompactCount(rViews)} x ditonton" else "",
                    publishedLabel = r["uploadedDate"]?.jsonPrimitive?.content.orEmpty()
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
                qualities = qualities,
                chapters = chapters,
                related = related,
                channelAvatar = uploaderAvatar,
                subscriberCount = subCountText
            )
        }.getOrNull()
    }

    internal fun parsePipedComments(body: String): List<YouTubeComment> {
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            val comments = obj["comments"]?.jsonArray ?: return@runCatching emptyList()
            comments.mapIndexedNotNull { idx, el ->
                val c = el.jsonObject
                val id = c["commentId"]?.jsonPrimitive?.content ?: "c_$idx"
                val author = c["author"]?.jsonPrimitive?.content.orEmpty()
                val avatar = c["thumbnail"]?.jsonPrimitive?.content.orEmpty()
                val text = c["commentText"]?.jsonPrimitive?.content.orEmpty()
                if (text.isBlank()) return@mapIndexedNotNull null
                val likes = c["likeCount"]?.jsonPrimitive?.longOrNull ?: 0L
                val commentedTime = c["commentedTime"]?.jsonPrimitive?.content.orEmpty()
                YouTubeComment(
                    id = id,
                    author = author,
                    authorAvatar = avatar,
                    text = text,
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
            collectVideoRenderers(root, collected)
            collected.distinctBy { it.videoId }
        }.getOrDefault(emptyList())
    }

    private fun collectVideoRenderers(element: JsonElement, out: MutableList<VideoItem>) {
        if (out.size >= 40) return
        when (element) {
            is JsonObject -> {
                val renderer = element["videoRenderer"]?.jsonObject
                if (renderer != null) {
                    parseVideoRenderer(renderer)?.let { out.add(it) }
                }
                for ((_, value) in element) {
                    collectVideoRenderers(value, out)
                }
            }
            is JsonArray -> {
                for (item in element) {
                    collectVideoRenderers(item, out)
                }
            }
            else -> Unit
        }
    }

    private fun parseVideoRenderer(obj: JsonObject): VideoItem? {
        val videoId = obj["videoId"]?.jsonPrimitive?.content ?: return null
        if (!YouTubeUrlParser.isValidVideoId(videoId)) return null
        val title = readTextRuns(obj["title"]?.jsonObject) ?: return null
        val channelName = readTextRuns(obj["ownerText"]?.jsonObject)
            ?: readTextRuns(obj["longBylineText"]?.jsonObject)
            .orEmpty()
        val durationText = obj["lengthText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.content.orEmpty()
        val viewsText = obj["shortViewCountText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.content
            ?: obj["viewCountText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.content
            .orEmpty()
        val publishedText = obj["publishedTimeText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.content.orEmpty()
        val thumb = obj["thumbnail"]?.jsonObject
            ?.get("thumbnails")?.jsonArray
            ?.lastOrNull()?.jsonObject
            ?.get("url")?.jsonPrimitive?.content
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val durationSec = parseDurationLabel(durationText)
        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = channelName,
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
        obj["simpleText"]?.jsonPrimitive?.content?.let { if (it.isNotBlank()) return it }
        val runs = obj["runs"]?.jsonArray ?: return null
        val combined = runs.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("")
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
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
        const val DEFAULT_CACHE_TTL_MS = 5 * 60 * 1000L

        val DEFAULT_PIPED_MIRRORS = listOf(
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
            "https://api.piped.private.coffee",
            "https://pipedapi.nosebs.ru"
        )

        private val HOME_REFRESH_SUFFIXES = listOf(
            "terbaru",
            "hari ini",
            "viral",
            "populer",
            "minggu ini",
            "pilihan"
        )

        private val SHORTS_REFRESH_SUFFIXES = listOf(
            "terbaru",
            "viral",
            "lucu",
            "seru",
            "hari ini"
        )

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
