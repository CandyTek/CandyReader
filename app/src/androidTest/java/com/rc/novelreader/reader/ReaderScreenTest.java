package com.rc.novelreader.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.data.ReadingPlaces;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** The real reader on the real screen, fed by the site inside the test. */
public class ReaderScreenTest {
    private MiniSite site;
    private ReaderActivity reader;

    @Before
    public void up() throws Exception {
        site = new MiniSite();
    }

    @After
    public void down() {
        Ui.finish(reader);
        Ui.main(() -> {
            ReaderPrefs.mode = PageView.COVER;
            ReaderPrefs.textSp = 19;
            ReaderPrefs.linePct = 155;
            ReaderPrefs.marginL = ReaderPrefs.marginR = 22;
            ReaderPrefs.save();
        });
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
        site.close();
    }

    private long book() throws Exception {
        PageResult r = PageFetcher.fetch(site.url("/b/"), null, false);
        long id = Library.openFromDetail(r);
        Library.setShelf(id, true);
        return id;
    }

    private void open(long id, int chapter) {
        reader = Ui.launch(new Intent(App.I, ReaderActivity.class).putExtra("book", id).putExtra("chapter", chapter));
        assertNotNull(reader.page);
    }

    private boolean settled(long ms) {
        return Ui.waitFor(ms, () -> !reader.page.isLoading());
    }

    private void touch(long down, int elapsed, int action, float x) {
        View root = reader.findViewById(R.id.root);
        // A 1 ms first move followed by a layout wait looks like a reverse fling to VelocityTracker.
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action, x, root.getHeight() / 2f, 0);
        try {
            root.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    @Test public void automaticShelfCountsTurnsAcrossSessionsButNotJumpsOrReflow() throws Exception {
        site.longChapter = 1;
        long id = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
        String key = "unshelved_chars_" + id;
        try {
            App.prefs().edit().putString("reader_auto_shelf", "21000").commit();
            open(id, 0);
            assertTrue(settled(15000));
            Ui.main(() -> {
                ReaderPrefs.mode = PageView.NONE;
                reader.changed();
                reader.page.jumpToChapterPage(2);
                reader.page.jumpToChapterPage(0);
                reader.page.turn(true);
                reader.page.turn(false);
                reader.page.turn(true);
            });
            int passed = Ui.get(() -> reader.page.currentOffset());
            assertTrue(passed > 0);
            Ui.finish(reader);
            reader = null;
            assertEquals(passed, App.prefs().getLong(key, 0));
            assertTrue(!Db.book(id).inShelf);
            App.prefs().edit().putString("reader_auto_shelf", String.valueOf(passed + 1)).commit();
            open(id, -1);
            assertTrue(settled(15000));
            Ui.main(() -> {
                reader.page.jumpToChapterPage(2);
                ReaderPrefs.textSp++;
                reader.changed();
            });
            assertTrue(!Db.book(id).inShelf);
            Ui.main(() -> reader.page.turn(true));
            assertTrue(Ui.waitFor(2000, () -> Db.book(id).inShelf && !App.prefs().contains(key)
                    && reader.findViewById(R.id.btnShelf).getVisibility() == View.GONE));
        } finally {
            App.prefs().edit().remove("reader_auto_shelf").commit();
        }
    }

    @Test public void scrollReadingRespectsDisabledThresholdAndCountsWhenEnabled() throws Exception {
        site.longChapter = 1;
        long id = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
        try {
            App.prefs().edit().putString("reader_auto_shelf", "0").commit();
            open(id, 0);
            assertTrue(settled(15000));
            Ui.main(() -> {
                ReaderPrefs.mode = PageView.SCROLL;
                reader.changed();
                reader.page.turn(true);
            });
            assertTrue(Ui.waitFor(3000, () -> reader.page.currentOffset() > 0));
            Ui.finish(reader);
            reader = null;
            assertTrue(!Db.book(id).inShelf && !App.prefs().contains("unshelved_chars_" + id));
            App.prefs().edit().putString("reader_auto_shelf", "1").commit();
            open(id, -1);
            assertTrue(settled(15000));
            assertTrue(!Db.book(id).inShelf);
            Ui.main(() -> reader.page.turn(true));
            assertTrue(Ui.waitFor(3000, () -> Db.book(id).inShelf));
        } finally {
            App.prefs().edit().remove("reader_auto_shelf").commit();
        }
    }

    @Test public void readerBarsAreIndependentAndDoNotMoveTheReadingPosition() throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        site.longChapter = 1;
        long id = book();
        Library.saveProgress(id, 0, 1400);
        open(id, -1);
        assertTrue(settled(15000));
        try {
            for (int flags : new int[]{1, 3, 2, 0}) {
                boolean status = (flags & 1) != 0, nav = (flags & 2) != 0;
                Ui.main(() -> {
                    App.prefs().edit().putBoolean("reader_status_bar", status).putBoolean("reader_nav_bar", nav).apply();
                    reader.refreshSystemBars();
                });
                assertTrue("visibility flags " + flags, Ui.waitFor(4000, () -> {
                    android.view.WindowInsets bars = reader.page.getRootWindowInsets();
                    int top = android.view.WindowInsets.Type.statusBars(), bottom = android.view.WindowInsets.Type.navigationBars();
                    return bars.isVisible(top) == status && (bars.getInsetsIgnoringVisibility(bottom).equals(android.graphics.Insets.NONE)
                            || bars.isVisible(bottom) == nav);
                }));
                if (status) Ui.main(() -> {
                    assertEquals(android.graphics.Color.TRANSPARENT, reader.getWindow().getStatusBarColor());
                    int[] position = new int[2];
                    reader.page.getLocationInWindow(position);
                    assertEquals(0, position[1]);
                    assertStatusIcons(!ReaderPrefs.isNight());
                    reader.onCenterTap();
                    assertStatusIcons(false);
                    reader.onCenterTap();
                    assertStatusIcons(!ReaderPrefs.isNight());
                });
                Ui.main(() -> {
                    reader.onCenterTap();
                    assertTrue(reader.findViewById(R.id.menuShade).isShown());
                    reader.findViewById(R.id.btnDisplay).performClick();
                });
                assertTrue("display preview " + flags, Ui.waitFor(4000, () ->
                        reader.findViewById(R.id.displayPanel).isShown()
                        && !reader.findViewById(R.id.menuShade).isShown()
                        && reader.page.getRootWindowInsets().isVisible(android.view.WindowInsets.Type.statusBars()) == status));
                Ui.main(reader::onBackPressed);
                assertEquals(1400, (int) Ui.get(() -> reader.page.currentOffset()));
            }
        } finally {
            App.prefs().edit().remove("reader_status_bar").remove("reader_nav_bar").commit();
        }
    }

