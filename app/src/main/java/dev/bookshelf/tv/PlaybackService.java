package dev.bookshelf.tv;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@UnstableApi
public final class PlaybackService extends MediaSessionService {
    public static volatile PlaybackService active;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    private static final String CHANNEL = "bookshelf_playback";
    private static final int NOTIFICATION = 1001;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Runnable> listeners = new LinkedHashSet<>();
    private final PlaybackClock clock = new PlaybackClock();
    private final AtomicBoolean syncing = new AtomicBoolean();
    private final AtomicLong syncRevision = new AtomicLong();
    private ApiClient api;
    private PlaybackJournal journal;
    private ExoPlayer player;
    private MediaSession mediaSession;
    private JSONObject session;
    private PlaybackTimeline timeline;
    private String itemId;
    private String account;
    private String error;
    private String syncError;
    private boolean loading;
    private boolean destroyed;
    private boolean finalized;
    private volatile long generation;
    private double requestedStart = -1;
    private double lastPosition;
    private long lastCheckpoint;
    private long sleepAt;
    private float speed = 1f;

    public static void shutdown(Context context) {
        PlaybackService service = active;
        if (service != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) service.stopPlayback();
            else service.main.post(service::stopPlayback);
        } else context.stopService(new Intent(context, PlaybackService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        api = ApiClient.get(this);
        journal = PlaybackJournal.get(this);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Audiobook playback", NotificationManager.IMPORTANCE_LOW));
        DefaultMediaNotificationProvider provider = new DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION).setChannelId(CHANNEL).build();
        provider.setSmallIcon(R.drawable.ic_notification);
        setMediaNotificationProvider(provider);
        OkHttpDataSource.Factory http = new OkHttpDataSource.Factory(api.http()).setUserAgent("BookshelfTV/" + BuildConfig.VERSION_NAME);
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http)))
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
                .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK)
                .setSeekBackIncrementMs(30000).setSeekForwardIncrementMs(30000).build();
        speed = api.preferences().getFloat("playback_speed", 1f);
        if (!Float.isFinite(speed) || speed < 0.5f || speed > 2f) speed = 1f;
        player.setPlaybackSpeed(speed);
        player.addListener(new Player.Listener() {
            @Override public void onIsPlayingChanged(boolean playing) {
                clock.update(playing, SystemClock.elapsedRealtime());
                if (!playing && session != null) checkpoint(false);
                changed();
            }
            @Override public void onPositionDiscontinuity(Player.PositionInfo oldPosition, Player.PositionInfo newPosition, int reason) {
                if (session != null && reason == Player.DISCONTINUITY_REASON_SEEK) checkpoint(false);
                changed();
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED && session != null) {
                    lastPosition = duration();
                    checkpoint(true);
                }
                changed();
            }
            @Override public void onPlayerError(PlaybackException failure) {
                checkpoint(false);
                error = "Playback interrupted. Check your connection, then choose Retry.";
                changed();
            }
            @Override public void onMediaItemTransition(MediaItem item, int reason) { changed(); }
        });
        ForwardingPlayer remotePlayer = new ForwardingPlayer(player) {
            @Override public void seekBack() { seekBy(-30); }
            @Override public void seekForward() { seekBy(30); }
            @Override public void stop() { stopPlayback(); }
        };
        mediaSession = new MediaSession.Builder(this, remotePlayer).setSessionActivity(openPendingIntent()).build();
        addSession(mediaSession);
        active = this;
        main.post(tick);
        flush();
    }

    private PendingIntent openPendingIntent() {
        return PendingIntent.getActivity(this, 0, new Intent(this, PlaybackActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void loadingNotification() {
        startForeground(NOTIFICATION, new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("Bookshelf TV")
                .setContentText("Opening audiobook…").setContentIntent(openPendingIntent())
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT).setOngoing(true).build());
    }

    @Override public void onUpdateNotification(MediaSession session, boolean startInForegroundRequired) {
        if (loading) loadingNotification();
        else super.onUpdateNotification(session, startInForegroundRequired);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("itemId")) {
            String id = intent.getStringExtra("itemId");
            if (id != null && !id.isEmpty()) {
                loadingNotification();
                double start = intent.getDoubleExtra("startTime", -1);
                if (!id.equals(itemId) || (session == null && !loading) || player.getPlaybackState() == Player.STATE_ENDED) {
                    startItem(id, start);
                } else if (loading) {
                    if (start >= 0) requestedStart = start;
                } else if (error != null) {
                    retry();
                } else {
                    if (start >= 0) seek(start);
                    player.play();
                }
            }
            return START_NOT_STICKY;
        }
        return super.onStartCommand(intent, flags, startId);
    }

    @Override public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return api.isLoggedIn() ? mediaSession : null;
    }

    private void startItem(String id, double start) {
        ++generation;
        final long request = generation;
        checkpoint(true);
        loading = true;
        session = null;
        timeline = null;
        player.stop();
        player.clearMediaItems();
        itemId = id;
        requestedStart = start;
        lastPosition = 0;
        clock.reset(SystemClock.elapsedRealtime());
        account = PlaybackJournal.account(api);
        final String requestAccount = account;
        loading = true;
        error = null;
        changed();
        NETWORK.execute(() -> {
            JSONObject result = null;
            try {
                if (!api.isLoggedIn() || !requestAccount.equals(PlaybackJournal.account(api))) throw new IOException("Please sign in again");
                double pending = journal.pendingPosition(requestAccount, id);
                try { journal.flush(api); } catch (IOException ignored) { /* Retained in the journal for the next checkpoint. */ }
                if (generation != request || destroyed) return;
                result = api.post("/api/items/" + ApiClient.enc(id) + "/play", ApiClient.json(
                        "mediaPlayer", "Bookshelf TV / ExoPlayer", "supportedMimeTypes", new JSONArray()
                                .put("audio/mpeg").put("audio/mp4").put("audio/aac").put("audio/ogg")
                                .put("audio/opus").put("audio/flac").put("audio/x-flac").put("audio/wav"),
                        "deviceInfo", ApiClient.json("deviceId", api.deviceId(), "clientName", "Bookshelf TV",
                                "clientVersion", BuildConfig.VERSION_NAME, "manufacturer", android.os.Build.MANUFACTURER,
                                "model", android.os.Build.MODEL, "sdkVersion", android.os.Build.VERSION.SDK_INT)));
                JSONObject response = result;
                double resume = pending >= 0 ? pending : response.optDouble("currentTime", response.optDouble("startTime", 0));
                main.post(() -> {
                    if (destroyed || request != generation || !requestAccount.equals(PlaybackJournal.account(api)) || !api.isLoggedIn()) {
                        closeUnused(response, requestAccount);
                        return;
                    }
                    installSession(response, requestedStart >= 0 ? requestedStart : resume);
                });
            } catch (IOException | IllegalArgumentException failure) {
                if (result != null) closeUnused(result, requestAccount);
                main.post(() -> {
                    if (request != generation || destroyed) return;
                    loading = false;
                    error = api.isLoggedIn() ? "Could not open this audiobook. Check the server connection and choose Retry." : "Your session has ended. Sign in again.";
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    changed();
                });
            }
        });
    }

    private void installSession(JSONObject response, double resume) {
        try {
            if (response.optString("id").isEmpty()) throw new IllegalArgumentException("Missing playback session");
            JSONArray tracks = response.optJSONArray("audioTracks");
            if (tracks == null || tracks.length() == 0) throw new IllegalArgumentException("Missing audio tracks");
            List<PlaybackTimeline.Track> timing = new ArrayList<>(tracks.length());
            List<MediaItem> items = new ArrayList<>(tracks.length());
            for (int i = 0; i < tracks.length(); i++) {
                JSONObject track = tracks.optJSONObject(i);
                if (track == null || track.optString("contentUrl").isEmpty()) throw new IllegalArgumentException("Invalid audio track");
                timing.add(new PlaybackTimeline.Track(track.optDouble("startOffset", 0), track.optDouble("duration", 0)));
                // ABS HLS playlists describe the entire book; session.startTime is a resume position,
                // NOT an additional offset. audioTracks.startOffset remains authoritative for both modes.
                MediaItem.Builder item = new MediaItem.Builder().setMediaId(itemId + ":" + i)
                        .setUri(api.url(track.optString("contentUrl")))
                        .setMediaMetadata(new MediaMetadata.Builder().setTitle(response.optString("displayTitle", "Audiobook"))
                                .setArtist(response.optString("displayAuthor")).setIsPlayable(true).build());
                String mime = track.optString("mimeType");
                if (!mime.isEmpty()) item.setMimeType(mime);
                items.add(item.build());
            }
            timeline = new PlaybackTimeline(timing, response.optDouble("duration", 0));
            session = compactSession(response);
            finalized = false;
            lastPosition = timeline.clamp(resume);
            PlaybackTimeline.Position position = timeline.locate(lastPosition);
            loading = false;
            error = null;
            clock.reset(SystemClock.elapsedRealtime());
            player.setMediaItems(items, position.track, position.positionMs);
            player.prepare();
            player.play();
            checkpoint(false);
            changed();
        } catch (IllegalArgumentException failure) {
            closeUnused(response, account);
            loading = false;
            error = "The server returned an unusable audio stream. Choose Retry to reopen it.";
            stopForeground(STOP_FOREGROUND_REMOVE);
            changed();
        }
    }

    private static JSONObject compactSession(JSONObject source) {
        JSONObject copy = new JSONObject();
        String[] keys = {"id", "userId", "libraryId", "libraryItemId", "bookId", "episodeId", "mediaType",
                "mediaMetadata", "chapters", "displayTitle", "displayAuthor", "duration", "playMethod", "mediaPlayer",
                "deviceInfo", "serverVersion", "date", "dayOfWeek", "timeListening", "startTime", "currentTime", "startedAt", "updatedAt"};
        try { for (String key : keys) if (source.has(key)) copy.put(key, source.get(key)); }
        catch (JSONException invalid) { throw new IllegalArgumentException("Invalid playback session", invalid); }
        return copy;
    }

    private void closeUnused(JSONObject response, String owner) {
        if (response.optString("id").isEmpty()) return;
        JSONObject snapshot = compactSession(response);
        journal.save(owner, snapshot, true);
        flush();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            if (!api.isLoggedIn() && itemId != null) { stopPlayback(); return; }
            long now = SystemClock.elapsedRealtime();
            clock.update(player.isPlaying(), now);
            if (sleepAt != 0 && now >= sleepAt) { sleepAt = 0; player.pause(); }
            if (session != null && now - lastCheckpoint >= 10000) checkpoint(false);
            changed();
            main.postDelayed(this, 1000);
        }
    };

    private void checkpoint(boolean close) {
        if (session == null || timeline == null || finalized) return;
        clock.update(player.isPlaying(), SystemClock.elapsedRealtime());
        double position = player.getPlaybackState() == Player.STATE_ENDED ? duration() : position();
        lastPosition = position;
        JSONObject snapshot = compactSession(session);
        try {
            snapshot.put("currentTime", position);
            snapshot.put("duration", duration());
            snapshot.put("timeListening", clock.seconds());
            snapshot.put("updatedAt", System.currentTimeMillis());
        } catch (JSONException invalid) { throw new IllegalStateException(invalid); }
        journal.save(account, snapshot, close);
        lastCheckpoint = SystemClock.elapsedRealtime();
        if (close) finalized = true;
        flush();
    }

    private void flush() {
        long revision = syncRevision.incrementAndGet();
        if (!syncing.compareAndSet(false, true)) return;
        NETWORK.execute(() -> {
            String failure = null;
            try { journal.flush(api); }
            catch (IOException problem) { failure = "Progress saved on this TV • waiting to sync"; }
            finally { syncing.set(false); }
            String message = failure;
            main.post(() -> { if (!destroyed) { syncError = message; changed(); } });
            // Coalesce checkpoints during slow requests instead of growing an offline work queue.
            if (failure == null && revision != syncRevision.get()) flush();
        });
    }

    public void retry() {
        if (loading || itemId == null) return;
        double resume = session == null ? requestedStart : position();
        loadingNotification();
        startItem(itemId, resume);
    }

    public void toggle() {
        if (player.getPlaybackState() == Player.STATE_ENDED && session != null) {
            loadingNotification();
            startItem(itemId, 0);
        } else if (error != null) retry();
        else if (player.isPlaying() || player.getPlayWhenReady()) player.pause();
        else player.play();
        changed();
    }

    public void seekBy(double seconds) { seek(position() + seconds); }

    public void seek(double seconds) {
        if (timeline == null || session == null) return;
        if (finalized) {
            loadingNotification();
            startItem(itemId, seconds);
            return;
        }
        PlaybackTimeline.Position destination = timeline.locate(seconds);
        player.seekTo(destination.track, destination.positionMs);
        lastPosition = timeline.global(destination.track, destination.positionMs);
        checkpoint(false);
        changed();
    }

    public void setSpeed(float value) {
        if (!Float.isFinite(value) || value < 0.5f || value > 2f) return;
        clock.update(player.isPlaying(), SystemClock.elapsedRealtime());
        speed = value;
        player.setPlaybackSpeed(value);
        api.preferences().edit().putFloat("playback_speed", value).apply();
        changed();
    }

    public void setSleepMinutes(int minutes) {
        sleepAt = minutes > 0 ? SystemClock.elapsedRealtime() + minutes * 60000L : 0;
        changed();
    }

    public void stopPlayback() {
        ++generation;
        checkpoint(true);
        session = null;
        timeline = null;
        itemId = null;
        loading = false;
        sleepAt = 0;
        player.stop();
        player.clearMediaItems();
        changed();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    public String itemId() { return itemId; }
    public String title() { return session == null ? "Opening your audiobook…" : session.optString("displayTitle", "Audiobook"); }
    public String author() { return session == null ? "" : session.optString("displayAuthor"); }
    public boolean isPlaying() { return player.isPlaying(); }
    boolean intendsPlayback() { return player.getPlayWhenReady(); }
    public boolean isLoading() { return loading || (error == null && player.getPlaybackState() == Player.STATE_BUFFERING); }
    public boolean isReady() { return session != null && !loading; }
    public boolean isEnded() { return player.getPlaybackState() == Player.STATE_ENDED; }
    public String error() { return error; }
    public String syncMessage() { return syncError; }
    public float speed() { return speed; }
    public long sleepRemainingMs() { return Math.max(0, sleepAt - SystemClock.elapsedRealtime()); }
    public double duration() { return timeline == null ? 0 : timeline.duration; }
    public JSONArray chapters() { JSONArray result = session == null ? null : session.optJSONArray("chapters"); return result == null ? new JSONArray() : result; }
    public double position() {
        if (timeline == null) return lastPosition;
        if (player.getPlaybackState() == Player.STATE_ENDED) return timeline.duration;
        if (player.getMediaItemCount() == 0) return lastPosition;
        return timeline.global(player.getCurrentMediaItemIndex(), player.getCurrentPosition());
    }
    public void addListener(Runnable listener) { listeners.add(listener); listener.run(); }
    public void removeListener(Runnable listener) { listeners.remove(listener); }
    private void changed() { for (Runnable listener : new ArrayList<>(listeners)) listener.run(); }

    @Override public void onTaskRemoved(Intent rootIntent) {
        if (!player.getPlayWhenReady()) stopPlayback();
    }

    @Override public void onDestroy() {
        ++generation;
        checkpoint(true);
        session = null;
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        if (active == this) active = null;
        listeners.clear();
        mediaSession.release();
        player.release();
        super.onDestroy();
    }
}
