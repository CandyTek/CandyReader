package com.rc.novelreader.reader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CursorAdapter;
import android.widget.ListView;
import android.widget.SearchView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Chapter;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.ReadingPlaces;
import com.rc.novelreader.shelf.Covers;

import java.text.DateFormat;
import java.util.Date;

abstract class ReadingPlacesActivity extends Activity {
    private CursorAdapter adapter;
    private final DateFormat date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM);
    private long book;
    private SearchView search;
    private TextView empty;
    private int queryVersion;
    private final Runnable runQuery = this::reload;

    abstract boolean history();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        book = getIntent().getLongExtra("book", 0);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        setContentView(R.layout.activity_reading_places);
        empty = findViewById(android.R.id.empty);
        ListView list = findViewById(android.R.id.list);
        list.setEmptyView(empty);
        adapter = new CursorAdapter(this, null, 0) {
            @Override public View newView(Context context, Cursor c, ViewGroup parent) {
                return getLayoutInflater().inflate(R.layout.item_reading_place, parent, false);
            }
            @Override public void bindView(View row, Context context, Cursor c) {
                TextView title = row.findViewById(R.id.placeTitle);
                TextView position = row.findViewById(R.id.placePosition);
                TextView info = row.findViewById(R.id.placeInfo);
                title.setText(c.getString(c.getColumnIndexOrThrow("bookTitle")));
                Covers.load(row.findViewById(R.id.placeCover), c.getString(c.getColumnIndexOrThrow("bookCover")),
                        title.getText().toString());
                position.setText(getString(R.string.reader_saved_position, c.getString(c.getColumnIndexOrThrow("chapterTitle")),
                        c.getInt(c.getColumnIndexOrThrow("offset"))));
                String when = date.format(new Date(c.getLong(c.getColumnIndexOrThrow("time"))));
                String excerpt = c.getString(c.getColumnIndexOrThrow("excerpt"));
                int kind = c.getInt(c.getColumnIndexOrThrow("kind"));
                String label = history() ? when : getString(R.string.reader_bookmark_time,
                        getString(kind == ReadingPlaces.AUTO ? R.string.reader_auto_mark : R.string.reader_manual_mark), when);
                info.setText(excerpt == null || excerpt.isEmpty() ? label : label + "\n" + excerpt);
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> open((Cursor) adapter.getItem(pos)));
        if (!history()) list.setOnItemLongClickListener((p, v, pos, id) -> {
            Cursor c = (Cursor) adapter.getItem(pos);
            if (c.getInt(c.getColumnIndexOrThrow("kind")) == ReadingPlaces.MANUAL) {
                ReadingPlaces.removeManual(id);
                reload();
                App.toast(getString(R.string.bookmark_removed));
            }
            return true;
        });
        search = findViewById(R.id.placeSearch);
        if (state != null) search.setQuery(state.getString("query", ""), false);
        search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override public boolean onQueryTextChange(String text) {
                queryVersion++;
                App.MAIN.removeCallbacks(runQuery);
                App.MAIN.postDelayed(runQuery, 150);
                return true;
            }
            @Override public boolean onQueryTextSubmit(String text) {
                reload();
                search.clearFocus();
                return true;
            }
        });
    }

    private void open(Cursor c) {
        long bookId = c.getLong(c.getColumnIndexOrThrow("bookId"));
        long chapterId = c.getLong(c.getColumnIndexOrThrow("chapterId"));
        Chapter chapter = Db.chapter(chapterId);
        if (chapter == null || chapter.bookId != bookId) {
            App.toast(getString(R.string.reader_place_missing));
            return;
        }
        int offset = c.getInt(c.getColumnIndexOrThrow("offset"));
        if (book != 0) {
            setResult(RESULT_OK, new Intent().putExtra("chapterId", chapter.id).putExtra("offset", offset));
            finish();
        } else {
            ReaderActivity.startAt(this, chapter, offset);
        }
    }

    long[] timeRange() { return null; }

    final void reload() {
        App.MAIN.removeCallbacks(runQuery);
        final int version = ++queryVersion;
        String query = search.getQuery().toString().trim();
        long[] range = timeRange();
        App.IO.execute(() -> {
            Cursor cursor = ReadingPlaces.list(history(), book, query, range == null ? 0 : range[0], range == null ? 0 : range[1]);
            cursor.getCount(); // Fill the cursor window before giving the list to the UI.
            App.MAIN.post(() -> {
                if (version != queryVersion || isDestroyed() || isFinishing()) {
                    cursor.close();
                    return;
                }
                empty.setText(!query.isEmpty() || range != null ? R.string.place_no_matches
                        : history() ? R.string.reading_history_empty : R.string.bookmarks_empty);
                adapter.changeCursor(cursor);
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("query", search.getQuery().toString());
    }

    @Override protected void onResume() { super.onResume(); reload(); }
    @Override protected void onPause() {
        App.MAIN.removeCallbacks(runQuery);
        queryVersion++;
        super.onPause();
    }
    @Override protected void onDestroy() { adapter.changeCursor(null); super.onDestroy(); }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() != android.R.id.home) return super.onOptionsItemSelected(item);
        finish();
        return true;
    }
}
