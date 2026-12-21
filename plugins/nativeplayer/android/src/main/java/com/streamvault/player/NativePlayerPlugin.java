package com.streamvault.player;

import android.app.Activity;
import android.content.Intent;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/**
 * Abre el reproductor nativo (Media3/ExoPlayer) y devuelve la posición
 * al cerrarse, para actualizar "Seguir viendo".
 */
@CapacitorPlugin(name = "NativePlayer")
public class NativePlayerPlugin extends Plugin {

    private static final int REQUEST_PLAYER = 4713;
    private static NativePlayerPlugin instance;

    @Override
    public void load() {
        instance = this;
    }

    /** Progreso periódico desde PlayerActivity, para "Seguir viendo". */
    public static void emitProgress(double position, double duration) {
        if (instance == null) return;
        try {
            JSObject data = new JSObject();
            data.put("position", position);
            data.put("duration", duration);
            instance.notifyListeners("progress", data);
        } catch (Throwable ignored) {}
    }

    @PluginMethod
    public void play(PluginCall call) {
        String url = call.getString("url");
        if (url == null || url.isEmpty()) {
            call.reject("URL vacía");
            return;
        }
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Sin actividad");
            return;
        }
        try {
            Intent intent = new Intent(activity, PlayerActivity.class);
            intent.putExtra(PlayerActivity.EXTRA_URL, url);
            intent.putExtra(PlayerActivity.EXTRA_TITLE, call.getString("title", ""));
            intent.putExtra(PlayerActivity.EXTRA_POSTER, call.getString("poster", ""));
            Double position = call.getDouble("position", 0.0);
            intent.putExtra(PlayerActivity.EXTRA_POSITION, position != null ? position : 0.0);
            Boolean live = call.getBoolean("live", false);
            intent.putExtra(PlayerActivity.EXTRA_LIVE, live != null && live);

            JSArray candidates = call.getArray("candidates");
            if (candidates != null && candidates.length() > 0) {
                List<String> list = new ArrayList<>();
                for (int i = 0; i < candidates.length(); i++) {
                    try {
                        String c = candidates.getString(i);
                        if (c != null && !c.isEmpty()) list.add(c);
                    } catch (JSONException ignored) {}
                }
                if (!list.isEmpty()) {
                    intent.putExtra(PlayerActivity.EXTRA_CANDIDATES,
                            list.toArray(new String[0]));
                }
            }
            call.setKeepAlive(true);
            startActivityForResult(call, intent, REQUEST_PLAYER);
        } catch (Throwable t) {
            call.reject("No se pudo abrir el reproductor nativo: " + t.getMessage());
        }
    }

    @Override
    protected void handleOnActivityResult(int requestCode, int resultCode, Intent data) {
        super.handleOnActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PLAYER) return;
        PluginCall call = getSavedCall();
        if (call == null) return;
        JSObject ret = new JSObject();
        if (data != null) {
            ret.put("position", data.getDoubleExtra("position", 0));
            ret.put("duration", data.getDoubleExtra("duration", 0));
            ret.put("ended", data.getBooleanExtra("ended", false));
        } else {
            ret.put("position", 0);
            ret.put("duration", 0);
            ret.put("ended", false);
        }
        call.resolve(ret);
    }
}
