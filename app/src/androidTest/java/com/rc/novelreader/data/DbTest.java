package com.rc.novelreader.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.rc.novelreader.App;
import org.junit.After;
import org.junit.Test;

import java.util.List;

/** History, bookmarks and address-bar completion with the addresses and titles the web really has. */
public class DbTest {
    private static final String ODD = "It's \"quoted\" 100% _under_ 📖 ‮; DROP TABLE books;--";

    @After
    public void clean() {
        Db.clearHistory();
        for (String[] b : Db.bookmarks()) Db.removeBookmark(b[0]);
    }

    @Test
    public void homeFavoritesAreIndependentOfBookmarksOnUpgradeAndOnSave() {
        String url = "https://favorite.example/one";
        try (SQLiteDatabase old = SQLiteDatabase.create(null); Db helper = new Db(App.I)) {
            old.execSQL("CREATE TABLE bookmarks(url TEXT PRIMARY KEY, title TEXT)");
            old.execSQL("INSERT INTO bookmarks VALUES(?,?)", new Object[]{url, ODD});
            helper.onUpgrade(old, 5, 6);
            try (Cursor c = old.rawQuery("SELECT (SELECT title FROM bookmarks), (SELECT count(*) FROM home_favorites)", null)) {
                assertTrue(c.moveToFirst());
                assertEquals(ODD, c.getString(0));
                assertEquals(0, c.getInt(1));
            }
        }
        try {
            Db.addBookmark(url, "Bookmark");
            Db.addHomeFavorite(url, "Old title");
            Db.addHomeFavorite(url, ODD);
            Db.closeAll();
            int found = 0;
            for (String[] row : Db.homeFavorites()) {
                if (url.equals(row[0])) {
                    found++;
                    assertEquals(ODD, row[1]);
                }
            }
            assertEquals(1, found);
            Db.removeHomeFavorite(url);
            assertTrue(Db.isBookmarked(url));
            assertEquals(0, Db.count("SELECT count(*) FROM home_favorites WHERE url=?", url));
        } finally {
            Db.removeHomeFavorite(url);
        }
    }

