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

    // Only standalone fonts from read-only Android partitions can be served as web fonts.
    private static final File[] SYSTEM_DIRS = {
            new File(Environment.getRootDirectory(), "fonts"), new File("/product/fonts"),
            new File("/vendor/fonts"), new File("/system_ext/fonts")
    };

    private static boolean standalone(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        return (name.endsWith(".ttf") || name.endsWith(".otf")) && file.isFile() && file.canRead();
    }

    public static String[] systemNames() {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (File folder : SYSTEM_DIRS) {
            File[] fonts = folder.listFiles(FontFiles::standalone);
            if (fonts != null) for (File file : fonts) names.add(file.getName());
        }
        return names.toArray(new String[0]);
    }

    public static File system(String name) {
        if (name.isEmpty() || !new File(name).getName().equals(name)) return null;
        for (File folder : SYSTEM_DIRS) {
            File file = new File(folder, name);
            if (standalone(file)) return file;
        }
        return null;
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
