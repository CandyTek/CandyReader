package com.rc.novelreader.shelf;

import android.Manifest;
import android.app.AlertDialog;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.text.style.RelativeSizeSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.BookFiles;
import com.rc.novelreader.util.BookFiles.Entry;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** A manual scan only. Keep results and selections across rotation, never in a saved-state Bundle. */
public final class BookScan extends Fragment {
    private static final String TAG = "bookScan";
    private static final int ACCESS = 1;

    private AlertDialog dialog;
    private boolean requested, running;
    private volatile boolean stopped;
    private int count;
    private List<Entry> books;
    private final Set<Entry> selected = new HashSet<>();
    private String filter = "";

    static void start(ShelfActivity shelf) {
        FragmentManager fm = shelf.getFragmentManager();
        fm.executePendingTransactions();
        if (fm.findFragmentByTag(TAG) == null) fm.beginTransaction().add(new BookScan(), TAG).commit();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setRetainInstance(true);
    }

    @Override public void onResume() {
        super.onResume();
        resumeScan();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        // Some devices report a previously denied request immediately, without pausing the shelf.
        if (request == ACCESS && isResumed()) {
            closeDialog();
            resumeScan();
        }
    }

    private void resumeScan() {
        if (stopped) return;
        if (!permitted()) {
            showAccess();
        } else if (books == null) {
            dialog = new AlertDialog.Builder(getActivity()).setTitle(R.string.sh_scan_books)
                    .setMessage(getString(R.string.sh_scan_progress, count))
                    .setNegativeButton(R.string.cancel, (d, w) -> finish())
                    .setOnCancelListener(d -> finish()).show();
            if (!running) {
                running = true;
                App.IO.execute(this::walk);
            }
        } else showResults();
    }

    @Override public void onPause() {
        closeDialog();
        super.onPause();
    }

    @Override public void onDestroy() {
        stopped = true;
        super.onDestroy();
    }

    private void closeDialog() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    private void finish() {
        if (stopped) return;
        stopped = true;
        closeDialog();
        getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
    }

    private boolean permitted() {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
                : getActivity().checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void showAccess() {
        AlertDialog.Builder b = new AlertDialog.Builder(getActivity()).setTitle(R.string.sh_scan_books)
                .setMessage(requested ? R.string.sh_scan_denied : Build.VERSION.SDK_INT >= 30
                        ? R.string.sh_scan_permission : R.string.sh_scan_permission_legacy)
                .setNegativeButton(R.string.cancel, (d, w) -> finish())
                .setNeutralButton(R.string.sh_import_file, (d, w) -> {
                    ShelfActivity shelf = (ShelfActivity) getActivity();
                    finish();
                    shelf.pickBooks();
                }).setOnCancelListener(d -> finish());
        if (!requested) b.setPositiveButton(R.string.sh_scan_allow, (d, w) -> requestAccess());
        dialog = b.show();
    }

    private void requestAccess() {
        requested = true;
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, ACCESS);
            return;
        }
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getActivity().getPackageName())), ACCESS);
        } catch (RuntimeException noAppSettings) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), ACCESS);
            } catch (RuntimeException unavailable) {
                showAccess();
            }
        }
        // Settings does not report a grant in its result code. Always check again in onResume.
    }

    private static List<File> volumes(Context context) {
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

    private void walk() {
        long[] nextUpdate = {0};
        List<Entry> result = BookFiles.find(volumes(App.I), found -> {
            if (stopped) return false;
            long now = SystemClock.uptimeMillis();
            if (now >= nextUpdate[0]) {
                nextUpdate[0] = now + 200;
                App.MAIN.post(() -> {
                    count = found;
                    if (!stopped && dialog != null && permitted())
                        dialog.setMessage(getString(R.string.sh_scan_progress, count));
                });
            }
            return true;
        });
        App.MAIN.post(() -> {
            if (stopped) return;
            books = result;
            if (isResumed() && permitted()) {
                closeDialog();
                showResults();
            }
        });
    }

    private void showResults() {
        ShelfActivity shelf = (ShelfActivity) getActivity();
        AlertDialog.Builder b = new AlertDialog.Builder(shelf).setTitle(R.string.sh_scan_books)
                .setOnCancelListener(d -> finish()).setNegativeButton(R.string.cancel, (d, w) -> finish());
        if (books.isEmpty()) {
            dialog = b.setMessage(R.string.sh_scan_empty).setPositiveButton(R.string.sh_import_file, (d, w) -> {
                finish();
                shelf.pickBooks();
            }).show();
            return;
        }

        LinearLayout column = new LinearLayout(shelf);
        column.setOrientation(LinearLayout.VERTICAL);
        EditText query = new EditText(shelf);
        query.setSingleLine();
        query.setHint(R.string.sh_scan_filter);
        query.setText(filter);
        LinearLayout.LayoutParams input = new LinearLayout.LayoutParams(-1, -2);
        input.setMargins(App.dp(18), App.dp(4), App.dp(18), App.dp(4));
        column.addView(query, input);
        ListView list = new ListView(shelf);
        List<Entry> visible = new ArrayList<>();
        ArrayAdapter<Entry> rows = new ArrayAdapter<Entry>(shelf, 0, visible) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                CheckedTextView row = (CheckedTextView) (recycled != null ? recycled :
                        LayoutInflater.from(shelf).inflate(android.R.layout.simple_list_item_multiple_choice, parent, false));
                Entry book = getItem(position);
                String title = book.file.getName();
                SpannableString label = new SpannableString(title + "\n" + Formatter.formatShortFileSize(shelf, book.size)
                        + " · " + book.file.getParent());
                label.setSpan(new RelativeSizeSpan(.78f), title.length() + 1, label.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                row.setText(label);
                row.setSingleLine(false);
                row.setMaxLines(4);
                row.setTextSize(16);
                row.setPadding(App.dp(20), App.dp(10), App.dp(16), App.dp(10));
                row.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                row.setChecked(selected.contains(book));
                return row;
            }
        };
        list.setAdapter(rows);
        column.addView(list, -1, Math.min(App.dp(440), getResources().getDisplayMetrics().heightPixels / 2));
        dialog = b.setView(column).setNeutralButton(R.string.sh_scan_all, null)
                .setPositiveButton(R.string.sh_import_now, (d, w) -> {
                    List<Uri> files = new ArrayList<>();
                    for (Entry book : books) if (selected.contains(book)) files.add(Uri.fromFile(book.file));
                    finish();
                    if (!files.isEmpty()) BookImport.start(shelf, files);
                }).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        Runnable update = () -> {
            rows.notifyDataSetChanged();
            dialog.setTitle(getString(R.string.sh_scan_count, books.size(), selected.size()));
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!selected.isEmpty());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!visible.isEmpty());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setText(!visible.isEmpty() && selected.containsAll(visible)
                    ? R.string.sh_scan_none : R.string.sh_scan_all);
        };
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (selected.containsAll(visible)) {
                for (Entry entry : visible) selected.remove(entry);
            } else selected.addAll(visible);
            update.run();
        });
        list.setOnItemClickListener((parent, v, position, id) -> {
            Entry book = visible.get(position);
            if (!selected.add(book)) selected.remove(book);
            update.run();
        });
        Runnable refresh = () -> {
            String needle = filter.trim().toLowerCase(Locale.ROOT);
            visible.clear();
            for (Entry book : books) if (needle.isEmpty()
                    || book.file.getPath().toLowerCase(Locale.ROOT).contains(needle)) visible.add(book);
            update.run();
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                filter = s.toString();
                refresh.run();
            }
        });
        refresh.run();
    }
}