    private void assertStatusIcons(boolean darkIcons) {
        int flags = reader.getWindow().getInsetsController().getSystemBarsAppearance();
        assertEquals(darkIcons, (flags & android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS) != 0);
    }

    @Test public void contentsDragNeverStartsAPreviousChapterRequest() throws Exception {
        long id = book();
        open(id, 1);
        assertTrue(settled(15000));
        site.resetHits();
        View panel = reader.findViewById(R.id.tocPanel);
        View body = reader.findViewById(R.id.tocBody);
        int start = App.dp(12), end = start + App.dp(112);
        for (int mode : new int[]{PageView.COVER, PageView.SLIDE, PageView.NONE, PageView.CURL, PageView.SCROLL}) {
            Ui.main(() -> {
                ReaderPrefs.mode = mode;
                reader.changed();
                long down = SystemClock.uptimeMillis() - 96;
                touch(down, 0, MotionEvent.ACTION_DOWN, start);
                touch(down, 80, MotionEvent.ACTION_MOVE, end);
                touch(down, 96, MotionEvent.ACTION_CANCEL, end);
            });
            assertTrue(Ui.waitFor(2000, () -> panel.getVisibility() == View.GONE));
            long down = SystemClock.uptimeMillis() - 96;
            Ui.main(() -> {
                touch(down, 0, MotionEvent.ACTION_DOWN, start);
                touch(down, 32, MotionEvent.ACTION_MOVE, start + App.dp(48));
            });
            assertTrue(Ui.waitFor(2000, () -> panel.isShown() && body.getWidth() > 0
                    && body.getTranslationX() < 0 && body.getTranslationX() > -body.getWidth()));
            Ui.main(() -> {
                touch(down, 80, MotionEvent.ACTION_MOVE, end);
                touch(down, 96, MotionEvent.ACTION_UP, end);
            });
            assertTrue(Ui.waitFor(2000, () -> panel.isShown() && body.getTranslationX() == 0));
            Ui.main(() -> {
                long close = SystemClock.uptimeMillis() - 96;
                touch(close, 0, MotionEvent.ACTION_DOWN, end);
                touch(close, 80, MotionEvent.ACTION_MOVE, start);
                touch(close, 96, MotionEvent.ACTION_UP, start);
            });
            assertTrue(Ui.waitFor(2000, () -> panel.getVisibility() == View.GONE));
            assertEquals(1, (int) Ui.get(() -> reader.page.currentIdx()));
            assertEquals(0, (int) Ui.get(() -> reader.page.currentOffset()));
        }
        assertEquals(0, site.totalHits());
    }

