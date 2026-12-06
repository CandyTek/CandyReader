package com.rc.novelreader.data;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.io.IOException;

/** Finds horizontal lines on a rendered novel page from the gap between inked rows. */
final class PdfLines {
    private PdfLines() {}

    static String read(Bitmap page) throws IOException {
        int width = page.getWidth(), height = page.getHeight();
        int[] row = new int[width];
        Rect bounds = new Rect();
        StringBuilder text = new StringBuilder();
        for (int y = 0; y <= height; y++) {
            int first = width, last = -1;
            if (y < height) {
                page.getPixels(row, 0, width, 0, y, width, 1);
                for (int x = 0; x < width; x++) {
                    int rgb = row[x];
                    int luminance = ((rgb >> 16) & 255) + 2 * ((rgb >> 8) & 255) + (rgb & 255);
                    if (luminance < 4 * 180) {
                        first = Math.min(first, x);
                        last = x;
                    }
                }
            }
            if (last > first) {
                bounds.union(first, y, last + 1, y + 1);
            } else if (!bounds.isEmpty() && (y == height || y > bounds.bottom)) {
                if (bounds.height() >= 4 && bounds.width() >= 3) {
                    String line = GlyphOcr.readLine(page, bounds);
                    if (!line.isEmpty()) text.append(line).append('\n');
                }
                bounds.setEmpty();
            }
        }
        return text.toString();
    }
}
