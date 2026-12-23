package app.velotube.player.core.network

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object YouTubeUrlParser {

    private val ALLOWED_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "youtu.be",
        "www.youtu.be"
    )

    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val CHANNEL_ID_REGEX = Regex("^UC[A-Za-z0-9_-]{22}$")

    fun isValidVideoId(id: String?): Boolean {
        if (id.isNullOrBlank()) return false
        return VIDEO_ID_REGEX.matches(id)
    }

    fun isValidChannelId(id: String?): Boolean {
        if (id.isNullOrBlank()) return false
        return CHANNEL_ID_REGEX.matches(id)
    }

    fun isAllowedYouTubeUrl(rawUrl: String): Boolean {
        val uri = parseSafeUri(rawUrl) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        return host in ALLOWED_HOSTS
    }

    fun extractVideoId(rawUrlOrId: String): String? {
        val trimmed = rawUrlOrId.trim()
        if (trimmed.isEmpty()) return null

        // Allow bare 11-char video ID
        if (isValidVideoId(trimmed)) return trimmed

        val uri = parseSafeUri(trimmed) ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in ALLOWED_HOSTS) return null

        val path = uri.rawPath.orEmpty().trim('/')
        val segments = if (path.isEmpty()) emptyList() else path.split('/')

        if (host == "youtu.be" || host == "www.youtu.be") {
            val candidate = segments.firstOrNull()
            return candidate?.takeIf { isValidVideoId(it) }
        }

        // Standard watch?v=VIDEO_ID
        val vParam = getQueryParam(uri.rawQuery, "v")
        if (isValidVideoId(vParam)) return vParam

        // Path-based formats: /shorts/{id}, /embed/{id}, /live/{id}, /v/{id}
        if (segments.size >= 2) {
            val prefix = segments[0].lowercase()
            if (prefix == "shorts" || prefix == "embed" || prefix == "live" || prefix == "v") {
                val candidate = segments[1]
                if (isValidVideoId(candidate)) return candidate
            }
        }

        return null
    }

    fun extractChannelId(rawUrlOrId: String): String? {
        val trimmed = rawUrlOrId.trim()
        if (trimmed.isEmpty()) return null

        if (isValidChannelId(trimmed)) return trimmed

        val uri = parseSafeUri(trimmed) ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in ALLOWED_HOSTS) return null

        val path = uri.rawPath.orEmpty().trim('/')
        val segments = if (path.isEmpty()) emptyList() else path.split('/')
        if (segments.size >= 2 && segments[0].lowercase() == "channel") {
            val candidate = segments[1]
            if (isValidChannelId(candidate)) return candidate
        }

        return null
    }

    private fun parseSafeUri(raw: String): URI? {
        return runCatching { URI(raw) }.getOrNull()
    }

    private fun getQueryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        val pairs = rawQuery.split('&')
        for (pair in pairs) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
            if (k == key) {
                return URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
            }
        }
        return null
    }
}
