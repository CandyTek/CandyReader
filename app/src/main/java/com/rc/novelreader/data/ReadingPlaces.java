package com.rc.novelreader.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Positions in the displayed chapter text. Only automatic bookmarks have a launch identifier. */
public final class ReadingPlaces {
    public static final int MANUAL = 0, AUTO = 1, CLOSED = 2;
    private static String launch = UUID.randomUUID().toString();

    private ReadingPlaces() {}

    public static void newLaunch() {
        launch = UUID.randomUUID().toString();
    }

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE reader_places(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " bookId INTEGER NOT NULL REFERENCES books(id) ON DELETE CASCADE, kind INTEGER NOT NULL,"
                + " session TEXT, chapterId INTEGER NOT NULL, idx INTEGER NOT NULL, chapterTitle TEXT NOT NULL,"
                + " offset INTEGER NOT NULL, time INTEGER NOT NULL, excerpt TEXT, UNIQUE(bookId,session))");
        db.execSQL("CREATE INDEX reader_places_time ON reader_places(time DESC,id DESC)");
    }

    static void importManual(SQLiteDatabase db, Context context) {
        android.content.SharedPreferences prefs = context.getSharedPreferences("reader_marks", 0);
        try (Cursor books = db.rawQuery("SELECT id FROM books", null)) {
            while (books.moveToNext()) {
                long book = books.getLong(0);
                String json = prefs.getString("b" + book, null);
                if (json == null) continue;
                try {
                    JSONArray marks = new JSONArray(json);
                    for (int i = 0; i < marks.length(); i++) {
                        JSONObject m = marks.optJSONObject(i);
                        if (m == null) continue;
                        long chapterId = m.optLong("c");
                        int idx = m.optInt("i");
                        // The old bookmark picker fell back to the stored index after a chapter list changed.
                        try (Cursor chapters = db.rawQuery("SELECT id FROM chapters WHERE bookId=? AND (id=? OR idx=?)"
                                + " ORDER BY (id=?) DESC LIMIT 1", new String[]{String.valueOf(book),
                                String.valueOf(chapterId), String.valueOf(idx), String.valueOf(chapterId)})) {
                            if (chapters.moveToFirst()) chapterId = chapters.getLong(0);
                        }
                        ContentValues v = position(book, chapterId, idx, m.optString("t"),
                                m.optInt("o"), m.optLong("at"));
                        v.put("kind", MANUAL);
                        v.put("excerpt", m.optString("x"));
                        db.insertOrThrow("reader_places", null, v);
                    }
                } catch (JSONException ignored) {
                    // Other books may still have readable bookmarks.
                }
            }
        }
    }

    private static ContentValues position(long book, long chapter, int idx, String title, int offset, long time) {
        ContentValues v = new ContentValues();
        v.put("bookId", book);
        v.put("chapterId", chapter);
        v.put("idx", idx);
        v.put("chapterTitle", title);
        v.put("offset", offset);
        v.put("time", time);
        return v;
    }

    public static void saveProgress(Chapter chapter, int offset) {
        saveProgress(chapter, offset, false);
    }

    /** Commit the final position, automatic bookmark and close history together on exit. */
    public static void saveProgress(Chapter chapter, int offset, boolean closing) {
        SQLiteDatabase db = Db.get();
        db.beginTransaction();
        try {
            // The browser may just have inserted earlier chapters while the reader still has the old index.
            chapter = Db.chapter(chapter.id);
            if (chapter == null) return;
            if (!Library.saveProgress(chapter.bookId, chapter.idx, offset)) return;
            ContentValues v = position(chapter.bookId, chapter.id, chapter.idx, chapter.displayTitle(), offset, System.currentTimeMillis());
            v.put("kind", AUTO);
            v.put("session", launch);
            String book = String.valueOf(chapter.bookId);
            if (db.update("reader_places", v, "bookId=? AND session=?", new String[]{book, launch}) == 0) {
                db.insertOrThrow("reader_places", null, v);
                db.execSQL("DELETE FROM reader_places WHERE bookId=? AND kind=? AND id NOT IN"
                        + " (SELECT id FROM reader_places WHERE bookId=? AND kind=? ORDER BY id DESC LIMIT 3)",
                        new Object[]{chapter.bookId, AUTO, chapter.bookId, AUTO});
            }
            if (closing) add(chapter, offset, CLOSED, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public static void add(Chapter chapter, int offset, int kind, String excerpt) {
        // A reader underneath the shelf may finish after its book was deleted.
        Db.get().execSQL("INSERT INTO reader_places(bookId,chapterId,idx,chapterTitle,offset,time,kind,excerpt)"
                + " SELECT id,?,?,?,?,?,?,? FROM books WHERE id=?", new Object[]{chapter.id, chapter.idx,
                chapter.displayTitle(), offset, System.currentTimeMillis(), kind, excerpt, chapter.bookId});
    }

    /** A zero book id includes all reader books, including books opened directly in the browser. */
    public static Cursor list(boolean history, long book) {
        return list(history, book, "", 0, 0);
    }

    /** The upper date bound is exclusive. Zero leaves that end of the time range open. */
    public static Cursor list(boolean history, long book, String query, long from, long until) {
        StringBuilder where = new StringBuilder(history ? "p.kind=" + CLOSED : "p.kind IN (" + MANUAL + "," + AUTO + ")");
        if (!PrivateFolder.unlocked()) where.append(" AND b.folderId IS NOT ").append(PrivateFolder.ID);
        List<String> args = new ArrayList<>();
        if (book != 0) {
            where.append(" AND p.bookId=?");
            args.add(String.valueOf(book));
        }
        if (from != 0) {
            where.append(" AND p.time>=?");
            args.add(String.valueOf(from));
        }
        if (until != 0) {
            where.append(" AND p.time<?");
            args.add(String.valueOf(until));
        }
        if (!query.isEmpty()) {
            where.append(" AND (instr(lower(COALESCE(b.pickedTitle,b.title)),lower(?))>0"
                    + " OR instr(lower(p.chapterTitle),lower(?))>0 OR instr(lower(p.excerpt),lower(?))>0)");
            args.add(query);
            args.add(query);
            args.add(query);
        }
        return Db.get().rawQuery("SELECT p.id AS _id,COALESCE(b.pickedTitle,b.title) AS bookTitle,COALESCE(c.idx,p.idx) AS idx,"
                + "p.bookId,p.chapterId,p.chapterTitle,p.offset,p.kind,p.time,p.excerpt,p.session,p.id,"
                + "COALESCE(NULLIF(b.pickedCover,''),b.cover,'') AS bookCover FROM reader_places p"
                + " JOIN books b ON b.id=p.bookId LEFT JOIN chapters c ON c.id=p.chapterId AND c.bookId=p.bookId WHERE " + where
                + " ORDER BY p.time DESC,p.id DESC", args.toArray(new String[0]));
    }

    public static void removeManual(long id) {
        Db.get().delete("reader_places", "id=? AND kind=?", new String[]{String.valueOf(id), String.valueOf(MANUAL)});
    }
}