    @Test public void localContentsAllowJumpsButOfferNoChapterRemoval() throws Exception {
        long id = LocalBooks.importText("离线", "第一章 河岸\n" + MiniSite.paragraph(1)
                + "\n第二章 渡船\n" + MiniSite.paragraph(2), null);
        open(id, 0);
        assertTrue(settled(15000));
        ListView list = reader.findViewById(R.id.tocList);
        Ui.main(() -> reader.onAction(ReaderPrefs.A_CONTENTS));
        assertTrue(Ui.waitFor(3000, () -> list.isShown() && list.getChildCount() >= 2));
        Ui.main(() -> {
            assertTrue(list.getOnItemLongClickListener() == null && !list.isLongClickable());
            assertTrue(!reader.findViewById(R.id.tocRefresh).isShown());
            list.performItemClick(list.getChildAt(1), 1, 1);
        });
        assertTrue(Ui.waitFor(3000, () -> reader.page.currentIdx() == 1 && !reader.page.isLoading()));
        assertEquals(0, site.totalHits());
    }

    @Test public void reversedContentsClearEarlierChaptersAndPreserveTheLivePageAndBookmark() throws Exception {
        site.longChapter = 5;
        long id = book();
        open(id, 4);
        assertTrue(settled(15000));
        long kept = Db.chapterAt(id, 4).id, first = Db.chapterAt(id, 2).id;
        Ui.main(() -> reader.page.jumpToChapterPage(1));
        assertTrue(Ui.waitFor(3000, () -> reader.page.currentOffset() > 0));
        int offset = Ui.get(reader.page::currentOffset);
        ReadingPlaces.add(Db.chapterAt(id, 4), offset, ReadingPlaces.MANUAL, "My page");
        site.resetHits();
        ListView list = reader.findViewById(R.id.tocList);
        Ui.main(() -> {
            reader.onAction(ReaderPrefs.A_CONTENTS);
            reader.findViewById(R.id.tocReverse).performClick();
        });
        assertTrue(Ui.waitFor(3000, () -> list.isShown() && list.getCount() == site.chapters));
        Runnable longPress = () -> {
            int pos = list.getCount() - 1 - 2;
            list.getOnItemLongClickListener().onItemLongClick(list, list.getChildAt(pos - list.getFirstVisiblePosition()), pos, pos);
        };
        Ui.main(longPress);
        Ui.tapText(reader.getString(R.string.clear_preceding));
        Ui.tapText(reader.getString(R.string.cancel));
        // Accessibility can acknowledge Cancel before the dialog has released the window.
        assertTrue(Ui.waitFor(3000, reader::hasWindowFocus));
        assertEquals(site.chapters, Db.chapters(id).size());
        Ui.main(longPress);
        Ui.tapText(reader.getString(R.string.clear_preceding));
        Ui.tapText(reader.getString(R.string.ok));
        assertTrue(Ui.waitFor(5000, () -> reader.chapters.size() == site.chapters - 2
                && reader.page.currentIdx() == 2 && !reader.page.isLoading()));
        assertEquals(offset, (int) Ui.get(reader.page::currentOffset));
        assertEquals(first, Db.chapterAt(id, 0).id);
        assertEquals(kept, Db.chapterAt(id, 2).id);
        assertEquals(2, Db.book(id).curIdx);
        assertEquals(offset, Db.book(id).curOffset);
        try (android.database.Cursor entries = ReadingPlaces.list(false, id, "My page", 0, 0)) {
            assertTrue(entries.moveToFirst());
            assertEquals(2, entries.getInt(entries.getColumnIndexOrThrow("idx")));
            assertEquals(offset, entries.getInt(entries.getColumnIndexOrThrow("offset")));
        }
        assertEquals(0, site.totalHits());
    }

    @Test public void contentsPicksUpCacheChangesWhileClosedAndOpen() throws Exception {
        long id = book();
        open(id, 0);
        assertTrue(settled(15000));
        Library.loadChapter(Db.book(id), Db.chapterAt(id, 2), false);
        site.resetHits();
        Events.post(Events.CACHE, id);
        Ui.main(() -> reader.onAction(ReaderPrefs.A_CONTENTS));
        TextView info = reader.findViewById(R.id.tocInfo);
        assertTrue(Ui.waitFor(3000, () -> reader.chapters.get(2).cached
                && reader.getString(R.string.cached_info, reader.chapters.size(), 2).contentEquals(info.getText())));
        Library.clearCache(id);
        assertTrue(Ui.waitFor(3000, () -> !reader.chapters.get(2).cached
                && reader.getString(R.string.cached_info, reader.chapters.size(), 0).contentEquals(info.getText())));
        Ui.main(reader::onBackPressed);
        assertEquals(0, site.totalHits());
    }

