package com.rc.novelreader.reader;

import static org.junit.Assert.*;

import android.app.Instrumentation.ActivityMonitor;
import android.database.Cursor;
import android.widget.ListView;

import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Chapter;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.ReadingPlaces;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.shelf.ShelfActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;
import org.junit.After;
import org.junit.Test;

public class ReadingPlacesTest {
    @After public void clean() {
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
    }

    private int count(long book, int kind) {
        return Db.count("SELECT COUNT(*) FROM reader_places WHERE bookId=? AND kind=?",
                String.valueOf(book), String.valueOf(kind));
    }

    @Test public void threeLaunchesPerBookKeepManualBookmarksAndEveryClose() throws Exception {
        try (MiniSite site = new MiniSite()) {
            long a = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
            long b = Library.openFromChapter(PageFetcher.fetch(site.url("/solo/1.html"), null, true))[0];
            Chapter first = Db.chapters(a).get(0), other = Db.chapters(b).get(0);
            ReadingPlaces.add(first, 77, ReadingPlaces.MANUAL, "passage");
            for (int i = 1; i <= 4; i++) {
                ReadingPlaces.newLaunch();
                ReadingPlaces.saveProgress(first, i * 10);
                if (i == 1) ReadingPlaces.saveProgress(other, 100);
                ReadingPlaces.saveProgress(first, i * 10 + 1);
                ReadingPlaces.add(first, i * 10 + 1, ReadingPlaces.CLOSED, null);
            }
            assertEquals(3, count(a, ReadingPlaces.AUTO));
            assertEquals(1, count(b, ReadingPlaces.AUTO));
            assertEquals(1, count(a, ReadingPlaces.MANUAL));
            assertEquals(4, count(a, ReadingPlaces.CLOSED));
            assertEquals(5, markCount());
            try (Cursor c = Db.get().rawQuery("SELECT offset FROM reader_places WHERE bookId=? AND kind=? ORDER BY id",
                    new String[]{String.valueOf(a), String.valueOf(ReadingPlaces.AUTO)})) {
                for (int expected : new int[]{21,31,41}) {
                    assertTrue(c.moveToNext());
                    assertEquals(expected, c.getInt(0));
                }
            }
        }
    }

    private int markCount() {
        try (Cursor c = ReadingPlaces.list(false, 0)) { return c.getCount(); }
    }

    @Test public void shelfBookmarkOpensExactOffsetAndFinishingAddsOneHistoryEntry() throws Exception {
        try (MiniSite site = new MiniSite()) {
            long id = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
            Library.setShelf(id, true);
            Chapter chapter = Db.chapters(id).get(3);
            ReadingPlaces.add(chapter, 93, ReadingPlaces.MANUAL, "saved passage");
            ShelfActivity shelf = Ui.launch(ShelfActivity.class);
            ActivityMonitor marksMonitor = SuiteRunner.I.addMonitor(ReaderBookmarksActivity.class.getName(), null, false);
            ActivityMonitor readerMonitor = SuiteRunner.I.addMonitor(ReaderActivity.class.getName(), null, false);
            ReaderBookmarksActivity marks = null;
            ReaderActivity reader = null;
            ReadingHistoryActivity history = null;
            try {
                android.app.UiAutomation ui = SuiteRunner.I.getUiAutomation();
                Ui.main(() -> shelf.findViewById(R.id.btnMenu).performClick());
                ui.waitForIdle(400, 5000);
                android.view.accessibility.AccessibilityNodeInfo root = ui.getRootInActiveWindow();
                assertNotNull(root);
                java.util.List<android.view.accessibility.AccessibilityNodeInfo> items =
                        root.findAccessibilityNodeInfosByText(shelf.getString(R.string.reader_bookmarks));
                assertFalse("Reading bookmarks missing from the shelf menu", items.isEmpty());
                android.graphics.Rect bounds = new android.graphics.Rect();
                items.get(0).getBoundsInScreen(bounds);
                try (android.os.ParcelFileDescriptor command = ui.executeShellCommand(
                        "input tap " + bounds.centerX() + " " + bounds.centerY());
                     java.io.InputStream done = new android.os.ParcelFileDescriptor.AutoCloseInputStream(command)) {
                    while (done.read() >= 0) { }
                }
                marks = (ReaderBookmarksActivity) marksMonitor.waitForActivityWithTimeout(5000);
                assertNotNull(marks);
                final ReaderBookmarksActivity listScreen = marks;
                Ui.main(() -> {
                    ListView list = listScreen.findViewById(android.R.id.list);
                    list.performItemClick(null, 0, list.getItemIdAtPosition(0));
                });
                reader = (ReaderActivity) readerMonitor.waitForActivityWithTimeout(10000);
                assertNotNull(reader);
                SuiteRunner.I.removeMonitor(readerMonitor);
                readerMonitor = null;
                final ReaderActivity shown = reader;
                assertTrue(Ui.waitFor(15000, () -> !shown.page.isLoading() && shown.page.currentOffset() == 93));
                assertEquals(3, (int) Ui.get(() -> shown.page.currentIdx()));
                Ui.rotate(shown, 2);
                history = Ui.launch(ReadingHistoryActivity.class);
                assertEquals(0, count(id, ReadingPlaces.CLOSED));
                Ui.finish(history);
                history = null;
                Ui.finish(reader);
                reader = null;
                assertEquals(1, count(id, ReadingPlaces.CLOSED));
                assertEquals(1, count(id, ReadingPlaces.AUTO));
                history = Ui.launch(ReadingHistoryActivity.class);
                final ReadingHistoryActivity records = history;
                assertEquals(1, (int) Ui.get(() -> ((ListView) records.findViewById(android.R.id.list)).getCount()));
                try (Cursor c = ReadingPlaces.list(true, id)) {
                    assertTrue(c.moveToFirst());
                    assertEquals(93, c.getInt(c.getColumnIndexOrThrow("offset")));
                    assertEquals(chapter.id, c.getLong(c.getColumnIndexOrThrow("chapterId")));
                    assertTrue(c.getLong(c.getColumnIndexOrThrow("time")) > 0);
                }
                readerMonitor = SuiteRunner.I.addMonitor(ReaderActivity.class.getName(), null, false);
                Ui.main(() -> {
                    ListView list = records.findViewById(android.R.id.list);
                    list.performItemClick(null, 0, list.getItemIdAtPosition(0));
                });
                reader = (ReaderActivity) readerMonitor.waitForActivityWithTimeout(10000);
                assertNotNull(reader);
                assertNotSame(shown, reader);
                final ReaderActivity reopened = reader;
                assertTrue(Ui.waitFor(15000, () -> !reopened.page.isLoading() && reopened.page.currentOffset() == 93));
                Ui.finish(reader);
                reader = null;
                assertEquals(2, count(id, ReadingPlaces.CLOSED));
                assertEquals(1, count(id, ReadingPlaces.AUTO));
            } finally {
                SuiteRunner.I.removeMonitor(marksMonitor);
                if (readerMonitor != null) SuiteRunner.I.removeMonitor(readerMonitor);
                Ui.finish(history);
                Ui.finish(reader);
                Ui.finish(marks);
                Ui.finish(shelf);
            }
        }
    }
}
