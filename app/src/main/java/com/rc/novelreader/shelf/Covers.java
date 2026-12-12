package com.rc.novelreader.shelf;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.LruCache;
import android.widget.ImageView;

import com.rc.novelreader.App;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Events;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Cover images: memory + disk cache, with a generated title cover as placeholder and fallback. */
public final class Covers {
    private Covers() {}

    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    // Main-thread state. Each recycled view keeps only its latest request, and views
    // waiting for the same URL share one read. A long fling cannot flood App.IO.
    private static final Map<ImageView, Binding> waiting = new WeakHashMap<>();
    private static final Set<String> loading = new HashSet<>();

    private static final class Binding {
        final String url, title;

        Binding(String url, String title) {
            this.url = url;
            this.title = title;
        }
    }

    public static void load(final ImageView view, final Book b) {
        load(view, b.cover, b.title);
    }

    public static void load(ImageView view, String url, String title) {
        Binding old = (Binding) view.getTag();
        if (old != null && old.url.equals(url) && old.title.equals(title)) {
            Bitmap cached = MEM.get(url);
            if (cached != null) view.setImageBitmap(cached);
            return;
        }
        waiting.remove(view);
        Binding binding = new Binding(url, title);
        view.setTag(binding);
        Bitmap hit = url.isEmpty() ? null : MEM.get(url);
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        view.setImageDrawable(new TitleCover(title));
        if (!url.isEmpty()) {
            waiting.put(view, binding);
            loadWaiting();
        }
    }

    private static void loadWaiting() {
        for (Binding b : waiting.values()) {
            if (loading.size() >= 2) break;
            final String url = b.url;
            if (!loading.add(url)) continue;
            App.IO.execute(() -> {
                final Bitmap bmp = read(url);
                App.MAIN.post(() -> deliver(url, bmp));
            });
        }
    }

    private static void deliver(String url, Bitmap bmp) {
        loading.remove(url);
        Bitmap captured = MEM.get(url);
        if (captured != null) bmp = captured;
        else if (bmp != null) MEM.put(url, bmp);
        Iterator<Map.Entry<ImageView, Binding>> it = waiting.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ImageView, Binding> request = it.next();
            if (!url.equals(request.getValue().url)) continue;
            if (bmp != null) request.getKey().setImageBitmap(bmp);
            it.remove();
        }
        loadWaiting();
    }

    private static File file(String url) {
        return new File(new File(App.I.getCacheDir(), "covers"), Integer.toHexString(url.hashCode()) + "_" + url.length());
    }

    public static boolean inMemory(String url) { return MEM.get(url) != null; }

    public static void store(String url, Bitmap bitmap, long book) {
        MEM.put(url, bitmap);
        Events.post(Events.BOOK, book);
        App.IO.execute(() -> {
            File target = file(url), dir = target.getParentFile(), tmp = null;
            try {
                if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return;
                tmp = File.createTempFile("cover-", ".tmp", dir);
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return;
                }
                tmp.renameTo(target);
            } catch (java.io.IOException ignored) {
            } finally {
                if (tmp != null) tmp.delete();
            }
        });
    }

    private static Bitmap read(String url) {
        try {
            File f = file(url);
            if (!f.exists()) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (o.outWidth / sample > 600 || o.outHeight / sample > 800) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(f.getPath(), o);
            if (bmp == null) f.delete();
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    /** A plain book cover drawn from the title. */
    static final class TitleCover extends Drawable {
        private static final int[] COLORS = {0xFF2F6F62, 0xFF7A4E3A, 0xFF3F5B8C, 0xFF6B4C7E, 0xFF8A6A2B, 0xFF4E6E3F, 0xFF8C3F4D};
        private final String title;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint spine = new Paint();
        private StaticLayout layout;
        private int layoutWidth;

        TitleCover(String title) {
            this.title = title == null ? "" : title;
            bg.setColor(COLORS[Math.abs(this.title.hashCode() % COLORS.length)]);
            spine.setColor(0x33FFFFFF);
            text.setColor(0xFFF4EFE4);
            text.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        }

        @Override
        public void draw(Canvas c) {
            Rect r = getBounds();
            c.drawRect(r, bg);
            c.drawRect(r.left + r.width() * 0.07f, r.top, r.left + r.width() * 0.09f, r.bottom, spine);
            int w = (int) (r.width() * 0.72f);
            if (w <= 0) return;
            if (layout == null || layoutWidth != r.width()) {
                layoutWidth = r.width();
                text.setTextSize(layoutWidth * 0.15f);
                layout = StaticLayout.Builder.obtain(title, 0, title.length(), text, w)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(4)
                        .setEllipsize(android.text.TextUtils.TruncateAt.END).build();
            }
            c.save();
            c.translate(r.left + r.width() * 0.17f, r.top + Math.max(r.height() * 0.12f, (r.height() * 0.8f - layout.getHeight()) / 2f));
            layout.draw(c);
            c.restore();
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }
}
