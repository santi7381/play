package com.streamvault.downloads;

import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONException;

import java.io.File;

/**
 * Descargas offline usando el DownloadManager del sistema:
 * sigue en segundo plano, con notificación y reanudación automática.
 */
@CapacitorPlugin(name = "Downloads")
public class DownloadsPlugin extends Plugin {

    private DownloadManager downloadManager() {
        return (DownloadManager) getContext()
                .getSystemService(Context.DOWNLOAD_SERVICE);
    }

    private File downloadDir() {
        File dir = new File(getContext()
                .getExternalFilesDir(Environment.DIRECTORY_MOVIES), "StreamVault");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    @PluginMethod
    public void start(PluginCall call) {
        String url = call.getString("url");
        String title = call.getString("title", "Descarga");
        String fileName = call.getString("fileName");
        if (url == null || url.isEmpty() || fileName == null || fileName.isEmpty()) {
            call.reject("Faltan URL o nombre de archivo");
            return;
        }
        try {
            File dest = new File(downloadDir(), fileName);
            if (dest.exists()) dest.delete();
            DownloadManager.Request request =
                    new DownloadManager.Request(Uri.parse(url));
            request.setTitle(title);
            request.setDescription("Descargando para ver sin conexión");
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(true);
            request.setDestinationUri(Uri.fromFile(dest));
            long id = downloadManager().enqueue(request);
            JSObject ret = new JSObject();
            ret.put("id", id);
            ret.put("filePath", dest.getAbsolutePath());
            ret.put("fileUri", Uri.fromFile(dest).toString());
            call.resolve(ret);
        } catch (Throwable t) {
            call.reject("No se pudo iniciar la descarga: " + t.getMessage());
        }
    }

    @PluginMethod
    public void status(PluginCall call) {
        try {
            JSArray ids = call.getArray("ids");
            JSArray results = new JSArray();
            if (ids != null) {
                for (int i = 0; i < ids.length(); i++) {
                    long id;
                    try { id = ids.getLong(i); } catch (JSONException e) { continue; }
                    results.put(statusFor(id));
                }
            }
            JSObject ret = new JSObject();
            ret.put("downloads", results);
            call.resolve(ret);
        } catch (Throwable t) {
            call.reject("Error consultando descargas: " + t.getMessage());
        }
    }

    private JSObject statusFor(long id) {
        JSObject obj = new JSObject();
        obj.put("id", id);
        Cursor cursor = null;
        try {
            DownloadManager.Query query = new DownloadManager.Query()
                    .setFilterById(id);
            cursor = downloadManager().query(query);
            if (cursor != null && cursor.moveToFirst()) {
                int status = cursor.getInt(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_STATUS));
                long downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                long total = cursor.getLong(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                int reason = cursor.getInt(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_REASON));
                String localUri = cursor.getString(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_LOCAL_URI));
                obj.put("status", statusName(status));
                obj.put("downloaded", downloaded);
                obj.put("total", total);
                obj.put("reason", reason);
                obj.put("localUri", localUri != null ? localUri : "");
            } else {
                obj.put("status", "missing");
                obj.put("downloaded", 0);
                obj.put("total", 0);
            }
        } catch (Throwable t) {
            obj.put("status", "error");
            obj.put("message", String.valueOf(t.getMessage()));
        } finally {
            if (cursor != null) cursor.close();
        }
        return obj;
    }

    private String statusName(int status) {
        switch (status) {
            case DownloadManager.STATUS_PENDING: return "pending";
            case DownloadManager.STATUS_RUNNING: return "running";
            case DownloadManager.STATUS_PAUSED: return "paused";
            case DownloadManager.STATUS_SUCCESSFUL: return "successful";
            case DownloadManager.STATUS_FAILED: return "failed";
            default: return "unknown";
        }
    }

    @PluginMethod
    public void remove(PluginCall call) {
        try {
            Double idD = call.getDouble("id");
            String filePath = call.getString("filePath", "");
            if (idD != null) {
                downloadManager().remove(idD.longValue());
            }
            if (filePath != null && !filePath.isEmpty()) {
                File f = new File(filePath);
                if (f.exists()) f.delete();
            }
            call.resolve();
        } catch (Throwable t) {
            call.reject("No se pudo borrar: " + t.getMessage());
        }
    }
}
