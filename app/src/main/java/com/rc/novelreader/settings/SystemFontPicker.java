package com.rc.novelreader.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.SearchView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.FontFiles;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Shared by the browser and the reader. System choices never enter the list of deletable imports. */
public final class SystemFontPicker {
    private SystemFontPicker() {}

    public interface Selection {
        void choose(String key);
    }

    public static void addChoices(List<String> keys, List<String> labels, String current, boolean nativeReader) {
        keys.add(null);
        labels.add(App.I.getString(R.string.web_font_more));
        File selected = FontFiles.systemSelection(current, nativeReader);
        if (selected != null) {
            keys.add(current);
            labels.add(App.I.getString(R.string.web_font_device, selected.getName()));
        }
    }

    public static void show(Activity activity, String current, boolean nativeReader, Selection selection) {
        SearchView search = new SearchView(activity);
        search.setIconifiedByDefault(false);
        search.setQueryHint(activity.getString(R.string.web_font_search));
        LinearLayout heading = new LinearLayout(activity);
        heading.setOrientation(LinearLayout.VERTICAL);
        heading.addView(search);
        TextView empty = new TextView(activity);
        empty.setText(R.string.loading);
        empty.setPadding(App.dp(20), App.dp(12), App.dp(20), App.dp(12));
        heading.addView(empty);
        ArrayAdapter<String> rows = new ArrayAdapter<>(activity,
                android.R.layout.simple_list_item_single_choice, new ArrayList<>());
        AlertDialog dialog = new AlertDialog.Builder(activity).setCustomTitle(heading)
                .setSingleChoiceItems(rows, -1, (d, i) -> {
                    selection.choose(FontFiles.SYSTEM_FILE + rows.getItem(i));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).create();
        dialog.show();
        // AlertDialog looks for input fields in the content, skipping the custom title.
        dialog.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        dialog.getListView().setEmptyView(empty);
        search.clearFocus();
        App.IO.execute(() -> {
            String[] names = FontFiles.systemNames(nativeReader);
            App.MAIN.post(() -> {
                if (!dialog.isShowing() || activity.isDestroyed() || activity.isFinishing()) return;
                empty.setText(names.length == 0 ? R.string.web_font_none : R.string.js_no_match);
                bind(dialog, search, rows, names, current);
            });
        });
    }

    private static void bind(AlertDialog dialog, SearchView search, ArrayAdapter<String> rows,
                             String[] names, String current) {
        SearchView.OnQueryTextListener filter = new SearchView.OnQueryTextListener() {
            @Override public boolean onQueryTextChange(String text) {
                String query = text.trim().toLowerCase(Locale.ROOT);
                rows.setNotifyOnChange(false);
                rows.clear();
                dialog.getListView().clearChoices();
                int chosen = -1;
                for (String name : names) {
                    if (!name.toLowerCase(Locale.ROOT).contains(query)) continue;
                    if ((FontFiles.SYSTEM_FILE + name).equals(current)) chosen = rows.getCount();
                    rows.add(name);
                }
                rows.notifyDataSetChanged();
                if (chosen >= 0) dialog.getListView().setItemChecked(chosen, true);
                dialog.getListView().setSelection(Math.max(0, chosen));
                return true;
            }
            @Override public boolean onQueryTextSubmit(String text) { return true; }
        };
        search.setOnQueryTextListener(filter);
        filter.onQueryTextChange(search.getQuery().toString());
    }
}
