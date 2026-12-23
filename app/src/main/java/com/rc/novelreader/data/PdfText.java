package com.rc.novelreader.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.PdfRendererPreV;
import android.graphics.pdf.RenderParams;
import android.graphics.pdf.content.PdfPageTextContent;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.ext.SdkExtensions;

import com.rc.novelreader.R;
import com.rc.novelreader.util.BookParser;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** Reads embedded text first, then recognizes image pages with the bundled offline recognizer. */
public final class PdfText {
    private PdfText() {}

    public static boolean supported() {
        return hasTextLayerApi() || GlyphOcr.pageOcrAvailable();
    }

    private static boolean hasTextLayerApi() {
        return Build.VERSION.SDK_INT >= 35 || (Build.VERSION.SDK_INT >= 31
                && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13);
    }

    public interface Progress {
        void page(int page, int total) throws IOException;
    }

    static BookParser.Parsed read(Context ctx, File file, String name, Progress progress) throws IOException {
        if (!supported()) throw new IOException(ctx.getString(R.string.pdf_text_unavailable));
        StringBuilder text = new StringBuilder();
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) {
            if (Build.VERSION.SDK_INT >= 35 || !hasTextLayerApi()) {
                try (PdfRenderer renderer = new PdfRenderer(fd)) {
                    for (int i = 0; i < renderer.getPageCount(); i++) {
                        if (progress != null) progress.page(i + 1, renderer.getPageCount());
                        try (PdfRenderer.Page page = renderer.openPage(i)) {
                            int before = text.length();
                            if (Build.VERSION.SDK_INT >= 35) appendBlocks(ctx, text, page.getTextContents());
                            if (before == text.length() && GlyphOcr.pageOcrAvailable()) {
                                recognize(ctx, text, page.getWidth(), page.getHeight(), bitmap ->
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY));
                            }
                        }
                    }
                }
            } else {
                try (PdfRendererPreV renderer = new PdfRendererPreV(fd)) {
                    for (int i = 0; i < renderer.getPageCount(); i++) {
                        if (progress != null) progress.page(i + 1, renderer.getPageCount());
                        try (PdfRendererPreV.Page page = renderer.openPage(i)) {
                            int before = text.length();
                            appendBlocks(ctx, text, page.getTextContents());
                            if (before == text.length() && GlyphOcr.pageOcrAvailable()) {
                                recognize(ctx, text, page.getWidth(), page.getHeight(), bitmap -> page.render(bitmap,
                                        null, null, new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).build()));
                            }
                        }
                    }
                }
            }
        }
        BookParser.Parsed result = BookParser.splitTxt(name, text.toString());
        if (result.sections.isEmpty()) throw new IOException(ctx.getString(R.string.pdf_no_text));
        return result;
    }

    private interface DrawPage { void render(Bitmap bitmap); }

    private static void recognize(Context ctx, StringBuilder text, int width, int height, DrawPage page) throws IOException {
        if (width < 1 || height < 1) return;
        float scale = Math.min(3f, 2048f / Math.max(width, height));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap);
            append(ctx, text, GlyphOcr.readPage(bitmap));
        } catch (LinkageError e) {
            throw new IOException(ctx.getString(R.string.pdf_ocr_failed), e);
        } finally { bitmap.recycle(); }
    }

    private static void appendBlocks(Context ctx, StringBuilder text, List<PdfPageTextContent> blocks) throws IOException {
        if (Build.VERSION.SDK_INT < 35 && (Build.VERSION.SDK_INT < 31
                || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) < 13))
            throw new IOException(ctx.getString(R.string.pdf_text_unavailable));
        for (PdfPageTextContent block : blocks) append(ctx, text, block.getText());
    }

    private static void append(Context ctx, StringBuilder text, String value) throws IOException {
        value = value.trim();
        if (value.isEmpty()) return;
        // Compressed PDFs can expand far beyond their file size when split into lines and chapters.
        if (value.length() > 8_000_000 - text.length()) throw new IOException(ctx.getString(R.string.pdf_text_too_large));
        text.append(value).append('\n');
    }
}
