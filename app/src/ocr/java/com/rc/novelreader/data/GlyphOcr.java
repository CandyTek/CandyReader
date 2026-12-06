package com.rc.novelreader.data;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;

import com.googlecode.tesseract.android.TessBaseAPI;
import com.rc.novelreader.App;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.WeakHashMap;

/** Only compiled into the optional offline OCR build. Raw cached chapters always retain the images. */
public final class GlyphOcr {
    private GlyphOcr() {}
    private static TessBaseAPI engine;
    static final class Prediction {
        final String text;
        final int confidence;
        final boolean confirmed;
        Prediction(String text, int confidence, boolean confirmed) { this.text = text; this.confidence = confidence; this.confirmed = confirmed; }
        String accepted() {
            return confirmed && confidence >= 92 && text.length() == 1 && text.charAt(0) >= 0x3400 && text.charAt(0) <= 0x9FFF ? text : "";
        }
    }
    private static final Map<Bitmap, Prediction> recognized = new WeakHashMap<>();

    private static TessBaseAPI engine() throws IOException {
        if (engine != null) return engine;
        File dir = new File(App.I.getFilesDir(), "offline-ocr/tessdata");
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Cannot create OCR model directory");
        File model = new File(dir, "chi_sim.traineddata");
        if (!model.isFile()) {
            File tmp = File.createTempFile("model", ".tmp", dir);
            try {
                try (InputStream in = App.I.getAssets().open("ocr/chi_sim.traineddata"); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
                }
                if (!tmp.renameTo(model)) throw new IOException("Cannot install OCR model");
            } finally { if (tmp.exists()) tmp.delete(); }
        }
        TessBaseAPI api = new TessBaseAPI();
        if (!api.init(dir.getParent(), "chi_sim")) { api.recycle(); throw new IOException("Cannot load OCR model"); }
        api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_CHAR);
        return engine = api;
    }

    static synchronized Prediction predict(Bitmap bitmap) {
        Prediction old = recognized.get(bitmap);
        if (old != null) return old;
        try {
            TessBaseAPI api = engine();
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_CHAR);
            Bitmap padded = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(padded);
            canvas.drawColor(Color.WHITE);
            Paint ink = new Paint(Paint.FILTER_BITMAP_FLAG);
            if ((bitmap.getPixel(0, 0) >>> 24) < 32)
                ink.setColorFilter(new PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(bitmap, null, new RectF(16, 16, 80, 80), ink);
            api.setImage(padded);
            String text = api.getUTF8Text();
            String single = text == null ? "" : text.trim();
            int confidence = api.meanConfidence();
            api.clear();
            // A second segmentation must recover both known neighbours and the same character.
            Bitmap line = Bitmap.createBitmap(232, 96, Bitmap.Config.ARGB_8888);
            Canvas row = new Canvas(line);
            row.drawColor(Color.WHITE);
            Paint printed = new Paint(Paint.ANTI_ALIAS_FLAG);
            printed.setColor(Color.BLACK);
            printed.setTextSize(64);
            row.drawText("山", 13, 72, printed);
            row.drawBitmap(padded, 68, 0, null);
            row.drawText("山", 155, 72, printed);
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE);
            api.setImage(line);
            String context = api.getUTF8Text();
            boolean confirmed = context != null && context.replaceAll("\\s+", "").equals("山" + single + "山");
            Prediction result = new Prediction(single, confidence, confirmed);
            api.clear();
            line.recycle();
            padded.recycle();
            recognized.put(bitmap, result);
            return result;
        } catch (IOException | RuntimeException | LinkageError ignored) {
            return new Prediction("", 0, false);
        }
    }

    public static boolean pageOcrAvailable() { return true; }

    static synchronized String readPage(Bitmap page) throws IOException {
        TessBaseAPI api = engine();
        try {
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
            api.setImage(page);
            String text = api.getUTF8Text();
            return text == null ? "" : text;
        } finally { api.clear(); }
    }

    public static String substitute(long book, String raw) {
        return GlyphSubstitution.apply(book, raw);
    }
}
