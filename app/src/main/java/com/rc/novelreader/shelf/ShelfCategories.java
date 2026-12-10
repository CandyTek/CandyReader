package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** The three shelf filters also supply the same folder and rating choices when organizing a book. */
final class ShelfCategories {
    private static final int ALL = -1;
    private final Activity a;
    private final Runnable reload;
    private long folder;
    private int status, rating;
    private LinkedHashMap<Long, String> folders;

    ShelfCategories(Activity activity, Runnable reload, android.os.Bundle state) {
        a = activity;
        this.reload = reload;
        SharedPreferences prefs = App.prefs();
        boolean remember = prefs.getBoolean("shelf_remember", true);
        folder = remember ? prefs.getLong("shelf_folder", ALL) : ALL;
        status = remember ? prefs.getInt("shelf_status", ALL) : ALL;
        rating = remember ? prefs.getInt("shelf_rating", ALL) : ALL;
        if (state != null) {
            folder = state.getLong("shelf_folder", folder);
            status = state.getInt("shelf_status", status);
            rating = state.getInt("shelf_rating", rating);
        }
        a.findViewById(R.id.filterFolder).setOnClickListener(v -> chooseFolder(null));
        a.findViewById(R.id.filterStatus).setOnClickListener(v -> chooseStatus());
        a.findViewById(R.id.filterRating).setOnClickListener(v -> chooseRating(null));
        a.findViewById(R.id.clearFilters).setOnClickListener(v -> clear());
    }

    void saveInstance(android.os.Bundle out) {
        out.putLong("shelf_folder", folder);
        out.putInt("shelf_status", status);
        out.putInt("shelf_rating", rating);
    }

    void refresh() {
        folders = Db.shelfFolders();
        if (folder > 0 && !folders.containsKey(folder)) {
            folder = ALL;
            persist();
        }
        String folderName = folder == ALL ? a.getString(R.string.sh_all_folders) : folderName(folder);
        button(R.id.filterFolder, folderName, folder != ALL);
        button(R.id.filterStatus, a.getString(status == ALL ? R.string.sh_read_status : statusLabel(status)), status != ALL);
        button(R.id.filterRating, rating == ALL ? a.getString(R.string.sh_rating) : ratingLabel(rating), rating != ALL);
        View clear = a.findViewById(R.id.clearFilters);
        clear.setEnabled(active());
        clear.setAlpha(clear.isEnabled() ? 1f : 0.32f);
    }

    private void button(int id, String text, boolean active) {
        TextView button = a.findViewById(id);
        button.setText(text);
        button.setTextColor(a.getColor(active ? R.color.brand_dark : R.color.text_secondary));
    }

    private String folderName(long id) {
        return id == 0 ? a.getString(R.string.sh_unfiled) : folders.get(id);
    }

    private static int statusLabel(int value) {
        return value == 1 ? R.string.sh_finished : R.string.sh_unfinished;
    }

    private String ratingLabel(int value) {
        return value == 0 ? a.getString(R.string.sh_unrated) : a.getString(R.string.sh_stars, value);
    }

    boolean active() {
        return folder != ALL || status != ALL || rating != ALL;
    }

    List<Book> books(String order) {
        return Db.shelfBooks(folder, status, rating, order);
    }

    String description(Book b) {
        List<String> labels = new ArrayList<>(3);
        if (b.finished) labels.add(a.getString(R.string.sh_finished));
        if (b.rating > 0) labels.add(ratingLabel(b.rating));
        String name = folders.get(b.folderId);
        if (name != null) labels.add(name);
        return TextUtils.join(" · ", labels);
    }

    void clear() {
        folder = status = rating = ALL;
        apply();
    }

    private void persist() {
        if (!App.prefs().getBoolean("shelf_remember", true)) return;
        App.prefs().edit().putLong("shelf_folder", folder).putInt("shelf_status", status)
                .putInt("shelf_rating", rating).apply();
    }

    private void apply() {
        persist();
        reload.run();
    }

    private void chooseStatus() {
        String[] choices = {a.getString(R.string.sh_all_status), a.getString(R.string.sh_unfinished),
                a.getString(R.string.sh_finished)};
        new AlertDialog.Builder(a).setTitle(R.string.sh_read_status)
                .setSingleChoiceItems(choices, status + 1, (d, which) -> {
                    d.dismiss();
                    status = which - 1;
                    apply();
                }).setNegativeButton(R.string.cancel, null).show();
    }

