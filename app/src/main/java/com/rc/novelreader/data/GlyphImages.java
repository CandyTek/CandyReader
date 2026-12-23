package com.rc.novelreader.data;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import com.rc.novelreader.net.Http;
import com.rc.novelreader.sniff.PageResult.ChapterContent;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Inline character images belong to their book, including when it is backed up or read offline. */
public final class GlyphImages {
    private GlyphImages() {}
    public static final char OBJECT = '\uFFFC';
    private static final int FIRST = 0xE000, COUNT = 6400;
    private static final LruCache<String, Bitmap> bitmaps = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };

    private static Map<Character, File> files(long book) {
        Map<Character, File> out = new HashMap<>();
        File[] files = Library.dir(book).listFiles((dir, name) -> name.startsWith("glyph-") && name.endsWith(".img"));
        if (files != null) for (File f : files) {
            String name = f.getName();
            if (name.matches("glyph-[0-9a-f]{4}-[0-9a-f]{64}\\.img"))
                out.put((char) Integer.parseInt(name.substring(6, 10), 16), f);
        }
        return out;
    }

    private static String digest(String url) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder text = new StringBuilder();
            for (byte b : hash) text.append(Character.forDigit((b & 255) >> 4, 16)).append(Character.forDigit(b & 15, 16));
            return text.toString();
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    /** Called only while saving a requested chapter, never during background browser detection. */
    static String store(long book, ChapterContent page, String referer) throws IOException {
        if (page.glyphs.isEmpty() || page.text.indexOf(OBJECT) < 0) return page.text;
        synchronized (GlyphImages.class) {
            Map<Character, File> files = files(book);
            char[] mapped = new char[page.glyphs.size()];
            StringBuilder text = new StringBuilder(page.text);
            for (int i = 0; i + 1 < text.length(); i++) {
                if (text.charAt(i) != OBJECT) continue;
                int at = text.charAt(i + 1) - FIRST;
                if (at < 0 || at >= mapped.length) continue;
                if (mapped[at] == 0) {
                    String src = page.glyphs.get(at);
                    mapped[at] = save(book, src, page.glyphPixels.get(src), referer, files);
                }
                text.setCharAt(++i, mapped[at]);
            }
            return text.toString();
        }
    }

    private static char save(long book, String url, String pixels, String referer, Map<Character, File> files) throws IOException {
        String hash = digest(url);
        int start = Integer.parseInt(hash.substring(0, 4), 16);
        for (int n = 0; n < COUNT; n++) {
            char id = (char) (FIRST + (start + n) % COUNT);
            File existing = files.get(id);
            if (existing != null) {
                if (existing.getName().endsWith("-" + hash + ".img")) return id;
                continue;
            }
            byte[] bytes = decodePixels(pixels);
            if (bytes == null) bytes = Http.getBytes(url, referer);
            validate(bytes);
            files.put(id, write(book, id, hash, bytes));
            return id;
        }
        throw new IOException("Too many distinct character images in book");
    }

    private static byte[] decodePixels(String data) {
        if (data != null) try { return android.util.Base64.decode(data, android.util.Base64.DEFAULT); }
        catch (IllegalArgumentException ignored) {}
        return null;
    }

    private static void validate(byte[] bytes) throws IOException {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, size);
        if (size.outWidth < 1 || size.outHeight < 1 || size.outWidth > 256 || size.outHeight > 256)
            throw new IOException("Invalid character image");
    }

    private static File write(long book, char id, String hash, byte[] bytes) throws IOException {
        File dir = Library.dir(book);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Cannot store character image");
        File file = new File(dir, "glyph-" + Integer.toHexString(id) + "-" + hash + ".img");
        File tmp = File.createTempFile("glyph-", ".tmp", dir);
        try {
            try (FileOutputStream stream = new FileOutputStream(tmp)) { stream.write(bytes); }
            if (!tmp.renameTo(file)) throw new IOException("Cannot save character image");
        } finally { if (tmp.exists()) tmp.delete(); }
        return file;
    }

    /** An article has no book ID. Keep the DOM's character indices until the user saves the page. */
    public static final class Snapshot {
        private final Map<Character, Bitmap> images = new HashMap<>();
        private final Map<Character, byte[]> originals = new HashMap<>();
        private final Map<Character, String> hashes = new HashMap<>();

        private Snapshot() {}

        public Map<Character, Bitmap> images() { return Collections.unmodifiableMap(images); }

        void store(long book) throws IOException {
            for (char id : originals.keySet()) write(book, id, hashes.get(id), originals.get(id));
        }
    }

    /** Decode only the pixels captured from the visible page. Never request a missing image here. */
    public static Snapshot snapshot(ChapterContent page) throws IOException {
        Snapshot result = new Snapshot();
        for (int i = 0; i + 1 < page.text.length(); i++) {
            if (page.text.charAt(i) != OBJECT) continue;
            char id = page.text.charAt(++i);
            int index = id - FIRST;
            if (index < 0 || index >= page.glyphs.size() || result.images.containsKey(id)) continue;
            String url = page.glyphs.get(index);
            byte[] bytes = decodePixels(page.glyphPixels.get(url));
            if (bytes == null) throw new IOException("Missing character image");
            validate(bytes);
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bitmap == null) throw new IOException("Invalid character image");
            result.images.put(id, bitmap);
            result.originals.put(id, bytes);
            result.hashes.put(id, digest(url));
        }
        return result;
    }

    public static Map<Character, Bitmap> images(long book, String text) {
        if (text.indexOf(OBJECT) < 0) return Collections.emptyMap();
        Map<Character, File> files = files(book);
        Map<Character, Bitmap> out = new HashMap<>();
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) != OBJECT) continue;
            char id = text.charAt(i + 1);
            File f = files.get(id);
            if (f == null || out.containsKey(id)) continue;
            String key = f.getPath();
            Bitmap bitmap = bitmaps.get(key);
            if (bitmap == null) {
                bitmap = BitmapFactory.decodeFile(key);
                if (bitmap == null) continue;
                bitmaps.put(key, bitmap);
            }
            out.put(id, bitmap);
        }
        return out;
    }
}
