package app.velotube.player.core.network

import app.velotube.player.core.model.ChannelSubscription
import app.velotube.player.core.model.SyncedYouTubePlaylist
import app.velotube.player.core.model.UserVideoRating
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.YouTubeComment
import app.velotube.player.core.model.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

enum class YouTubeApiErrorCode {
    UNAUTHORIZED,
    API_NOT_ENABLED,
    QUOTA_EXCEEDED,
    NETWORK,
}

class YouTubeApiException(
    val code: YouTubeApiErrorCode,
    override val message: String,
) : Exception(message)

data class YouTubeAccountSyncPayload(
    val subscriptions: List<ChannelSubscription>,
    val likedVideos: List<VideoItem>,
    val playlists: List<SyncedYouTubePlaylist>,
)

class YouTubeAccountApiClient(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = YT_API_BASE,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fetchAccountData(accessToken: String): YouTubeAccountSyncPayload =
        withContext(Dispatchers.IO) {
            val subscriptions = mutableListOf<ChannelSubscription>()
            val seenChannels = mutableSetOf<String>()
            var subsPageToken: String? = null
            var subsPages = 0
            while (subsPages < 4) {
                val pageParam = subsPageToken?.takeIf { it.isNotBlank() }
                    ?.let { "&pageToken=${enc(it)}" }
                    .orEmpty()
                val subsJson = getJson(
                    "/subscriptions?part=snippet&mine=true&maxResults=50&order=alphabetical$pageParam",
                    accessToken,
                )
                for (ch in parseSubscriptions(subsJson)) {
                    if (seenChannels.add(ch.channelId)) subscriptions.add(ch)
                }
                subsPageToken = subsJson["nextPageToken"]?.jsonPrimitive?.contentOrNull
                subsPages++
                if (subsPageToken.isNullOrBlank()) break
            }

            val rawPlaylists = mutableListOf<JsonObject>()
            var plPageToken: String? = null
            var plPages = 0
            while (plPages < 2) {
                val pageParam = plPageToken?.takeIf { it.isNotBlank() }
                    ?.let { "&pageToken=${enc(it)}" }
                    .orEmpty()
                val plJson = try {
                    getJson("/playlists?part=snippet,contentDetails&mine=true&maxResults=25$pageParam", accessToken)
                } catch (apiErr: YouTubeApiException) {
                    if (apiErr.code == YouTubeApiErrorCode.UNAUTHORIZED ||
                        apiErr.code == YouTubeApiErrorCode.API_NOT_ENABLED
                    ) {
                        throw apiErr
                    }
                    break
                }
                plJson["items"]?.jsonArray?.forEach { rawPlaylists.add(it.jsonObject) }
                plPageToken = plJson["nextPageToken"]?.jsonPrimitive?.contentOrNull
                plPages++
                if (plPageToken.isNullOrBlank()) break
            }

            val likedJson = try {
                getJson("/videos?part=snippet,contentDetails&myRating=like&maxResults=50", accessToken)
            } catch (apiErr: YouTubeApiException) {
                if (apiErr.code == YouTubeApiErrorCode.UNAUTHORIZED ||
                    apiErr.code == YouTubeApiErrorCode.API_NOT_ENABLED
                ) {
                    throw apiErr
                }
                null
            }

            val likedVideos = likedJson?.let { parseLikedVideos(it) }.orEmpty()
            val playlists = mutableListOf<SyncedYouTubePlaylist>()

            if (likedVideos.isNotEmpty()) {
                playlists.add(
                    SyncedYouTubePlaylist(
                        id = "yt-liked-videos",
                        youtubeId = "LL",
                        name = "Disukai (YouTube)",
                        items = likedVideos,
                    ),
                )
            }

            for (obj in rawPlaylists) {
                val plId = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val title = obj["snippet"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (plId.isBlank() || title.isBlank()) continue
                val items = runCatching {
                    val itemsJson = getJson(
                        "/playlistItems?part=snippet&playlistId=${enc(plId)}&maxResults=50",
                        accessToken,
                    )
                    parsePlaylistItems(itemsJson)
                }.getOrDefault(emptyList())

                playlists.add(
                    SyncedYouTubePlaylist(
                        id = "yt-$plId",
                        youtubeId = plId,
                        name = title.take(60),
                        items = items,
                    ),
                )
            }

            YouTubeAccountSyncPayload(
                subscriptions = subscriptions,
                likedVideos = likedVideos,
                playlists = playlists,
            )
        }

    suspend fun getVideoRating(accessToken: String, videoId: String): UserVideoRating =
        withContext(Dispatchers.IO) {
            val res = getJson("/videos/getRating?id=${enc(videoId)}", accessToken)
            val rating = res["items"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("rating")?.jsonPrimitive?.contentOrNull
            when (rating) {
                "like" -> UserVideoRating.LIKE
                "dislike" -> UserVideoRating.DISLIKE
                else -> UserVideoRating.NONE
            }
        }

    suspend fun rateVideo(accessToken: String, videoId: String, rating: UserVideoRating) =
        withContext(Dispatchers.IO) {
            val ratingParam = when (rating) {
                UserVideoRating.LIKE -> "like"
                UserVideoRating.DISLIKE -> "dislike"
                UserVideoRating.NONE -> "none"
            }
            sendMutation(
                path = "/videos/rate?id=${enc(videoId)}&rating=$ratingParam",
                accessToken = accessToken,
                method = "POST",
                body = null,
            )
        }

    suspend fun postComment(accessToken: String, videoId: String, text: String): YouTubeComment =
        withContext(Dispatchers.IO) {
            val clean = text.trim().take(1000)
            require(clean.isNotBlank()) { "Komentar tidak boleh kosong" }
            val payload = buildJsonObject {
                put(
                    "snippet",
                    buildJsonObject {
                        put("videoId", videoId)
                        put(
                            "topLevelComment",
                            buildJsonObject {
                                put(
                                    "snippet",
                                    buildJsonObject {
                                        put("textOriginal", clean)
                                    },
                                )
                            },
                        )
                    },
                )
            }
            val res = sendMutation("/commentThreads?part=snippet", accessToken, "POST", payload)
            val topSnip = res?.get("snippet")?.jsonObject
                ?.get("topLevelComment")?.jsonObject
                ?.get("snippet")?.jsonObject
            YouTubeComment(
                id = res?.get("id")?.jsonPrimitive?.contentOrNull ?: "yt-c-${System.currentTimeMillis()}",
                author = topSnip?.get("authorDisplayName")?.jsonPrimitive?.contentOrNull ?: "Anda",
                authorAvatar = topSnip?.get("authorProfileImageUrl")?.jsonPrimitive?.contentOrNull.orEmpty(),
                text = topSnip?.get("textOriginal")?.jsonPrimitive?.contentOrNull ?: clean,
                publishedLabel = "Baru saja",
                likes = topSnip?.get("likeCount")?.jsonPrimitive?.intOrNull?.toLong() ?: 0L,
            )
        }

    suspend fun replyComment(accessToken: String, parentId: String, text: String): YouTubeComment =
        withContext(Dispatchers.IO) {
            val clean = text.trim().take(1000)
            require(clean.isNotBlank() && parentId.isNotBlank()) { "Balasan tidak boleh kosong" }
            val payload = buildJsonObject {
                put(
                    "snippet",
                    buildJsonObject {
                        put("parentId", parentId.trim())
                        put("textOriginal", clean)
                    },
                )
            }
            val res = sendMutation("/comments?part=snippet", accessToken, "POST", payload)
            val snip = res?.get("snippet")?.jsonObject
            YouTubeComment(
                id = res?.get("id")?.jsonPrimitive?.contentOrNull ?: "yt-r-${System.currentTimeMillis()}",
                author = snip?.get("authorDisplayName")?.jsonPrimitive?.contentOrNull ?: "Anda",
                authorAvatar = snip?.get("authorProfileImageUrl")?.jsonPrimitive?.contentOrNull.orEmpty(),
                text = snip?.get("textOriginal")?.jsonPrimitive?.contentOrNull ?: clean,
                publishedLabel = "Baru saja",
                likes = snip?.get("likeCount")?.jsonPrimitive?.intOrNull?.toLong() ?: 0L,
            )
        }

    suspend fun subscribeChannel(accessToken: String, channelId: String) =
        withContext(Dispatchers.IO) {
            if (!UC_CHANNEL_REGEX.matches(channelId)) return@withContext
            val payload = buildJsonObject {
                put(
                    "snippet",
                    buildJsonObject {
                        put(
                            "resourceId",
                            buildJsonObject {
                                put("kind", "youtube#channel")
                                put("channelId", channelId)
                            },
                        )
                    },
                )
            }
            sendMutation("/subscriptions?part=snippet", accessToken, "POST", payload)
        }

    suspend fun unsubscribeChannel(accessToken: String, channelId: String) =
        withContext(Dispatchers.IO) {
            if (!UC_CHANNEL_REGEX.matches(channelId)) return@withContext
            val list = getJson(
                "/subscriptions?part=id&mine=true&forChannelId=${enc(channelId)}",
                accessToken,
            )
            val subId = list["items"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                ?: return@withContext
            sendMutation("/subscriptions?id=${enc(subId)}", accessToken, "DELETE", null)
        }

    suspend fun addVideoToPlaylist(accessToken: String, youtubePlaylistId: String, videoId: String) =
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject {
                put(
                    "snippet",
                    buildJsonObject {
                        put("playlistId", youtubePlaylistId)
                        put(
                            "resourceId",
                            buildJsonObject {
                                put("kind", "youtube#video")
                                put("videoId", videoId)
                            },
                        )
                    },
                )
            }
            sendMutation("/playlistItems?part=snippet", accessToken, "POST", payload)
        }

    suspend fun removeVideoFromPlaylist(accessToken: String, youtubePlaylistId: String, videoId: String) =
        withContext(Dispatchers.IO) {
            val list = getJson(
                "/playlistItems?part=id&playlistId=${enc(youtubePlaylistId)}&videoId=${enc(videoId)}&maxResults=1",
                accessToken,
            )
            val itemId = list["items"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                ?: return@withContext
            sendMutation("/playlistItems?id=${enc(itemId)}", accessToken, "DELETE", null)
        }

    private fun parseSubscriptions(root: JsonObject): List<ChannelSubscription> {
        val result = mutableListOf<ChannelSubscription>()
        val seen = mutableSetOf<String>()
        val items = root["items"] as? JsonArray ?: return result
        for (el in items) {
            val snip = el.jsonObject["snippet"]?.jsonObject ?: continue
            val chId = snip["resourceId"]?.jsonObject?.get("channelId")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val title = snip["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (chId.isBlank() || title.isBlank() || !seen.add(chId)) continue
            result.add(
                ChannelSubscription(
                    channelId = chId,
                    name = title.take(80),
                    url = "https://www.youtube.com/channel/$chId",
                    thumbnail = pickThumbnail(snip["thumbnails"]?.jsonObject),
                ),
            )
        }
        return result
    }

    private fun parseLikedVideos(root: JsonObject): List<VideoItem> {
        val result = mutableListOf<VideoItem>()
        val items = root["items"] as? JsonArray ?: return result
        for (el in items) {
            val obj = el.jsonObject
            val videoId = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val snip = obj["snippet"]?.jsonObject ?: continue
            val title = snip["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (videoId.isBlank() || title.isBlank() || title == "Deleted video" || title == "Private video") continue
            val iso = obj["contentDetails"]?.jsonObject?.get("duration")?.jsonPrimitive?.contentOrNull
            val durSec = parseIsoDurationToSeconds(iso)
            result.add(
                VideoItem(
                    videoId = videoId,
                    title = title.take(140),
                    channelName = snip["channelTitle"]?.jsonPrimitive?.contentOrNull?.take(80) ?: "YouTube",
                    channelId = snip["channelId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    thumbnail = pickThumbnail(snip["thumbnails"]?.jsonObject, videoId),
                    durationSec = durSec,
                    durationLabel = if (durSec > 0) formatTime(durSec) else "",
                ),
            )
        }
        return result
    }

    private fun parsePlaylistItems(root: JsonObject): List<VideoItem> {
        val result = mutableListOf<VideoItem>()
        val seen = mutableSetOf<String>()
        val items = root["items"] as? JsonArray ?: return result
        for (el in items) {
            val snip = el.jsonObject["snippet"]?.jsonObject ?: continue
            val videoId = snip["resourceId"]?.jsonObject?.get("videoId")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val title = snip["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (videoId.isBlank() || title.isBlank() || title == "Deleted video" || title == "Private video" || !seen.add(videoId)) {
                continue
            }
            val owner = snip["videoOwnerChannelTitle"]?.jsonPrimitive?.contentOrNull
                ?: snip["channelTitle"]?.jsonPrimitive?.contentOrNull
                ?: "YouTube"
            result.add(
                VideoItem(
                    videoId = videoId,
                    title = title.take(140),
                    channelName = owner.take(80),
                    channelId = snip["videoOwnerChannelId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    thumbnail = pickThumbnail(snip["thumbnails"]?.jsonObject, videoId),
                ),
            )
        }
        return result
    }

    private fun pickThumbnail(thumbs: JsonObject?, videoId: String? = null): String {
        val candidates = listOf("medium", "high", "standard", "default")
        for (key in candidates) {
            val url = thumbs?.get(key)?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
            if (!url.isNullOrBlank()) return url
        }
        return if (!videoId.isNullOrBlank()) "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" else ""
    }

    private fun getJson(path: String, accessToken: String): JsonObject {
        val req = Request.Builder()
            .url("$baseUrl$path")
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        httpClient.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw mapHttpError(res.code, raw)
            }
            return if (raw.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(raw).jsonObject
        }
    }

    private fun sendMutation(
        path: String,
        accessToken: String,
        method: String,
        body: JsonObject?,
    ): JsonObject? {
        val reqBody = when {
            body != null -> body.toString().toRequestBody(JSON_MEDIA_TYPE)
            method == "POST" -> "".toRequestBody(JSON_MEDIA_TYPE)
            else -> null
        }
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
        when (method) {
            "POST" -> builder.post(reqBody!!)
            "DELETE" -> builder.delete(reqBody)
            else -> builder.method(method, reqBody)
        }

        httpClient.newCall(builder.build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                if (raw.contains("subscriptionDuplicate", ignoreCase = true)) {
                    return null
                }
                throw mapHttpError(res.code, raw)
            }
            if (res.code == 204 || raw.isBlank()) return null
            return runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        }
    }

    private fun mapHttpError(code: Int, rawBody: String): YouTubeApiException {
        val lower = rawBody.lowercase()
        val parsedMsg = runCatching {
            json.parseToJsonElement(rawBody).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        }.getOrNull()

        return when {
            code == 401 || lower.contains("invalidcredentials") || lower.contains("autherror") ->
                YouTubeApiException(
                    YouTubeApiErrorCode.UNAUTHORIZED,
                    "Sesi izin YouTube habis · tekan lagi untuk otorisasi ulang",
                )
            lower.contains("quotaexceeded") ->
                YouTubeApiException(YouTubeApiErrorCode.QUOTA_EXCEEDED, "Kuota YouTube API harian penuh")
            code == 403 && (lower.contains("accessnotconfigured") || lower.contains("disabled") || lower.contains("insufficientpermissions")) ->
                YouTubeApiException(
                    YouTubeApiErrorCode.API_NOT_ENABLED,
                    "Aktifkan YouTube Data API v3 di proyek Firebase velotube-d9af7",
                )
            else ->
                YouTubeApiException(
                    YouTubeApiErrorCode.NETWORK,
                    parsedMsg?.take(90) ?: "Permintaan YouTube gagal (HTTP $code)",
                )
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        const val YT_API_BASE = "https://www.googleapis.com/youtube/v3"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val UC_CHANNEL_REGEX = Regex("^UC[a-zA-Z0-9_-]{22}$")
        private val ISO_DURATION_REGEX = Regex("^PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$")

        fun parseIsoDurationToSeconds(iso: String?): Int {
            if (iso.isNullOrBlank()) return 0
            val match = ISO_DURATION_REGEX.matchEntire(iso.trim()) ?: return 0
            val h = match.groupValues[1].toIntOrNull() ?: 0
            val m = match.groupValues[2].toIntOrNull() ?: 0
            val s = match.groupValues[3].toIntOrNull() ?: 0
            return h * 3600 + m * 60 + s
        }
    }
}
