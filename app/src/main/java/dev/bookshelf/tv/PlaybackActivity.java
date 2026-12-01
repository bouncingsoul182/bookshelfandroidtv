package dev.bookshelf.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.media3.common.util.UnstableApi;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static dev.bookshelf.tv.TvUi.*;

@UnstableApi
public final class PlaybackActivity extends Activity {
    private static final int DEFAULT_ATMOSPHERE = 0xff2d393a;
    private static final int TRANSPORT_SURFACE = 0x33ffffff;
    private static final int WARNING = 0xffffb6a8;
    private static final int SEEK_MAX = 10000;
    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] FOCUSED = {android.R.attr.state_focused};
    private static final int[] PRESSED = {android.R.attr.state_pressed};
    private static final int[] NORMAL = {};
    private static final ColorStateList CONTROL_INK = new ColorStateList(
            new int[][]{DISABLED, FOCUSED, PRESSED, NORMAL}, new int[]{0xff89959f, BG, BG, TEXT});
    private static final ColorStateList PRIMARY_INK = new ColorStateList(
            new int[][]{DISABLED, NORMAL}, new int[]{0xff89959f, BG});
    private static final ColorStateList SEEK_INK = new ColorStateList(
            new int[][]{DISABLED, FOCUSED, NORMAL}, new int[]{0xff66727b, TEXT, GOLD});
    private static final ExecutorService COVERS = Executors.newFixedThreadPool(2);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable update = this::render;
    private PlaybackService service;
    private TextView title, author, chapter, elapsed, remaining, status, notice;
    private ScrollView screen;
    private ImageView cover, coverPlaceholder;
    private ImageButton play, rewind, forward;
    private Button browse, chapters, speed, sleep, retry, bookmarks, stop;
    private SeekBar seek;
    private boolean dragging;
    private boolean started;
    private String coverId;
    private String launchError;
    private boolean focusWhenReady = true;

    public static void open(Context context, String itemId) {
        Intent intent = new Intent(context, PlaybackActivity.class).putExtra("itemId", itemId);
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        buildScreen();
        launch(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        launch(intent);
    }

    private void launch(Intent intent) {
        String item = intent.getStringExtra("itemId");
        if (item == null || item.isEmpty()) return;
        try {
            Intent command = new Intent(this, PlaybackService.class).putExtra("itemId", item);
            if (intent.hasExtra("startTime")) command.putExtra("startTime", intent.getDoubleExtra("startTime", -1));
            ContextCompat.startForegroundService(this, command);
            launchError = null;
        } catch (IllegalStateException | SecurityException failure) {
            launchError = "Android could not start playback. Return to the library and try again.";
        }
    }

    private void buildScreen() {
        int width = getResources().getConfiguration().screenWidthDp;
        int height = getResources().getConfiguration().screenHeightDp;
        boolean compact = height < 440;
        int side = Math.max(Math.max(20, Math.round(width * 0.05f)), (width - 1120) / 2);
        int gutter = compact ? 8 : 14;

        screen = new ScrollView(this);
        screen.setFillViewport(true);
        screen.setVerticalScrollBarEnabled(false);
        screen.setBackground(backdrop(DEFAULT_ATMOSPHERE));
        LinearLayout root = vertical(this);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(side), dp(compact ? 10 : 20), dp(side), dp(compact ? 12 : 22));
        root.setClipChildren(false);
        screen.addView(root, new ScrollView.LayoutParams(-1, -2));
        setContentView(screen);

        LinearLayout header = row(this);
        browse = playerButton("Back", R.drawable.ic_arrow_back, Color.TRANSPARENT, this::finish);
        browse.setId(View.generateViewId());
        header.addView(browse, new LinearLayout.LayoutParams(-2, dp(40)));
        TextView brand = eyebrow(this, "BOOKSHELF TV", 11, MUTED);
        brand.setGravity(Gravity.END);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        addBelow(root, header, 0);

        LinearLayout hero = row(this);
        hero.setClipChildren(false);
        addBelow(root, hero, gutter);
        FrameLayout artwork = new FrameLayout(this);
        artwork.setBackground(shape(0xff202a31, compact ? 14 : 20, 0, this));
        artwork.setClipToOutline(true);
        artwork.setElevation(dp(compact ? 8 : 18));
        coverPlaceholder = new ImageView(this);
        coverPlaceholder.setImageResource(R.drawable.ic_headphones);
        coverPlaceholder.setImageTintList(ColorStateList.valueOf(GOLD));
        int artworkSize = Math.max(116, Math.min(350, Math.min(width / 3, height - 164)));
        int mark = dp(artworkSize / 5);
        artwork.addView(coverPlaceholder, new FrameLayout.LayoutParams(mark, mark, Gravity.CENTER));
        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setContentDescription("Audiobook cover");
        cover.setVisibility(View.INVISIBLE);
        artwork.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        hero.addView(artwork, new LinearLayout.LayoutParams(dp(artworkSize), dp(artworkSize)));

        LinearLayout details = vertical(this);
        details.setClipChildren(false);
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, -2, 1);
        detailsParams.setMarginStart(dp(compact ? 24 : 44));
        hero.addView(details, detailsParams);
        status = eyebrow(this, "CONNECTING", compact ? 10 : 11, GOLD);
        details.addView(status);
        title = ellipsis(this, "Opening your audiobook…", compact ? 30 : 44, TEXT, 2);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        addBelow(details, title, compact ? 4 : 7);
        author = ellipsis(this, "", compact ? 15 : 20, MUTED, 1);
        addBelow(details, author, compact ? 3 : 5);
        chapter = ellipsis(this, "", compact ? 12 : 15, GOLD, 1);
        addBelow(details, chapter, compact ? 6 : 12);
        notice = text(this, "", compact ? 12 : 14, MUTED);
        addBelow(details, notice, 6);
        for (TextView metadata : new TextView[]{author, chapter, notice}) metadata.setVisibility(View.GONE);
        retry = playerButton("Retry playback", 0, TRANSPORT_SURFACE, () -> {
            if (service != null) service.retry();
            else launch(getIntent());
        });
        retry.setId(View.generateViewId());
        retry.setNextFocusUpId(browse.getId());
        retry.setNextFocusDownId(R.id.player_seek);
        retry.setVisibility(View.GONE);
        details.addView(retry, margin(this, -2, 40, 0, 0));

        buildTimeline(details, compact);
        buildTransport(details, compact);
        buildOptions(root, compact, width, gutter);
        browse.setNextFocusDownId(R.id.player_seek);
        seek.setNextFocusUpId(browse.getId());
        browse.requestFocus();
    }

    private void buildTimeline(LinearLayout details, boolean compact) {
        seek = new SeekBar(this);
        seek.setId(R.id.player_seek);
        seek.setMax(SEEK_MAX);
        seek.setProgressTintList(SEEK_INK);
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0xff64717a));
        GradientDrawable thumb = shape(Color.WHITE, 10, 0, this);
        thumb.setSize(dp(compact ? 11 : 13), dp(compact ? 11 : 13));
        seek.setThumb(thumb);
        seek.setThumbTintList(SEEK_INK);
        seek.setContentDescription("Book position. Left and right seek thirty seconds.");
        seek.setDefaultFocusHighlightEnabled(false);
        StateListDrawable halo = new StateListDrawable();
        halo.addState(FOCUSED, shape(0x1affffff, 9, GOLD, this));
        halo.addState(NORMAL, shape(Color.TRANSPARENT, 9, 0, this));
        seek.setBackground(halo);
        seek.setPadding(dp(10), 0, dp(10), 0);
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(-1, dp(compact ? 30 : 38));
        seekParams.topMargin = dp(compact ? 5 : 12);
        details.addView(seek, seekParams);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && service != null) showTimes(service.duration() * progress / SEEK_MAX, service.duration());
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (service != null) service.seek(service.duration() * bar.getProgress() / SEEK_MAX);
            }
        });
        seek.setOnKeyListener((view, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && service != null) service.seekBy(keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -30 : 30);
            return true;
        });
        LinearLayout times = row(this);
        times.setPaddingRelative(dp(10), 0, dp(10), 0);
        elapsed = text(this, "0:00", compact ? 12 : 14, TEXT);
        remaining = text(this, "", compact ? 12 : 14, MUTED);
        elapsed.setFontFeatureSettings("tnum");
        remaining.setFontFeatureSettings("tnum");
        remaining.setGravity(Gravity.END);
        times.addView(elapsed, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(remaining);
        details.addView(times);
    }

    private void buildTransport(LinearLayout details, boolean compact) {
        LinearLayout transport = row(this);
        transport.setGravity(Gravity.CENTER);
        transport.setClipChildren(false);
        addBelow(details, transport, compact ? 7 : 13);
        int secondarySize = dp(compact ? 44 : 54), primarySize = dp(compact ? 56 : 72);
        rewind = transportButton("Rewind 30s", R.drawable.ic_rewind_30, false, () -> { if (service != null) service.seekBy(-30); });
        play = transportButton("Play", R.drawable.ic_play_arrow, true, () -> { if (service != null) service.toggle(); });
        forward = transportButton("Forward 30s", R.drawable.ic_forward_30, false, () -> { if (service != null) service.seekBy(30); });
        play.setId(R.id.player_play);
        seek.setNextFocusDownId(R.id.player_play);
        transport.addView(rewind, new LinearLayout.LayoutParams(secondarySize, secondarySize));
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(primarySize, primarySize);
        playParams.setMarginStart(dp(16));
        playParams.setMarginEnd(dp(16));
        transport.addView(play, playParams);
        transport.addView(forward, new LinearLayout.LayoutParams(secondarySize, secondarySize));
        for (ImageButton button : new ImageButton[]{play, rewind, forward}) button.setNextFocusUpId(R.id.player_seek);
    }

    private void buildOptions(LinearLayout root, boolean compact, int width, int gutter) {
        LinearLayout options = row(this);
        options.setPadding(0, dp(gutter), 0, 0);
        addBelow(root, options, 0);
        boolean showIcons = width >= 760;
        chapters = playerButton("Chapters", showIcons ? R.drawable.ic_chapters : 0, TRANSPORT_SURFACE, this::showChapters);
        bookmarks = playerButton("Bookmarks", showIcons ? R.drawable.ic_bookmark_outline : 0, TRANSPORT_SURFACE, this::showBookmarks);
        speed = playerButton("Speed · 1×", showIcons ? R.drawable.ic_speed : 0, TRANSPORT_SURFACE, this::showSpeeds);
        sleep = playerButton("Sleep · Off", showIcons ? R.drawable.ic_sleep : 0, TRANSPORT_SURFACE, this::showSleep);
        stop = playerButton("Stop playback", showIcons ? R.drawable.ic_stop : 0, TRANSPORT_SURFACE, () -> {
            if (service != null) service.stopPlayback();
            finish();
        });
        stop.setContentDescription("Stop playback");
        for (Button button : new Button[]{chapters, bookmarks, speed, sleep, stop}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(compact ? 40 : 48), 1);
            if (options.getChildCount() > 0) params.setMarginStart(dp(compact ? 6 : 10));
            options.addView(button, params);
        }
    }

    private final Runnable connect = new Runnable() {
        @Override public void run() {
            if (!started) return;
            PlaybackService next = PlaybackService.active;
            if (next != service) {
                if (service != null) service.removeListener(update);
                service = next;
                if (service != null) service.addListener(update);
            }
            if (service == null) render();
            handler.postDelayed(this, 500);
        }
    };

    @Override protected void onStart() {
        super.onStart();
        started = true;
        handler.post(connect);
    }

    @Override protected void onStop() {
        started = false;
        handler.removeCallbacksAndMessages(null);
        if (service != null) service.removeListener(update);
        service = null;
        super.onStop();
    }

    private void render() {
        if (!started) return;
        boolean ready = service != null && service.isReady();
        boolean loading = service != null && service.isLoading();
        String problem = service == null ? null : service.error();
        JSONArray list = service != null ? service.chapters() : null;
        stop.setEnabled(service != null && service.itemId() != null);
        play.setEnabled(ready || problem != null);
        rewind.setEnabled(ready);
        forward.setEnabled(ready);
        seek.setEnabled(ready);
        chapters.setEnabled(ready && list.length() > 0);
        speed.setEnabled(ready);
        sleep.setEnabled(ready);
        bookmarks.setEnabled(ready);
        if (service == null) {
            boolean opening = launchError == null && coverId == null && getIntent().hasExtra("itemId");
            label(status, launchError != null ? "PLAYBACK UNAVAILABLE" : opening ? "CONNECTING" : "STANDBY");
            label(title, launchError != null ? "Couldn’t start playback" : opening ? "Opening your audiobook…" : "Nothing playing");
            optionalLabel(author, opening ? "" : "Pick an audiobook from your library when you’re ready.");
            optionalLabel(chapter, "");
            showNotice(launchError, launchError != null);
            seek.setProgress(0);
            showTimes(0, 0);
            setPlaybackAction("Play", R.drawable.ic_play_arrow);
            label(speed, "Speed · 1×");
            label(sleep, "Sleep · Off");
            if (coverId != null) loadCover(null);
            return;
        }
        label(title, service.title());
        optionalLabel(author, service.author());
        boolean playing = service.isPlaying();
        boolean ended = service.isEnded();
        label(status, problem != null ? "PLAYBACK INTERRUPTED" : loading ? "BUFFERING"
                : ended ? "BOOK COMPLETE" : playing ? "NOW PLAYING" : "PAUSED");
        showNotice(problem != null ? problem : service.syncMessage(), problem != null);
        if (ended) setPlaybackAction("Play again", R.drawable.ic_replay);
        else if (playing || (loading && service.intendsPlayback())) setPlaybackAction("Pause", R.drawable.ic_pause);
        else setPlaybackAction("Play", R.drawable.ic_play_arrow);
        if (ready && problem == null && focusWhenReady) {
            View focused = getCurrentFocus();
            focusWhenReady = (focused == browse || focused == null) && !play.requestFocus();
        }
        double position = service.position(), duration = service.duration();
        if (!dragging) {
            seek.setProgress(duration > 0 ? (int) Math.round(Math.min(1, position / duration) * SEEK_MAX) : 0);
            showTimes(position, duration);
        }
        float rate = service.speed();
        label(speed, "Speed · " + (rate == 1f ? "1" : Float.toString(rate)) + "×");
        long sleepMs = service.sleepRemainingMs();
        label(sleep, sleepMs > 0 ? "Sleep · " + ((sleepMs + 59_999) / 60_000) + " min" : "Sleep · Off");
        String current = "";
        for (int i = list.length() - 1; i >= 0; i--) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null || entry.optDouble("start", 0) > position) continue;
            String number = "Chapter " + (i + 1);
            String name = entry.optString("title");
            current = name.trim().isEmpty() || name.equalsIgnoreCase(number) ? number : number + "  ·  " + name;
            break;
        }
        optionalLabel(chapter, current);
        if (!Objects.equals(service.itemId(), coverId)) loadCover(service.itemId());
    }

    private static void label(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private static void optionalLabel(TextView view, String value) {
        label(view, value);
        view.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showNotice(String message, boolean canRetry) {
        optionalLabel(notice, message == null ? "" : message);
        notice.setTextColor(canRetry ? WARNING : MUTED);
        int visibility = canRetry ? View.VISIBLE : View.GONE;
        if (retry.getVisibility() != visibility) {
            retry.setVisibility(visibility);
            browse.setNextFocusDownId(canRetry ? retry.getId() : R.id.player_seek);
            seek.setNextFocusUpId(canRetry ? retry.getId() : browse.getId());
        }
    }

    private void setPlaybackAction(String description, int icon) {
        if (description.contentEquals(play.getContentDescription())) return;
        play.setContentDescription(description);
        play.setImageResource(icon);
    }

    private void showTimes(double position, double duration) {
        label(elapsed, duration > 0 ? time(position) + "  /  " + time(duration) : "0:00");
        label(remaining, duration > 0 ? time(duration - position) + " left" : "");
    }

    private void loadCover(String item) {
        coverId = item;
        cover.setImageDrawable(null);
        cover.setVisibility(View.INVISIBLE);
        coverPlaceholder.setVisibility(View.VISIBLE);
        screen.setBackground(backdrop(DEFAULT_ATMOSPHERE));
        if (item == null) return;
        ApiClient api = ApiClient.get(getApplicationContext());
        WeakReference<PlaybackActivity> target = new WeakReference<>(this);
        COVERS.execute(() -> {
            Bitmap image = null;
            try {
                byte[] bytes = api.cover(item, 480);
                image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            } catch (IOException ignored) { /* The title remains visible when artwork is unavailable. */ }
            Bitmap result = image;
            int atmosphere = result == null ? DEFAULT_ATMOSPHERE : coverAtmosphere(result);
            new Handler(Looper.getMainLooper()).post(() -> {
                PlaybackActivity activity = target.get();
                if (activity == null || activity.isDestroyed() || !item.equals(activity.coverId) || result == null) return;
                activity.cover.setImageBitmap(result);
                activity.cover.setVisibility(View.VISIBLE);
                activity.coverPlaceholder.setVisibility(View.GONE);
                activity.screen.setBackground(backdrop(atmosphere));
            });
        });
    }

    private static int coverAtmosphere(Bitmap image) {
        int red = 0, green = 0, blue = 0, total = 0;
        // Bias a small sampling grid toward colorful pixels, then darken for legible controls.
        for (int y = 1; y < 10; y += 2) {
            for (int x = 1; x < 10; x += 2) {
                int pixel = image.getPixel(image.getWidth() * x / 10, image.getHeight() * y / 10);
                if (Color.alpha(pixel) < 128) continue;
                int r = Color.red(pixel), g = Color.green(pixel), b = Color.blue(pixel);
                int weight = 8 + Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                red += r * weight;
                green += g * weight;
                blue += b * weight;
                total += weight;
            }
        }
        if (total == 0) return DEFAULT_ATMOSPHERE;
        return ColorUtils.blendARGB(0xff22282d, Color.rgb(red / total, green / total, blue / total), 0.27f);
    }

    private void showChapters() {
        if (service == null) return;
        JSONArray list = service.chapters();
        if (list.length() == 0) return;
        String[] labels = new String[list.length()];
        int selected = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            labels[i] = entry == null ? "Chapter " + (i + 1) : time(entry.optDouble("start", 0)) + "  ·  " + entry.optString("title", "Chapter " + (i + 1));
            if (entry != null && entry.optDouble("start", 0) <= service.position()) selected = i;
        }
        new AlertDialog.Builder(this).setTitle("Chapters").setSingleChoiceItems(labels, selected, (dialog, which) -> {
            JSONObject entry = list.optJSONObject(which);
            if (service != null && entry != null) service.seek(entry.optDouble("start", 0));
            dialog.dismiss();
        }).setNegativeButton("Cancel", null).show();
    }

    private void showBookmarks() {
        if (service == null || service.itemId() == null) return;
        String item = service.itemId();
        double position = service.position();
        ApiClient api = ApiClient.get(getApplicationContext());
        WeakReference<PlaybackActivity> target = new WeakReference<>(this);
        COVERS.execute(() -> {
            try {
                JSONArray all = api.user().optJSONArray("bookmarks");
                JSONArray found = new JSONArray();
                if (all != null) for (int i = 0; i < all.length(); i++) {
                    JSONObject mark = all.optJSONObject(i);
                    if (mark != null && item.equals(mark.optString("libraryItemId"))) found.put(mark);
                }
                new Handler(Looper.getMainLooper()).post(() -> {
                    PlaybackActivity activity = target.get();
                    if (activity != null && activity.started && activity.service != null && item.equals(activity.service.itemId())) {
                        activity.bookmarkList(item, position, found);
                    }
                });
            } catch (IOException failure) { bookmarkResult(target, "Could not load bookmarks. Check the server connection."); }
        });
    }

    private void bookmarkList(String item, double position, JSONArray found) {
        String[] labels = new String[found.length() + 1];
        labels[0] = "+ Add bookmark at " + time(position);
        for (int i = 0; i < found.length(); i++) {
            JSONObject mark = found.optJSONObject(i);
            labels[i + 1] = time(mark.optDouble("time", 0)) + "  ·  " + mark.optString("title", "Bookmark");
        }
        new AlertDialog.Builder(this).setTitle("Bookmarks").setItems(labels, (dialog, which) -> {
            if (which == 0) addBookmark(item, position);
            else if (service != null && item.equals(service.itemId())) service.seek(found.optJSONObject(which - 1).optDouble("time", 0));
        }).setNegativeButton("Cancel", null).show();
    }

    private void addBookmark(String item, double position) {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setText("Bookmark at " + time(position));
        name.setSelectAllOnFocus(true);
        int padding = dp(20);
        name.setPadding(padding, padding, padding, padding);
        new AlertDialog.Builder(this).setTitle("Add bookmark").setView(name).setPositiveButton("Save", (dialog, which) -> {
            String title = name.getText().toString().trim();
            if (title.isEmpty()) title = "Bookmark at " + time(position);
            String bookmarkTitle = title;
            ApiClient api = ApiClient.get(getApplicationContext());
            WeakReference<PlaybackActivity> target = new WeakReference<>(this);
            COVERS.execute(() -> {
                try {
                    api.post("/api/me/item/" + ApiClient.enc(item) + "/bookmark",
                            ApiClient.json("time", (long) Math.floor(position), "title", bookmarkTitle));
                    bookmarkResult(target, "Bookmark saved at " + time(position));
                } catch (IOException failure) { bookmarkResult(target, "Could not save bookmark. Check the server connection and try again."); }
            });
        }).setNegativeButton("Cancel", null).show();
    }

    private static void bookmarkResult(WeakReference<PlaybackActivity> target, String message) {
        new Handler(Looper.getMainLooper()).post(() -> {
            PlaybackActivity activity = target.get();
            if (activity != null && activity.started) new AlertDialog.Builder(activity).setTitle("Bookmarks")
                    .setMessage(message).setPositiveButton("OK", null).show();
        });
    }

    private void showSpeeds() {
        if (service == null) return;
        float[] values = {0.5f, 0.75f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f};
        String[] labels = {"0.5×", "0.75×", "1× · Original speed", "1.1×", "1.25×", "1.5×", "1.75×", "2×"};
        int selected = 2;
        for (int i = 0; i < values.length; i++) if (values[i] == service.speed()) selected = i;
        new AlertDialog.Builder(this).setTitle("Listening speed").setSingleChoiceItems(labels, selected, (dialog, which) -> {
            if (service != null) service.setSpeed(values[which]);
            dialog.dismiss();
        }).setNegativeButton("Cancel", null).show();
    }

    private void showSleep() {
        int[] values = {0, 15, 30, 45, 60, 90};
        String[] labels = {"Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes", "90 minutes"};
        new AlertDialog.Builder(this).setTitle("Pause after…").setItems(labels, (dialog, which) -> {
            if (service != null) service.setSleepMinutes(values[which]);
        }).setNegativeButton("Cancel", null).show();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (service != null) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_HEADSETHOOK: service.toggle(); return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY: if (!service.isPlaying()) service.toggle(); return true;
                case KeyEvent.KEYCODE_MEDIA_PAUSE: if (service.isPlaying()) service.toggle(); return true;
                case KeyEvent.KEYCODE_MEDIA_REWIND: service.seekBy(-30); return true;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: service.seekBy(30); return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT: jumpChapter(true); return true;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS: jumpChapter(false); return true;
                case KeyEvent.KEYCODE_MEDIA_STOP: service.stopPlayback(); finish(); return true;
                default: break;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private void jumpChapter(boolean next) {
        JSONArray list = service.chapters();
        double position = service.position();
        double target = next ? service.duration() : 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) continue;
            double start = entry.optDouble("start", 0);
            if (next && start > position + 0.5) { target = start; break; }
            if (!next && start < position - 3) target = start;
        }
        service.seek(target);
    }

    private void addBelow(LinearLayout parent, View view, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        parent.addView(view, params);
    }

    private Button playerButton(String label, int icon, int surface, Runnable action) {
        Button button = new Button(this);
        styleControl(button, surface, false);
        button.setText(label);
        button.setTextSize(13);
        button.setTextColor(CONTROL_INK);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(8), 0, dp(8), 0);
        if (icon != 0) {
            Drawable glyph = getDrawable(icon);
            glyph.setBounds(0, 0, dp(17), dp(17));
            button.setCompoundDrawablesRelative(glyph, null, null, null);
            button.setCompoundDrawableTintList(CONTROL_INK);
            button.setCompoundDrawablePadding(dp(6));
        }
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private ImageButton transportButton(String label, int icon, boolean primary, Runnable action) {
        ImageButton button = new ImageButton(this);
        styleControl(button, primary ? GOLD : TRANSPORT_SURFACE, true);
        button.setContentDescription(label);
        button.setImageResource(icon);
        button.setImageTintList(primary ? PRIMARY_INK : CONTROL_INK);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int inset = dp(primary ? 13 : 10);
        button.setPadding(inset, inset, inset, inset);
        button.setOnFocusChangeListener((view, focused) -> {
            float scale = focused ? 1.09f : 1f;
            view.animate().scaleX(scale).scaleY(scale).setDuration(130).start();
        });
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void styleControl(View view, int surface, boolean circular) {
        int radius = circular ? 48 : 13;
        StateListDrawable states = new StateListDrawable();
        states.addState(DISABLED, shape(0xff273139, radius, 0, this));
        states.addState(FOCUSED, shape(TEXT, radius, 0, this));
        states.addState(PRESSED, shape(GOLD, radius, 0, this));
        states.addState(NORMAL, shape(surface, radius, 0, this));
        view.setDefaultFocusHighlightEnabled(false);
        view.setStateListAnimator(null);
        view.setBackgroundTintList(null);
        view.setBackground(states);
        view.setFocusable(true);
    }

    private int dp(int value) { return TvUi.dp(this, value); }
    static String time(double seconds) {
        long total = Math.max(0, (long) seconds);
        long hours = total / 3600, minutes = total / 60 % 60, rest = total % 60;
        return hours > 0 ? String.format(Locale.US, "%d:%02d:%02d", hours, minutes, rest) : String.format(Locale.US, "%d:%02d", minutes, rest);
    }
}
