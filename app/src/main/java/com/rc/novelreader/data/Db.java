package com.rc.novelreader.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.rc.novelreader.App;
import com.rc.novelreader.util.Urls;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;

/** SQLite storage for books, chapter lists and browsing history. Chapter text lives in files. */
public final class Db extends SQLiteOpenHelper {
    private static Db instance;

    public static synchronized SQLiteDatabase get() {
        if (instance == null) instance = new Db(App.I);
        return instance.getWritableDatabase();
    }

    /** Closes the database so its file can be copied or replaced; the next {@link #get} opens it again. */
    public static synchronized void closeAll() {
        if (instance != null) {
            instance.close();
            instance = null;
        }
    }

    Db(Context c) {
        super(c, "novel.db", null, 9);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY AUTOINCREMENT, urlKey TEXT UNIQUE, title TEXT, author TEXT,"
                + " cover TEXT, intro TEXT, detailUrl TEXT, tocUrl TEXT, inShelf INTEGER DEFAULT 0, pinned INTEGER DEFAULT 0,"
                + " linked INTEGER DEFAULT 0, addedAt INTEGER DEFAULT 0, lastReadAt INTEGER DEFAULT 0, curIdx INTEGER DEFAULT 0,"
                + " curOffset INTEGER DEFAULT 0, chapterCount INTEGER DEFAULT 0, newCount INTEGER DEFAULT 0, lastChapter TEXT,"
                + " lastCheckAt INTEGER DEFAULT 0, updatedAt INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE chapters(id INTEGER PRIMARY KEY AUTOINCREMENT, bookId INTEGER, idx INTEGER, title TEXT,"
                + " url TEXT, urlKey TEXT, cached INTEGER DEFAULT 0, continuationOf INTEGER DEFAULT 0)");
        db.execSQL("CREATE INDEX ch_book ON chapters(bookId, idx)");
        db.execSQL("CREATE INDEX ch_key ON chapters(urlKey)");
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT, title TEXT, time INTEGER,"
                + " visits INTEGER DEFAULT 1)");
        db.execSQL(BOOKMARKS);
        db.execSQL(HOME_FAVORITES);
        addShelfCategories(db);
        ReadingPlaces.create(db);
        addDiscovery(db);
        addProfileLinks(db);
        addPrivateFolder(db);
    }

    private static final String BOOKMARKS =
            "CREATE TABLE IF NOT EXISTS bookmarks(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT UNIQUE, title TEXT, time INTEGER)";
    private static final String HOME_FAVORITES =
            "CREATE TABLE home_favorites(url TEXT PRIMARY KEY, title TEXT NOT NULL)";

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) {
            db.execSQL("ALTER TABLE history ADD COLUMN visits INTEGER DEFAULT 1");
            db.execSQL(BOOKMARKS);
        }
        if (oldV < 3) addShelfCategories(db);
        if (oldV < 4 && newV >= 4) {
            ReadingPlaces.create(db);
            ReadingPlaces.importManual(db, App.I);
        }
        if (oldV < 5 && newV >= 5) {
            addDiscovery(db);
            db.execSQL("UPDATE books SET discoveredUrl=detailUrl WHERE urlKey NOT LIKE 'local:%' AND "
                    + "(linked=0 OR (urlKey NOT LIKE 'chap:%' AND (author<>'' OR intro<>'' OR cover<>'')))"
                    + " AND NOT EXISTS(SELECT 1 FROM chapters WHERE bookId=books.id AND url=books.detailUrl)");
        }
        if (oldV < 6 && newV >= 6) db.execSQL(HOME_FAVORITES);
        if (oldV < 7 && newV >= 7) db.execSQL("ALTER TABLE chapters ADD COLUMN continuationOf INTEGER DEFAULT 0");
        if (oldV < 8 && newV >= 8) addProfileLinks(db);
        if (oldV < 9 && newV >= 9) addPrivateFolder(db);
    }

    private static void addPrivateFolder(SQLiteDatabase db) {
        // User folders have positive ids and non-empty names. The built-in name is localized at display time.
        db.execSQL("ALTER TABLE shelf_folders ADD COLUMN verifier BLOB");
        db.execSQL("INSERT INTO shelf_folders(id,name) VALUES(" + PrivateFolder.ID + ",'')");
    }

    private static void addProfileLinks(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE profile_links(profile TEXT NOT NULL, chapter TEXT NOT NULL, pos INTEGER NOT NULL,"
                + " PRIMARY KEY(profile, chapter)) WITHOUT ROWID");
        db.execSQL("CREATE INDEX profile_chapter ON profile_links(chapter)");
    }

    private static void addDiscovery(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE books ADD COLUMN discoveredUrl TEXT");
        db.execSQL("ALTER TABLE books ADD COLUMN pickedTitle TEXT");
        db.execSQL("ALTER TABLE books ADD COLUMN pickedCover TEXT");
    }

    private static void addShelfCategories(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE shelf_folders(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL COLLATE NOCASE UNIQUE)");
        db.execSQL("ALTER TABLE books ADD COLUMN finished INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE books ADD COLUMN rating INTEGER NOT NULL DEFAULT 0 CHECK(rating BETWEEN 0 AND 5)");
        db.execSQL("ALTER TABLE books ADD COLUMN folderId INTEGER REFERENCES shelf_folders(id) ON DELETE SET NULL");
    }

    // ------------------------------------------------------------------ books

    static Book readBook(Cursor c) {
        Book b = new Book();
        b.id = c.getLong(c.getColumnIndexOrThrow("id"));
        b.urlKey = str(c, "urlKey");
        b.title = b.sourceTitle = str(c, "title");
        b.author = str(c, "author");
        b.cover = str(c, "cover");
        b.intro = str(c, "intro");
        b.detailUrl = str(c, "detailUrl");
        b.discoveredUrl = str(c, "discoveredUrl");
        String pickedTitle = str(c, "pickedTitle"), pickedCover = str(c, "pickedCover");
        b.pickedTitle = !pickedTitle.isEmpty();
        b.pickedCover = !pickedCover.isEmpty();
        if (b.pickedTitle) b.title = pickedTitle;
        if (b.pickedCover) b.cover = pickedCover;
        b.tocUrl = str(c, "tocUrl");
        b.inShelf = num(c, "inShelf") != 0;
        b.pinned = num(c, "pinned") != 0;
        b.finished = num(c, "finished") != 0;
        b.rating = (int) num(c, "rating");
        b.folderId = num(c, "folderId");
        b.linked = num(c, "linked") != 0;
        b.addedAt = num(c, "addedAt");
        b.lastReadAt = num(c, "lastReadAt");
        b.curIdx = (int) num(c, "curIdx");
        b.curOffset = (int) num(c, "curOffset");
        b.chapterCount = (int) num(c, "chapterCount");
        b.newCount = (int) num(c, "newCount");
        b.lastChapter = str(c, "lastChapter");
        b.lastCheckAt = num(c, "lastCheckAt");
        b.updatedAt = num(c, "updatedAt");
        return b;
    }

    private static String str(Cursor c, String col) {
        String s = c.getString(c.getColumnIndexOrThrow(col));
        return s == null ? "" : s;
    }

    private static long num(Cursor c, String col) {
        return c.getLong(c.getColumnIndexOrThrow(col));
    }

    static ContentValues values(Book b) {
        // Refreshes can hold an older Book. Only explicit shelf edits write finished, rating and folderId.
        ContentValues v = new ContentValues();
        v.put("urlKey", b.urlKey);
        if (!b.pickedTitle) v.put("title", b.title);
        v.put("author", b.author);
        v.put("cover", b.cover);
        v.put("intro", b.intro);
        v.put("detailUrl", b.detailUrl);
        v.put("tocUrl", b.tocUrl);
        v.put("inShelf", b.inShelf ? 1 : 0);
        v.put("pinned", b.pinned ? 1 : 0);
        v.put("linked", b.linked ? 1 : 0);
        v.put("addedAt", b.addedAt);
        v.put("lastReadAt", b.lastReadAt);
        v.put("curIdx", b.curIdx);
        v.put("curOffset", b.curOffset);
        v.put("chapterCount", b.chapterCount);
        v.put("newCount", b.newCount);
        v.put("lastChapter", b.lastChapter);
        v.put("lastCheckAt", b.lastCheckAt);
        v.put("updatedAt", b.updatedAt);
        return v;
    }

    public static Book book(long id) {
        try (Cursor c = get().rawQuery("SELECT * FROM books WHERE id=?", new String[]{String.valueOf(id)})) {
            return c.moveToFirst() ? readBook(c) : null;
        }
    }

    public static Book bookByKey(String key) {
        try (Cursor c = get().rawQuery("SELECT * FROM books WHERE urlKey=?", new String[]{key})) {
            return c.moveToFirst() ? readBook(c) : null;
        }
    }

    public static List<Book> books(String where, String order) {
        List<Book> out = new ArrayList<>();
        try (Cursor c = get().rawQuery("SELECT * FROM books" + (where == null ? "" : " WHERE " + where)
                + (order == null ? "" : " ORDER BY " + order), null)) {
            while (c.moveToNext()) out.add(readBook(c));
        }
        return out;
    }

    /** All folders (-1) always excludes the private shelf. Folder 0 selects unfiled books. */
    public static List<Book> shelfBooks(long folder, int finished, int rating, String order) {
        String where = "inShelf=1";
        if (folder == PrivateFolder.ID && !PrivateFolder.unlocked()) return java.util.Collections.emptyList();
        if (folder == -1) where += " AND folderId IS NOT " + PrivateFolder.ID;
        else if (folder == 0) where += " AND folderId IS NULL";
        else where += " AND folderId=" + folder;
        if (finished >= 0) where += " AND finished=" + finished;
        if (rating >= 0) where += " AND rating=" + rating;
        return books(where, order);
    }

    public static long insert(Book b) {
        ContentValues v = values(b);
        v.put("finished", b.finished);
        v.put("rating", b.rating);
        if (b.folderId > 0 || b.folderId == PrivateFolder.ID) v.put("folderId", b.folderId);
        b.id = get().insertOrThrow("books", null, v);
        return b.id;
    }

    public static void update(Book b) {
        get().update("books", values(b), "id=?", new String[]{String.valueOf(b.id)});
    }

    public static int updateBook(long id, ContentValues v) {
        return get().update("books", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static LinkedHashMap<Long, String> shelfFolders() {
        LinkedHashMap<Long, String> folders = new LinkedHashMap<>();
        try (Cursor c = get().rawQuery("SELECT id, name FROM shelf_folders WHERE id>0 ORDER BY name COLLATE LOCALIZED, id", null)) {
            while (c.moveToNext()) folders.put(c.getLong(0), c.getString(1));
        }
        return folders;
    }

    /** Creates (id=0) or renames a folder. A name conflict leaves both folders untouched. */
    public static long saveFolder(long id, String name) {
        ContentValues v = new ContentValues();
        name = name.trim();
        if (id < 0 || name.isEmpty()) return -1;
        v.put("name", name);
        if (id == 0) return get().insertWithOnConflict("shelf_folders", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        int count = get().updateWithOnConflict("shelf_folders", v, "id=?", new String[]{String.valueOf(id)},
                SQLiteDatabase.CONFLICT_IGNORE);
        return count == 1 ? id : -1;
    }

    public static void deleteFolder(long id) {
        if (id <= 0) return;
        get().delete("shelf_folders", "id=?", new String[]{String.valueOf(id)});
    }

    public static void moveToFolder(long bookId, long folderId) {
        boolean locked = !PrivateFolder.unlocked();
        if (locked && folderId == PrivateFolder.ID) return;
        get().execSQL("UPDATE books SET folderId=(SELECT id FROM shelf_folders WHERE id=?) WHERE id=?"
                        + (locked ? " AND folderId IS NOT " + PrivateFolder.ID : ""),
                new Object[]{folderId, bookId});
    }

    public static long createFolderForBook(long bookId, String name) {
        SQLiteDatabase db = get();
        db.beginTransaction();
        try {
            long id = saveFolder(0, name);
            if (id > 0) moveToFolder(bookId, id);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    // ------------------------------------------------------------------ chapters

    static Chapter readChapter(Cursor c) {
        Chapter ch = new Chapter();
        ch.id = c.getLong(0);
        ch.bookId = c.getLong(1);
        ch.idx = c.getInt(2);
        ch.title = c.getString(3) == null ? "" : c.getString(3);
        ch.url = c.getString(4);
        ch.urlKey = c.getString(5);
        ch.cached = c.getInt(6) != 0;
        return ch;
    }

    private static final String CH_COLS = "id, bookId, idx, title, url, urlKey, cached";

    public static List<Chapter> chapters(long bookId) {
        return chapters(bookId, null);
    }

    /** Build the reader's cache index in the same pass as the list. */
    public static List<Chapter> chapters(long bookId, BitSet cached) {
        if (cached != null) cached.clear();
        List<Chapter> out = new ArrayList<>();
        try (Cursor c = get().rawQuery("SELECT " + CH_COLS + " FROM chapters WHERE bookId=? ORDER BY idx",
                new String[]{String.valueOf(bookId)})) {
            while (c.moveToNext()) {
                Chapter chapter = readChapter(c);
                if (cached != null && chapter.cached) cached.set(out.size());
                out.add(chapter);
            }
        }
        return out;
    }

    /** Read just the cache column for an existing list. A replacement list gets its own flags. */
    public static BitSet cachedFlags(long bookId, List<Chapter> chapters) {
        BitSet flags = new BitSet(chapters.size());
        try (Cursor c = get().rawQuery("SELECT id, cached FROM chapters WHERE bookId=? ORDER BY idx",
                new String[]{String.valueOf(bookId)})) {
            int i = 0;
            while (c.moveToNext()) {
                if (i == chapters.size() || chapters.get(i).id != c.getLong(0)) return null;
                if (c.getInt(1) != 0) flags.set(i);
                i++;
            }
            return i == chapters.size() ? flags : null;
        }
    }

    public static Chapter chapter(long id) {
        try (Cursor c = get().rawQuery("SELECT " + CH_COLS + " FROM chapters WHERE id=?", new String[]{String.valueOf(id)})) {
            return c.moveToFirst() ? readChapter(c) : null;
        }
    }

    static Chapter firstChapter(long bookId) {
        try (Cursor c = get().rawQuery("SELECT " + CH_COLS + " FROM chapters WHERE bookId=? ORDER BY idx LIMIT 1",
                new String[]{String.valueOf(bookId)})) {
            return c.moveToFirst() ? readChapter(c) : null;
        }
    }

    public static Chapter chapterAt(long bookId, int index) {
        try (Cursor c = get().rawQuery("SELECT " + CH_COLS + " FROM chapters WHERE bookId=? AND idx=?",
                new String[]{String.valueOf(bookId), String.valueOf(index)})) {
            return c.moveToFirst() ? readChapter(c) : null;
        }
    }

    /** Chapter with this URL key; shelf books are preferred when several books contain it. */
    public static Chapter chapterByKey(String urlKey) {
        try (Cursor c = get().rawQuery("SELECT c.id, c.bookId, c.idx, c.title, c.url, c.urlKey, c.cached FROM chapters c"
                + " JOIN books b ON b.id=c.bookId WHERE c.urlKey=? ORDER BY b.inShelf DESC, b.lastReadAt DESC LIMIT 1", new String[]{urlKey})) {
            return c.moveToFirst() ? readChapter(c) : null;
        }
    }

    public static int count(String sql, String... args) {
        try (Cursor c = get().rawQuery(sql, args)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public static int cachedCount(long bookId) {
        return count("SELECT COUNT(*) FROM chapters WHERE bookId=? AND cached=1", String.valueOf(bookId));
    }

    /** Collect IDs only. The update worker must release the cursor before going online. */
    static List<Long> cachedShelfTails() {
        List<Long> ids = new ArrayList<>();
        try (Cursor c = get().rawQuery("SELECT c.id FROM books b JOIN chapters c"
                + " ON c.bookId=b.id AND c.idx=b.chapterCount-1"
                + " WHERE b.inShelf=1 AND b.urlKey NOT LIKE 'local:%' AND c.cached=1", null)) {
            while (c.moveToNext()) ids.add(c.getLong(0));
        }
        return ids;
    }

    public static long insertChapter(long bookId, int idx, String title, String url, String urlKey) {
        ContentValues v = new ContentValues();
        v.put("bookId", bookId);
        v.put("idx", idx);
        v.put("title", title);
        v.put("url", url);
        v.put("urlKey", urlKey);
        return get().insertOrThrow("chapters", null, v);
    }

    // ------------------------------------------------------------------ history

    public static void addHistory(String url, String title) {
        SQLiteDatabase db = get();
        int visits = count("SELECT visits FROM history WHERE url=?", url) + 1;
        db.delete("history", "url=?", new String[]{url});
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("title", title);
        v.put("time", System.currentTimeMillis());
        v.put("visits", visits);
        db.insert("history", null, v);
        db.execSQL("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY time DESC LIMIT 2000)");
    }

    private static List<String[]> rows(String sql, String... args) {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = get().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                String[] row = new String[c.getColumnCount()];
                for (int i = 0; i < row.length; i++) row[i] = c.getString(i);
                out.add(row);
            }
        }
        return out;
    }

    /** Rows of {url, title, time}, newest first. */
    public static List<String[]> history() {
        return rows("SELECT url, title, time FROM history ORDER BY time DESC");
    }

    /** The most visited pages, one per site: rows of {url, title, visits}. */
    public static List<String[]> topSites(int limit) {
        List<String[]> out = new ArrayList<>();
        java.util.Set<String> hosts = new java.util.HashSet<>();
        for (String[] r : rows("SELECT url, title, visits FROM history WHERE visits > 1 ORDER BY visits DESC, time DESC LIMIT 200")) {
            if (hosts.add(com.rc.novelreader.util.Urls.host(r[0]))) out.add(r);
            if (out.size() >= limit) break;
        }
        return out;
    }

    public static void deleteHistory(String url) {
        get().delete("history", "url=?", new String[]{url});
        get().delete("profile_links", "profile=?", new String[]{Urls.stripFragment(url)});
    }

    public static void clearHistory() {
        get().delete("history", null, null);
        get().delete("profile_links", null, null);
    }

    // ------------------------------------------------------------------ bookmarks

    /** Rows of {url, title, time}, newest first. */
    public static List<String[]> bookmarks() {
        return rows("SELECT url, title, time FROM bookmarks ORDER BY time DESC");
    }

    public static boolean isBookmarked(String url) {
        return url != null && count("SELECT COUNT(*) FROM bookmarks WHERE url=?", url) > 0;
    }

    public static void addBookmark(String url, String title) {
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("title", title == null ? "" : title);
        v.put("time", System.currentTimeMillis());
        get().insertWithOnConflict("bookmarks", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static void updateBookmark(String oldUrl, String url, String title) {
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("title", title);
        get().updateWithOnConflict("bookmarks", v, "url=?", new String[]{oldUrl}, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static void removeBookmark(String url) {
        get().delete("bookmarks", "url=?", new String[]{url});
    }

    public static List<String[]> homeFavorites() {
        return rows("SELECT url, title FROM home_favorites ORDER BY rowid DESC");
    }

    public static void addHomeFavorite(String url, String title) {
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("title", title);
        get().insertWithOnConflict("home_favorites", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static void removeHomeFavorite(String url) {
        get().delete("home_favorites", "url=?", new String[]{url});
    }

    /** Address-bar completion: rows of {url, title, kind} where kind is "b" (bookmark) or "h" (history). */
    public static List<String[]> suggest(String text, int limit) {
        return suggest(text, limit, true, true);
    }

    public static List<String[]> suggest(String text, int limit, boolean bookmarks, boolean history) {
        String like = "%" + text.replace("%", "").replace("_", "") + "%";
        List<String[]> out = bookmarks ? rows("SELECT url, title, 'b' FROM bookmarks WHERE url LIKE ? OR title LIKE ? ORDER BY time DESC LIMIT " + Math.min(4, limit),
                like, like) : new java.util.ArrayList<>();
        if (!history) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String[] r : out) seen.add(r[0]);
        for (String[] r : rows("SELECT url, title, 'h' FROM history WHERE url LIKE ? OR title LIKE ? ORDER BY visits DESC, time DESC"
                + " LIMIT " + (limit + 4), like, like)) {
            if (out.size() >= limit) break;
            if (seen.add(r[0])) out.add(r);
        }
        return out;
    }
}
