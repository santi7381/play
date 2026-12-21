package com.streamvault.cast;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.widget.ArrayAdapter;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import java.util.ArrayList;
import java.util.List;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.MediaInfo;
import com.google.android.gms.cast.MediaLoadRequestData;
import com.google.android.gms.cast.MediaMetadata;
import com.google.android.gms.cast.MediaStatus;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.SessionManager;
import com.google.android.gms.cast.framework.SessionManagerListener;
import com.google.android.gms.cast.framework.media.RemoteMediaClient;
import com.google.android.gms.common.images.WebImage;

/**
 * Chromecast (Google Cast) para StreamVault.
 *
 * Muestra el selector nativo de dispositivos Cast y envía la URL del vídeo
 * al receptor multimedia por defecto de Google. El receptor solo reproduce
 * formatos compatibles (HLS, MP4 H.264/AAC, WebM…); MKV/AC3/DTS pueden fallar.
 */
@CapacitorPlugin(name = "Chromecast")
public class ChromecastPlugin extends Plugin {

    private CastContext castContext;
    private SessionManager sessionManager;
    private boolean available = false;

    // Medio pendiente de enviar cuando la sesión Cast arranque
    private String pendingUrl;
    private String pendingTitle;
    private String pendingPoster;
    private String pendingContentType;
    private long pendingPositionMs = 0;
    private boolean pendingLive = false;

    private final RemoteMediaClient.Callback mediaCallback =
            new RemoteMediaClient.Callback() {
                @Override
                public void onStatusUpdated() {
                    emitState("status", null);
                }

                @Override
                public void onMetadataUpdated() {
                    emitState("status", null);
                }
            };

    private final SessionManagerListener<CastSession> sessionListener =
            new SessionManagerListener<CastSession>() {
                @Override
                public void onSessionStarting(CastSession session) {
                    emitState("connecting", null);
                }

                @Override
                public void onSessionStarted(CastSession session, String sessionId) {
                    attachMediaCallback(session);
                    emitState("connected", null);
                    loadPending(session);
                }

                @Override
                public void onSessionStartFailed(CastSession session, int error) {
                    emitState("error", "No se pudo conectar con el Chromecast (código " + error + ")");
                }

                @Override
                public void onSessionEnding(CastSession session) {
                    emitState("disconnecting", null);
                }

                @Override
                public void onSessionEnded(CastSession session, int error) {
                    emitState("disconnected", null);
                }

                @Override
                public void onSessionResuming(CastSession session, String sessionId) {
                    emitState("connecting", null);
                }

                @Override
                public void onSessionResumed(CastSession session, boolean wasSuspended) {
                    attachMediaCallback(session);
                    emitState("connected", null);
                    loadPending(session);
                }

                @Override
                public void onSessionResumeFailed(CastSession session, int error) {
                    emitState("error", "No se pudo reanudar la sesión Cast (código " + error + ")");
                }

                @Override
                public void onSessionSuspended(CastSession session, int reason) {
                    emitState("suspended", null);
                }
            };

    @Override
    public void load() {
        // La inicialización de Cast se hace de forma perezosa en cast(),
        // en el hilo principal, para no arriesgar un cierre al arrancar.
    }

    /** Inicializa CastContext si aún no lo está. Devuelve null si todo va bien. */
    private String ensureCast() {
        if (available && sessionManager != null) return null;
        try {
            castContext = CastContext.getSharedInstance(getContext());
            sessionManager = castContext.getSessionManager();
            sessionManager.addSessionManagerListener(sessionListener, CastSession.class);
            available = true;
            return null;
        } catch (Throwable t) {
            available = false;
            return "Chromecast no disponible: " + t.getMessage();
        }
    }

    @Override
    protected void handleOnDestroy() {
        try {
            if (sessionManager != null) {
                sessionManager.removeSessionManagerListener(sessionListener, CastSession.class);
            }
        } catch (Exception ignored) {
        }
        super.handleOnDestroy();
    }

    private CastSession currentSession() {
        if (sessionManager == null) return null;
        return sessionManager.getCurrentCastSession();
    }

    private RemoteMediaClient remoteClient() {
        CastSession session = currentSession();
        if (session == null || !session.isConnected()) return null;
        return session.getRemoteMediaClient();
    }

    private void attachMediaCallback(CastSession session) {
        try {
            RemoteMediaClient client = session.getRemoteMediaClient();
            if (client != null) {
                client.unregisterCallback(mediaCallback);
                client.registerCallback(mediaCallback);
            }
        } catch (Exception ignored) {
        }
    }