    @Test public void readingEntryLoadsEachPageOnlyWhenRequested() throws Exception {
        PageResult profile = App.SNIFFER.analyzeReadingPage(site.url("/serial/"),
                "<h1>山风</h1><a href='first'>开始阅读</a><a href='2.html'>第二章</a>");
        long id = Library.openFromReadingEntry(profile);
        open(id, 0);
        assertTrue(Ui.waitFor(15000, () -> Db.book(id).chapterCount == 2));
        String saved = Library.cachedText(Db.chapters(id).get(0));
        assertTrue(saved.contains(MiniSite.paragraph(810000)));
        assertTrue(!saved.contains(MiniSite.paragraph(820000)));
        assertEquals(site.url("/serial/rest"), Db.chapters(id).get(1).url);
        assertEquals(0, site.hits("/serial/rest"));
        Ui.main(() -> reader.page.open(1, 0));
        assertTrue(Ui.waitFor(15000, () -> Db.book(id).chapterCount == 3));
        assertTrue(Library.cachedText(Db.chapters(id).get(1)).contains(MiniSite.paragraph(820000)));
        assertEquals(Db.chapters(id).get(0).title, Db.chapters(id).get(1).title);
        assertEquals(site.url("/serial/2.html"), Db.chapters(id).get(2).url);
        assertEquals(1, site.hits("/serial/first"));
        assertEquals(1, site.hits("/serial/rest"));
        assertEquals(0, site.hits("/serial/2.html"));
    }

    @Test public void catalogueRefreshKeepsAnInsertedPageAndTheSavedPosition() throws Exception {
        PageResult catalogue = new PageResult();
        catalogue.type = PageResult.Type.DETAIL;
        catalogue.url = site.url("/serial/");
        catalogue.book.title = "山风";
        catalogue.toc.add(new PageResult.ChapterRef("第一章", site.url("/serial/first")));
        catalogue.toc.add(new PageResult.ChapterRef("第二章", site.url("/serial/2.html")));
        long id = Library.openFromDetail(catalogue);
        Library.saveProgress(id, 1, 99);
        Library.loadChapter(Db.book(id), Db.chapterAt(id, 0), false);
        long pageId = Db.chapterAt(id, 1).id;
        assertEquals(site.url("/serial/rest"), Db.chapterAt(id, 1).url);
        assertEquals(0, site.hits("/serial/rest"));
        assertEquals(2, Db.book(id).curIdx);
        assertEquals(id, Library.openFromDetail(catalogue));
        assertEquals(pageId, Db.chapterAt(id, 1).id);
        assertEquals(site.url("/serial/2.html"), Db.chapterAt(id, 2).url);
        assertEquals(99, Db.book(id).curOffset);
    }

    @Test(timeout = 110000)
    public void linkedReadingEntryPreloadsTwoSuccessorsAtSeparateIntervals() throws Exception {
        PageResult entry = App.SNIFFER.analyzeReadingPage(site.url("/profile"),
                "<h1>万古剑神</h1><a href='/b/1.html'>开始阅读</a>");
        long id = Library.openFromReadingEntry(entry);
        assertEquals(1, Db.chapters(id).size());
        App.prefs().edit().putBoolean("preload_chapters", true).putString("reader_distance", "2")
                .putString("reader_interval", "90").commit();
        Library.setReaderInterval(id, 9);
        try {
            open(id, 0);
            assertTrue(settled(15000));
            assertEquals(1, site.hits("/b/1.html"));
            Ui.main(() -> reader.onAction(ReaderPrefs.A_CONTENTS));
            assertTrue("Missing countdown on the last row", Ui.waitFor(4000, () -> tailSeconds(1) > 0));
            int initial = Ui.get(() -> tailSeconds(1));
            Ui.main(() -> reader.findViewById(R.id.tocReverse).performClick());
            assertTrue("Countdown did not advance on the reversed row", Ui.waitFor(4000, () -> {
                int remaining = tailSeconds(0);
                return remaining > 0 && remaining < initial;
            }));
            assertEquals(0, site.hits("/b/2.html"));
            assertTrue(Ui.waitFor(12000, () -> site.hits("/b/2.html") == 1));
            assertTrue("Countdown missing on newly discovered chapter",
                    Ui.waitFor(5000, () -> reader.chapters.size() == 3 && tailSeconds(0) > 0));
            assertEquals(0, site.hits("/b/3.html"));
            assertTrue(Ui.waitFor(12000, () -> site.hits("/b/3.html") == 1));
            assertEquals(0, site.hits("/b/4.html"));
        } finally {
            App.prefs().edit().remove("preload_chapters").remove("reader_distance").remove("reader_interval").commit();
        }
    }