    void toggleFinished(Book b) {
        ContentValues values = new ContentValues();
        values.put("finished", !b.finished);
        Db.updateBook(b.id, values);
        reload.run();
    }

    void chooseRating(Book book) {
        int first = book == null ? ALL : 0;
        String[] choices = new String[6 - first];
        for (int n = first; n <= 5; n++) choices[n - first] = n == ALL ? a.getString(R.string.sh_all_ratings) : ratingLabel(n);
        int current = book == null ? rating : book.rating;
        new AlertDialog.Builder(a).setTitle(book == null ? R.string.sh_rating : R.string.sh_rate_book)
                .setSingleChoiceItems(choices, current - first, (d, which) -> {
                    d.dismiss();
                    if (book == null) {
                        rating = which + first;
                        apply();
                    } else {
                        ContentValues values = new ContentValues();
                        values.put("rating", which + first);
                        Db.updateBook(book.id, values);
                        reload.run();
                    }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    void chooseFolder(Book book) {
        List<Long> ids = new ArrayList<>();
        if (book == null) ids.add((long) ALL);
        ids.add(0L);
        ids.addAll(folders.keySet());
        String[] names = new String[ids.size()];
        for (int i = 0; i < ids.size(); i++)
            names[i] = ids.get(i) == ALL ? a.getString(R.string.sh_all_folders) : folderName(ids.get(i));
        new AlertDialog.Builder(a).setTitle(book == null ? R.string.sh_all_folders : R.string.sh_move_folder)
                .setSingleChoiceItems(names, ids.indexOf(book == null ? folder : book.folderId), (d, which) -> {
                    d.dismiss();
                    if (book == null) {
                        folder = ids.get(which);
                        apply();
                    } else {
                        Db.moveToFolder(book.id, ids.get(which));
                        reload.run();
                    }
                }).setNeutralButton(book == null ? R.string.sh_manage_folders : R.string.sh_new_folder, (d, w) -> {
                    if (book == null) manageFolders();
                    else editFolder(0, book);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void manageFolders() {
        List<Long> ids = new ArrayList<>(folders.keySet());
        AlertDialog.Builder dialog = new AlertDialog.Builder(a).setTitle(R.string.sh_manage_folders)
                .setPositiveButton(R.string.sh_new_folder, (d, w) -> editFolder(0, null))
                .setNegativeButton(R.string.cancel, null);
        if (ids.isEmpty()) dialog.setMessage(R.string.sh_no_folders);
        else dialog.setItems(folders.values().toArray(new String[0]), (d, i) -> editFolder(ids.get(i), null));
        dialog.show();
    }

    private void editFolder(long id, Book moveBook) {
        EditText name = new EditText(a);
        name.setSingleLine(true);
        name.setHint(R.string.sh_folder_name);
        if (id != 0) {
            name.setText(folders.get(id));
            name.selectAll();
        }
        FrameLayout box = new FrameLayout(a);
        box.setPadding(App.dp(22), App.dp(8), App.dp(22), 0);
        box.addView(name);
        AlertDialog.Builder builder = new AlertDialog.Builder(a)
                .setTitle(id == 0 ? R.string.sh_new_folder : R.string.sh_folder_name).setView(box)
                .setPositiveButton(R.string.save, null).setNegativeButton(R.string.cancel, null);
        if (id != 0) builder.setNeutralButton(R.string.sh_delete_folder, (d, w) -> new AlertDialog.Builder(a)
                .setMessage(a.getString(R.string.sh_delete_folder_confirm, folders.get(id)))
                .setPositiveButton(R.string.sh_delete_folder, (dd, ww) -> {
                    Db.deleteFolder(id);
                    reload.run();
                }).setNegativeButton(R.string.cancel, null).show());
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError(a.getString(R.string.sh_folder_blank));
                return;
            }
            long saved = moveBook == null ? Db.saveFolder(id, value) : Db.createFolderForBook(moveBook.id, value);
            if (saved < 0) {
                name.setError(a.getString(R.string.sh_folder_duplicate));
                return;
            }
            dialog.dismiss();
            reload.run();
        });
    }
}
