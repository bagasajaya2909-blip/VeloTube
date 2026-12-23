package app.velotube.player.core.download

import android.app.DownloadManager
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import app.velotube.player.core.database.OfflineDownloadDao
import app.velotube.player.core.database.OfflineDownloadEntity
import app.velotube.player.core.database.toModel
import app.velotube.player.core.model.OfflineDownloadItem
import app.velotube.player.core.model.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class EnqueuedDownloadResult(
    val downloadId: Long,
    val filename: String,
    val savedPath: String,
)

class DownloadRepository(
    context: Context,
    private val offlineDownloadDao: OfflineDownloadDao,
) {
    private val appContext = context.applicationContext

    suspend fun enqueueMediaDownload(
        video: VideoItem,
        url: String,
        formatLabel: String,
        ext: String,
        mimeType: String,
        wifiOnly: Boolean = false,
    ): EnqueuedDownloadResult = withContext(Dispatchers.IO) {
        require(url.startsWith("https://") || url.startsWith("http://")) {
            "Tautan unduhan tidak valid"
        }
        val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: error("Android DownloadManager tidak tersedia")

        val safeName = sanitizeFilename(video.title, ext)
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle("${video.title.take(64)} ($formatLabel)")
            setDescription("Mengunduh lewat VeloTube")
            setMimeType(mimeType)
            addRequestHeader("User-Agent", DEFAULT_UA)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverMetered(!wifiOnly)
            setAllowedOverRoaming(!wifiOnly)
            setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                "$SUBFOLDER/$safeName",
            )
        }

        val downloadId = dm.enqueue(request)
        val savedPath = "Download/$SUBFOLDER/$safeName"

        offlineDownloadDao.upsert(
            OfflineDownloadEntity(
                id = "dl-${safeName.lowercase(Locale.ROOT)}",
                videoId = video.videoId,
                title = video.title.take(140),
                channelName = video.channelName.take(80),
                thumbnail = video.thumbnail,
                format = formatLabel,
                contentUri = savedPath,
                sizeBytes = 0L,
                savedAtMs = System.currentTimeMillis(),
            ),
        )

        EnqueuedDownloadResult(
            downloadId = downloadId,
            filename = safeName,
            savedPath = savedPath,
        )
    }

    suspend fun syncAndListDownloads(): List<OfflineDownloadItem> = withContext(Dispatchers.IO) {
        val existingByName = offlineDownloadDao.observeDownloads().first()
            .associateBy { extractFileName(it.contentUri).lowercase(Locale.ROOT) }

        val scanned = scanDeviceDownloads()
        val results = mutableListOf<OfflineDownloadItem>()
        val seenNames = mutableSetOf<String>()

        for (file in scanned) {
            val lower = file.filename.lowercase(Locale.ROOT)
            seenNames.add(lower)
            val meta = existingByName[lower]
            val item = OfflineDownloadItem(
                id = file.id,
                videoId = meta?.videoId ?: "offline-${file.id}",
                title = meta?.title?.takeIf { it.isNotBlank() } ?: stripExtension(file.filename),
                channelName = meta?.channelName?.takeIf { it.isNotBlank() } ?: file.filename,
                thumbnail = meta?.thumbnail.orEmpty(),
                format = meta?.format?.takeIf { it.isNotBlank() } ?: file.ext.uppercase(Locale.ROOT),
                contentUri = file.contentUri,
                sizeBytes = file.sizeBytes,
                savedAtMs = file.dateModifiedMs,
            )
            results.add(item)
            offlineDownloadDao.upsert(
                OfflineDownloadEntity(
                    id = item.id,
                    videoId = item.videoId,
                    title = item.title,
                    channelName = item.channelName,
                    thumbnail = item.thumbnail,
                    format = item.format,
                    contentUri = item.contentUri,
                    sizeBytes = item.sizeBytes,
                    savedAtMs = item.savedAtMs,
                ),
            )
        }

        // Remove stale placeholder records once real MediaStore record exists
        for ((nameLower, old) in existingByName) {
            if (nameLower in seenNames && old.id.startsWith("dl-")) {
                offlineDownloadDao.delete(old.id)
            }
        }

        if (results.isEmpty()) {
            offlineDownloadDao.observeDownloads().first().map { it.toModel() }
        } else {
            results.sortedByDescending { it.savedAtMs }
        }
    }

    suspend fun deleteDownload(item: OfflineDownloadItem): Boolean = withContext(Dispatchers.IO) {
        var removedFile = false
        runCatching {
            if (item.contentUri.startsWith("content://")) {
                removedFile = appContext.contentResolver.delete(Uri.parse(item.contentUri), null, null) > 0
            } else if (item.contentUri.startsWith("file://")) {
                val f = File(Uri.parse(item.contentUri).path.orEmpty())
                if (f.exists()) removedFile = f.delete()
            } else {
                val f = File(
                    File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        SUBFOLDER,
                    ),
                    extractFileName(item.contentUri),
                )
                if (f.exists()) removedFile = f.delete()
            }
        }
        offlineDownloadDao.delete(item.id)
        removedFile
    }

    private data class ScannedMediaFile(
        val id: String,
        val filename: String,
        val ext: String,
        val sizeBytes: Long,
        val dateModifiedMs: Long,
        val contentUri: String,
    )

    private fun scanDeviceDownloads(): List<ScannedMediaFile> {
        val out = mutableListOf<ScannedMediaFile>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_MODIFIED,
                MediaStore.Downloads.RELATIVE_PATH,
            )
            val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
            val selectionArgs = arrayOf("%$SUBFOLDER%")
            val sortOrder = "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            runCatching {
                appContext.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    sortOrder,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameCol) ?: continue
                        if (!isMediaFile(name)) continue
                        val size = cursor.getLong(sizeCol)
                        if (size <= 0L) continue
                        val rowId = cursor.getLong(idCol)
                        val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, rowId)
                        out.add(
                            ScannedMediaFile(
                                id = "ms-$rowId",
                                filename = name,
                                ext = name.substringAfterLast('.', "mp4"),
                                sizeBytes = size,
                                dateModifiedMs = cursor.getLong(dateCol) * 1000L,
                                contentUri = uri.toString(),
                            ),
                        )
                    }
                }
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                SUBFOLDER,
            )
            val files = dir.takeIf { it.exists() }?.listFiles().orEmpty()
            for (f in files) {
                if (!f.isFile || !isMediaFile(f.name) || f.length() <= 0L) continue
                out.add(
                    ScannedMediaFile(
                        id = "file-${f.name.hashCode().toUInt().toString(16)}",
                        filename = f.name,
                        ext = f.extension.ifBlank { "mp4" },
                        sizeBytes = f.length(),
                        dateModifiedMs = f.lastModified(),
                        contentUri = Uri.fromFile(f).toString(),
                    ),
                )
            }
        }
        return out
    }

    companion object {
        const val SUBFOLDER = "VeloTube"
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun sanitizeFilename(title: String, ext: String): String {
            val cleanBase = title
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(72)
                .trim()
                .ifBlank { "VeloTube_${System.currentTimeMillis()}" }
            val cleanExt = ext.replace(Regex("[^a-zA-Z0-9]"), "").lowercase(Locale.ROOT).ifBlank { "mp4" }
            return "$cleanBase.$cleanExt"
        }

        private fun isMediaFile(filename: String): Boolean {
            val lower = filename.lowercase(Locale.ROOT)
            return lower.endsWith(".mp4") || lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".webm")
        }

        private fun extractFileName(pathOrUri: String): String =
            pathOrUri.substringAfterLast('/')

        private fun stripExtension(filename: String): String =
            filename.substringBeforeLast('.', filename)
    }
}
