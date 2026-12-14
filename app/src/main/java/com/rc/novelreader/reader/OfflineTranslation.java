package com.rc.novelreader.reader;

import android.content.res.AssetManager;
import android.util.LruCache;

import com.rc.novelreader.App;

import java.nio.charset.StandardCharsets;

/** One lazy model per enabled reader. Close and inference share the same lock, never on the UI thread. */
final class OfflineTranslation {
    private static native long create(AssetManager assets);
    private static native byte[] run(long model, byte[] input);
    private static native void destroy(long model);

    private long model;
    private volatile boolean closed;
    private final LruCache<String, String> recent = new LruCache<String, String>(512 * 1024) {
        @Override protected int sizeOf(String key, String value) {
            return 64 + key.length() + value.length();
        }
    };

    private synchronized String sentence(String text) {
        if (closed) return text;
        String hit = recent.get(text);
        if (hit != null) return hit;
        if (model == 0) {
            System.loadLibrary("noveltranslate");
            model = create(App.I.getAssets());
            if (model == 0) throw new IllegalStateException("Translation model unavailable");
        }
        byte[] bytes = run(model, TranslationText.normalize(text).getBytes(StandardCharsets.UTF_8));
        if (bytes == null) throw new IllegalStateException("Translation failed");
        String result = TranslationText.chinese(new String(bytes, StandardCharsets.UTF_8));
        recent.put(text, result);
        return result;
    }

    String translate(String text, TranslationText.Progress progress) {
        return TranslationText.translate(text, this::sentence,
                (done, total, prefix) -> !closed && progress.keepGoing(done, total, prefix));
    }

    void close() {
        closed = true;
        App.IO.execute(() -> {
            synchronized (this) {
                if (model != 0) destroy(model);
                model = 0;
                recent.evictAll();
            }
        });
    }
}