    private int tailSeconds(int row) {
        ListView list = reader.findViewById(R.id.tocList);
        TextView label = (TextView) list.getChildAt(row);
        String title = reader.chapters.get(reader.chapters.size() - 1).displayTitle();
        if (label != null) {
            for (int s = 1; s <= 9; s++) {
                if (reader.getString(R.string.toc_chapter_countdown, title, s).contentEquals(label.getText())) return s;
            }
        }
        return 0;
    }

    @Test(timeout = 90000)
    public void automaticRetryWaitsForItsInterval() throws Exception {
        long id = book();
        site.broken.add(1);
        App.prefs().edit().putBoolean("auto_retry", true).putString("reader_interval", "30").commit();
        try {
            open(id, 0);
            assertTrue(Ui.waitFor(35000, () -> reader.page.isError()));
            int failedHits = site.hits("/b/1.html");
            site.broken.clear();
            Ui.sleep(24000);
            assertEquals(failedHits, site.hits("/b/1.html"));
            assertTrue(Ui.waitFor(18000, () -> !reader.page.isError() && !reader.page.isLoading()));
            assertEquals(failedHits + 1, site.hits("/b/1.html"));
            assertEquals(0, site.hits("/b/2.html"));
        } finally {
            App.prefs().edit().remove("auto_retry").remove("reader_interval").commit();
        }
    }

    /** Turns pages the way the volume key does, waiting out chapter loads. @return the chapter reached */
    private int turn(int times, boolean forward) {
        for (int i = 0; i < times; i++) {
            settled(20000);
            Ui.main(() -> reader.page.turn(forward));
            Ui.sleep(120);
        }
        // The final curl can still be animating after the chapter text has loaded.
        Ui.sleep(600);
        settled(20000);
        return Ui.get(() -> reader.page.currentIdx());
    }

    @Test(timeout = 600000)
    public void readsThroughInEveryPageMode() throws Exception {
        long id = book();
        site.resetHits();
        open(id, 0);
        assertTrue("first chapter never appeared", settled(20000));
        assertEquals(0, (int) Ui.get(() -> reader.page.currentIdx()));
        int at = 0;
        for (final int mode : new int[]{PageView.COVER, PageView.SLIDE, PageView.NONE, PageView.CURL, PageView.SCROLL}) {
            Ui.main(() -> {
                ReaderPrefs.mode = mode;
                reader.changed();
            });
            int now = turn(14, true);
            assertTrue("mode " + mode + " went back from " + at + " to " + now, now >= at);
            assertTrue("mode " + mode + " shows an error", !Ui.get(() -> reader.page.isError()));
            at = now;
            Ui.rotate(reader, 2);
            assertEquals("rotation moved the chapter in mode " + mode, at, (int) Ui.get(() -> reader.page.currentIdx()));
        }
        assertTrue("70 page turns reached only chapter " + at, at >= 3);
        // back to the first page and beyond
        Ui.main(() -> {
            ReaderPrefs.mode = PageView.COVER;
            reader.changed();
        });
        assertEquals(0, turn(120, false));
        // the request budget: no chapter was asked for twice, and none far ahead of the reader
        for (int n = 1; n <= site.chapters; n++) {
            assertTrue("chapter " + n + " was requested " + site.hits("/b/" + n + ".html") + " times", site.hits("/b/" + n + ".html") <= 1);
            if (n > at + 2) assertEquals("chapter " + n + " was fetched ahead", 0, site.hits("/b/" + n + ".html"));
        }
    }

    @Test(timeout = 300000)
    public void extremeSettings() throws Exception {
        open(book(), 0);
        assertTrue(settled(20000));
        // {text sp, line %, side margin}
        int[][] shapes = {{8, 100, 0}, {72, 300, 0}, {40, 155, 160}, {19, 155, 22}};
        for (final int[] s : shapes) {
            Ui.main(() -> {
                ReaderPrefs.textSp = s[0];
                ReaderPrefs.linePct = s[1];
                ReaderPrefs.marginL = ReaderPrefs.marginR = s[2];
                reader.changed();
            });
            turn(6, true);
            Ui.rotate(reader, 2);
            turn(3, false);
            assertTrue(!Ui.get(() -> reader.page.isError()));
        }
        // settings changed while a chapter is still on its way
        Ui.main(() -> {
            reader.page.open(9, 0);
            ReaderPrefs.textSp = 30;
            reader.changed();
            ReaderPrefs.textSp = 19;
            reader.changed();
        });
        assertTrue(settled(20000));
        assertEquals(9, (int) Ui.get(() -> reader.page.currentIdx()));
    }

