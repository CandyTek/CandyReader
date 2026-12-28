package com.rc.novelreader.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.rc.novelreader.App;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.shelf.CacheJobsActivity;
import com.rc.novelreader.shelf.DownloadService;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** A book's life in the library: found on a site, read, cached, grown, exported, deleted. */
public class LibraryTest {
    private MiniSite site;

    @Before
    public void up() throws Exception {
        site = new MiniSite();
    }

    @After
    public void down() {
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
        site.close();
    }

    private Book open(String path) throws Exception {
        PageResult r = PageFetcher.fetch(site.url(path), null, false);
        assertEquals(PageResult.Type.DETAIL, r.type);
        Book b = Db.book(Library.openFromDetail(r));
        assertNotNull(b);
        return b;
    }

    @Test public void readerIntervalBelongsToOneBookUntilResetOrDeletion() throws Exception {
        Book book = open("/b/");
        android.content.SharedPreferences prefs = com.rc.novelreader.App.prefs();
        String old = prefs.getString("reader_interval", null);
        try {
            prefs.edit().putString("reader_interval", "45").apply();
            Library.setReaderInterval(book.id, 17);
            prefs.edit().putString("reader_interval", "25").apply();
            assertEquals(17, Library.readerInterval(book.id));
            assertEquals(25, Library.readerInterval(book.id + 1));
            Library.setReaderInterval(book.id, 0);
            assertEquals(25, Library.readerInterval(book.id));
            Library.setReaderInterval(book.id, 12);
            Library.deleteBook(book.id);
            assertEquals(25, Library.readerInterval(book.id));
        } finally {
            prefs.edit().putString("reader_interval", old).apply();
        }
    }

    @Test public void secondBookFinishesWhileFirstWaitsForItsNextRequest() throws Exception {
        Book first = open("/b/");
        long second = Library.openFromChapter(PageFetcher.fetch(site.url("/solo/1.html"), null, true))[0];
        assertTrue(second != first.id);
        site.resetHits();
        CacheJobsActivity queue = Ui.launch(CacheJobsActivity.class);
        try {
            android.content.Intent slow = new android.content.Intent(queue, DownloadService.class)
                    .putExtra("book", first.id).putExtra("count", 3).putExtra("interval", 30);
            if (android.os.Build.VERSION.SDK_INT >= 26) queue.startForegroundService(slow);
            else queue.startService(slow);
            assertTrue(Ui.waitFor(10000, () -> Db.cachedCount(first.id) == 1));
            DownloadService.start(queue, first.id, 0, 3); // Duplicate must not bypass pacing.
            DownloadService.start(queue, second, 1, 1);
            assertTrue(Ui.waitFor(10000, () -> Db.cachedCount(second) == 2 && DownloadService.job(second) == null));
            assertNotNull(DownloadService.job(first.id));
            assertEquals(1, Db.cachedCount(first.id));
            assertEquals(1, site.hits("/solo/2.html"));
            assertEquals(2, site.totalHits());
        } finally {
            DownloadService.cancel(first.id);
            DownloadService.cancel(second);
            Ui.waitFor(5000, () -> DownloadService.job(first.id) == null && DownloadService.job(second) == null);
            Ui.finish(queue);
        }
    }

    @Test public void slowCacheSpacesRequestsAndStopsAtTheRequestedCount() throws Exception {
        Book book = open("/b/");
        site.resetHits();
        android.content.Intent start = new android.content.Intent(com.rc.novelreader.App.I, com.rc.novelreader.shelf.DownloadService.class)
                .putExtra("book", book.id).putExtra("from", 0).putExtra("count", 3).putExtra("interval", 1);
        com.rc.novelreader.shelf.CacheJobsActivity queue = com.rc.novelreader.testing.Ui.launch(com.rc.novelreader.shelf.CacheJobsActivity.class);
        try {
            long began = android.os.SystemClock.elapsedRealtime();
            if (android.os.Build.VERSION.SDK_INT >= 26) queue.startForegroundService(start);
            else queue.startService(start);
            assertTrue(com.rc.novelreader.testing.Ui.waitFor(12000, () -> Db.cachedCount(book.id) == 3));
            assertTrue(android.os.SystemClock.elapsedRealtime() - began >= 1900);
            assertEquals(3, site.totalHits());
            assertTrue(com.rc.novelreader.testing.Ui.waitFor(2000, () -> com.rc.novelreader.shelf.DownloadService.job(book.id) == null));
        } finally { com.rc.novelreader.testing.Ui.finish(queue); }
    }

