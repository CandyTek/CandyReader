package com.rc.novelreader.shelf;

import android.app.Fragment;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import com.rc.novelreader.App;
import com.rc.novelreader.util.BookFiles;
import com.rc.novelreader.util.BookFiles.Entry;
import com.rc.novelreader.util.BookFiles.Format;
import com.rc.novelreader.util.BookFiles.Order;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The file list and checked entries survive rotation without ever being parcelled. */
public final class BookScan extends Fragment {
    private volatile boolean stopped;
    private boolean started;
    private int generation;
    private final Runnable applyFilter = this::filter;
    private List<Entry> books;
    List<Entry> visible = Collections.emptyList();
    final Set<Entry> selected = new LinkedHashSet<>();
    final EnumSet<Format> formats = EnumSet.noneOf(Format.class);
    String query = "", amount = "";
    boolean megabytes, filtering;
    Order order = Order.NAME_ASC;
    int count, checkedVisible;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setRetainInstance(true);
    }

    @Override public void onDestroy() {
        stopped = true;
        App.MAIN.removeCallbacks(applyFilter);
        super.onDestroy();
    }

    void start(String folder, boolean recursive) {
        if (started) return;
        started = true;
        App.IO.execute(() -> walk(folder, recursive));
    }

    boolean ready() { return books != null && !filtering; }
    boolean filtered() { return !query.trim().isEmpty() || !amount.isEmpty() || !formats.isEmpty(); }

    void refresh(boolean typing) {
        if (books == null) return;
        generation++;
        filtering = true;
        App.MAIN.removeCallbacks(applyFilter);
        App.MAIN.postDelayed(applyFilter, typing ? 140 : 0);
        notifyScreen(false);
    }

    private void filter() {
        int request = generation;
        String text = query;
        Order sort = order;
        EnumSet<Format> types = formats.clone();
        long minimum = amount.isEmpty() ? 0 : BookFiles.minimumBytes(amount, megabytes);
        App.IO.execute(() -> {
            List<Entry> result = BookFiles.filter(books, text, types, minimum, sort);
            App.MAIN.post(() -> {
                if (stopped || request != generation) return;
                visible = result;
                checkedVisible = 0;
                if (!selected.isEmpty()) for (Entry entry : result) if (selected.contains(entry)) checkedVisible++;
                filtering = false;
                notifyScreen(true);
            });
        });
    }

    void toggle(Entry book) {
        if (selected.add(book)) checkedVisible++;
        else {
            selected.remove(book);
            checkedVisible--;
        }
        notifyScreen(false);
    }

    void toggleAll() {
        if (checkedVisible == visible.size()) {
            for (Entry book : visible) selected.remove(book);
            checkedVisible = 0;
        } else {
            selected.addAll(visible);
            checkedVisible = visible.size();
        }
        notifyScreen(false);
    }

    private void notifyScreen(boolean resetScroll) {
        if (isResumed() && getActivity() instanceof BookScanActivity)
            ((BookScanActivity) getActivity()).render(resetScroll);
    }

    static List<File> volumes(Context context) {
        List<File> roots = new ArrayList<>();
        roots.add(Environment.getExternalStorageDirectory());
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                StorageManager storage = context.getSystemService(StorageManager.class);
                if (storage != null) for (StorageVolume volume : storage.getStorageVolumes())
                    roots.add(volume.getDirectory());
            } catch (SecurityException ignored) {
                // Some system builds only expose the primary shared volume.
            }
        } else {
            for (File files : context.getExternalFilesDirs(null)) {
                // <volume>/Android/data/<package>/files
                File p = files;
                for (int i = 0; i < 3 && p != null; i++) p = p.getParentFile();
                if (p != null && p.getName().equals("Android")) roots.add(p.getParentFile());
            }
        }
        return roots;
    }

    private void walk(String folder, boolean recursive) {
        long[] nextUpdate = {0};
        List<File> roots = volumes(App.I);
        if (folder != null) {
            File dir = new File(folder);
            roots = BookFiles.sharedFolder(roots, dir) ? Collections.singletonList(dir) : Collections.emptyList();
        }
        List<Entry> result = BookFiles.find(roots, folder == null || recursive, found -> {
            if (stopped) return false;
            long now = SystemClock.uptimeMillis();
            if (now >= nextUpdate[0]) {
                nextUpdate[0] = now + 200;
                App.MAIN.post(() -> {
                    if (stopped) return;
                    count = found;
                    notifyScreen(false);
                });
            }
            return true;
        });
        App.MAIN.post(() -> {
            if (stopped) return;
            books = result;
            count = books.size();
            if (folder != null) {
                selected.addAll(books);
                checkedVisible = count;
            }
            if (filtered() || order != Order.NAME_ASC) refresh(false);
            else {
                visible = books;
                notifyScreen(true);
            }
        });
    }
}