    @Test(timeout = 300000)
    public void failedChapterIsAPageAndRetryReadsIt() throws Exception {
        long id = book();
        site.broken.add(3);
        open(id, 1);
        assertTrue(settled(20000));
        // into the chapter the site refuses
        for (int i = 0; i < 40 && Ui.get(() -> reader.page.currentIdx()) < 2; i++) turn(1, true);
        assertEquals(2, (int) Ui.get(() -> reader.page.currentIdx()));
        assertTrue("the refused chapter is not shown as failed", Ui.waitFor(60000, () -> reader.page.isError()));
        // a failed chapter can be skipped, and the chapters after it cost one request each
        turn(8, true);
        assertTrue("stuck on the failed chapter", Ui.get(() -> reader.page.currentIdx()) >= 3);
        for (int n = 4; n <= site.chapters; n++) assertTrue("chapter " + n, site.hits("/b/" + n + ".html") <= 1);
        // the refused one was asked for a few times at most (plain, rendered, coming back to it), not in a loop
        assertTrue("the failed chapter was requested " + site.hits("/b/3.html") + " times", site.hits("/b/3.html") <= 5);
        Ui.main(() -> reader.page.open(2, 0));
        Ui.waitFor(60000, () -> reader.page.isError());
        site.broken.clear();
        Ui.main(() -> reader.page.retry());
        assertTrue("retry did not bring the chapter", Ui.waitFor(60000, () -> !reader.page.isError() && !reader.page.isLoading()));
        assertEquals(2, (int) Ui.get(() -> reader.page.currentIdx()));
    }

    @Test public void speechSplitFollowsSpreadsAndViewportsAndChangingItKeepsSpeechPaused() throws Exception {
        site.longChapter = 1;
        open(book(), 0);
        assertTrue(settled(15000));
        boolean oldTwo = ReaderPrefs.twoPage;
        int oldSplit = ReaderPrefs.ttsSplit;
        try {
            Ui.get(() -> {
                PageView p = reader.page;
                ReaderPrefs.mode = PageView.NONE;
                ReaderPrefs.twoPage = true;
                reader.changed();
                int w = p.getWidth(), h = p.getHeight();
                p.layout(0, 0, 720, 1280);
                assertEquals(p.currentLayout().pageOffset(1), p.speechPageEnd(0, 0));
                p.layout(0, 0, 1920, 1080);
                assertEquals(p.currentLayout().pageOffset(2), p.speechPageEnd(0, 0));
                assertEquals(-1, p.speechPageEnd(1, 0));
                p.layout(0, 0, w, h);
                ReaderPrefs.mode = PageView.SCROLL;
                reader.changed();
                int end = p.speechPageEnd(0, 0);
                assertTrue(end > 0 && p.speechPageEnd(0, end) > end);
                p.reveal(0, end, true);
                assertEquals(end, p.currentOffset());
                reader.onCenterTap();
                reader.findViewById(R.id.btnSpeak).performClick();
                Speaker.current.pause();
                return true;
            });
            int[] options = {R.string.rd_split_sentence, R.string.rd_split_comma,
                    R.string.rd_split_paragraph, R.string.rd_split_page};
            for (int i = 0; i < options.length; i++) {
                Ui.tapText(reader.getString(options[i]));
                final int mode = i;
                assertTrue(Ui.waitFor(2000, () -> ReaderPrefs.ttsSplit == mode && Speaker.current.paused()));
                assertEquals(mode, App.prefs().getInt("r_tts_split", -1));
            }
        } finally {
            Ui.main(() -> {
                ReaderPrefs.twoPage = oldTwo;
                ReaderPrefs.ttsSplit = oldSplit;
                ReaderPrefs.save();
            });
        }
    }

    @Test public void nextRedirectToKnownContentsShowsTheEndPageAndStopsThere() throws Exception {
        long id = Library.openFromChapter(PageFetcher.fetch(site.url("/bounce/1.html"), null, true))[0];
        Library.setShelf(id, true);
        assertEquals(2, Db.book(id).chapterCount);
        site.resetHits();
        open(id, 1);
        assertTrue(Ui.waitFor(10000, () -> reader.page.isError() && Db.book(id).chapterCount == 1));
        assertEquals(1, (int) Ui.get(() -> reader.page.currentIdx()));
        Ui.main(() -> reader.onEdge(true));
        Ui.sleep(400);
        assertEquals(1, site.hits("/bounce/2.html"));
        assertEquals(1, site.totalHits());
        assertEquals(0, Db.book(id).curIdx);
    }

