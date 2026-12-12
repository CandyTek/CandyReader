package com.rc.novelreader.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.util.Urls;

/** Local evidence from a displayed profile, even before the user has opened a book. */
final class ProfileLinks {
    private ProfileLinks() {}

    static void save(PageResult page) {
        if (page.profileChapters.isEmpty()) return;
        String profile = Urls.stripFragment(page.url);
        SQLiteDatabase db = Db.get();
        db.beginTransaction();
        try (SQLiteStatement add = db.compileStatement("INSERT INTO profile_links(profile,chapter,pos) VALUES(?,?,?)")) {
            db.delete("profile_links", "profile=?", new String[]{profile});
            add.bindString(1, profile);
            int pos = 0;
            for (String url : page.profileChapters) {
                add.bindString(2, url);
                add.bindLong(3, pos++);
                add.executeInsert();
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Resolve both ends through the same profile. Neither a title nor a shared directory is evidence. */
    static Chapter jump(PageResult page) {
        String url = Urls.stripFragment(page.url);
        synchronized (Library.class) {
            SQLiteDatabase db = Db.get();
            db.beginTransaction();
            try {
                long owner = 0;
                String profile = null;
                int pos = 0;
                try (Cursor rows = db.rawQuery("SELECT b.id,t.profile,t.pos FROM profile_links t"
                        + " JOIN books b ON b.urlKey NOT LIKE 'local:%' JOIN chapters f ON f.bookId=b.id AND f.idx=0"
                        + " WHERE t.chapter=? AND (b.discoveredUrl=t.profile OR EXISTS"
                        + " (SELECT 1 FROM profile_links a WHERE a.profile=t.profile AND a.chapter=f.url))"
                        + " ORDER BY (b.discoveredUrl=t.profile), t.profile",
                        new String[]{url})) {
                    while (rows.moveToNext()) {
                        if (owner != 0 && owner != rows.getLong(0)) return null;
                        owner = rows.getLong(0);
                        profile = rows.getString(1);
                        pos = rows.getInt(2);
                    }
                }
                if (owner == 0) return null;
                Chapter known = Db.chapterByKey(Urls.normalize(url));
                if (known != null) return known;
                // Insert only the requested chapter. A backwards jump must not become the new tail.
                int idx;
                try (Cursor row = db.rawQuery("SELECT COALESCE(MIN(CASE WHEN l.pos>? THEN c.idx END),COUNT(*))"
                        + " FROM chapters c LEFT JOIN profile_links l ON l.profile=? AND l.chapter=c.url WHERE c.bookId=?",
                        new String[]{String.valueOf(pos), profile, String.valueOf(owner)})) {
                    row.moveToFirst();
                    idx = row.getInt(0);
                }
                long id = insert(owner, idx, page.chapter.title, url);
                db.setTransactionSuccessful();
                return Db.chapter(id);
            } finally {
                db.endTransaction();
            }
        }
    }

    /** After a jump from 1 to 9, following the real link from 1 must still insert 2 before 9. */
    static boolean fillGap(long bookId, long sourceId, String next) {
        SQLiteDatabase db = Db.get();
        try (Cursor row = db.rawQuery("SELECT s.idx FROM chapters s"
                + " JOIN chapters later ON later.bookId=s.bookId AND later.idx=s.idx+1"
                + " JOIN profile_links a ON a.chapter=s.url"
                + " JOIN profile_links b ON b.profile=a.profile AND b.chapter=?"
                + " JOIN profile_links c ON c.profile=a.profile AND c.chapter=later.url"
                + " WHERE s.id=? AND s.bookId=? AND a.pos<b.pos AND b.pos<c.pos",
                new String[]{next, String.valueOf(sourceId), String.valueOf(bookId)})) {
            if (!row.moveToFirst()) return false;
            insert(bookId, row.getInt(0) + 1, "", next);
            return true;
        }
    }

    private static long insert(long bookId, int idx, String title, String url) {
        SQLiteDatabase db = Db.get();
        db.execSQL("UPDATE chapters SET idx=idx+1 WHERE bookId=? AND idx>=?", new Object[]{bookId, idx});
        long id = Db.insertChapter(bookId, idx, title, url, Urls.normalize(url));
        db.execSQL("UPDATE books SET chapterCount=chapterCount+1,curIdx=curIdx+(curIdx>=?) WHERE id=?",
                new Object[]{idx, bookId});
        return id;
    }
}