    private void emitState(String state, String message) {
        JSObject data = new JSObject();
        data.put("state", state);
        CastSession session = currentSession();
        boolean connected = session != null && session.isConnected();
        data.put("connected", connected);
        if (connected) {
            CastDevice device = session.getCastDevice();
            data.put("deviceName", device != null ? device.getFriendlyName() : "");
            RemoteMediaClient client = session.getRemoteMediaClient();
            if (client != null) {
                MediaStatus status = client.getMediaStatus();
                if (status != null) {
                    data.put("playing", status.getPlayerState() == MediaStatus.PLAYER_STATE_PLAYING);
                    data.put("buffering", status.getPlayerState() == MediaStatus.PLAYER_STATE_BUFFERING);
                    data.put("position", status.getStreamPosition() / 1000.0);
                    MediaInfo info = status.getMediaInfo();
                    if (info != null) {
                        data.put("duration", info.getStreamDuration() / 1000.0);
                    }
                }
            }
        }
        if (message != null) data.put("message", message);
        notifyListeners("castState", data);
    }

    private void loadPending(CastSession session) {
        if (pendingUrl == null || pendingUrl.isEmpty()) return;
        final String url = pendingUrl;
        final String title = pendingTitle;
        final String poster = pendingPoster;
        final String contentType = pendingContentType;
        final long positionMs = pendingPositionMs;
        final boolean live = pendingLive;
        pendingUrl = null;

        try {
            MediaMetadata metadata = new MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE);
            if (title != null && !title.isEmpty()) {
                metadata.putString(MediaMetadata.KEY_TITLE, title);
            }
            if (poster != null && !poster.isEmpty()) {
                metadata.addImage(new WebImage(Uri.parse(poster)));
            }

            MediaInfo mediaInfo = new MediaInfo.Builder(url)
                    .setStreamType(live ? MediaInfo.STREAM_TYPE_LIVE
                            : MediaInfo.STREAM_TYPE_BUFFERED)
                    .setContentType(contentType != null && !contentType.isEmpty()
                            ? contentType : "video/mp4")
                    .setMetadata(metadata)
                    .build();

            MediaLoadRequestData request = new MediaLoadRequestData.Builder()
                    .setMediaInfo(mediaInfo)
                    .setAutoplay(true)
                    .setCurrentTime(live ? 0 : positionMs)
                    .build();

            RemoteMediaClient client = session.getRemoteMediaClient();
            if (client == null) {
                emitState("error", "Sesión Cast sin cliente multimedia");
                return;
            }
            emitState("loading", null);
            client.load(request).setResultCallback(result -> {
                if (result.getStatus().isSuccess()) {
                    emitState("playing", null);
                } else {
                    emitState("error",
                            "El Chromecast no pudo reproducir este formato. "
                                    + "Prueba con el botón Externo (VLC).");
                }
            });
        } catch (Throwable e) {
            emitState("error", "Error al enviar al Chromecast: " + e.getMessage());
        }
    }

    @PluginMethod
    public void isAvailable(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("available", available);
        CastSession session = currentSession();
        ret.put("connected", session != null && session.isConnected());
        call.resolve(ret);
    }

    /**
     * Guarda el medio y muestra el selector de dispositivos.
     * Si ya hay sesión conectada, envía el medio directamente.
     */
    @PluginMethod
    public void cast(PluginCall call) {
        String url = call.getString("url");
        if (url == null || url.isEmpty()) {
            call.reject("URL vacía");
            return;
        }
        pendingUrl = url;
        pendingTitle = call.getString("title", "");
        pendingPoster = call.getString("poster", "");
        pendingContentType = call.getString("contentType", "video/mp4");
        Double pos = call.getDouble("position", 0.0);
        pendingPositionMs = (long) ((pos != null ? pos : 0.0) * 1000);
        Boolean live = call.getBoolean("live", false);
        pendingLive = live != null && live;

        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Sin actividad para mostrar el selector Cast");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                String error = ensureCast();
                if (error != null) {
                    call.reject(error);
                    return;
                }
                // Android 13+: descubrimiento Cast necesita este permiso
                if (Build.VERSION.SDK_INT >= 33
                        && ContextCompat.checkSelfPermission(activity,
                                Manifest.permission.NEARBY_WIFI_DEVICES)
                                != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(activity,
                            new String[]{Manifest.permission.NEARBY_WIFI_DEVICES}, 4711);
                }
                CastSession session = currentSession();
                if (session != null && session.isConnected()) {
                    loadPending(session);
                    call.resolve();
                    return;
                }
                showDevicePicker(activity);
                call.resolve();
            } catch (Throwable t) {
                call.reject("No se pudo abrir el selector Cast: " + t.getMessage());
            }
        });
    }

    /**
     * Selector propio de dispositivos Cast (AlertDialog + MediaRouter).
     * Evita MediaRouteChooserDialog, que puede cerrar la app si el tema
     * de la actividad no es AppCompat.
     */
    private void showDevicePicker(Activity activity) {
        MediaRouteSelector selector = new MediaRouteSelector.Builder()
                .addControlCategory(CastMediaControlIntent.categoryForCast(
                        CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
                .build();
        MediaRouter router = MediaRouter.getInstance(activity);
        List<MediaRouter.RouteInfo> routes = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                activity, android.R.layout.simple_list_item_1, new ArrayList<>());

        Runnable refresh = () -> {
            routes.clear();
            adapter.clear();
            for (MediaRouter.RouteInfo route : router.getRoutes()) {
                if (!route.isDefault() && !route.isBluetooth()
                        && route.matchesSelector(selector)) {
                    routes.add(route);
                    adapter.add(route.getName());
                }
            }
            if (routes.isEmpty()) {
                adapter.add("Buscando dispositivos… (misma Wi-Fi)");
            }
            adapter.notifyDataSetChanged();
        };

        MediaRouter.Callback callback = new MediaRouter.Callback() {
            @Override public void onRouteAdded(MediaRouter r, MediaRouter.RouteInfo route) { refresh.run(); }
            @Override public void onRouteRemoved(MediaRouter r, MediaRouter.RouteInfo route) { refresh.run(); }
            @Override public void onRouteChanged(MediaRouter r, MediaRouter.RouteInfo route) { refresh.run(); }
        };

        AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("Enviar a…")
                .setAdapter(adapter, (d, which) -> {
                    if (which < routes.size()) {
                        try {
                            router.selectRoute(routes.get(which));
                        } catch (Throwable t) {
                            emitState("error", "No se pudo conectar: " + t.getMessage());
                        }
                    }
                })
                .setNegativeButton("Cancelar", null)
                .create();
        dialog.setOnDismissListener(d -> {
            try { router.removeCallback(callback); } catch (Throwable ignored) {}
        });
        router.addCallback(selector, callback,
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY
                        | MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN);
        refresh.run();
        dialog.show();
    }

    @PluginMethod
    public void play(PluginCall call) {
        RemoteMediaClient client = remoteClient();
        if (client == null) { call.reject("Sin sesión Cast"); return; }
        client.play();
        call.resolve();
    }

    @PluginMethod
    public void pause(PluginCall call) {
        RemoteMediaClient client = remoteClient();
        if (client == null) { call.reject("Sin sesión Cast"); return; }
        client.pause();
        call.resolve();
    }

    @PluginMethod
    public void seek(PluginCall call) {
        RemoteMediaClient client = remoteClient();
        if (client == null) { call.reject("Sin sesión Cast"); return; }
        Double pos = call.getDouble("position", 0.0);
        client.seek((long) ((pos != null ? pos : 0.0) * 1000));
        call.resolve();
    }

    @PluginMethod
    public void stop(PluginCall call) {
        try {
            if (sessionManager != null) {
                sessionManager.endCurrentSession(true);
            }
            call.resolve();
        } catch (Exception e) {
            call.reject("Error al detener Cast: " + e.getMessage());
        }
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        JSObject ret = new JSObject();
        CastSession session = currentSession();
        boolean connected = session != null && session.isConnected();
        ret.put("available", available);
        ret.put("connected", connected);
        if (connected) {
            CastDevice device = session.getCastDevice();
            ret.put("deviceName", device != null ? device.getFriendlyName() : "");
            RemoteMediaClient client = session.getRemoteMediaClient();
            if (client != null && client.getMediaStatus() != null) {
                MediaStatus status = client.getMediaStatus();
                ret.put("playing", status.getPlayerState() == MediaStatus.PLAYER_STATE_PLAYING);
                ret.put("position", status.getStreamPosition() / 1000.0);
            }
        }
        call.resolve(ret);
    }
}