    @Test(timeout = 300000)
    public void endOfBookAndSavedPlace() throws Exception {
        // The chapter in which we save a page turn must span multiple pages even in wide landscape.
        site.longChapter = 7;
        long id = book();
        open(id, 11);
        assertTrue(settled(20000));
        int requests = site.hits("/b/");
        App.prefs().edit().putBoolean("check_at_end", true).apply(); // Left over from an older build.
        try {
            int at = turn(30, true);
            assertTrue("past the end: " + at, at <= 12);
            assertEquals(requests, site.hits("/b/"));
        } finally {
            App.prefs().edit().remove("check_at_end").apply();
        }
        turn(3, false);
        Ui.main(() -> reader.page.open(6, 0));
        assertTrue(settled(20000));
        turn(1, true);
        Ui.sleep(2500);
        Ui.finish(reader);
        reader = null;
        Book b = Db.book(id);
        assertEquals("the place was not saved", 6, b.curIdx);
        assertTrue("the place inside the chapter was not saved", b.curOffset > 0);
        // and the reader comes back to it
        open(id, -1);
        assertTrue(settled(20000));
        assertEquals(6, (int) Ui.get(() -> reader.page.currentIdx()));
        assertTrue(Ui.get(() -> reader.page.currentOffset()) > 0);
    }

