package com.rc.novelreader.data;

/** Default build. The reader renders the original inline images. */
public final class GlyphOcr {
    private GlyphOcr() {}
    public static boolean pageOcrAvailable() { return false; }
    static String readPage(android.graphics.Bitmap page) { return ""; }
    public static String substitute(long book, String raw) { return raw; }
}
