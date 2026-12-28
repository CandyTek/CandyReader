package com.rc.novelreader.util;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** A user-initiated, metadata-only walk. Never follow a link out of a shared storage volume. */
public final class BookFiles {
    private BookFiles() {}

    public static final long MAX_BYTES = 200L * 1024 * 1024;

    public enum Format { TXT, EPUB, DOCX, PDF }
    public enum Order { NAME_ASC, NAME_DESC, SIZE_DESC, SIZE_ASC, DATE_DESC, DATE_ASC }

    public static final class Entry {
        public final File file;
        public final long size, modified;
        public final Format format;

        Entry(File file, long size, long modified, Format format) {
            this.file = file;
            this.size = size;
            this.modified = modified;
            this.format = format;
        }
    }

    /** A fractional threshold includes files exactly on the boundary. Invalid input returns -1. */
    public static long minimumBytes(String input, boolean megabytes) {
        String value = input.trim().replace(',', '.');
        if (!value.matches("(?:[0-9]{1,6}(?:\\.[0-9]{0,3})?|\\.[0-9]{1,3})")) return -1;
        BigDecimal amount = new BigDecimal(value).multiply(BigDecimal.valueOf(megabytes ? 1048576 : 1024));
        long bytes = amount.setScale(0, RoundingMode.CEILING).longValue();
        return bytes > MAX_BYTES ? -1 : bytes;
    }

    /** Filtering never reads storage again. The original list and Entry identities stay intact. */
    public static List<Entry> filter(List<Entry> books, String query, Set<Format> formats, long minimum, Order order) {
        String needle = query.trim().toLowerCase(Locale.ROOT);
        List<Entry> result = new ArrayList<>();
        for (Entry book : books) {
            if (book.size < minimum || !formats.isEmpty() && !formats.contains(book.format)) continue;
            if (needle.isEmpty() || book.file.getPath().toLowerCase(Locale.ROOT).contains(needle)) result.add(book);
        }
        Collections.sort(result, (a, b) -> {
            int primary;
            switch (order) {
                case SIZE_ASC: primary = Long.compare(a.size, b.size); break;
                case SIZE_DESC: primary = Long.compare(b.size, a.size); break;
                case DATE_ASC: primary = Long.compare(a.modified, b.modified); break;
                case DATE_DESC: primary = Long.compare(b.modified, a.modified); break;
                case NAME_DESC: return byName(b, a);
                default: return byName(a, b);
            }
            return primary == 0 ? byName(a, b) : primary;
        });
        return result;
    }

    private static int byName(Entry a, Entry b) {
        int name = a.file.getName().compareToIgnoreCase(b.file.getName());
        return name != 0 ? name : a.file.compareTo(b.file);
    }

    private static Format format(String name) {
        if (name.endsWith(".txt")) return Format.TXT;
        if (name.endsWith(".epub")) return Format.EPUB;
        if (name.endsWith(".docx")) return Format.DOCX;
        if (name.endsWith(".pdf")) return Format.PDF;
        return null;
    }

    public interface Progress {
        boolean keepGoing(int found);
    }

    /** A recorded path may be stale or have become a symbolic link since it was selected. */
    public static boolean sharedFolder(List<File> volumes, File dir) {
        try {
            if (!dir.equals(dir.getCanonicalFile()) || !dir.isDirectory() || !dir.canRead()) return false;
            for (File volume : volumes) {
                if (volume == null) continue;
                File root = volume.getCanonicalFile();
                if (dir.equals(root) || dir.getPath().startsWith(root.getPath() + File.separator)) return true;
            }
        } catch (IOException | SecurityException ignored) {}
        return false;
    }

    public static List<Entry> find(List<File> volumes, Progress progress) {
        return find(volumes, true, progress);
    }

    public static List<Entry> find(List<File> volumes, boolean recursive, Progress progress) {
        List<Entry> found = new ArrayList<>();
        Set<File> visited = new HashSet<>();
        ArrayDeque<File> dirs = new ArrayDeque<>();
        for (File volume : volumes) {
            if (volume == null) continue;
            try {
                dirs.add(volume.getCanonicalFile());
            } catch (IOException | SecurityException ignored) {}
        }
        while (!dirs.isEmpty()) {
            if (!progress.keepGoing(found.size())) return Collections.emptyList();
            File dir = dirs.removeLast();
            if (!visited.add(dir)) continue;
            File[] files;
            try {
                files = dir.listFiles();
            } catch (SecurityException ignored) {
                continue;
            }
            if (files == null) continue;
            for (int i = 0; i < files.length; i++) {
                if ((i & 63) == 0 && !progress.keepGoing(found.size())) return Collections.emptyList();
                File file = files[i];
                String name = file.getName().toLowerCase(Locale.ROOT);
                try {
                    if (file.isDirectory()) {
                        if (dir.getName().equalsIgnoreCase("Android")
                                && (name.equals("data") || name.equals("obb"))) continue;
                        if (recursive && file.getCanonicalFile().equals(file)) dirs.add(file);
                    } else {
                        Format type = format(name);
                        if (type == null || name.startsWith(".trashed-") || name.startsWith(".pending-")
                                || !file.isFile() || !file.canRead() || !file.getCanonicalFile().equals(file)) continue;
                        long size = file.length();
                        if (size > 0 && size <= MAX_BYTES) found.add(new Entry(file, size, file.lastModified(), type));
                    }
                } catch (IOException | SecurityException ignored) {
                    // Folders may disappear or become inaccessible while scanning removable media.
                }
            }
        }
        Collections.sort(found, BookFiles::byName);
        return found;
    }
}
