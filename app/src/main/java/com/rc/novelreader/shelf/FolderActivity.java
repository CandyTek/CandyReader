package com.rc.novelreader.shelf;

import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.BookFiles;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Browse one level at a time. Only the selected folder goes to the scan screen. */
public final class FolderActivity extends StorageActivity {
    private static final int REVIEW = 2;
    private static final File DOWNLOADS = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    private static final File DOCUMENTS = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
    private final ArrayList<String> history = new ArrayList<>();
    private final Rows rows = new Rows();
    private List<File> roots = Collections.emptyList(), children = Collections.emptyList();
    private File current;
    private int generation;
    private TextView path, status;
    private ListView list;
    private View footer, home;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setBackgroundDrawableResource(R.color.surface);
        setContentView(R.layout.activity_folder);
        list = findViewById(R.id.folderList);
        path = findViewById(R.id.folderPath);
        status = findViewById(R.id.status);
        footer = findViewById(R.id.folderFooter);
        home = findViewById(R.id.folderHome);
        list.setEmptyView(status);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, row, position, id) -> open(rows.getItem(position)));
        findViewById(R.id.btnBack).setOnClickListener(v -> onBackPressed());
        home.setOnClickListener(v -> open(null));
        findViewById(R.id.folderChoose).setOnClickListener(v -> choose());
        if (state != null && state.containsKey("path")) current = new File(state.getString("path"));
        try {
            JSONArray saved = new JSONArray(getPreferences(MODE_PRIVATE).getString("recent", "[]"));
            for (int i = 0; i < saved.length(); i++) history.add(saved.getString(i));
        } catch (JSONException ignored) {}
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (current != null) out.putString("path", current.getPath());
    }

    @Override void onStorageReady() { open(current); }

    @Override void onStorageUnavailable() {
        generation++;
        list.setVisibility(View.GONE);
        footer.setVisibility(View.GONE);
        path.setVisibility(View.GONE);
        home.setVisibility(View.GONE);
    }

    @Override public void onBackPressed() {
        if (current == null) finish();
        else open(roots.contains(current) ? null : current.getParentFile());
    }

    private void open(File dir) {
        int request = ++generation;
        status.setText(R.string.loading);
        status.setVisibility(View.VISIBLE);
        list.setVisibility(View.GONE);
        footer.setVisibility(View.GONE);
        App.IO.execute(() -> {
            List<File> volumes = new ArrayList<>(), folders = new ArrayList<>();
            for (File volume : BookScan.volumes(App.I)) {
                if (volume == null) continue;
                try {
                    File root = volume.getCanonicalFile();
                    if (root.canRead() && !volumes.contains(root)) volumes.add(root);
                } catch (IOException | SecurityException ignored) {}
            }
            boolean valid = dir == null;
            if (dir == null) {
                folders.addAll(volumes);
                if (BookFiles.sharedFolder(volumes, DOWNLOADS)) folders.add(DOWNLOADS);
                if (BookFiles.sharedFolder(volumes, DOCUMENTS)) folders.add(DOCUMENTS);
            }
            if (dir != null && BookFiles.sharedFolder(volumes, dir)) {
                try {
                    File[] entries = dir.listFiles();
                    valid = entries != null;
                    if (entries != null) for (File child : entries) {
                        if (!child.isDirectory() || !child.canRead()) continue;
                        if (dir.getName().equalsIgnoreCase("Android") && (child.getName().equalsIgnoreCase("data")
                                || child.getName().equalsIgnoreCase("obb"))) continue;
                        try {
                            if (child.equals(child.getCanonicalFile())) folders.add(child);
                        } catch (IOException ignored) {}
                    }
                    Collections.sort(folders, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                } catch (SecurityException ignored) {}
            }
            boolean readable = valid;
            App.MAIN.post(() -> {
                if (request != generation || isFinishing() || isDestroyed()) return;
                if (!readable) {
                    App.toast(getString(R.string.sh_folder_missing));
                    open(null);
                    return;
                }
                current = dir;
                roots = volumes;
                children = folders;
                home.setVisibility(current == null ? View.GONE : View.VISIBLE);
                footer.setVisibility(current == null ? View.GONE : View.VISIBLE);
                path.setVisibility(View.VISIBLE);
                path.setSingleLine(current != null);
                path.setEllipsize(current == null ? null : TextUtils.TruncateAt.MIDDLE);
                path.setText(current == null ? getString(R.string.sh_folder_hint) : current.getPath());
                status.setText(current == null ? R.string.sh_folder_missing : R.string.sh_folder_leaf);
                rows.notifyDataSetChanged();
                list.setSelection(0);
            });
        });
    }

    private void saveHistory() {
        getPreferences(MODE_PRIVATE).edit().putString("recent", new JSONArray(history).toString()).apply();
    }

    private void choose() {
        if (current == null) return;
        if (!permitted()) {
            ensureStorage();
            return;
        }
        history.remove(current.getPath());
        history.add(0, current.getPath());
        saveHistory();
        startActivityForResult(new Intent(this, BookScanActivity.class)
                .putExtra("folder", current.getPath())
                .putExtra("recursive", ((CheckBox) findViewById(R.id.folderRecursive)).isChecked()), REVIEW);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REVIEW) return;
        if (result == RESULT_OK) pickFiles();
        else if (result == BookScanActivity.IMPORTED) finish();
    }

    static String label(File folder) {
        if (folder.equals(Environment.getExternalStorageDirectory())) return App.I.getString(R.string.sh_folder_primary);
        if (folder.equals(DOWNLOADS)) return App.I.getString(R.string.downloads);
        if (folder.equals(DOCUMENTS)) return App.I.getString(R.string.sh_folder_documents);
        return folder.getName();
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() {
            return children.size() + (current == null && !history.isEmpty() ? 1 + history.size() : 0);
        }

        @Override public File getItem(int position) {
            if (position < children.size()) return children.get(position);
            if (position == children.size()) return null;
            return new File(history.get(position - children.size() - 1));
        }

        @Override public long getItemId(int position) { return position; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) { return position != children.size(); }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return isEnabled(position) ? 0 : 1; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            File folder = getItem(position);
            if (folder == null) {
                TextView label = new TextView(FolderActivity.this);
                label.setText(R.string.sh_folder_recent);
                label.setTextColor(getColor(R.color.brand));
                label.setPadding(App.dp(12), App.dp(20), 0, App.dp(8));
                return label;
            }
            Row row = recycled == null ? new Row() : (Row) recycled;
            boolean recent = position > children.size();
            row.name.setText(current == null ? label(folder) : folder.getName());
            row.detail.setText(folder.getPath());
            row.detail.setVisibility(current == null ? View.VISIBLE : View.GONE);
            row.icon.setImageResource(recent ? R.drawable.ic_history : folder.equals(DOWNLOADS) ? R.drawable.ic_download
                    : folder.equals(DOCUMENTS) ? R.drawable.ic_scan_file : roots.contains(folder) ? R.drawable.ic_phone : R.drawable.ic_folder);
            row.remove.setVisibility(recent ? View.VISIBLE : View.GONE);
            row.remove.setContentDescription(getString(R.string.sh_folder_forget, folder.getPath()));
            row.remove.setOnClickListener(v -> {
                history.remove(folder.getPath());
                saveHistory();
                notifyDataSetChanged();
            });
            return row;
        }
    }

    private final class Row extends LinearLayout {
        final ImageView icon = new ImageView(FolderActivity.this);
        final TextView name = new TextView(FolderActivity.this), detail = new TextView(FolderActivity.this);
        final ImageButton remove = new ImageButton(FolderActivity.this);

        Row() {
            super(FolderActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(App.dp(64));
            setPadding(App.dp(8), App.dp(6), 0, App.dp(6));
            icon.setBackgroundResource(R.drawable.field_bg);
            icon.setColorFilter(getColor(R.color.brand));
            icon.setScaleType(ImageView.ScaleType.CENTER);
            addView(icon, App.dp(42), App.dp(42));
            LinearLayout text = new LinearLayout(getContext());
            text.setOrientation(VERTICAL);
            text.setPadding(App.dp(12), 0, App.dp(6), 0);
            name.setTextSize(16);
            name.setTextColor(getColor(R.color.text_primary));
            detail.setTextSize(13);
            detail.setTextColor(getColor(R.color.text_secondary));
            detail.setMaxLines(2);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(name);
            text.addView(detail);
            addView(text, new LayoutParams(0, -2, 1));
            remove.setFocusable(false);
            remove.setImageResource(R.drawable.ic_delete);
            remove.setColorFilter(getColor(R.color.text_secondary));
            remove.setBackgroundResource(android.R.drawable.list_selector_background);
            addView(remove, App.dp(48), App.dp(48));
        }
    }
}
