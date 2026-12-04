package com.rc.novelreader.reader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CursorAdapter;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Chapter;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.ReadingPlaces;

import java.text.DateFormat;
import java.util.Date;

abstract class ReadingPlacesActivity extends Activity {
    private CursorAdapter adapter;
    private final DateFormat date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM);
    private long book;

    abstract boolean history();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        book = getIntent().getLongExtra("book", 0);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        FrameLayout root = new FrameLayout(this);
        TextView empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        empty.setText(history() ? R.string.reading_history_empty : R.string.bookmarks_empty);
        ListView list = new ListView(this);
        list.setId(android.R.id.list);
        root.addView(list);
        root.addView(empty);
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
        setContentView(root);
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

    private void reload() {
        adapter.changeCursor(ReadingPlaces.list(history(), book));
    }

    @Override protected void onResume() { super.onResume(); reload(); }
    @Override protected void onDestroy() { adapter.changeCursor(null); super.onDestroy(); }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() != android.R.id.home) return super.onOptionsItemSelected(item);
        finish();
        return true;
    }
}
