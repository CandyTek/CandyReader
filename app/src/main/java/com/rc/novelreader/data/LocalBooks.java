package com.rc.novelreader.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.OpenableColumns;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.BookParser;
import com.rc.novelreader.util.Texts;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Books imported from a file, clipboard or the text of a displayed web page. */
public final class LocalBooks {
    private LocalBooks() {}

    public enum PdfMode { ASK, ORIGINAL, TEXT }
    public static final long CHOOSE_PDF_MODE = -2;

    public static long importText(String title, String text, GlyphImages.Snapshot glyphs) throws IOException {
        BookParser.Parsed book = BookParser.fromText(title, text);
        if (book.sections.isEmpty()) throw new IOException(App.I.getString(R.string.no_readable_text));
        return store(book, null, java.util.UUID.randomUUID().toString(), glyphs);
    }

    /** Blocks. @return the id of the new shelf book */
    public static long importFile(Context ctx, Uri uri) throws IOException {
        return importFile(ctx, uri, PdfMode.ORIGINAL, null);
    }

    /** ASK imports other formats normally and returns CHOOSE_PDF_MODE before copying a PDF. */
    public static long importFile(Context ctx, Uri uri, PdfMode mode, PdfText.Progress progress) throws IOException {
        return importFile(ctx, uri, displayName(ctx, uri), null, mode, progress);
    }

    public static String displayName(Context ctx, Uri uri) {
        String name = "";
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0 && c.getString(i) != null) name = c.getString(i);
            }
        } catch (RuntimeException ignored) {
        }
        if (name.isEmpty() && uri.getLastPathSegment() != null) name = uri.getLastPathSegment();
        return name;
    }

    /** A restored picker task may replay the file that was committing when the activity saved its state. */
    public static long importFile(Context ctx, Uri uri, String name, String importId, PdfMode mode,
                                  PdfText.Progress progress) throws IOException {
        if (importId == null) importId = java.util.UUID.randomUUID().toString();
        else {
            Book existing = Db.bookByKey("local:" + importId);
            if (existing == null) existing = Db.bookByKey("local:pdf:" + importId);
            if (existing != null) return existing.id;
        }
        String lowerName = name.toLowerCase(java.util.Locale.ROOT);
        boolean pdf = lowerName.endsWith(".pdf") || "application/pdf".equals(ctx.getContentResolver().getType(uri));
        if (pdf && mode == PdfMode.ASK) return CHOOSE_PDF_MODE;
        File tmp = File.createTempFile("import-", ".tmp", ctx.getCacheDir());
        try {
            long size = 0;
            InputStream source = ctx.getContentResolver().openInputStream(uri);
            if (source == null) throw new IOException(ctx.getString(R.string.sh_file_unreadable));
            try (BufferedInputStream in = new BufferedInputStream(source); OutputStream out = new FileOutputStream(tmp)) {
                if (!pdf) {
                    in.mark(5);
                    pdf = in.read() == '%' && in.read() == 'P' && in.read() == 'D' && in.read() == 'F' && in.read() == '-';
                    in.reset();
                    if (pdf && mode == PdfMode.ASK) return CHOOSE_PDF_MODE;
                }
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if ((size += n) > com.rc.novelreader.util.BookFiles.MAX_BYTES)
                        throw new IOException(ctx.getString(R.string.sh_file_too_large));
                }
            }
            BookParser.Parsed p;
            if (pdf && mode == PdfMode.TEXT) {
                p = PdfText.read(ctx, tmp, name, progress);
            } else if (pdf) {
                p = new BookParser.Parsed();
                try (android.os.ParcelFileDescriptor fd = android.os.ParcelFileDescriptor.open(tmp, android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                     android.graphics.pdf.PdfRenderer renderer = new android.graphics.pdf.PdfRenderer(fd)) {
                    for (int i = 0; i < renderer.getPageCount(); i++) {
                        BookParser.Section section = new BookParser.Section();
                        section.title = ctx.getString(R.string.pdf_page, i + 1, renderer.getPageCount());
                        p.sections.add(section);
                    }
                }
            } else if (isZip(tmp)) {
                boolean word;
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(tmp)) {
                    word = zip.getEntry("word/document.xml") != null;
                }
                p = word ? BookParser.parseDocx(tmp, name) : BookParser.parseEpub(tmp);
            } else {
                if (lowerName.endsWith(".docx") || lowerName.endsWith(".epub"))
                    throw new IOException(ctx.getString(R.string.sh_invalid_archive));
                byte[] all = new byte[(int) tmp.length()];
                try (InputStream in = new FileInputStream(tmp)) {
                    int off = 0;
                    for (int n; off < all.length && (n = in.read(all, off, all.length - off)) > 0; ) off += n;
                }
                p = BookParser.splitTxt(name, BookParser.decode(all));
            }
            if (p.sections.isEmpty()) throw new IOException(ctx.getString(R.string.sh_no_readable_text));
            if (p.title.isEmpty()) p.title = name.replaceAll("\\.[A-Za-z0-9]{2,5}$", "");
            return store(p, pdf && mode != PdfMode.TEXT ? tmp : null, importId, null);
        } finally {
            tmp.delete();
        }
    }

    private static boolean isZip(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return in.read() == 'P' && in.read() == 'K';
        }
    }

    public static File pdfFile(long id) { return new File(Library.dir(id), "original.pdf"); }

    private static long store(BookParser.Parsed p, File pdf, String importId, GlyphImages.Snapshot glyphs) throws IOException {
        long now = System.currentTimeMillis();
        Book b = new Book();
        b.urlKey = (pdf == null ? "local:" : "local:pdf:") + importId;
        b.title = Texts.or(p.title, "?");
        b.author = p.author;
        b.inShelf = true;
        b.addedAt = b.lastReadAt = now;
        // "checked" so nothing ever treats the list as incomplete
        b.lastCheckAt = now;
        b.chapterCount = p.sections.size();
        b.lastChapter = p.sections.get(p.sections.size() - 1).title;
        SQLiteDatabase db = Db.get();
        db.beginTransaction();
        boolean stored = false;
        try {
            Db.insert(b);
            if (glyphs != null) glyphs.store(b.id);
            if (pdf != null) {
                File dir = Library.dir(b.id);
                if ((!dir.isDirectory() && !dir.mkdirs()) || !pdf.renameTo(pdfFile(b.id)))
                    throw new IOException(App.I.getString(R.string.sh_pdf_save_failed));
            }
            int idx = 0;
            for (BookParser.Section s : p.sections) {
                long id = Db.insertChapter(b.id, idx, s.title, "", b.urlKey + ":" + idx);
                if (pdf == null) Library.write(Library.file(b.id, id), s.text);
                ContentValues v = new ContentValues();
                v.put("cached", 1);
                db.update("chapters", v, "id=?", new String[]{String.valueOf(id)});
                idx++;
            }
            db.setTransactionSuccessful();
            stored = true;
        } finally {
            try {
                if (!stored && b.id > 0) Library.deleteDir(Library.dir(b.id));
            } finally { db.endTransaction(); }
        }
        Events.post(Events.SHELF, b.id);
        return b.id;
    }
}