    @Test public void clearPrecedingKeepsTheAnchorAndMovesTheSavedChapterById() throws Exception {
        Book book = open("/b/");
        List<Chapter> old = Db.chapters(book.id);
        for (int i = 0; i < 4; i++) Library.loadChapter(book, old.get(i), false);
        Library.saveProgress(book.id, 3, 19);
        site.resetHits();
        Library.clearPreceding(old.get(2));
        List<Chapter> kept = Db.chapters(book.id);
        assertEquals(old.size() - 2, kept.size());
        for (int i = 0; i < kept.size(); i++) {
            assertEquals(i, kept.get(i).idx);
            assertEquals(old.get(i + 2).id, kept.get(i).id);
        }
        Book result = Db.book(book.id);
        assertEquals(kept.size(), result.chapterCount);
        assertEquals(1, result.curIdx);
        assertEquals(19, result.curOffset);
        assertFalse(result.linked);
        assertNull(Library.cachedText(old.get(0)));
        assertNull(Library.cachedText(old.get(1)));
        assertNotNull(Library.cachedText(kept.get(0)));
        assertNotNull(Library.cachedText(kept.get(1)));
        Library.clearPreceding(old.get(2)); // Stale index, same ID.
        assertEquals(kept.size(), Db.chapters(book.id).size());
        Library.clearPreceding(old.get(4));
        assertEquals(old.get(4).id, Db.firstChapter(book.id).id);
        assertEquals(0, Db.book(book.id).curIdx);
        assertEquals(0, Db.book(book.id).curOffset);
        assertEquals(0, site.totalHits());
    }

