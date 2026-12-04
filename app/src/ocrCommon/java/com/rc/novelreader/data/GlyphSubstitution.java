package com.rc.novelreader.data;

import android.graphics.Bitmap;
import java.util.Map;

/** Applies an OCR build's decisions to a display copy, preserving unresolved inline images. */
final class GlyphSubstitution {
    static String apply(long book, String raw) {
        Map<Character, Bitmap> images = GlyphImages.images(book, raw);
        if (images.isEmpty()) return raw;
        StringBuilder shown = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            Bitmap image = c == GlyphImages.OBJECT && i + 1 < raw.length() ? images.get(raw.charAt(i + 1)) : null;
            String value = image == null ? "" : GlyphOcr.predict(image).accepted();
            if (value.isEmpty()) shown.append(c);
            else { shown.append(value); i++; }
        }
        return shown.toString();
    }
}
