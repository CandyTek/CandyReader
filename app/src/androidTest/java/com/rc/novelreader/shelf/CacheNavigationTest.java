package com.rc.novelreader.shelf;

import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

public class CacheNavigationTest {
    private MiniSite site;
    private CacheJobsActivity queue;
    private long book;

    @Before public void open() throws Exception {
        site = new MiniSite();
        book = Library.openFromChapter(PageFetcher.fetch(site.url("/turn/1.html"), null, true))[0];
        queue = Ui.launch(CacheJobsActivity.class);
    }

    @After public void close() {
        DownloadService.cancel(book);
        Ui.waitFor(30000, () -> DownloadService.job(book) == null);
        Ui.finish(queue);
        Library.deleteBook(book);
        site.close();
    }

    private DownloadService.Job cache(int count) {
        DownloadService.Job previous = Ui.get(this::completed);
        DownloadService.start(queue, book, 0, count);
        assertTrue(Ui.waitFor(60000, () -> completed() != null && completed() != previous));
        return Ui.get(this::completed);
    }

    private DownloadService.Job completed() {
        if (DownloadService.job(book) != null) return null;
        for (DownloadService.Job job : DownloadService.active()) if (job.bookId == book) return job;
        return null;
    }

    @Test public void redirectToSavedContentsCompletesWithoutFetchingTheDirectory() throws Exception {
        Library.deleteBook(book);
        book = Library.openFromChapter(PageFetcher.fetch(site.url("/bounce/1.html"), null, true))[0];
        site.resetHits();
        DownloadService.Job job = cache(-1);
        assertEquals(job.result, 0, job.failed.get());
        assertEquals(queue.getString(R.string.cache_reached_end, 1), job.result);
        assertEquals(1, Db.book(book).chapterCount);
        assertEquals(1, site.hits("/bounce/2.html"));
        assertEquals(1, site.totalHits());
    }

    @Test public void wholeBookFollowsControlsAndLinksRevealedByScrolling() {
        DownloadService.Job job = cache(-1);
        assertEquals(job.result, 0, job.failed.get());
        assertEquals(4, Db.cachedCount(book));
        assertEquals(queue.getString(R.string.cache_reached_end, 4), job.result);
        assertEquals(1, site.hits("/turn/1.html"));
        assertEquals(0, site.hits("/turn/5.html"));
        for (int i = 0; i < 4; i++)
            assertTrue(Library.cachedText(Db.chapterAt(book, i)).contains(MiniSite.paragraph((301 + i) * 1000)));
    }

    @Test public void backwardNextLinkInterruptsAndCanResumeFromTheSavedChapter() {
        site.nextLoopsBack = true;
        DownloadService.Job job = cache(-1);
        assertEquals(job.result, 1, job.failed.get());
        assertEquals(1, job.done.get());
        assertEquals(2, Db.cachedCount(book));
        site.nextLoopsBack = false;
        site.resetHits();
        DownloadService.Job resumed = cache(3);
        assertEquals(resumed.result, 0, resumed.failed.get());
        assertEquals(3, Db.cachedCount(book));
        assertEquals(0, site.hits("/turn/1.html"));
        assertEquals(0, site.hits("/turn/4.html"));
    }

    @Test public void stalledButtonKeepsTheFetchedChapterAndReportsInterruption() {
        site.nextButtonStalls = true;
        DownloadService.Job job = cache(-1);
        assertEquals(job.result, 1, job.failed.get());
        assertEquals(1, job.done.get());
        assertEquals(2, Db.cachedCount(book));
        assertEquals(0, site.hits("/turn/3.html"));
    }
}