    @Test public void importedBookReusesLinesAcrossThemesAndReflowsBeforeCrossingChapters() throws Exception {
        File file = new File(App.I.getCacheDir(), "themes.txt");
        long id;
        try {
            StringBuilder text = new StringBuilder();
            for (int chapter = 1; chapter <= 3; chapter++) {
                text.append("第").append(chapter).append("章 山路\n\n");
                for (int i = 0; i < 120; i++) text.append(MiniSite.paragraph(i)).append("\n\n");
            }
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(text.toString().getBytes(StandardCharsets.UTF_8));
            }
            id = LocalBooks.importFile(App.I, Uri.fromFile(file));
        } finally {
            file.delete();
        }
        Library.saveProgress(id, 1, 2307);
        open(id, -1);
        assertTrue(Ui.waitFor(10000, () -> reader.shownText(0) != null && reader.shownText(2) != null));
        Ui.get(() -> {
            PageView page = reader.page;
            ChapterLayout original = page.currentLayout();
            assertNotNull(original);
            int count = page.chapterPageCount();
            reader.onCenterTap();
            reader.findViewById(R.id.btnDisplay).callOnClick();
            android.view.ViewGroup row = reader.findViewById(R.id.themeRow);
            for (int i : new int[]{3, 2, 0}) {
                row.getChildAt(i).callOnClick();
                assertSame(original, page.currentLayout());
                assertEquals(ReaderPrefs.fg(), original.lines.get(0).layout.getPaint().getColor());
                assertEquals(ReaderPrefs.fg(), original.lines.get(original.lines.size() - 1).layout.getPaint().getColor());
                assertEquals(count, page.chapterPageCount());
                assertEquals(2307, page.currentOffset());
            }
            reader.findViewById(R.id.modeNone).callOnClick();
            assertSame(original, page.currentLayout());
            reader.findViewById(R.id.fontPlus).callOnClick();
            assertNotSame(original, page.currentLayout());
            assertEquals(2307, page.currentOffset());
            int newCount = page.chapterPageCount();
            reader.onBackPressed();
            page.jumpToChapterPage(newCount - 1);
            page.turn(true);
            assertEquals(2, page.currentIdx());
            assertEquals(newCount, page.chapterPageCount());
            assertEquals(0, page.chapterPage());
            page.turn(false);
            assertEquals(1, page.currentIdx());
            assertEquals(newCount - 1, page.chapterPage());
            return true;
        });
        assertEquals(0, site.totalHits());
    }

    @Test(timeout = 300000)
    public void repaginationKeepsTheReadCharacterOnScreenAndOnDisk() throws Exception {
        StringBuilder text = new StringBuilder("第1章 开始\n\n既往。\n\n第2章 旅程\n\n");
        for (int i = 0; i < 110; i++) text.append(MiniSite.paragraph(i)).append("\n\n");
        File f = new File(App.I.getCacheDir(), "resize.txt");
        long id;
        try {
            try (OutputStream out = new FileOutputStream(f)) {
                out.write(text.toString().getBytes(StandardCharsets.UTF_8));
            }
            id = LocalBooks.importFile(App.I, Uri.fromFile(f));
        } finally {
            f.delete();
        }
        int anchor = 2307;
        Library.saveProgress(id, 1, anchor);
        open(id, -1);
        assertTrue(settled(20000));
        for (int mode : new int[]{PageView.COVER, PageView.CURL, PageView.SLIDE, PageView.NONE, PageView.SCROLL}) {
            Ui.get(() -> {
                PageView p = reader.page;
                ReaderPrefs.mode = mode;
                reader.changed();
                int w = p.getWidth(), h = p.getHeight();
                for (int[] size : new int[][]{{720, 1280}, {720, 920}, {1920, 1080}, {630, 800}, {800, 480}, {w, h}}) {
                    p.layout(0, 0, size[0], size[1]);
                    assertEquals(anchor, p.currentOffset());
                    int first = p.hit(0, 0), last = p.hit(p.getWidth() - 1, p.getHeight() - 1);
                    assertTrue("mode " + mode + " visible offsets " + first + ".." + last,
                            first <= anchor && anchor <= last);
                }
                return true;
            });
        }
        Ui.rotate(reader, 2);
        Ui.finish(reader);
        reader = null;
        assertEquals(anchor, Db.book(id).curOffset);
        open(id, -1);
        assertTrue(settled(20000));
        assertEquals(1, (int) Ui.get(() -> reader.page.currentIdx()));
        assertEquals(anchor, (int) Ui.get(() -> reader.page.currentOffset()));
        Ui.main(() -> reader.page.turn(true));
        assertTrue("scrolling must advance the restored position",
                Ui.waitFor(3000, () -> reader.page.currentOffset() > anchor));
    }

    @Test(timeout = 300000)
    public void importedBookWithAHugeParagraph() throws Exception {
        StringBuilder sb = new StringBuilder("第1章 长段\n\n");
        while (sb.length() < 200000) sb.append(MiniSite.paragraph(sb.length()));
        sb.append("\n\n第2章 空\n\n\n\n第3章 短\n\n完。\n");
        File f = new File(App.I.getCacheDir(), "huge.txt");
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        long id = LocalBooks.importFile(App.I, Uri.fromFile(f));
        f.delete();
        int before = site.totalHits();
        open(id, 0);
        assertTrue("the huge chapter never appeared", settled(60000));
        jumpAcrossChapterWithSlider();
        int destination = Math.min(200, Ui.get(() -> reader.page.chapterPageCount()));
        Ui.main(() -> {
            reader.onCenterTap();
            reader.findViewById(R.id.chapterPageNumber).performClick();
        });
        android.app.UiAutomation automation = SuiteRunner.I.getUiAutomation();
        android.accessibilityservice.AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        automation.setServiceInfo(info);
        assertTrue(Ui.waitFor(3000, () -> !reader.hasWindowFocus()));
        SuiteRunner.I.sendStringSync(String.valueOf(destination));
        android.view.accessibility.AccessibilityNodeInfo dialog = automation.getRootInActiveWindow();
        assertNotNull(dialog);
        assertTrue(dialog.findAccessibilityNodeInfosByViewId("android:id/button1").get(0)
                .performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK));
        assertTrue(Ui.waitFor(3000, () -> reader.page.chapterPage() == destination - 1));
        Ui.main(() -> reader.page.jumpToChapterPage(0));
        turn(8, true);
        Ui.main(() -> {
            ReaderPrefs.mode = PageView.SCROLL;
            reader.changed();
        });
        jumpAcrossChapterWithSlider();
        turn(8, true);
        Ui.rotate(reader, 2);
        final int last = Db.chapters(id).size() - 1;
        Ui.main(() -> reader.page.open(last, 0));
        assertTrue(settled(20000));
        turn(5, true);
        assertTrue(!Ui.get(() -> reader.page.isError()));
        assertEquals("an imported book caused requests", before, site.totalHits());
    }

    private void jumpAcrossChapterWithSlider() {
        Ui.main(reader::onCenterTap);
        android.widget.SeekBar bar = reader.findViewById(R.id.chapterPageSeek);
        assertTrue(Ui.waitFor(3000, () -> bar.isShown() && bar.getWidth() > 0 && bar.getMax() > 10));
        Ui.main(() -> {
            long now = android.os.SystemClock.uptimeMillis();
            for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
                android.view.MotionEvent event = android.view.MotionEvent.obtain(now, now, action,
                        bar.getWidth() * .82f, bar.getHeight() / 2f, 0);
                bar.dispatchTouchEvent(event);
                event.recycle();
            }
        });
        assertEquals(0, (int) Ui.get(() -> reader.page.currentIdx()));
        assertTrue(Ui.get(() -> reader.page.chapterPage() > bar.getMax() * .7));
        assertEquals((int) Ui.get(bar::getProgress), (int) Ui.get(() -> reader.page.chapterPage()));
        Ui.main(reader::onCenterTap);
    }
}
