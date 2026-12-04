package com.rc.novelreader.data;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import com.rc.novelreader.App;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Chinese single-glyph recognition using the bundled PP-OCRv5 mobile recognizer. */
public final class GlyphOcr {
    private GlyphOcr() {}
    private static native boolean initialize(AssetManager assets);
    private static native int recognize(int[] pixels, int alphabetSize);
    private static List<String> alphabet;
    private static final int WIDTH = 64, HEIGHT = 48;
    private static final WeakHashMap<Bitmap, Prediction> cache = new WeakHashMap<>();
    private static final Prediction UNKNOWN = new Prediction("", 0, false);

    static final class Prediction {
        final String text;
        final int confidence;
        private final boolean trusted;
        Prediction(String text, int confidence, boolean trusted) {
            this.text = text;
            this.confidence = confidence;
            this.trusted = trusted;
        }
        String accepted() { return trusted ? text : ""; }
    }

    private static boolean load() throws IOException {
        if (alphabet != null) return true;
        System.loadLibrary("chineseocr");
        AssetManager assets = App.I.getAssets();
        List<String> labels = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                assets.open("chinese-ocr/characters.txt"), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null;) labels.add(line);
        }
        if (labels.isEmpty() || !initialize(assets)) return false;
        alphabet = labels;
        return true;
    }

    static synchronized Prediction predict(Bitmap bitmap) {
        Prediction old = cache.get(bitmap);
        if (old != null) return old;
        try {
            if (!load()) return UNKNOWN;
        } catch (IOException | LinkageError e) {
            return UNKNOWN;
        }
        Bitmap mask = ink(bitmap);
        Prediction result = UNKNOWN;
        if (mask != null) {
            try {
                result = read(mask, 48);
                if (result.accepted().isEmpty()) {
                    Prediction second = read(mask, 40);
                    if (!second.accepted().isEmpty() && result.text.isEmpty()) result = second;
                    else if (!second.text.isEmpty() && result.text.equals(second.text)
                            && Math.max(result.confidence, second.confidence) >= 80) {
                        result = new Prediction(result.text, Math.max(result.confidence, second.confidence), true);
                    }
                    if (result.accepted().isEmpty()) {
                        // Some transparent glyphs also carry detail in their RGB pixels and side bearings.
                        Prediction original = read(bitmap, 48);
                        if (!original.accepted().isEmpty() &&
                                (original.text.equals(result.text) || original.text.equals(second.text))) result = original;
                    }
                }
            } finally { mask.recycle(); }
        }
        cache.put(bitmap, result);
        return result;
    }

    private static int gray(int color) {
        return (77 * Color.red(color) + 150 * Color.green(color) + 29 * Color.blue(color)) >> 8;
    }

    /** Crops the ink and normalizes light-on-dark and transparent text to black on white. */
    private static Bitmap ink(Bitmap source) {
        int w = source.getWidth(), h = source.getHeight();
        int[] pixels = new int[w * h];
        source.getPixels(pixels, 0, w, 0, 0, w, h);
        int[] corners = {pixels[0], pixels[w - 1], pixels[w * (h - 1)], pixels[pixels.length - 1]};
        int clear = 0, light = 0;
        for (int color : corners) {
            if (Color.alpha(color) < 32) clear++;
            if (gray(color) >= 128) light++;
        }
        int left = w, top = h, right = -1, bottom = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x, color = pixels[i];
            int density = clear >= 3 ? 255 : light >= 2 ? 255 - gray(color) : gray(color);
            int shade = 255 - Color.alpha(color) * density / 255;
            pixels[i] = Color.rgb(shade, shade, shade);
            if (shade < 215) {
                left = Math.min(left, x); right = Math.max(right, x);
                top = Math.min(top, y); bottom = Math.max(bottom, y);
            }
        }
        if (right < left || bottom < top) return null;
        return Bitmap.createBitmap(pixels, top * w + left, w, right - left + 1, bottom - top + 1,
                Bitmap.Config.ARGB_8888);
    }

    private static Prediction read(Bitmap ink, int size) {
        Bitmap canvas = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[WIDTH * HEIGHT];
        try {
            float scale = (float) size / Math.max(ink.getWidth(), ink.getHeight());
            int w = Math.max(1, Math.round(ink.getWidth() * scale)), h = Math.max(1, Math.round(ink.getHeight() * scale));
            int x = (WIDTH - w) / 2, y = (HEIGHT - h) / 2;
            Canvas c = new Canvas(canvas);
            c.drawColor(Color.WHITE);
            c.drawBitmap(ink, null, new Rect(x, y, x + w, y + h), new Paint(Paint.FILTER_BITMAP_FLAG));
            canvas.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT);
        } finally { canvas.recycle(); }
        int prediction = recognize(pixels, alphabet.size());
        if (prediction == 0) return UNKNOWN;
        String label = alphabet.get(prediction / 101 - 1);
        if (label.codePointCount(0, label.length()) != 1
                || !Character.isIdeographic(label.codePointAt(0))) return UNKNOWN;
        int confidence = prediction % 101;
        return new Prediction(label, confidence, confidence >= 95);
    }

    public static String substitute(long book, String raw) { return GlyphSubstitution.apply(book, raw); }
}
