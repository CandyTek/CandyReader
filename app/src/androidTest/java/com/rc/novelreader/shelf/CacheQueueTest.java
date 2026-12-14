package com.rc.novelreader.shelf;

import android.content.Intent;
import android.preference.ListPreference;
import android.view.View;
import android.widget.GridView;
import android.widget.ListView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;
import com.rc.novelreader.util.Urls;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class CacheQueueTest {
    private final List<Long> books = new ArrayList<>();
    private MiniSite site;
    private CacheJobsActivity queue;
    private String previous;

    @Before public void open() throws Exception {
        previous = App.prefs().getString(DownloadService.LIMIT_KEY, null);
        App.prefs().edit().remove(DownloadService.LIMIT_KEY).commit();
        // The preceding navigation suite teaches the default host to use a WebView.
        site = new MiniSite(2);
        site.chapters = 36;
        queue = Ui.launch(CacheJobsActivity.class);
    }

    @After public void close() {
        for (long id : books) DownloadService.cancel(id);
        Ui.waitFor(10000, this::idle);
        Ui.finish(queue);
        for (long id : books) Library.deleteBook(id);
        site.close();
        App.prefs().edit().putString(DownloadService.LIMIT_KEY, previous).commit();
    }

    private boolean idle() {
        for (long id : books) if (DownloadService.job(id) != null) return false;
        return true;
    }

    // Each book has distinct chapter URLs so every unexpected request can be attributed to a job.
    private long book() {
        int first = books.size() * 3 + 1;
        Book b = new Book();
        b.title = "Book " + first;
        b.detailUrl = site.url("/collection/" + first + "/");
        b.urlKey = Urls.normalize(b.detailUrl);
        b.chapterCount = 3;
        b.inShelf = true;
        books.add(Db.insert(b));
        for (int i = 0; i < b.chapterCount; i++) {
            String url = site.url("/b/" + (first + i) + ".html");
            Db.insertChapter(b.id, i, MiniSite.title(first + i), url, Urls.normalize(url));
        }
        return b.id;
    }

    private boolean cached(int expected) {
        int count = 0;
        for (long id : books) count += Db.cachedCount(id);
        return count == expected;
    }

    @Test public void threeStartByDefaultAndTenCanRunWithoutFetchingTheEleventh() {
        for (int i = 0; i < 12; i++) book();
        // Submit in reverse ID order. Slow mode keeps each slot occupied after the first request.
        for (int i = 11; i >= 0; i--) DownloadService.start(queue, books.get(i), 0, 2, 60);
        assertTrue(Ui.waitFor(15000, () -> DownloadService.job(books.get(0)) != null && cached(3)));
        assertEquals(3, site.totalHits());
        for (int i = 0; i < 12; i++) {
            assertEquals(i < 9, DownloadService.job(books.get(i)).queued);
            assertEquals(i < 9 ? 0 : 1, Db.cachedCount(books.get(i)));
        }
        DownloadService.start(queue, books.get(1), 0, 1);
        DownloadService.cancel(books.get(8));
        assertTrue(Ui.waitFor(2000, () -> DownloadService.job(books.get(8)) == null));
        assertEquals(3, site.totalHits());
        App.prefs().edit().putString(DownloadService.LIMIT_KEY, "10").apply();
        assertTrue(Ui.waitFor(15000, () -> cached(10)));
        assertTrue(DownloadService.job(books.get(0)).queued);
        assertEquals(0, Db.cachedCount(books.get(0)));
        assertEquals(0, Db.cachedCount(books.get(8)));
        assertEquals(10, site.totalHits());

        DownloadService.cancel(books.get(11));
        assertTrue(Ui.waitFor(10000, () -> Db.cachedCount(books.get(0)) == 1));
        assertEquals(11, site.totalHits());
        queue.startService(new Intent(queue, DownloadService.class).setAction("stop"));
        assertTrue(Ui.waitFor(5000, this::idle));
        assertEquals(11, site.totalHits());
    }

    @Test public void loweringLimitPreservesProgressAndCompletionStartsTheNextBook() {
        long first = book(), second = book(), third = book();
        DownloadService.start(queue, first, 0, 2, 60);
        DownloadService.start(queue, second, 0, 2, 3);
        assertTrue(Ui.waitFor(10000, () -> cached(2)));
        App.prefs().edit().putString(DownloadService.LIMIT_KEY, "1").apply();
        DownloadService.start(queue, third, 0, 1);
        assertTrue(Ui.waitFor(2000, () -> DownloadService.job(third) != null
                && DownloadService.job(second).queued && DownloadService.job(third).queued));
        Ui.sleep(3200);
        assertEquals(2, site.totalHits());
        DownloadService.cancel(first);
        assertTrue(Ui.waitFor(10000, this::idle));
        assertEquals(1, Db.cachedCount(first));
        assertEquals(2, Db.cachedCount(second));
        assertEquals(1, Db.cachedCount(third));
        assertEquals(4, site.totalHits());
    }

    private boolean shows(String text) {
        ArrayList<View> matches = new ArrayList<>();
        queue.getWindow().getDecorView().findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT);
        for (View view : matches) if (view.isShown()) return true;
        return false;
    }

    @Test public void queueControlUpdatesTheShelfAndStopAllSkipsWaitingBooks() throws Exception {
        Ui.tapText(queue.getString(R.string.cache_limit_action, 3));
        assertTrue(Ui.waitFor(3000, () -> queue.limitDialog != null && queue.limitDialog.isShowing()));
        Ui.get(() -> {
            ListView choices = queue.limitDialog.getListView();
            assertEquals(10, choices.getCount());
            assertEquals(2, choices.getCheckedItemPosition());
            return choices.performItemClick(choices.getChildAt(0), 0, choices.getItemIdAtPosition(0));
        });
        assertTrue(Ui.waitFor(2000, () -> DownloadService.limit() == 1));
        long first = book(), waiting = book();
        DownloadService.start(queue, first, 0, 2, 60);
        DownloadService.start(queue, waiting, 0, 1);
        assertTrue(Ui.waitFor(10000, () -> shows(queue.getString(R.string.dl_progress, 1, 2))
                && shows(queue.getString(R.string.cache_queued))));
        ShelfActivity shelf = Ui.launch(ShelfActivity.class);
        try {
            GridView grid = shelf.findViewById(R.id.grid);
            assertTrue(Ui.waitFor(3000, () -> grid.getChildCount() == 2));
            Ui.get(() -> {
                for (int i = 0; i < 2; i++) {
                    View cell = grid.getChildAt(i);
                    boolean queued = ((Book) cell.getTag()).id == waiting;
                    assertEquals(queued, cell.findViewById(R.id.cacheQueued).isShown());
                    assertEquals(!queued, cell.findViewById(R.id.dl).isShown());
                }
                return null;
            });
            shelf.startService(new Intent(shelf, DownloadService.class).setAction("stop"));
            assertTrue(Ui.waitFor(5000, this::idle));
            assertEquals(1, site.totalHits());
        } finally {
            Ui.finish(shelf);
        }
    }

    @Test public void shelfSettingOffersOneThroughTenAndSharesTheQueueLimit() {
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        try {
            SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "shelf_settings");
            Ui.get(() -> {
                ListPreference limit = (ListPreference) prefs.findPreference(DownloadService.LIMIT_KEY);
                assertEquals("3", limit.getValue());
                assertEquals(10, limit.getEntryValues().length);
                for (int i = 1; i <= 10; i++) assertEquals(String.valueOf(i), limit.getEntryValues()[i - 1]);
                limit.setValue("10");
                assertEquals(settings.getString(R.string.cache_concurrency_summary, "10"), limit.getSummary());
                assertEquals(10, DownloadService.limit());
                return null;
            });
        } finally {
            Ui.finish(settings);
        }
        App.prefs().edit().putString(DownloadService.LIMIT_KEY, "99").apply();
        assertEquals(10, DownloadService.limit());
        App.prefs().edit().putString(DownloadService.LIMIT_KEY, "0").apply();
        assertEquals(1, DownloadService.limit());
        App.prefs().edit().putString(DownloadService.LIMIT_KEY, "invalid").apply();
        assertEquals(3, DownloadService.limit());
    }
}
