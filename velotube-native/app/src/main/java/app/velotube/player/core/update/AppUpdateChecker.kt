package app.velotube.player.core.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import app.velotube.player.core.download.DownloadRepository
import app.velotube.player.core.model.AppReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

class AppUpdateChecker(
    private val httpClient: OkHttpClient,
    private val repoSlug: String = DEFAULT_REPO,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun checkLatestRelease(currentVersion: String): AppReleaseInfo =
        withContext(Dispatchers.IO) {
            val url = "https://api.github.com/repos/$repoSlug/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "VeloTube/$currentVersion")
                .get()
                .build()

            httpClient.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    error("Gagal memeriksa pembaruan (HTTP ${res.code})")
                }
                parseReleasePayload(raw, currentVersion)
            }
        }

    fun parseReleasePayload(rawJson: String, currentVersion: String): AppReleaseInfo {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val tagName = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(tagName.isNotBlank()) { "Tag rilis terbaru tidak ditemukan" }

        val cleanVersion = tagName.removePrefix("v").removePrefix("V")
        val assets = obj["assets"]?.jsonArray.orEmpty()
        val apkAsset = assets.firstOrNull { el ->
            el.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                ?.lowercase()?.endsWith(".apk") == true
        }?.jsonObject

        return AppReleaseInfo(
            tagName = tagName,
            version = cleanVersion,
            title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "VeloTube $tagName",
            notes = obj["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull
                ?: "https://github.com/$repoSlug/releases/tag/$tagName",
            apkUrl = apkAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull,
            apkName = apkAsset?.get("name")?.jsonPrimitive?.contentOrNull ?: "VeloTube-$tagName.apk",
            apkSizeBytes = apkAsset?.get("size")?.jsonPrimitive?.longOrNull ?: 0L,
            hasUpdate = compareSemver(cleanVersion, currentVersion) > 0,
        )
    }

    fun downloadApkUpdate(context: Context, release: AppReleaseInfo): String {
        val apkUrl = release.apkUrl ?: error("File APK belum tersedia di rilis ${release.tagName}")
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: error("Android DownloadManager tidak tersedia")
        val filename = DownloadRepository.sanitizeFilename("VeloTube-${release.tagName}", "apk")
        val req = DownloadManager.Request(Uri.parse(apkUrl)).apply {
            setTitle("Update VeloTube ${release.tagName}")
            setDescription("Mengunduh pembaruan APK VeloTube")
            setMimeType("application/vnd.android.package-archive")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverMetered(true)
            setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                "${DownloadRepository.SUBFOLDER}/$filename",
            )
        }
        dm.enqueue(req)
        return "Download/${DownloadRepository.SUBFOLDER}/$filename"
    }

    companion object {
        const val DEFAULT_REPO = "bagasajaya2909-blip/VeloTube"

        fun compareSemver(a: String, b: String): Int {
            fun parse(raw: String): Triple<Int, Int, Int> {
                val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
                val parts = clean.split('.')
                return Triple(
                    parts.getOrNull(0)?.toIntOrNull() ?: 0,
                    parts.getOrNull(1)?.toIntOrNull() ?: 0,
                    parts.getOrNull(2)?.toIntOrNull() ?: 0,
                )
            }
            val (a0, a1, a2) = parse(a)
            val (b0, b1, b2) = parse(b)
            if (a0 != b0) return a0.compareTo(b0)
            if (a1 != b1) return a1.compareTo(b1)
            return a2.compareTo(b2)
        }
    }
}
