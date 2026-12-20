package com.streamvault.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;

import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Abre una URL de vídeo en una app externa (VLC, MX Player, Just Player, etc.).
 */
@CapacitorPlugin(name = "ExternalPlayer")
public class ExternalPlayerPlugin extends Plugin {

    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url");
        String title = call.getString("title", "");
        if (url == null || url.isEmpty()) {
            call.reject("URL vacía");
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(url), "video/*");
            intent.putExtra("title", title);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                // Selector de apps (VLC, MX Player...)
                Intent chooser = Intent.createChooser(intent, "Abrir con…");
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(chooser);
            } catch (ActivityNotFoundException e1) {
                // Respaldo: intent directo sin selector
                getContext().startActivity(intent);
            }
            call.resolve();
        } catch (ActivityNotFoundException e) {
            call.reject("No hay ninguna app de vídeo instalada (VLC, MX Player…)");
        } catch (Exception e) {
            call.reject("Error al abrir: " + e.getMessage());
        }
    }
}
