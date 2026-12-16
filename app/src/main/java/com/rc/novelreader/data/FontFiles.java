package com.rc.novelreader.data;

import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;

import com.rc.novelreader.App;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.TreeSet;

/** The browser and reader share imported files, but keep separate font selections. */
public final class FontFiles {
    private FontFiles() {}

    /** Distinguishes a system file name from both a private import and a built-in family. */
    public static final String SYSTEM_FILE = "system/";

    private static final File[] SYSTEM_DIRS = {
            new File(Environment.getRootDirectory(), "fonts"), new File("/product/fonts"),
            new File("/vendor/fonts"), new File("/system_ext/fonts")
    };

    private static boolean collection(String name) {
        return name.endsWith(".ttc") || name.endsWith(".otc");
    }

    private static boolean usable(File file, boolean nativeReader) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        // WebView needs standalone web fonts. The native reader can also use Android's CJK collections.
        return (name.endsWith(".ttf") || name.endsWith(".otf")
                || (nativeReader && Build.VERSION.SDK_INT >= 26 && collection(name)))
                && file.isFile() && file.canRead();
    }

    public static String[] systemNames(boolean nativeReader) {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (File folder : SYSTEM_DIRS) {
            File[] fonts = folder.listFiles(file -> usable(file, nativeReader));
            if (fonts != null) for (File file : fonts) names.add(file.getName());
        }
        return names.toArray(new String[0]);
    }

    public static File system(String name, boolean nativeReader) {
        if (name.isEmpty() || !new File(name).getName().equals(name)) return null;
        for (File folder : SYSTEM_DIRS) {
            File file = new File(folder, name);
            if (usable(file, nativeReader)) return file;
        }
        return null;
    }

    public static File systemSelection(String key, boolean nativeReader) {
        return key.startsWith(SYSTEM_FILE) ? system(key.substring(SYSTEM_FILE.length()), nativeReader) : null;
    }

    public static Typeface readerSystemTypeface(String key) {
        File file = systemSelection(key, true);
        if (file == null) return null;
        if (Build.VERSION.SDK_INT >= 29 && collection(file.getName().toLowerCase(Locale.ROOT))) {
            // A collection can hold different glyphs for the same character in each CJK locale.
            try {
                Locale locale = Locale.getDefault();
                String script = scriptOf(locale);
                for (android.graphics.fonts.Font font : android.graphics.fonts.SystemFonts.getAvailableFonts()) {
                    if (!file.equals(font.getFile())) continue;
                    android.os.LocaleList languages = font.getLocaleList();
                    for (int i = 0; i < languages.size(); i++) {
                        Locale language = languages.get(i);
                        if (locale.getLanguage().equals(language.getLanguage()) && script.equals(scriptOf(language))) {
                            Typeface face = new Typeface.Builder(file).setTtcIndex(font.getTtcIndex()).build();
                            if (face != null) return face;
                        }
                    }
                }
            } catch (RuntimeException ignored) {
                // Some vendors do not expose collection metadata. Use the file's default face.
            }
        }
        return typeface(file);
    }

    @android.annotation.TargetApi(24)
    private static String scriptOf(Locale locale) {
        // Older saved language settings can carry only a region, e.g. zh-TW without Hant.
        if (!locale.getScript().isEmpty()) return locale.getScript();
        return android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale.forLocale(locale)).getScript();
    }

    private static File dir() {
        return new File(App.I.getFilesDir(), "fonts");
    }

    public static File[] list() {
        File[] files = dir().listFiles(File::isFile);
        if (files == null) return new File[0];
        Arrays.sort(files);
        return files;
    }

    /** A restored preference must never be able to name a file outside the font directory. */
    public static File find(String name) {
        if (name.isEmpty() || !new File(name).getName().equals(name)) return null;
        File f = new File(dir(), name);
        return f.isFile() ? f : null;
    }

    /** Validate a private copy before publishing it. A bad or duplicate import cannot replace a live font. */
    public static File importFile(Uri uri) {
        File tmp = null;
        try {
            String name = LocalBooks.displayName(App.I, uri).replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            if (name.isEmpty() || name.startsWith(".") || name.contains(".."))
                name = "font-" + System.currentTimeMillis() + ".ttf";
            tmp = File.createTempFile("font-", ".tmp", App.I.getCacheDir());
            try (InputStream in = App.I.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                if (in == null) return null;
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            if (typeface(tmp) == null) return null;
            synchronized (FontFiles.class) {
                File folder = dir();
                if (!folder.isDirectory() && !folder.mkdirs()) return null;
                File file = new File(folder, name);
                for (int i = 2; file.exists(); i++) file = new File(folder, i + "-" + name);
                return tmp.renameTo(file) ? file : null;
            }
        } catch (IOException | RuntimeException ignored) {
            return null;
        } finally {
            if (tmp != null) tmp.delete();
        }
    }

    public static Typeface typeface(File f) {
        if (!f.isFile()) return null;
        try {
            if (Build.VERSION.SDK_INT >= 26) return new Typeface.Builder(f).build();
            return Typeface.createFromFile(f);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
