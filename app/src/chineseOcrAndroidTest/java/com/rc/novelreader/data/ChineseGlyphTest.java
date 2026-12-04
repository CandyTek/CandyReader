package com.rc.novelreader.data;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.Base64;
import com.rc.novelreader.sniff.PageResult.ChapterContent;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Arrays;
import java.util.HashMap;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChineseGlyphTest {
    private static Bitmap glyph(String text, int paper, int ink) {
        Bitmap b = Bitmap.createBitmap(64, 72, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(paper);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(ink);
        p.setTextSize(48);
        c.drawText(text, 8, 53, p);
        return b;
    }

    private static String png(Bitmap image) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, bytes));
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
    }

    @Test public void recognizesLightAndDarkHanAndRejectsNonHan() {
        assertEquals("山", GlyphOcr.predict(glyph("山", Color.BLACK, Color.WHITE)).accepted());
        assertEquals("林", GlyphOcr.predict(glyph("林", Color.TRANSPARENT, Color.BLACK)).accepted());
        assertEquals("", GlyphOcr.predict(glyph("A", Color.WHITE, Color.BLACK)).accepted());
        assertEquals("", GlyphOcr.predict(glyph("", Color.WHITE, Color.BLACK)).accepted());
    }

    @Test public void substitutesReadableTextAndPreservesUnknownImageInCachedChapter() throws Exception {
        long book = -System.nanoTime();
        ChapterContent page = new ChapterContent();
        page.glyphs = Arrays.asList("https://story.example/glyph/1", "https://story.example/glyph/2");
        page.glyphPixels = new HashMap<>();
        page.glyphPixels.put(page.glyphs.get(0), png(glyph("山", Color.WHITE, Color.BLACK)));
        page.glyphPixels.put(page.glyphs.get(1), png(glyph("", Color.WHITE, Color.BLACK)));
        page.text = "远\uFFFC\uE000近\uFFFC\uE001";
        try {
            String cached = GlyphImages.store(book, page, "https://story.example/read/1");
            assertEquals("远山近" + cached.substring(4), GlyphOcr.substitute(book, cached));
            assertEquals(2, GlyphImages.images(book, cached).size());
        } finally {
            File directory = Library.dir(book);
            File[] files = directory.listFiles();
            if (files != null) for (File file : files) file.delete();
            directory.delete();
        }
    }
}
