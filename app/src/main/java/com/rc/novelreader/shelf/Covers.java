package com.rc.novelreader.shelf;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.LruCache;
import android.widget.ImageView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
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

    /** Each title keeps the same jacket across the grid, book sheet and opening animation. */
    static final class TitleCover extends Drawable {
        private static final int[] COLORS = {0xFF385B72, 0xFF354767, 0xFF73618A, 0xFF22665D,
                0xFF30657C, 0xFF506445, 0xFF95503D, 0xFF82475B, 0xFF82602F};
        private static final int[] ART = {R.drawable.cover_forest, R.drawable.cover_mountains, R.drawable.cover_lake};
        private final String title;
        private final Drawable landscape;
        private final Paint shading = new Paint();
        private final Paint spine = new Paint();
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private StaticLayout layout;

        TitleCover(String title) {
            this.title = title == null ? "" : title;
            int hash = this.title.hashCode();
            int key = (hash ^ (hash >>> 16)) & Integer.MAX_VALUE;
            shading.setColor(COLORS[key % COLORS.length]);
            landscape = App.I.getDrawable(ART[key / COLORS.length % ART.length]);
            text.setColor(0xFFFFFAED);
            text.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        }

        @Override
        protected void onBoundsChange(Rect r) {
            if (r.isEmpty()) return;
            landscape.setBounds(r.left, r.top + Math.round(r.height() * 0.54f), r.right, r.bottom);
            shading.setShader(new LinearGradient(0, r.top + r.height() * 0.35f, 0, r.bottom, shading.getColor(),
                    0xFFDFCEAB, Shader.TileMode.CLAMP));
            spine.setShader(new LinearGradient(r.left, 0, r.left + r.width() * 0.105f, 0,
                    new int[]{0x38000000, 0x05FFFFFF, 0x49000000, 0x38FFFFFF, 0x00FFFFFF},
                    new float[]{0, 0.44f, 0.63f, 0.74f, 1}, Shader.TileMode.CLAMP));
            layout = null;
        }

        private StaticLayout typeset(int width) {
            int area = Math.max(1, Math.round(width * 0.81f));
            text.setTextSize(width * 0.155f);
            // Keep a short title together when it would otherwise wrap by just one character.
            float length = text.measureText(title);
            if (area > 1 && length > area && length < area * 1.26f) {
                // Round down, since an integral glyph advance can otherwise push the last letter over.
                text.setTextSize(Math.max(1, (int) (text.getTextSize() * (area - 1) / length)));
            } else if (length > area * 2.6f) text.setTextSize(width * 0.112f);
            StaticLayout.Builder builder = StaticLayout.Builder.obtain(title, 0, title.length(), text, area)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).setMaxLines(3)
                    .setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                builder.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED);
            }
            return builder.build();
        }

        @Override
        public void draw(Canvas c) {
            Rect r = getBounds();
            if (r.isEmpty()) return;
            c.drawRect(r, shading);
            landscape.draw(c);
            c.drawRect(r, spine);
            if (layout == null) layout = typeset(r.width());
            c.save();
            c.translate(r.left + r.width() * 0.125f, r.top + r.height() * 0.34f - layout.getHeight() / 2f);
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