    @Test
    public void oldBooksKeepProgressAndStartUnclassified() {
        try (SQLiteDatabase old = SQLiteDatabase.create(null); Db helper = new Db(App.I)) {
            helper.onConfigure(old);
            old.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY, title TEXT, curIdx INTEGER, curOffset INTEGER)");
            old.execSQL("INSERT INTO books VALUES(7, 'Book', 3, 82)");
            helper.onUpgrade(old, 2, 3);
            try (Cursor c = old.rawQuery("SELECT id,title,curIdx,curOffset,finished,rating,folderId FROM books", null)) {
                assertTrue(c.moveToFirst());
                assertEquals(7, c.getInt(0));
                assertEquals("Book", c.getString(1));
                assertEquals(3, c.getInt(2));
                assertEquals(82, c.getInt(3));
                assertEquals(0, c.getInt(4));
                assertEquals(0, c.getInt(5));
                assertTrue(c.isNull(6));
            }
        }
    }

    @Test public void v7UpgradeAddsAnEmptyProfileIndex() {
        try (SQLiteDatabase old = SQLiteDatabase.create(null); Db helper = new Db(App.I)) {
            helper.onUpgrade(old, 7, 8);
            try (Cursor rows = old.rawQuery("SELECT profile,chapter,pos FROM profile_links", null)) {
                assertFalse(rows.moveToFirst());
            }
        }
    }

    @Test public void v8UpgradeKeepsUserFoldersSeparateFromPrivateFolder() {
        try (SQLiteDatabase old = SQLiteDatabase.create(null); Db helper = new Db(App.I)) {
            old.execSQL("CREATE TABLE shelf_folders(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL COLLATE NOCASE UNIQUE)");
            old.execSQL("INSERT INTO shelf_folders(name) VALUES('Private folder')");
            old.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY,folderId INTEGER REFERENCES shelf_folders(id),curOffset INTEGER)");
            old.execSQL("INSERT INTO books VALUES(7,1,82)");
            helper.onUpgrade(old, 8, 9);
            try (Cursor c = old.rawQuery("SELECT folderId,curOffset FROM books WHERE id=7", null)) {
                assertTrue(c.moveToFirst());
                assertEquals(1, c.getLong(0));
                assertEquals(82, c.getInt(1));
            }
            try (Cursor c = old.rawQuery("SELECT id,name,verifier FROM shelf_folders ORDER BY id", null)) {
                assertTrue(c.moveToFirst());
                assertEquals(PrivateFolder.ID, c.getLong(0));
                assertTrue(c.isNull(2));
                assertTrue(c.moveToNext());
                assertEquals(1, c.getLong(0));
                assertEquals("Private folder", c.getString(1));
            }
        }
    }

    @Test public void privateShelfRequiresPasswordAndNeverAppearsInAllFolders() throws Exception {
        Book book = new Book();
        book.urlKey = "local:private-test";
        book.inShelf = true;
        book.curOffset = 83;
        Db.insert(book);
        try {
            PrivateFolder setup = new PrivateFolder();
            assertFalse(setup.configured());
            assertFalse(setup.verify(null, new char[0]));
            assertTrue(setup.verify(null, "秘密123".toCharArray()));
            assertTrue(setup.unlock());
            Db.moveToFolder(book.id, PrivateFolder.ID);
            Db.deleteFolder(PrivateFolder.ID);
            assertEquals(-1, Db.saveFolder(PrivateFolder.ID, "Renamed"));
            assertEquals(83, Db.book(book.id).curOffset);
            assertEquals(1, Db.shelfBooks(PrivateFolder.ID, -1, -1, null).size());
            assertTrue(Db.shelfBooks(-1, -1, -1, null).isEmpty());
            Chapter chapter = new Chapter();
            chapter.bookId = book.id;
            ReadingPlaces.add(chapter, 83, ReadingPlaces.CLOSED, "");
            ReadingPlaces.add(chapter, 83, ReadingPlaces.MANUAL, "private");
            PrivateFolder.lock();
            Db.closeAll();
            assertFalse(setup.unlock());
            assertTrue(Db.shelfBooks(PrivateFolder.ID, -1, -1, null).isEmpty());
            Db.moveToFolder(book.id, 0);
            assertTrue(PrivateFolder.locked(Db.book(book.id)));
            try (Cursor history = ReadingPlaces.list(true, 0); Cursor marks = ReadingPlaces.list(false, book.id)) {
                assertEquals(0, history.getCount());
                assertEquals(0, marks.getCount());
            }
            PrivateFolder prompt = new PrivateFolder();
            assertTrue(prompt.configured());
            assertFalse(prompt.verify("wrong".toCharArray(), null));
            assertFalse(prompt.unlock());
            assertTrue(prompt.verify("秘密123".toCharArray(), null));
            assertTrue(prompt.unlock());
            try (Cursor history = ReadingPlaces.list(true, book.id); Cursor marks = ReadingPlaces.list(false, book.id)) {
                assertEquals(1, history.getCount());
                assertEquals(1, marks.getCount());
            }
            Db.moveToFolder(book.id, 0);
            assertEquals(1, Db.shelfBooks(-1, -1, -1, null).size());
        } finally {
            PrivateFolder.lock();
            Db.get().execSQL("UPDATE shelf_folders SET verifier=NULL WHERE id=" + PrivateFolder.ID);
            Library.deleteBook(book.id);
        }
    }

    @Test public void v4MigrationDistinguishesDiscoveredProfilesFromProvisionalChapterAddresses() {
        try (SQLiteDatabase old = SQLiteDatabase.create(null); Db helper = new Db(App.I)) {
            old.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY,urlKey TEXT,detailUrl TEXT,linked INTEGER,author TEXT,intro TEXT,cover TEXT)");
            old.execSQL("CREATE TABLE chapters(bookId INTEGER,url TEXT)");
            old.execSQL("INSERT INTO books VALUES(1,'chap:read/5','/read/5',1,'','','')");
            old.execSQL("INSERT INTO books VALUES(2,'book/2','/book/2',0,'','','')");
            old.execSQL("INSERT INTO chapters VALUES(1,'/read/5')");
            helper.onUpgrade(old, 4, 5);
            try (Cursor c = old.rawQuery("SELECT discoveredUrl,pickedTitle,pickedCover FROM books ORDER BY id", null)) {
                assertTrue(c.moveToFirst());
                assertTrue(c.isNull(0));
                assertTrue(c.moveToNext());
                assertEquals("/book/2", c.getString(0));
                assertTrue(c.isNull(1) && c.isNull(2));
            }
        }
    }

    @Test
    public void versionThreeManualBookmarkKeepsPassageTimeAndTextOffset() {
        String key = "b824901";
        android.content.SharedPreferences prefs = App.I.getSharedPreferences("reader_marks", 0);
        prefs.edit().putString(key, "[{\"i\":3,\"o\":83,\"x\":\"passage\",\"at\":7800,\"t\":\"four\"}]").commit();
        try (SQLiteDatabase old = SQLiteDatabase.create(null); Db helper = new Db(App.I)) {
            helper.onConfigure(old);
            old.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY)");
            old.execSQL("CREATE TABLE chapters(id INTEGER PRIMARY KEY,bookId INTEGER,idx INTEGER)");
            old.execSQL("INSERT INTO books VALUES(824901)");
            old.execSQL("INSERT INTO chapters VALUES(7,824901,3)");
            helper.onUpgrade(old, 3, 4);
            try (Cursor c = old.rawQuery("SELECT kind,chapterId,offset,time,excerpt FROM reader_places", null)) {
                assertTrue(c.moveToFirst());
                assertEquals(ReadingPlaces.MANUAL, c.getInt(0));
                assertEquals(7, c.getLong(1));
                assertEquals(83, c.getInt(2));
                assertEquals(7800, c.getLong(3));
                assertEquals("passage", c.getString(4));
            }
        } finally {
            prefs.edit().remove(key).commit();
        }
    }

    @Test
    public void folderChangesAndBackgroundBookUpdatesPreserveMarks() {
        long id = Db.saveFolder(0, ODD);
        assertTrue(id > 0);
        Book book = new Book();
        book.urlKey = "local:category-test";
        book.inShelf = true;
        book.curOffset = 87;
        Db.insert(book);
        try {
            assertEquals(-1L, Db.saveFolder(0, ODD));
            android.content.ContentValues marks = new android.content.ContentValues();
            marks.put("rating", 5);
            marks.put("finished", true);
            Db.updateBook(book.id, marks);
            Db.moveToFolder(book.id, id);
            assertEquals(id, Db.saveFolder(id, "Renamed"));
            Db.update(book); // a stale copy held by a chapter refresh
            Book read = Db.book(book.id);
            assertTrue(read.finished);
            assertEquals(5, read.rating);
            assertEquals(id, read.folderId);
            assertEquals("Renamed", Db.shelfFolders().get(id));
            Db.deleteFolder(id);
            read = Db.book(book.id);
            assertEquals(0, read.folderId);
            assertEquals(5, read.rating);
            assertTrue(read.finished);
            assertEquals(87, read.curOffset);
        } finally {
            Db.deleteFolder(id);
            Library.deleteBook(book.id);
        }
    }

    @Test
    public void historyCountsVisits() {
        Db.addHistory("http://one.example/a", "One");
        Db.addHistory("http://one.example/a", "One again");
        Db.addHistory("http://two.example/", ODD);
        List<String[]> h = Db.history();
        assertEquals(2, h.size());
        assertEquals(1, Db.topSites(8).size());
        assertEquals("http://one.example/a", Db.topSites(8).get(0)[0]);
        assertEquals("2", Db.topSites(8).get(0)[2]);
        boolean odd = false;
        for (String[] r : h) odd |= ODD.equals(r[1]);
        assertTrue(odd);
        Db.deleteHistory("http://two.example/");
        assertEquals(1, Db.history().size());
    }

    @Test
    public void historyIsCapped() {
        Db.get().beginTransaction();
        try {
            for (int i = 0; i < 2100; i++) Db.addHistory("http://site" + i + ".example/", "Site " + i);
            Db.get().setTransactionSuccessful();
        } finally {
            Db.get().endTransaction();
        }
        assertEquals(2000, Db.history().size());
    }

    @Test
    public void bookmarksAndSuggestions() {
        StringBuilder longTitle = new StringBuilder();
        for (int i = 0; i < 20000; i++) longTitle.append('长');
        Db.addBookmark("http://mark.example/x?q='%_", ODD);
        Db.addBookmark("http://long.example/", longTitle.toString());
        Db.addBookmark("http://long.example/", "twice");
        Db.addBookmark("http://null.example/", null);
        assertEquals(3, Db.bookmarks().size());
        assertTrue(Db.isBookmarked("http://mark.example/x?q='%_"));
        assertFalse(Db.isBookmarked(null));
        Db.addHistory("http://mark.example/other", "Other");
        // characters that mean something to LIKE and to SQL are only text
        for (String q : new String[]{"mark", "%", "_", "'", "\"", ODD, ""}) {
            List<String[]> s = Db.suggest(q, 6);
            assertTrue(q, s.size() <= 12);
        }
        assertEquals("b", Db.suggest("mark.example/x", 6).get(0)[2]);
        Db.updateBookmark("http://mark.example/x?q='%_", "http://long.example/", "moved onto another");
        assertEquals(2, Db.bookmarks().size());
        Db.removeBookmark("http://long.example/");
        assertFalse(Db.isBookmarked("http://long.example/"));
    }
}
