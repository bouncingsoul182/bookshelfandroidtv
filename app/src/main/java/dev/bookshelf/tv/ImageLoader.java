package dev.bookshelf.tv;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ImageLoader implements AutoCloseable {
    private final ApiClient api;
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };
    private volatile boolean closed;
    ImageLoader(ApiClient api) { this.api = api; }
    void load(String id, ImageView view, int width) {
        if (closed || id.isEmpty()) return;
        String key = id + ":" + width;
        view.setTag(key);
        Bitmap cached = cache.get(key);
        if (cached != null) { view.setImageBitmap(cached); return; }
        workers.execute(() -> {
            try {
                byte[] bytes = api.cover(id, width);
                Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (image == null || closed) return;
                cache.put(key, image);
                main.post(() -> { if (!closed && key.equals(view.getTag())) view.setImageBitmap(image); });
            } catch (IOException ignored) { /* The title remains visible when a cover is unavailable. */ }
        });
    }
    @Override public void close() { closed = true; workers.shutdownNow(); main.removeCallbacksAndMessages(null); cache.evictAll(); }
}
