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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.media3.common.util.UnstableApi;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@UnstableApi
public final class PlaybackActivity extends Activity {
    private static final int BACKGROUND = TvUi.BG;
    private static final int TEXT = TvUi.TEXT;
    private static final int MUTED = TvUi.MUTED;
    private static final int ACCENT = TvUi.GOLD;
    private static final ExecutorService COVERS = Executors.newFixedThreadPool(2);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable update = this::render;
    private PlaybackService service;
    private TextView title, author, chapter, elapsed, remaining, state, coverPlaceholder;
    private ImageView cover;
    private Button play, rewind, forward, chapters, speed, sleep, retry, bookmarks;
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
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xff17253a, BACKGROUND, 0xff101923}));
        LinearLayout root = column();
        root.setPadding(dp(28), dp(12), dp(28), dp(12));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -1));
        setContentView(scroll);

        LinearLayout header = row();
        TextView brand = text("BOOKSHELF TV  /  NOW PLAYING", 14, ACCENT);
        brand.setLetterSpacing(0.14f);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        Button browse = button("Back to library", () -> finish());
        header.addView(browse);
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(36)));

        LinearLayout content = row();
        content.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(-1, -2);
        contentParams.topMargin = dp(8);
        root.addView(content, contentParams);

        android.widget.FrameLayout artwork = new android.widget.FrameLayout(this);
        artwork.setBackground(shape(0xff243248, 0xff354860, 18));
        coverPlaceholder = text("B\nBOOKSHELF", 28, ACCENT);
        coverPlaceholder.setGravity(Gravity.CENTER);
        coverPlaceholder.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        artwork.addView(coverPlaceholder, new android.widget.FrameLayout.LayoutParams(-1, -1));
        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setContentDescription("Audiobook cover");
        artwork.addView(cover, new android.widget.FrameLayout.LayoutParams(-1, -1));
        content.addView(artwork, new LinearLayout.LayoutParams(dp(176), dp(176)));

        LinearLayout details = column();
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, -2, 1);
        detailsParams.leftMargin = dp(32);
        content.addView(details, detailsParams);
        title = text("Opening your audiobook…", 26, TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setMaxLines(3);
        details.addView(title);
        author = text("", 18, MUTED);
        paddedTop(author, 8);
        details.addView(author);
        chapter = text("", 16, ACCENT);
        paddedTop(chapter, 10);
        chapter.setMaxLines(2);
        details.addView(chapter);
        state = text("Connecting to your library…", 14, MUTED);
        paddedTop(state, 8);
        details.addView(state);
        retry = button("Retry playback", () -> {
            if (service != null) service.retry();
            else launch(getIntent());
        });
        retry.setVisibility(View.GONE);
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(-2, dp(48));
        retryParams.topMargin = dp(10);
        details.addView(retry, retryParams);

        seek = new SeekBar(this);
        seek.setMax(10000);
        seek.setProgressTintList(ColorStateList.valueOf(ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(ACCENT));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0xff3b4960));
        seek.setContentDescription("Book position. Left and right seek thirty seconds.");
        seek.setBackground(buttonBackground());
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(-1, dp(32));
        seekParams.topMargin = dp(10);
        root.addView(seek, seekParams);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && service != null) elapsed.setText(time(service.duration() * progress / 10000.0));
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (service != null) service.seek(service.duration() * bar.getProgress() / 10000.0);
            }
        });
        seek.setOnKeyListener((view, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && service != null) service.seekBy(keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -30 : 30);
            return true;
        });
        LinearLayout times = row();
        elapsed = text("0:00", 14, MUTED);
        remaining = text("", 14, MUTED);
        remaining.setGravity(Gravity.END);
        times.addView(elapsed, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(remaining, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(times);

        LinearLayout transport = row();
        transport.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams transportParams = new LinearLayout.LayoutParams(-1, dp(52));
        transportParams.topMargin = dp(6);
        root.addView(transport, transportParams);
        rewind = button("− 30 sec", () -> { if (service != null) service.seekBy(-30); });
        play = button("Play", () -> { if (service != null) service.toggle(); });
        forward = button("+ 30 sec", () -> { if (service != null) service.seekBy(30); });
        transport.addView(rewind, controlParams(0.9f));
        transport.addView(play, controlParams(1.2f));
        transport.addView(forward, controlParams(0.9f));
        play.setTextSize(21);
        play.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        play.requestFocus();
        play.setContentDescription("Play or pause");
        rewind.setContentDescription("Rewind 30s");
        forward.setContentDescription("Forward 30s");

        LinearLayout options = row();
        LinearLayout.LayoutParams optionParams = new LinearLayout.LayoutParams(-1, dp(48));
        optionParams.topMargin = dp(6);
        root.addView(options, optionParams);
        chapters = button("Chapters", this::showChapters);
        chapters.setContentDescription("Chapters");
        bookmarks = button("Bookmarks", this::showBookmarks);
        speed = button("Speed · 1×", this::showSpeeds);
        sleep = button("Sleep · Off", this::showSleep);
        Button stop = button("Stop playback", () -> { if (service != null) service.stopPlayback(); finish(); });
        options.addView(chapters, controlParams(1));
        options.addView(bookmarks, controlParams(1));
        options.addView(speed, controlParams(1));
        options.addView(sleep, controlParams(1));
        options.addView(stop, controlParams(1));
        TextView hint = text("D-pad to navigate • OK to select • Back keeps your book playing", 12, MUTED);
        hint.setGravity(Gravity.CENTER);
        paddedTop(hint, 6);
        root.addView(hint);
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
        play.setEnabled(service != null && !service.isLoading());
        rewind.setEnabled(ready);
        forward.setEnabled(ready);
        seek.setEnabled(ready);
        chapters.setEnabled(ready && service.chapters().length() > 0);
        speed.setEnabled(ready);
        sleep.setEnabled(ready);
        if (service == null) {
            label(title, "Your listening space");
            label(author, "Choose an audiobook from your library to begin.");
            label(state, launchError != null ? launchError : "Waiting for playback…");
            retry.setVisibility(launchError != null ? View.VISIBLE : View.GONE);
            return;
        }
        label(title, service.title());
        label(author, service.author());
        String problem = service.error();
        label(state, problem != null ? problem : service.isLoading() ? "Buffering audio…"
                : service.syncMessage() != null ? service.syncMessage()
                : service.isEnded() ? "Book complete" : service.isPlaying() ? "Playing • progress syncs automatically" : "Paused");
        state.setTextColor(problem == null ? MUTED : 0xffffb6a8);
        retry.setVisibility(problem == null ? View.GONE : View.VISIBLE);
        label(play, service.isEnded() ? "Play again" : service.isPlaying() ? "Pause" : "Play");
        bookmarks.setEnabled(ready);
        if (ready && play.isEnabled() && focusWhenReady) {
            focusWhenReady = false;
            play.requestFocus();
        }
        double position = service.position(), duration = service.duration();
        if (!dragging) {
            seek.setProgress(duration > 0 ? (int) Math.round(Math.min(1, position / duration) * 10000) : 0);
            label(elapsed, time(position));
        }
        label(remaining, time(duration) + "  ·  −" + time(Math.max(0, duration - position)) + " remaining");
        label(speed, "Speed · " + String.format(Locale.US, "%s×", service.speed()));
        label(sleep, service.sleepRemainingMs() > 0 ? "Sleep · " + (int) Math.ceil(service.sleepRemainingMs() / 60000.0) + " min" : "Sleep · Off");
        JSONArray list = service.chapters();
        String current = "";
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry != null && entry.optDouble("start", 0) <= position) current = "CHAPTER " + (i + 1) + "  ·  " + entry.optString("title", "Chapter " + (i + 1));
        }
        label(chapter, current);
        if (service.itemId() != null && !service.itemId().equals(coverId)) loadCover(service.itemId());
    }

    private static void label(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private void loadCover(String item) {
        coverId = item;
        cover.setImageDrawable(null);
        coverPlaceholder.setVisibility(View.VISIBLE);
        ApiClient api = ApiClient.get(getApplicationContext());
        WeakReference<PlaybackActivity> target = new WeakReference<>(this);
        COVERS.execute(() -> {
            Bitmap image = null;
            try {
                byte[] bytes = api.cover(item, 480);
                image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            } catch (IOException ignored) { /* The title remains visible when artwork is unavailable. */ }
            Bitmap result = image;
            new Handler(Looper.getMainLooper()).post(() -> {
                PlaybackActivity activity = target.get();
                if (activity == null || activity.isDestroyed() || !item.equals(activity.coverId) || result == null) return;
                activity.cover.setImageBitmap(result);
                activity.coverPlaceholder.setVisibility(View.GONE);
            });
        });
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

    private LinearLayout column() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout; }
    private LinearLayout row() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.HORIZONTAL); layout.setGravity(Gravity.CENTER_VERTICAL); return layout; }
    private TextView text(String value, int size, int color) { TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color); return view; }
    private void paddedTop(View view, int amount) { view.setPadding(0, dp(amount), 0, 0); }
    private LinearLayout.LayoutParams controlParams(float weight) { LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, weight); params.setMargins(dp(5), dp(3), dp(5), dp(3)); return params; }
    private Button button(String label, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setTextSize(15);
        view.setContentDescription(label);
        view.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_focused}, {}}, new int[]{0xff66758b, 0xff071b22, TEXT}));
        view.setAllCaps(false);
        view.setPadding(dp(16), dp(4), dp(16), dp(4));
        view.setMinHeight(dp(44));
        view.setMinimumHeight(dp(44));
        view.setBackground(buttonBackground());
        view.setFocusable(true);
        view.setOnClickListener(clicked -> action.run());
        return view;
    }
    private StateListDrawable buttonBackground() {
        StateListDrawable drawable = new StateListDrawable();
        drawable.addState(new int[]{android.R.attr.state_focused}, shape(ACCENT, Color.WHITE, 10));
        drawable.addState(new int[]{android.R.attr.state_pressed}, shape(0xff4bbfa9, Color.WHITE, 10));
        drawable.addState(new int[]{-android.R.attr.state_enabled}, shape(0xff182237, 0xff23324a, 10));
        drawable.addState(new int[]{}, shape(0xff25344c, 0xff4a607d, 10));
        return drawable;
    }
    private GradientDrawable shape(int fill, int stroke, int radius) { GradientDrawable drawable = new GradientDrawable(); drawable.setColor(fill); drawable.setCornerRadius(dp(radius)); drawable.setStroke(dp(2), stroke); return drawable; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    static String time(double seconds) {
        long total = Math.max(0, (long) seconds);
        long hours = total / 3600, minutes = total / 60 % 60, rest = total % 60;
        return hours > 0 ? String.format(Locale.US, "%d:%02d:%02d", hours, minutes, rest) : String.format(Locale.US, "%d:%02d", minutes, rest);
    }
}