    @Test public void renamedBookKeepsItsLabelAndSourceAcrossRefreshes() throws Exception {
        Book book = open("/b/");
        Library.setShelf(book.id, true);
        assertFalse(Library.renameBook(book.id, "   "));
        assertTrue(Library.renameBook(book.id, "  My copy  "));
        Library.refreshToc(Db.book(book.id));
        Book edited = Db.book(book.id);
        assertEquals("My copy", edited.title);
        assertEquals(book.title, edited.sourceTitle);
        assertEquals(book.id, Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false)));
        assertEquals("My copy", Db.book(book.id).title);
    }

    @Test public void cacheWalksPastAPreviouslyCachedTailAfterReset() throws Exception {
        Book book = open("/b/");
        List<Chapter> listed = Db.chapters(book.id);
        Chapter anchor = listed.get(1);
        Library.loadChapter(book, anchor, false);
        Library.loadChapter(book, listed.get(2), false);
        site.resetHits();
        Library.clearFollowing(anchor);
        assertEquals(0, site.totalHits());
        assertEquals(2, Db.chapters(book.id).size());
        assertTrue(Db.book(book.id).linked);
        assertNotNull(Library.cachedText(anchor));
        assertNull(Library.cachedText(listed.get(2)));
        com.rc.novelreader.shelf.CacheJobsActivity queue = com.rc.novelreader.testing.Ui.launch(com.rc.novelreader.shelf.CacheJobsActivity.class);
        try {
            com.rc.novelreader.shelf.DownloadService.start(queue, book.id, 1, 3);
            assertTrue(com.rc.novelreader.testing.Ui.waitFor(20000, () -> Db.cachedCount(book.id) == 3
                    && com.rc.novelreader.shelf.DownloadService.job(book.id) == null));
            assertEquals(0, site.hits("/b/5.html"));
            assertEquals(listed.get(3).url, Db.chapterAt(book.id, 3).url);
        } finally { com.rc.novelreader.testing.Ui.finish(queue); }
    }

    @Test public void cacheContinuesFromTheEndOfAShortSiteContents() throws Exception {
        PageResult contents = PageFetcher.fetch(site.url("/b/"), null, false);
        contents.toc.subList(3, contents.toc.size()).clear();
        Book book = Db.book(Library.openFromDetail(contents));
        assertFalse(book.linked);
        assertEquals(3, book.chapterCount);
        site.resetHits();
        com.rc.novelreader.shelf.CacheJobsActivity queue = com.rc.novelreader.testing.Ui.launch(com.rc.novelreader.shelf.CacheJobsActivity.class);
        try {
            com.rc.novelreader.shelf.DownloadService.start(queue, book.id, 2, 2);
            assertTrue(com.rc.novelreader.testing.Ui.waitFor(15000, () -> Db.cachedCount(book.id) == 2
                    && com.rc.novelreader.shelf.DownloadService.job(book.id) == null));
            assertEquals(1, site.hits("/b/3.html"));
            assertEquals(1, site.hits("/b/4.html"));
            assertEquals(2, site.totalHits());
        } finally { com.rc.novelreader.testing.Ui.finish(queue); }
    }

    @Test public void freshNavigationExtendsAPreviouslyCachedLastChapter() throws Exception {
        PageResult r = PageFetcher.fetch(site.url("/solo/1.html"), null, true);
        String next = r.chapter.nextUrl;
        assertNotNull(next);
        r.chapter.nextUrl = null;
        long id = Library.openFromChapter(r)[0];
        assertEquals(1, Db.chapters(id).size());
        site.resetHits();
        r.chapter.nextUrl = next;
        assertEquals(id, Library.openFromChapter(r)[0]);
        assertEquals(id, Library.openFromChapter(r)[0]);
        assertEquals(2, Db.chapters(id).size());
        assertEquals(next, Db.chapters(id).get(1).url);
        assertEquals(0, site.totalHits());
    }

    @Test public void aNextLinkBackToTheSavedContentsNeverAddsOrLoadsTheCatalogue() throws Exception {
        long id = Library.openFromChapter(PageFetcher.fetch(site.url("/return/2.html"), null, true))[0];
        Book book = Db.book(id);
        assertEquals(site.url("/list/32/"), book.tocUrl);
        Chapter last = Db.chapterAt(id, 1);
        Library.loadChapter(book, last, false);
        assertEquals(2, Db.book(id).chapterCount);
        assertFalse(Library.extendLinked(book));
        Library.openFromChapter(PageFetcher.fetch(last.url, null, true));
        Library.setShelf(id, true);
        try {
            App.prefs().edit().putBoolean("auto_check_updates", true).apply();
            assertEquals(0, Library.checkUpdates());
            assertEquals(2, Db.book(id).chapterCount);
            assertEquals(0, site.hits("/list/32/index.html"));
        } finally {
            App.prefs().edit().remove("auto_check_updates").apply();
        }
        site.resetHits();
        PageResult end = PageFetcher.fetch(site.url("/final/2.html"), null, true, true, null, true);
        assertTrue(end.chapter.nextIsToc);
        assertEquals(1, site.totalHits());
    }

    @Test public void startupRepairsOnlyAnUncachedUnnamedTailMatchingTheRecordedContents() throws Exception {
        long id = Library.openFromChapter(PageFetcher.fetch(site.url("/return/2.html"), null, true))[0];
        Chapter real = Db.chapterAt(id, 1);
        Library.repair();
        assertEquals(real.id, Db.chapterAt(id, 1).id);
        String link = site.url("/list/32/index.html#chapter");
        Db.get().execSQL("UPDATE chapters SET url=?,urlKey=? WHERE id=?",
                new Object[]{link, com.rc.novelreader.util.Urls.normalize(link), real.id});
        Library.repair();
        Library.repair();
        assertEquals(1, Db.book(id).chapterCount);
        assertNull(Db.chapter(real.id));
        assertTrue(Db.chapterAt(id, 0).cached);
    }

    @Test public void shelfChecksOnlyCachedTailsAndSavesJustOneNewLinkPerBook() throws Exception {
        Book listed = open("/b/");
        Library.setShelf(listed.id, true);
        long chain = Library.openFromChapter(PageFetcher.fetch(site.url("/solo/1.html"), null, true))[0];
        Library.setShelf(chain, true);
        assertFalse(Db.chapterAt(chain, 1).cached);
        site.resetHits();
        try {
            App.prefs().edit().putBoolean("auto_check_updates", true).apply();
            assertEquals(0, Library.checkUpdates());
            assertEquals(0, site.totalHits());

            Chapter last = Db.chapterAt(listed.id, 11);
            Library.loadChapter(listed, last, false);
            Library.write(Library.file(listed.id, last.id), "Saved last page");
            Library.saveProgress(listed.id, 11, 5);
            site.soloChapters = 2;
            Library.openFromChapter(PageFetcher.fetch(site.url("/solo/2.html"), null, true));
            site.resetHits();
            assertEquals(0, Library.checkUpdates());
            assertEquals(1, site.hits("/solo/2.html"));
            assertEquals(1, site.hits("/b/12.html"));
            assertEquals(2, site.totalHits());

            site.soloChapters = 5;
            site.chapters = 15;
            site.resetHits();
            assertEquals(2, Library.checkUpdates());
            assertEquals(1, site.hits("/solo/2.html"));
            assertEquals(1, site.hits("/b/12.html"));
            assertEquals(2, site.totalHits());
            assertEquals("Saved last page", Library.cachedText(last));
            assertEquals(5, Db.book(listed.id).curOffset);
            assertEquals(11, Db.book(listed.id).curIdx);
            assertEquals(site.url("/b/13.html"), Db.chapterAt(listed.id, 12).url);
            assertEquals(site.url("/solo/3.html"), Db.chapterAt(chain, 2).url);
            for (long id : new long[]{listed.id, chain}) {
                Book updated = Db.book(id);
                assertTrue(updated.linked);
                assertEquals(1, updated.newCount);
                assertTrue(updated.updatedAt > 0);
                assertFalse(Db.chapterAt(id, updated.chapterCount - 1).cached);
            }
            assertEquals(0, Library.checkUpdates());
            assertEquals(2, site.totalHits());
        } finally {
            App.prefs().edit().remove("auto_check_updates").apply();
        }
    }

    @Test public void shelfSkipsLockedLocalRemovedAndMissingTails() throws Exception {
        Book b = open("/b/");
        Chapter last = Db.chapterAt(b.id, 11);
        Library.loadChapter(b, last, false);
        site.resetHits();
        try {
            App.prefs().edit().putBoolean("auto_check_updates", true).apply();
            assertEquals(0, Library.checkUpdates());
            Library.setShelf(b.id, true);
            PrivateFolder.lock();
            Db.get().execSQL("UPDATE books SET folderId=? WHERE id=?", new Object[]{PrivateFolder.ID, b.id});
            assertEquals(0, Library.checkUpdates());
            Db.get().execSQL("UPDATE books SET folderId=NULL,urlKey='local:test' WHERE id=?", new Object[]{b.id});
            assertEquals(0, Library.checkUpdates());
            Db.get().execSQL("UPDATE books SET urlKey=? WHERE id=?", new Object[]{b.urlKey, b.id});
            assertTrue(Library.file(b.id, last.id).delete());
            assertEquals(0, Library.checkUpdates());
            assertEquals(0, site.totalHits());
        } finally {
            App.prefs().edit().remove("auto_check_updates").apply();
        }
    }

    @Test public void inlineGlyphIsFetchedOnceAndSurvivesCachedReading() throws Exception {
        PageResult page = PageFetcher.fetch(site.url("/inline/1.html"), null, true);
        assertEquals(PageResult.Type.CHAPTER, page.type);
        assertEquals(0, site.hits("/glyphs/cloud.png"));
        long[] opened = Library.openFromChapter(page);
        Book b = Db.book(opened[0]);
        Chapter chapter = Db.chapters(b.id).get(0);
        String text = Library.loadChapter(b, chapter, false);
        assertEquals(1, site.hits("/glyphs/cloud.png"));
        assertTrue(text.startsWith("东\uFFFC"));
        assertEquals(text.charAt(2), text.charAt(5));
        assertEquals('\uFFFC', text.charAt(4));
        assertEquals(android.graphics.Color.MAGENTA, GlyphImages.images(b.id, text).get(text.charAt(2)).getPixel(1, 1));
        site.resetHits();
        assertEquals(text, Library.loadChapter(b, chapter, false));
        assertEquals(0, site.totalHits());
    }

    @Test
    public void bookFromItsContentsPage() throws Exception {
        Book b = open("/b/");
        assertEquals("万古剑神", b.title);
        assertFalse(b.linked);
        List<Chapter> cs = Db.chapters(b.id);
        assertEquals(12, cs.size());
        assertTrue(cs.get(4).title.contains("山门5"));
        assertNull(Library.cachedText(cs.get(0)));

        site.resetHits();
        String text = Library.loadChapter(b, cs.get(0), false);
        assertTrue(text.contains(MiniSite.paragraph(1000)));
        assertEquals("one chapter, one request", 1, site.totalHits());
        // the second reading comes from the file
        assertEquals(text, Library.loadChapter(b, Db.chapter(cs.get(0).id), false));
        assertEquals(1, site.totalHits());
        assertEquals(text, Library.cachedText(Db.chapter(cs.get(0).id)));
        assertEquals(1, Db.cachedCount(b.id));

        Library.saveProgress(b.id, 3, 250);
        Library.setShelf(b.id, true);
        Book again = Db.book(b.id);
        assertEquals(3, again.curIdx);
        assertEquals(250, again.curOffset);
        assertTrue(again.inShelf);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(1, Library.exportTxt(again, out));
        assertTrue(out.toString("UTF-8").contains(MiniSite.paragraph(1000)));

        Library.clearCache(b.id);
        assertNull(Library.cachedText(Db.chapter(cs.get(0).id)));
        assertEquals(0, Db.cachedCount(b.id));

        // opening the same page again is the same book
        assertEquals(b.id, open("/b/").id);
        Library.deleteBook(b.id);
        assertNull(Db.book(b.id));
        assertEquals(0, Db.chapters(b.id).size());
    }

    @Test
    public void contentsThatGrow() throws Exception {
        Book b = open("/b/");
        site.chapters = 15;
        Library.refreshToc(Db.book(b.id));
        List<Chapter> cs = Db.chapters(b.id);
        assertEquals(15, cs.size());
        for (int i = 0; i < cs.size(); i++) assertEquals(i, cs.get(i).idx);
        // nothing new: the list stays as it is
        Library.refreshToc(Db.book(b.id));
        assertEquals(15, Db.chapters(b.id).size());
    }

    @Test(timeout = 240000)
    public void failedChapterLeavesNothingBehind() throws Exception {
        Book b = open("/b/");
        List<Chapter> cs = Db.chapters(b.id);
        site.broken.add(7);
        site.soft.add(8);
        for (int n : new int[]{7, 8}) {
            try {
                String t = Library.loadChapter(b, cs.get(n - 1), false);
                fail("chapter " + n + " loaded: " + t.substring(0, Math.min(40, t.length())));
            } catch (IOException expected) {
            }
            assertNull(Library.cachedText(Db.chapter(cs.get(n - 1).id)));
            assertFalse(Db.chapter(cs.get(n - 1).id).cached);
        }
        // the site recovers: the same address is asked again and now read
        site.broken.clear();
        site.soft.clear();
        assertTrue(Library.loadChapter(b, Db.chapter(cs.get(6).id), false).contains(MiniSite.paragraph(7000)));
        assertTrue(Library.loadChapter(b, Db.chapter(cs.get(7).id), false).contains(MiniSite.paragraph(8000)));
    }

    @Test(timeout = 120000)
    public void manyReadersOfOneChapterShareOneRequest() throws Exception {
        final Book b = open("/b/");
        final Chapter c = Db.chapters(b.id).get(1);
        site.resetHits();
        final CountDownLatch go = new CountDownLatch(1), done = new CountDownLatch(8);
        final AtomicInteger good = new AtomicInteger();
        for (int i = 0; i < 8; i++) {
            new Thread(() -> {
                try {
                    go.await();
                    if (Library.loadChapter(b, c, false).contains(MiniSite.paragraph(2000))) good.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            }).start();
        }
        go.countDown();
        done.await();
        assertEquals(8, good.get());
        assertEquals(1, site.hits("/b/2.html"));
    }

    @Test(timeout = 300000)
    public void bookWithoutContentsGrowsLinkByLink() throws Exception {
        PageResult r = PageFetcher.fetch(site.url("/solo/1.html"), null, true);
        assertEquals(PageResult.Type.CHAPTER, r.type);
        long[] at = Library.openFromChapter(r);
        Book b = Db.book(at[0]);
        assertNotNull(b);
        assertTrue(b.linked);
        assertEquals(0, at[1]);
        for (int guard = 0; guard < 10; guard++) {
            List<Chapter> cs = Db.chapters(b.id);
            Chapter last = cs.get(cs.size() - 1);
            if (!last.cached) {
                Library.loadChapter(b, last, false);
                continue;
            }
            if (!Library.extendLinked(Db.book(b.id))) break;
        }
        List<Chapter> cs = Db.chapters(b.id);
        assertEquals(4, cs.size());
        assertTrue(Db.book(b.id).linked);
        assertTrue(Library.cachedText(cs.get(3)).contains(MiniSite.paragraph(104000)));
        // a new chapter appears on the site: the end of the book moves on
        site.soloChapters = 5;
        assertTrue(Library.extendLinked(Db.book(b.id)));
        assertEquals(5, Db.chapters(b.id).size());
    }

    @Test(timeout = 180000)
    public void threeThousandChapters() throws Exception {
        long t = System.currentTimeMillis();
        Book b = open("/wide/");
        List<Chapter> cs = Db.chapters(b.id);
        assertEquals(3000, cs.size());
        assertTrue("took " + (System.currentTimeMillis() - t) + " ms", System.currentTimeMillis() - t < 60000);
        assertTrue(Library.loadChapter(b, cs.get(2999), false).contains(MiniSite.paragraph(3000000)));
        t = System.currentTimeMillis();
        Library.deleteBook(b.id);
        assertTrue("delete took " + (System.currentTimeMillis() - t) + " ms", System.currentTimeMillis() - t < 20000);
    }
}
