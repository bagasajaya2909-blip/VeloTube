package app.velotube.player;

import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "VeloDownloader")
public class VeloDownloaderPlugin extends Plugin {

    private static final String SUBFOLDER = "VeloTube";
    private static final String DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService streamExecutor = Executors.newCachedThreadPool();
    private final Map<String, LocalMediaEntry> mediaIndex = new ConcurrentHashMap<>();
    private final String streamToken = UUID.randomUUID().toString().replace("-", "");
    private volatile ServerSocket localServer;
    private volatile int localPort = 0;

    private static final class LocalMediaEntry {
        final String id;
        final String filename;
        final String mimeType;
        final long sizeBytes;
        final Uri contentUri;
        final File legacyFile;

        LocalMediaEntry(
            String id,
            String filename,
            String mimeType,
            long sizeBytes,
            Uri contentUri,
            File legacyFile
        ) {
            this.id = id;
            this.filename = filename;
            this.mimeType = mimeType;
            this.sizeBytes = sizeBytes;
            this.contentUri = contentUri;
            this.legacyFile = legacyFile;
        }
    }

    private static String sanitizeFilename(String raw, String fallbackExt) {
        String name = raw == null ? "" : raw.trim();
        name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]+", "_").replaceAll("\\s+", " ").trim();
        while (name.startsWith(".")) {
            name = name.substring(1);
        }
        if (name.isEmpty()) {
            name = "VeloTube_" + System.currentTimeMillis() + "." + fallbackExt;
        }
        if (name.length() > 96) {
            int dot = name.lastIndexOf('.');
            if (dot > 0 && dot < name.length() - 1) {
                String ext = name.substring(dot);
                name = name.substring(0, Math.max(1, 96 - ext.length())) + ext;
            } else {
                name = name.substring(0, 96);
            }
        }
        return name;
    }

    private static String inferMimeType(String filename, String fallback) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        if (lower.endsWith(".webm")) return fallback != null && fallback.startsWith("audio/") ? "audio/webm" : "video/webm";
        if (lower.endsWith(".mp4")) return "video/mp4";
        return fallback != null && !fallback.isEmpty() ? fallback : "application/octet-stream";
    }

    private static boolean isSupportedMediaFile(String filename) {
        if (filename == null) return false;
        String lower = filename.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".webm");
    }

    private synchronized int ensureLocalStreamServer() {
        if (localServer != null && !localServer.isClosed() && localPort > 0) {
            return localPort;
        }
        try {
            ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
            localServer = server;
            localPort = server.getLocalPort();
            streamExecutor.execute(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket client = server.accept();
                        streamExecutor.execute(() -> handleStreamClient(client));
                    } catch (Exception ignored) {
                        if (server.isClosed()) break;
                    }
                }
            });
            return localPort;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private void handleStreamClient(Socket socket) {
        try (
            Socket s = socket;
            BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = s.getOutputStream()
        ) {
            s.setSoTimeout(15000);
            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.isEmpty()) return;

            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String rawPath = parts[1];

            String rangeHeader = null;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.ROOT).startsWith("range:")) {
                    rangeHeader = line.substring(6).trim();
                }
            }

            if ("OPTIONS".equalsIgnoreCase(method)) {
                String hdr =
                    "HTTP/1.1 204 No Content\r\n" +
                    "Access-Control-Allow-Origin: *\r\n" +
                    "Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n" +
                    "Access-Control-Allow-Headers: Range\r\n" +
                    "Connection: close\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            String expectedPrefix = "/media/" + streamToken + "/";
            if (!rawPath.startsWith(expectedPrefix)) {
                out.write("HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            String idPart = rawPath.substring(expectedPrefix.length());
            int qIdx = idPart.indexOf('?');
            if (qIdx >= 0) idPart = idPart.substring(0, qIdx);
            String decodedId = URLDecoder.decode(idPart, "UTF-8");

            LocalMediaEntry entry = mediaIndex.get(decodedId);
            if (entry == null) {
                out.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            long totalLen = entry.sizeBytes;
            if (totalLen <= 0 && entry.legacyFile != null && entry.legacyFile.exists()) {
                totalLen = entry.legacyFile.length();
            }

            InputStream in = openEntryStream(entry);
            if (in == null) {
                out.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            try (InputStream mediaStream = in) {
                if (totalLen <= 0) {
                    totalLen = mediaStream.available();
                }

                long start = 0;
                long end = Math.max(0, totalLen - 1);
                boolean isPartial = false;

                if (rangeHeader != null && rangeHeader.startsWith("bytes=") && totalLen > 0) {
                    String spec = rangeHeader.substring(6).split(",")[0].trim();
                    int dash = spec.indexOf('-');
                    if (dash >= 0) {
                        String sPart = spec.substring(0, dash).trim();
                        String ePart = spec.substring(dash + 1).trim();
                        if (!sPart.isEmpty()) {
                            start = Long.parseLong(sPart);
                        }
                        if (!ePart.isEmpty()) {
                            end = Math.min(totalLen - 1, Long.parseLong(ePart));
                        }
                        if (start >= 0 && start <= end && start < totalLen) {
                            isPartial = true;
                        }
                    }
                }

                long contentLength = totalLen > 0 ? (end - start + 1) : -1;
                StringBuilder headers = new StringBuilder();
                headers.append(isPartial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
                headers.append("Access-Control-Allow-Origin: *\r\n");
                headers.append("Accept-Ranges: bytes\r\n");
                headers.append("Content-Type: ").append(entry.mimeType).append("\r\n");
                if (contentLength >= 0) {
                    headers.append("Content-Length: ").append(contentLength).append("\r\n");
                }
                if (isPartial) {
                    headers
                        .append("Content-Range: bytes ")
                        .append(start)
                        .append("-")
                        .append(end)
                        .append("/")
                        .append(totalLen)
                        .append("\r\n");
                }
                headers.append("Connection: close\r\n\r\n");
                out.write(headers.toString().getBytes(StandardCharsets.US_ASCII));

                if ("HEAD".equalsIgnoreCase(method)) {
                    out.flush();
                    return;
                }

                if (start > 0) {
                    long remainingSkip = start;
                    while (remainingSkip > 0) {
                        long skipped = mediaStream.skip(remainingSkip);
                        if (skipped <= 0) {
                            int b = mediaStream.read();
                            if (b < 0) break;
                            remainingSkip -= 1;
                        } else {
                            remainingSkip -= skipped;
                        }
                    }
                }

                byte[] buf = new byte[32768];
                long remaining = contentLength;
                while (remaining != 0) {
                    int toRead = remaining > 0 ? (int) Math.min(buf.length, remaining) : buf.length;
                    int read = mediaStream.read(buf, 0, toRead);
                    if (read < 0) break;
                    out.write(buf, 0, read);
                    if (remaining > 0) remaining -= read;
                }
                out.flush();
            }
        } catch (Exception ignored) {
            // Client closed stream (normal on seek/stop)
        }
    }

    private InputStream openEntryStream(LocalMediaEntry entry) {
        try {
            if (entry.contentUri != null) {
                return getContext().getContentResolver().openInputStream(entry.contentUri);
            }
            if (entry.legacyFile != null && entry.legacyFile.exists()) {
                return new FileInputStream(entry.legacyFile);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    @Override
    protected void handleOnDestroy() {
        super.handleOnDestroy();
        try {
            if (localServer != null) {
                localServer.close();
            }
        } catch (Exception ignored) {
            // ignore
        }
    }

    @PluginMethod
    public void downloadUrl(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) {
            call.reject("URL unduhan tidak valid");
            return;
        }

        String mimeType = call.getString("mimeType", "video/mp4");
        String defaultExt = mimeType != null && mimeType.startsWith("audio/") ? "m4a" : "mp4";
        if (mimeType != null && mimeType.contains("android.package-archive")) {
            defaultExt = "apk";
        }
        String safeName = sanitizeFilename(call.getString("filename"), defaultExt);
        String title = call.getString("title", safeName);

        Context context = getContext();
        DownloadManager dm = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) {
            call.reject("Android DownloadManager tidak tersedia");
            return;
        }

        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setTitle(title != null && !title.isEmpty() ? title : safeName);
            request.setDescription("Mengunduh lewat VeloTube");
            request.setMimeType(mimeType);
            request.addRequestHeader("User-Agent", DEFAULT_UA);
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(true);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, SUBFOLDER + "/" + safeName);

            long downloadId = dm.enqueue(request);
            JSObject ret = new JSObject();
            ret.put("downloadId", downloadId);
            ret.put("filename", safeName);
            ret.put("savedPath", "Download/" + SUBFOLDER + "/" + safeName);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Gagal memulai unduhan: " + e.getMessage());
        }
    }

    @PluginMethod
    public void saveBase64ToDownloads(PluginCall call) {
        String base64 = call.getString("base64", "");
        if (base64 == null || base64.isEmpty()) {
            call.reject("Data file kosong");
            return;
        }

        String mimeType = call.getString("mimeType", "audio/mpeg");
        String safeName = sanitizeFilename(call.getString("filename"), "mp3");
        Context context = getContext();

        ioExecutor.execute(() -> {
            try {
                byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentResolver resolver = context.getContentResolver();
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                    values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                    values.put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + SUBFOLDER
                    );
                    values.put(MediaStore.Downloads.IS_PENDING, 1);

                    Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) {
                        call.reject("Gagal membuat file di folder Download");
                        return;
                    }
                    try (OutputStream out = resolver.openOutputStream(uri)) {
                        if (out == null) {
                            call.reject("Gagal membuka stream file");
                            return;
                        }
                        out.write(bytes);
                        out.flush();
                    }
                    values.clear();
                    values.put(MediaStore.Downloads.IS_PENDING, 0);
                    resolver.update(uri, values, null, null);
                } else {
                    File dir = new File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        SUBFOLDER
                    );
                    if (!dir.exists() && !dir.mkdirs()) {
                        call.reject("Gagal membuat folder Download/VeloTube");
                        return;
                    }
                    File outFile = new File(dir, safeName);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        fos.write(bytes);
                        fos.flush();
                    }
                    MediaScannerConnection.scanFile(
                        context,
                        new String[] { outFile.getAbsolutePath() },
                        new String[] { mimeType },
                        null
                    );
                }

                JSObject ret = new JSObject();
                ret.put("filename", safeName);
                ret.put("savedPath", "Download/" + SUBFOLDER + "/" + safeName);
                ret.put("bytes", bytes.length);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Gagal menyimpan file: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void listDownloads(PluginCall call) {
        Context context = getContext();
        ioExecutor.execute(() -> {
            try {
                int port = ensureLocalStreamServer();
                JSArray items = new JSArray();
                mediaIndex.clear();

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentResolver resolver = context.getContentResolver();
                    String[] projection = new String[] {
                        MediaStore.Downloads._ID,
                        MediaStore.Downloads.DISPLAY_NAME,
                        MediaStore.Downloads.MIME_TYPE,
                        MediaStore.Downloads.SIZE,
                        MediaStore.Downloads.DATE_MODIFIED,
                        MediaStore.Downloads.RELATIVE_PATH,
                    };
                    String selection = MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
                    String[] selectionArgs = new String[] { "%" + SUBFOLDER + "%" };
                    String sortOrder = MediaStore.Downloads.DATE_MODIFIED + " DESC";

                    try (
                        Cursor cursor = resolver.query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            projection,
                            selection,
                            selectionArgs,
                            sortOrder
                        )
                    ) {
                        if (cursor != null) {
                            int idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID);
                            int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME);
                            int mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE);
                            int sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE);
                            int dateCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED);

                            while (cursor.moveToNext()) {
                                String filename = cursor.getString(nameCol);
                                if (!isSupportedMediaFile(filename)) continue;
                                long rowId = cursor.getLong(idCol);
                                long size = cursor.getLong(sizeCol);
                                if (size <= 0) continue;
                                String id = "ms-" + rowId;
                                String mime = inferMimeType(filename, cursor.getString(mimeCol));
                                long modifiedMs = cursor.getLong(dateCol) * 1000L;
                                Uri contentUri = ContentUris.withAppendedId(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    rowId
                                );

                                mediaIndex.put(
                                    id,
                                    new LocalMediaEntry(id, filename, mime, size, contentUri, null)
                                );

                                JSObject obj = new JSObject();
                                obj.put("id", id);
                                obj.put("filename", filename);
                                obj.put("mimeType", mime);
                                obj.put("sizeBytes", size);
                                obj.put("dateModifiedMs", modifiedMs);
                                obj.put("kind", mime.startsWith("audio/") ? "audio" : "video");
                                obj.put("savedPath", "Download/" + SUBFOLDER + "/" + filename);
                                obj.put("contentUri", contentUri.toString());
                                if (port > 0) {
                                    obj.put("streamUrl", "http://127.0.0.1:" + port + "/media/" + streamToken + "/" + id);
                                }
                                items.put(obj);
                            }
                        }
                    }
                } else {
                    File dir = new File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        SUBFOLDER
                    );
                    File[] files = dir.exists() ? dir.listFiles() : null;
                    if (files != null) {
                        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                        for (File f : files) {
                            if (!f.isFile() || !isSupportedMediaFile(f.getName()) || f.length() <= 0) continue;
                            String id = "file-" + Integer.toHexString(f.getName().hashCode());
                            String mime = inferMimeType(f.getName(), null);
                            mediaIndex.put(id, new LocalMediaEntry(id, f.getName(), mime, f.length(), null, f));

                            JSObject obj = new JSObject();
                            obj.put("id", id);
                            obj.put("filename", f.getName());
                            obj.put("mimeType", mime);
                            obj.put("sizeBytes", f.length());
                            obj.put("dateModifiedMs", f.lastModified());
                            obj.put("kind", mime.startsWith("audio/") ? "audio" : "video");
                            obj.put("savedPath", "Download/" + SUBFOLDER + "/" + f.getName());
                            if (port > 0) {
                                obj.put("streamUrl", "http://127.0.0.1:" + port + "/media/" + streamToken + "/" + id);
                            }
                            items.put(obj);
                        }
                    }
                }

                JSObject ret = new JSObject();
                ret.put("items", items);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Gagal membaca folder unduhan: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void deleteDownload(PluginCall call) {
        String id = call.getString("id", "");
        String filename = call.getString("filename", "");
        Context context = getContext();

        ioExecutor.execute(() -> {
            try {
                boolean deleted = false;
                LocalMediaEntry entry = id != null ? mediaIndex.remove(id) : null;
                if (entry != null && entry.contentUri != null) {
                    deleted = context.getContentResolver().delete(entry.contentUri, null, null) > 0;
                } else if (entry != null && entry.legacyFile != null) {
                    deleted = entry.legacyFile.delete();
                } else if (filename != null && !filename.isEmpty()) {
                    File legacy = new File(
                        new File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            SUBFOLDER
                        ),
                        sanitizeFilename(filename, "mp4")
                    );
                    if (legacy.exists()) {
                        deleted = legacy.delete();
                    }
                }
                JSObject ret = new JSObject();
                ret.put("deleted", deleted);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Gagal menghapus file: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void openExternal(PluginCall call) {
        String uriStr = call.getString("contentUri", "");
        String mimeType = call.getString("mimeType", "*/*");
        if (uriStr == null || uriStr.isEmpty()) {
            call.reject("URI file tidak tersedia");
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(uriStr), mimeType);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            call.reject("Tidak ada aplikasi untuk membuka file ini: " + e.getMessage());
        }
    }
}
