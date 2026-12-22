package com.streamvault.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.net.Uri;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Bundle;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.OptIn;
import androidx.core.content.ContextCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.MediaInfo;
import com.google.android.gms.cast.MediaLoadRequestData;
import com.google.android.gms.cast.MediaStatus;
import com.google.android.gms.cast.MediaMetadata;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.SessionManager;
import com.google.android.gms.cast.framework.SessionManagerListener;
import com.google.android.gms.cast.framework.media.RemoteMediaClient;
import com.google.android.gms.common.images.WebImage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Reproductor nativo Media3/ExoPlayer: pistas de audio/subtítulos,
 * PiP, doble toque ±10s y envío a Chromecast.
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_POSTER = "poster";
    public static final String EXTRA_POSITION = "position";
    public static final String EXTRA_LIVE = "live";
    public static final String EXTRA_CANDIDATES = "candidates";

    private static final String ACTION_PIP = "com.streamvault.player.PIP_CONTROL";
    private static final String EXTRA_PIP_ACTION = "pip_action";
    private static final int PIP_PLAY = 1;
    private static final int PIP_PAUSE = 2;

    private ExoPlayer player;
    private PlayerView playerView;
    private View topBar;
    private String url;
    private String title;
    private String poster;
    private boolean live;
    private String[] candidates;
    private int candidateIdx = 0;
    private boolean ended = false;
    private final Handler progressHandler = new Handler(Looper.getMainLooper());
    private boolean castActive = false;
    private final Runnable progressRunnable = new Runnable() {
        @Override public void run() {
            if (!live) {
                // Si se está viendo en el Chromecast, la posición buena es
                // la de la TV; la local queda congelada al enviar.
                NativePlayerPlugin.emitProgress(
                        currentPositionSeconds(), currentDurationSeconds());
            }
            progressHandler.postDelayed(this, 5000);
        }
    };

    private RemoteMediaClient castClient() {
        if (!castActive || castSessionManager == null) return null;
        CastSession session = castSessionManager.getCurrentCastSession();
        if (session == null || !session.isConnected()) return null;
        RemoteMediaClient client = session.getRemoteMediaClient();
        return (client != null && client.hasMediaSession()) ? client : null;
    }

    private double currentPositionSeconds() {
        RemoteMediaClient client = castClient();
        if (client != null) {
            long pos = client.getApproximateStreamPosition();
            if (pos > 0) return pos / 1000.0;
        }
        return player != null ? player.getCurrentPosition() / 1000.0 : 0;
    }

    private double currentDurationSeconds() {
        RemoteMediaClient client = castClient();
        if (client != null && client.getMediaInfo() != null) {
            long dur = client.getMediaInfo().getStreamDuration();
            if (dur > 0) return dur / 1000.0;
        }
        if (player == null) return 0;
        long dur = player.getDuration();
        return dur == C.TIME_UNSET ? 0 : dur / 1000.0;
    }
    private GestureDetector gestureDetector;

    private final BroadcastReceiver pipReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (player == null) return;
            int action = intent.getIntExtra(EXTRA_PIP_ACTION, 0);
            if (action == PIP_PLAY) player.play();
            else if (action == PIP_PAUSE) player.pause();
            updatePipParams();
        }
    };

    private SessionManager castSessionManager;
    private final SessionManagerListener<CastSession> castListener =
            new SessionManagerListener<CastSession>() {
                @Override public void onSessionStarting(CastSession s) {}
                @Override public void onSessionStarted(CastSession s, String id) { loadOnCast(s); }
                @Override public void onSessionStartFailed(CastSession s, int e) {
                    toast("No se pudo conectar con el Chromecast");
                }
                @Override public void onSessionEnding(CastSession s) {}
                @Override public void onSessionEnded(CastSession s, int e) { castActive = false; }
                @Override public void onSessionResuming(CastSession s, String id) {}
                @Override public void onSessionResumed(CastSession s, boolean w) { loadOnCast(s); }
                @Override public void onSessionResumeFailed(CastSession s, int e) {}
                @Override public void onSessionSuspended(CastSession s, int r) {}
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_player);

        Intent intent = getIntent();
        url = intent.getStringExtra(EXTRA_URL);
        title = intent.getStringExtra(EXTRA_TITLE);
        poster = intent.getStringExtra(EXTRA_POSTER);
        live = intent.getBooleanExtra(EXTRA_LIVE, false);
        double position = intent.getDoubleExtra(EXTRA_POSITION, 0);
        candidates = intent.getStringArrayExtra(EXTRA_CANDIDATES);
        if (candidates == null || candidates.length == 0) {
            candidates = new String[]{url};
        }

        playerView = findViewById(R.id.player_view);
        topBar = findViewById(R.id.top_bar);
        TextView tvTitle = findViewById(R.id.tv_title);
        tvTitle.setText(title != null ? title : "");

        DefaultTrackSelector trackSelector = new DefaultTrackSelector(this);
        trackSelector.setParameters(trackSelector.buildUponParameters()
                .setPreferredAudioLanguage("es")
                .setPreferredTextLanguage("es")
                .build());

        player = new ExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .build();
        playerView.setPlayer(player);
        playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        if (playerView.getSubtitleView() != null) {
            playerView.getSubtitleView().setApplyEmbeddedStyles(false);
            playerView.getSubtitleView().setApplyEmbeddedFontSizes(false);
            playerView.getSubtitleView().setStyle(new CaptionStyleCompat(
                    Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
            playerView.getSubtitleView().setFractionalTextSize(0.0533f);
            playerView.getSubtitleView().setBottomPaddingFraction(0.08f);
        }
        hideSystemBars();
        playerView.setControllerVisibilityListener(
                (PlayerView.ControllerVisibilityListener) visibility ->
                        topBar.setVisibility(visibility));

        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException error) {
                if (candidateIdx + 1 < candidates.length) {
                    candidateIdx++;
                    toast("Probando formato alternativo…");
                    startPlayback(candidates[candidateIdx], 0);
                } else {
                    toast("No se pudo reproducir: " + error.getMessage());
                }
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    ended = true;
                    finishWithResult();
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (isInPictureInPictureMode()) updatePipParams();
            }
        });

        Button btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> finishWithResult());
        Button btnSubs = findViewById(R.id.btn_subs);
        btnSubs.setOnClickListener(v -> showSubsDialog());
        Button btnCast = findViewById(R.id.btn_cast);
        btnCast.setOnClickListener(v -> openCast());
        Button btnExternal = findViewById(R.id.btn_external);
        btnExternal.setOnClickListener(v -> openExternal());
        Button btnPip = findViewById(R.id.btn_pip);
        btnPip.setOnClickListener(v -> enterPip());

        gestureDetector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (player == null || live) return false;
                        int width = playerView.getWidth();
                        if (e.getX() < width / 2f) {
                            player.seekTo(Math.max(0, player.getCurrentPosition() - 10000));
                            toast("−10s");
                        } else {
                            player.seekTo(player.getCurrentPosition() + 10000);
                            toast("+10s");
                        }
                        return true;
                    }
                });

        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(pipReceiver, new IntentFilter(ACTION_PIP),
                    Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(pipReceiver, new IntentFilter(ACTION_PIP));
        }

        startPlayback(url, live ? 0 : (long) (position * 1000));
        progressHandler.postDelayed(progressRunnable, 5000);
    }

    private void startPlayback(String mediaUrl, long positionMs) {
        url = mediaUrl;
        MediaItem.Builder builder = new MediaItem.Builder().setUri(Uri.parse(mediaUrl));
        String clean = mediaUrl.split("\\?")[0].toLowerCase();
        if (clean.endsWith(".m3u8")) builder.setMimeType(MimeTypes.APPLICATION_M3U8);
        else if (clean.endsWith(".mpd")) builder.setMimeType(MimeTypes.APPLICATION_MPD);
        player.setMediaItem(builder.build(), positionMs);
        player.prepare();
        player.play();
    }


    private String subLabel(Format format, int index) {
        StringBuilder sb = new StringBuilder();
        if (format.label != null && !format.label.isEmpty()) {
            sb.append(format.label);
        } else if (format.language != null && !format.language.isEmpty()
                && !"und".equals(format.language)) {
            String name = new Locale(format.language)
                    .getDisplayLanguage(new Locale("es"));
            sb.append(name != null && !name.isEmpty() ? name : format.language);
        } else {
            sb.append("Subtítulos ").append(index + 1);
        }
        if (format.codecs != null && !format.codecs.isEmpty()) {
            sb.append(" · ").append(format.codecs);
        }
        return sb.toString();
    }

    private void showSubsDialog() {
        try {
            Tracks tracks = player.getCurrentTracks();
            List<Tracks.Group> groups = new ArrayList<>();
            for (Tracks.Group group : tracks.getGroups()) {
                if (group.getType() == C.TRACK_TYPE_TEXT) groups.add(group);
            }
            if (groups.isEmpty()) {
                toast("Este vídeo no trae subtítulos");
                return;
            }
            List<String> labels = new ArrayList<>();
            List<int[]> options = new ArrayList<>();
            labels.add("Desactivados");
            options.add(new int[]{-1, -1});
            int checked = 0;
            int counter = 0;
            for (int gi = 0; gi < groups.size(); gi++) {
                Tracks.Group group = groups.get(gi);
                for (int i = 0; i < group.length; i++) {
                    boolean supported = group.isTrackSupported(i);
                    String label = subLabel(group.getTrackFormat(i), counter++);
                    if (!supported) label += " (no compatible)";
                    if (group.isTrackSelected(i)) checked = labels.size();
                    labels.add(label);
                    options.add(new int[]{gi, i});
                }
            }
            final int checkedFinal = checked;
            new AlertDialog.Builder(this,
                    android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle("Subtítulos")
                    .setSingleChoiceItems(labels.toArray(new String[0]), checkedFinal,
                            (dialog, which) -> {
                                try {
                                    int[] opt = options.get(which);
                                    androidx.media3.common.TrackSelectionParameters.Builder b =
                                            player.getTrackSelectionParameters().buildUpon();
                                    if (opt[0] == -1) {
                                        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .clearOverridesOfType(C.TRACK_TYPE_TEXT);
                                    } else if (!groups.get(opt[0]).isTrackSupported(opt[1])) {
                                        toast("Esa pista de subtítulos no es compatible");
                                        dialog.dismiss();
                                        return;
                                    } else {
                                        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                .setOverrideForType(new TrackSelectionOverride(
                                                        groups.get(opt[0]).getMediaTrackGroup(),
                                                        opt[1]));
                                    }
                                    player.setTrackSelectionParameters(b.build());
                                } catch (Throwable t) {
                                    toast("No se pudo cambiar: " + t.getMessage());
                                }
                                dialog.dismiss();
                            })
                    .setNegativeButton("Cancelar", null)
                    .show();
        } catch (Throwable t) {
            toast("No se pudieron mostrar los subtítulos: " + t.getMessage());
        }
    }

    private void hideSystemBars() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController controller =
                        getWindow().getInsetsController();
                if (controller != null) {
                    controller.hide(android.view.WindowInsets.Type.systemBars());
                    controller.setSystemBarsBehavior(
                            android.view.WindowInsetsController
                                    .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideSystemBars();
        if (playerView != null) {
            playerView.requestLayout();
            playerView.post(() -> playerView.requestLayout());
        }
    }

    private void openExternal() {
        try {
            if (player != null) player.pause();
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(url), "video/*");
            if (title != null) intent.putExtra("title", title);
            startActivity(Intent.createChooser(intent, "Abrir con…"));
        } catch (Throwable t) {
            toast("No hay ninguna app de vídeo instalada (VLC, MX Player…)");
        }
    }

    // ── PiP ──────────────────────────────────────────────────────────
    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26) {
            toast("PiP no disponible en este Android");
            return;
        }
        try {
            enterPictureInPictureMode(buildPipParams());
        } catch (Throwable t) {
            toast("No se pudo activar PiP: " + t.getMessage());
        }
    }

    private PictureInPictureParams buildPipParams() {
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder();
        int w = 16, h = 9;
        if (player != null && player.getVideoSize().width > 0
                && player.getVideoSize().height > 0) {
            w = player.getVideoSize().width;
            h = player.getVideoSize().height;
            float ratio = (float) w / h;
            if (ratio < 0.42f) { w = 42; h = 100; }
            if (ratio > 2.39f) { w = 239; h = 100; }
        }
        builder.setAspectRatio(new Rational(w, h));
        boolean playing = player != null && player.isPlaying();
        Intent intent = new Intent(ACTION_PIP).setPackage(getPackageName());
        intent.putExtra(EXTRA_PIP_ACTION, playing ? PIP_PAUSE : PIP_PLAY);
        PendingIntent pending = PendingIntent.getBroadcast(this,
                playing ? PIP_PAUSE : PIP_PLAY, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Icon icon = Icon.createWithResource(this,
                playing ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play);
        builder.setActions(Collections.singletonList(new RemoteAction(
                icon, playing ? "Pausa" : "Play", playing ? "Pausa" : "Play", pending)));
        return builder.build();
    }

    private void updatePipParams() {
        if (Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode()) {
            try { setPictureInPictureParams(buildPipParams()); } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (player != null && player.isPlaying() && !isFinishing()) {
            enterPip();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        topBar.setVisibility(inPip ? View.GONE : View.VISIBLE);
        playerView.setUseController(!inPip);
    }

    // ── Chromecast ───────────────────────────────────────────────────
    private void openCast() {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && ContextCompat.checkSelfPermission(this,
                            android.Manifest.permission.NEARBY_WIFI_DEVICES)
                            != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[]{android.Manifest.permission.NEARBY_WIFI_DEVICES}, 4712);
            }
            CastContext context = CastContext.getSharedInstance(this);
            castSessionManager = context.getSessionManager();
            castSessionManager.removeSessionManagerListener(castListener, CastSession.class);
            castSessionManager.addSessionManagerListener(castListener, CastSession.class);
            CastSession session = castSessionManager.getCurrentCastSession();
            if (session != null && session.isConnected()) {
                loadOnCast(session);
                return;
            }
            showCastPicker();
        } catch (Throwable t) {
            toast("Chromecast no disponible: " + t.getMessage());
        }
    }

    private void showCastPicker() {
        MediaRouteSelector selector = new MediaRouteSelector.Builder()
                .addControlCategory(CastMediaControlIntent.categoryForCast(
                        CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
                .build();
        MediaRouter router = MediaRouter.getInstance(this);
        List<MediaRouter.RouteInfo> routes = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, new ArrayList<>());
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
            if (routes.isEmpty()) adapter.add("Buscando dispositivos… (misma Wi-Fi)");
            adapter.notifyDataSetChanged();
        };
        MediaRouter.Callback callback = new MediaRouter.Callback() {
            @Override public void onRouteAdded(MediaRouter r, MediaRouter.RouteInfo route) { refresh.run(); }
            @Override public void onRouteRemoved(MediaRouter r, MediaRouter.RouteInfo route) { refresh.run(); }
            @Override public void onRouteChanged(MediaRouter r, MediaRouter.RouteInfo route) { refresh.run(); }
        };
        AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("Enviar a…")
                .setAdapter(adapter, (d, which) -> {
                    if (which < routes.size()) {
                        try { router.selectRoute(routes.get(which)); }
                        catch (Throwable t) { toast("No se pudo conectar: " + t.getMessage()); }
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

    private void loadOnCast(CastSession session) {
        try {
            String castUrl = url;
            if (live && candidates != null) {
                for (String c : candidates) {
                    if (c.toLowerCase().contains(".m3u8")) { castUrl = c; break; }
                }
            }
            MediaMetadata metadata = new MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE);
            if (title != null && !title.isEmpty()) {
                metadata.putString(MediaMetadata.KEY_TITLE, title);
            }
            if (poster != null && !poster.isEmpty()) {
                metadata.addImage(new WebImage(Uri.parse(poster)));
            }
            String clean = castUrl.split("\\?")[0].toLowerCase();
            String contentType = "video/mp4";
            if (clean.endsWith(".m3u8")) contentType = "application/x-mpegURL";
            else if (clean.endsWith(".mkv")) contentType = "video/x-matroska";
            else if (clean.endsWith(".ts")) contentType = "video/mp2t";
            else if (clean.endsWith(".webm")) contentType = "video/webm";

            MediaInfo mediaInfo = new MediaInfo.Builder(castUrl)
                    .setStreamType(live ? MediaInfo.STREAM_TYPE_LIVE
                            : MediaInfo.STREAM_TYPE_BUFFERED)
                    .setContentType(contentType)
                    .setMetadata(metadata)
                    .build();
            long pos = (player != null && !live) ? player.getCurrentPosition() : 0;
            MediaLoadRequestData request = new MediaLoadRequestData.Builder()
                    .setMediaInfo(mediaInfo)
                    .setAutoplay(true)
                    .setCurrentTime(pos)
                    .build();
            RemoteMediaClient client = session.getRemoteMediaClient();
            if (client == null) { toast("Sesión Cast sin cliente multimedia"); return; }
            toast("Enviando al Chromecast…");
            client.load(request).setResultCallback(result -> {
                if (result.getStatus().isSuccess()) {
                    castActive = true;
                    if (player != null) player.pause();
                    String device = session.getCastDevice() != null
                            ? session.getCastDevice().getFriendlyName() : "Chromecast";
                    toast("Reproduciendo en " + device);
                } else {
                    castActive = false;
                    toast("El Chromecast no pudo con este formato; sigue en el móvil");
                }
            });
        } catch (Throwable t) {
            toast("Error Cast: " + t.getMessage());
        }
    }

    // ── Ciclo de vida / resultado ────────────────────────────────────
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (gestureDetector != null) gestureDetector.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onBackPressed() {
        finishWithResult();
    }

    private void finishWithResult() {
        Intent data = new Intent();
        RemoteMediaClient client = castClient();
        if (client != null && client.getMediaStatus() != null
                && client.getMediaStatus().getPlayerState() == MediaStatus.PLAYER_STATE_IDLE
                && client.getMediaStatus().getIdleReason() == MediaStatus.IDLE_REASON_FINISHED) {
            ended = true;
        }
        data.putExtra("position", currentPositionSeconds());
        data.putExtra("duration", currentDurationSeconds());
        data.putExtra("ended", ended);
        setResult(RESULT_OK, data);
        finish();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isInPictureInPictureMode() && player != null) {
            player.pause();
        }
    }

    @Override
    protected void onDestroy() {
        progressHandler.removeCallbacks(progressRunnable);
        try { unregisterReceiver(pipReceiver); } catch (Throwable ignored) {}
        if (castSessionManager != null) {
            try {
                castSessionManager.removeSessionManagerListener(castListener, CastSession.class);
            } catch (Throwable ignored) {}
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
