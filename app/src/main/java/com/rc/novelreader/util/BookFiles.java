package com.rc.novelreader.util;

import java.io.File;
import java.io.IOException;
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

    public static final class Entry {
        public final File file;
        public final long size;

        Entry(File file, long size) {
            this.file = file;
            this.size = size;
        }
    }

    public interface Progress {
        boolean keepGoing(int found);
    }

    public static List<Entry> find(List<File> volumes, Progress progress) {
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
                        if (file.getCanonicalFile().equals(file)) dirs.add(file);
                    } else if ((name.endsWith(".txt") || name.endsWith(".epub")
                            || name.endsWith(".docx") || name.endsWith(".pdf"))
                            && !name.startsWith(".trashed-") && !name.startsWith(".pending-")
                            && file.isFile() && file.canRead() && file.getCanonicalFile().equals(file)) {
                        long size = file.length();
                        if (size > 0 && size <= MAX_BYTES) found.add(new Entry(file, size));
                    }
                } catch (IOException | SecurityException ignored) {
                    // Folders may disappear or become inaccessible while scanning removable media.
                }
            }
        }
        Collections.sort(found, (a, b) -> {
            int byName = a.file.getName().compareToIgnoreCase(b.file.getName());
            return byName != 0 ? byName : a.file.compareTo(b.file);
        });
        return found;
    }
}
