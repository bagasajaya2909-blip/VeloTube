package app.velotube.player;

import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "VeloDownloader")
public class VeloDownloaderPlugin extends Plugin {

    private static final String SUBFOLDER = "VeloTube";
    private static final String DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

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

    @PluginMethod
    public void downloadUrl(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) {
            call.reject("URL unduhan tidak valid");
            return;
        }

        String mimeType = call.getString("mimeType", "video/mp4");
        String defaultExt = mimeType != null && mimeType.startsWith("audio/") ? "m4a" : "mp4";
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
}
