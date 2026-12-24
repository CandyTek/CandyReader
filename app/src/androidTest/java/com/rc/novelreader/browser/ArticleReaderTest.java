package com.rc.novelreader.browser;

import static org.junit.Assert.*;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.GlyphImages;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.reader.ArticleReader;
import com.rc.novelreader.reader.PageView;
import com.rc.novelreader.reader.ReaderPrefs;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Test;

public class ArticleReaderTest {
    private BrowserActivity browser;
    private Tab tab;

    private void open(MiniSite site, String path) {
        browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                .putExtra(BrowserActivity.EXTRA_QUERY, site.url(path)));
        tab = Ui.get(browser::current);
        assertTrue(Ui.waitFor(10000, () -> tab.web != null && !tab.busy() && !tab.title.isEmpty()
                && browser.hasWindowFocus() && site.url(path).equals(tab.web.getUrl())));
    }

    private ArticleReader shown(ArticleReader old) {
        assertTrue("temporary reader visible", Ui.waitFor(8000, () -> {
            ArticleReader r = browser.reading.reader;
            return r != null && r != old && r.isShowing() && r.findViewById(R.id.page).getWidth() > 0;
        }));
        return Ui.get(() -> browser.reading.reader);
    }

    private void tap(ArticleReader reader, int button) {
        assertTrue(Ui.get(() -> {
            if (!reader.findViewById(R.id.topBar).isShown()) reader.onCenterTap();
            View v = reader.findViewById(button);
            return v.isShown() && v.performClick();
        }));
    }

    private ArticleReader read(MiniSite site, String path) {
        App.prefs().edit().putBoolean("auto_sniff", false).apply();
        open(site, path);
        Ui.main(() -> browser.reading.open(tab));
        return shown(null);
    }

    private void links(ArticleReader reader, int count) {
        tap(reader, R.id.btnArticleLinks);
        Ui.waitForText(browser.getString(R.string.article_link_count, count));
    }

    @After public void clean() {
        // Dialog.onStop writes the display settings. Finish that write before resetting the fixture,
        // even if the browser's exit animation outlives the next test on a slow emulator.
        if (browser != null) Ui.main(() -> browser.reading.close());
        Ui.finish(browser);
        Db.clearHistory();
        for (Book book : Db.books(null, null)) Library.deleteBook(book.id);
        App.prefs().edit().remove("auto_sniff").remove("r_text").remove("r_mode").remove("r_line")
                .remove("strict_click_sites").remove("strict_navigation_sites").commit();
        Ui.main(ReaderPrefs::load);
    }

    @Test public void arbitraryControlsAndChapterPickerWorkWithoutVisitingOtherLinks() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader first = read(site, "/paper/links");
            links(first, 7);
            Ui.waitForText("Return to the quay");
            Ui.waitForText("lighthouse letter");
            Ui.type("hatch");
            Ui.tapText("Open hatch");
            ArticleReader second = shown(first);
            assertEquals("Below deck", second.bookTitle());
            links(second, 5);
            Ui.type("fort");
            Ui.tapText("Volume forty");
            ArticleReader third = shown(second);
            assertEquals("Sailing", third.bookTitle());
            assertEquals(1, site.hits("/paper/links"));
            assertEquals(0, site.hits("/paper/a"));
            assertEquals(0, site.hits("/paper/b"));
            assertEquals(0, site.hits("/paper/unwanted"));
            links(third, 5);
            Ui.type("map");
            Ui.tapText("Port map");
            assertEquals("First letter", shown(third).bookTitle());
            assertEquals(1, site.hits("/paper/a"));
            assertEquals(0, site.hits("/paper/b"));
            assertTrue(Db.books(null, null).isEmpty());
        }
    }

    @Test public void tappingAnUnderlinedWordInTheArticleFollowsOnlyItsLink() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader reader = read(site, "/paper/links");
            PageView page = reader.findViewById(R.id.page);
            assertTrue(Ui.waitFor(3000, () -> !page.isLoading() && page.getHeight() > 0));
            // Find the first underline in the rendered page so this really exercises drawing and
            // touch dispatch, even if the device font, insets or layout width change.
            Bitmap paper = Ui.get(() -> {
                Bitmap bitmap = Bitmap.createBitmap(page.getWidth(), page.getHeight(), Bitmap.Config.ARGB_8888);
                page.draw(new Canvas(bitmap));
                return bitmap;
            });
            int color = browser.getColor(ReaderPrefs.theme().dark() ? R.color.reader_accent : R.color.brand);
            int[] line = new int[paper.getWidth()];
            int x = -1, y = -1;
            for (int i = 0; i < paper.getHeight() && x < 0; i++) {
                paper.getPixels(line, 0, line.length, 0, i, line.length, 1);
                int run = 0;
                for (int j = 0; j < line.length; j++) {
                    run = line[j] == color ? run + 1 : 0;
                    if (run >= App.dp(20)) { x = j - run / 2; y = i - App.dp(6); break; }
                }
            }
            paper.recycle();
            assertTrue("article has an underlined link", x >= 0);
            int px = x, py = y;
            Ui.main(() -> {
                long down = SystemClock.uptimeMillis();
                for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                    MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, px, py, 0);
                    page.dispatchTouchEvent(e);
                    e.recycle();
                }
            });
            assertEquals("Second letter", shown(reader).bookTitle());
            assertEquals(0, site.hits("/paper/a"));
            assertEquals(1, site.hits("/paper/b"));
        }
    }

    @Test public void finishBeforeStartStillUpdatesTheReaderWithoutReloading() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader first = read(site, "/paper/a");
            String next = site.url("/paper/b");
            int previous = Ui.get(() -> tab.pageSeq);
            // Reproduce the WebView 44 order deterministically on any device. The page itself
            // is fetched and rendered normally. Only delivery of the callbacks is reordered.
            Ui.main(() -> tab.web.setWebViewClient(new WebViewClient() {
                final Tab.Client client = tab.new Client();
                boolean sent;

                @Override public void onPageFinished(WebView view, String url) {
                    if (sent || !next.equals(url)) return;
                    sent = true;
                    client.onPageFinished(view, url);
                    view.post(() -> {
                        client.onPageStarted(view, url, null);
                        client.onPageCommitVisible(view, url);
                    });
                }
            }));
            tap(first, R.id.btnNext);
            assertEquals("Second letter", shown(first).bookTitle());
            assertEquals(previous + 1, (int) Ui.get(() -> tab.pageSeq));
            assertFalse(Ui.get(tab::busy));
            assertEquals(next, Ui.get(tab::address));
            assertEquals(1, site.hits("/paper/a"));
            assertEquals(1, site.hits("/paper/b"));
        }
    }

    @Test public void lateFinishCannotCompleteANewReloadAtTheSameAddress() throws Exception {
        try (MiniSite site = new MiniSite()) {
            open(site, "/paper/a");
            String address = site.url("/paper/a");
            Tab.Client client = tab.new Client();
            Ui.main(() -> {
                client.onPageFinished(tab.web, address);
                tab.begin();
                client.onPageStarted(tab.web, address, null);
            });
            Ui.sleep(400);
            assertTrue(Ui.get(tab::busy));
            Ui.main(() -> client.onPageFinished(tab.web, address));
            assertFalse(Ui.get(tab::busy));
            assertEquals(1, site.hits("/paper/a"));
        }
    }

    @Test public void anImageOnlyDirectoryStillOffersItsLinks() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader reader = read(site, "/paper/icons");
            Ui.waitForText(browser.getString(R.string.article_link_count, 2));
            Ui.tapText("Second sign");
            assertEquals("Second letter", shown(reader).bookTitle());
            assertEquals(1, site.hits("/paper/b"));
            assertEquals(0, site.hits("/paper/a"));
        }
    }

    @Test public void delegatedControlsWorkAndScriptClicksCannotBypassSiteBlocking() throws Exception {
        try (MiniSite site = new MiniSite()) {
            StrictSites.CLICK.blacklist.save(java.util.Collections.singleton("127.0.0.1"));
            ArticleReader reader = read(site, "/paper/delegated");
            links(reader, 2);
            Ui.tapText("Leave the site");
            assertTrue(Ui.waitFor(3000, () -> tab.blocked > 0 && reader.findViewById(R.id.btnReload).isShown()));
            assertEquals(0, site.hits("/portal/"));
            links(reader, 2);
            Ui.tapText("Take the ship");
            assertEquals("On board", shown(reader).bookTitle());
            assertEquals(1, site.hits("/paper/delegated"));
        }
    }

    @Test public void literalScriptLinksStayInTheReaderAndRespectBothPolicies() throws Exception {
        try (MiniSite site = new MiniSite()) {
            StrictSites.CLICK.blacklist.save(java.util.Collections.singleton("127.0.0.1"));
            StrictSites.NAVIGATION.blacklist.save(java.util.Collections.singleton("127.0.0.1"));
            ArticleReader reader = read(site, "/paper/script-links");
            links(reader, 4);
            Ui.waitForText(site.url("/paper/a"));
            Ui.waitForText(site.url("/paper/anchors#landing"));
            Ui.tapText("External route");
            assertTrue(Ui.waitFor(3000, () -> tab.blocked > 0));
            assertEquals(0, site.hits("/portal/"));
            links(reader, 4);
            Ui.tapText("By sea");
            assertEquals("Second letter", shown(reader).bookTitle());
            assertSame(tab, Ui.get(browser::current));
            assertEquals(1, site.hits("/paper/b"));
            assertEquals(0, site.hits("/paper/a"));
            assertEquals(0, site.hits("/paper/anchors"));
            assertEquals(0, site.hits("/paper/unwanted"));
        }
    }

    @Test public void anExpandedMenuCanFollowAnAllowedExternalLinkToItsFragment() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader reader = read(site, "/paper/expand");
            links(reader, 1);
            Ui.tapText("Show volumes");
            ArticleReader expanded = shown(reader);
            Ui.waitForText(browser.getString(R.string.article_link_count, 3));
            assertEquals(0, site.hits("/paper/anchors"));
            Ui.tapText("Volume two");
            ArticleReader target = shown(expanded);
            assertEquals("Anchored", target.bookTitle());
            assertTrue(Ui.waitFor(3000, () -> target.currentOffset() > 0));
            assertEquals(1, site.hits("/paper/expand"));
            assertEquals(1, site.hits("/paper/anchors"));
            assertEquals(0, site.hits("/paper/unwanted"));
        }
    }

    @Test public void searchableDirectoryCanOpenEntryBeyondTheFirstScreen() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader reader = read(site, "/paper/toc");
            links(reader, 3000);
            Ui.type("2999");
            Ui.waitForText(browser.getString(R.string.article_link_count, 1));
            assertEquals(0, site.hits("/paper/unwanted"));
            assertEquals(0, site.hits("/paper/b"));
            Ui.tapText("Open entry 2999");
            assertEquals("Second letter", shown(reader).bookTitle());
            assertEquals(1, site.hits("/paper/b"));
            assertEquals(0, site.hits("/paper/unwanted"));
            assertSame(tab, Ui.get(browser::current));
        }
    }

    @Test public void fragmentLinkMovesWithinNativeTextWithoutReloading() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader reader = read(site, "/paper/anchors");
            links(reader, 1);
            Ui.waitForText(browser.getString(R.string.article_in_page));
            Ui.tapText("Jump to landing");
            assertTrue(Ui.waitFor(3000, () -> reader.currentOffset() > 0));
            assertSame(reader, Ui.get(() -> browser.reading.reader));
            assertEquals(1, site.hits("/paper/anchors"));
        }
    }

    @Test public void aReplacedActionCannotBeTriggeredByAnOldLinkList() throws Exception {
        try (MiniSite site = new MiniSite()) {
            ArticleReader reader = read(site, "/paper/links");
            links(reader, 7);
            Ui.type("hatch");
            java.util.concurrent.ArrayBlockingQueue<String> replaced = new java.util.concurrent.ArrayBlockingQueue<>(1);
            Ui.main(() -> tab.web.evaluateJavascript("var b=document.querySelector('button');"
                    + "b.parentNode.replaceChild(b.cloneNode(true),b);!document.contains(b)", replaced::offer));
            assertEquals("true", replaced.poll(3, java.util.concurrent.TimeUnit.SECONDS));
            Ui.tapText("Open hatch");
            assertTrue(Ui.waitFor(3000, () -> reader.findViewById(R.id.btnReload).isShown()));
            Ui.sleep(750);
            assertEquals("Loose leaves", Ui.get(() -> tab.title));
            assertSame(reader, Ui.get(() -> browser.reading.reader));
            assertEquals(1, site.hits("/paper/links"));
        }
    }

    @Test public void readerRespectsClickBlocklistEvenOnRedirectAndAllowsDirectManualLinks() throws Exception {
        try (MiniSite site = new MiniSite()) {
            StrictSites.CLICK.blacklist.save(java.util.Collections.singleton("127.0.0.1"));
            StrictSites.NAVIGATION.blacklist.save(java.util.Collections.singleton("127.0.0.1"));
            ArticleReader reader = read(site, "/strict-click/");
            links(reader, 4);
            Ui.tapText("External");
            assertTrue(Ui.waitFor(3000, () -> tab.blocked > 0 && reader.findViewById(R.id.btnReload).isShown()));
            assertEquals(0, site.hits("/portal/"));
            links(reader, 4);
            Ui.tapText("Redirect");
            assertTrue(Ui.waitFor(5000, () -> site.hits("/strict-redirect") == 1
                    && reader.findViewById(R.id.btnReload).isShown()));
            assertEquals(0, site.hits("/portal/"));
            links(reader, 4);
            Ui.tapText("Internal");
            assertEquals("Links", shown(reader).bookTitle());
            assertEquals(1, site.hits("/links/"));
            assertEquals(0, site.hits("/portal/"));
        }
    }

    @Test public void pageLinksAndDelayedInPlaceButtonsStayInTheBrowserWithoutBooksOrPrefetch() throws Exception {
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("auto_sniff", false).putInt("r_text", 17).apply();
            open(site, "/paper/a");
            Ui.main(() -> browser.reading.open(tab));
            ArticleReader first = shown(null);
            assertEquals("First letter", first.bookTitle());
            assertEquals(17, ReaderPrefs.textSp);
            assertNull(Ui.get(() -> first.findViewById(R.id.btnToc)));
            tap(first, R.id.btnDisplay);
            Ui.main(() -> {
                first.findViewById(R.id.fontPlus).performClick();
                first.findViewById(R.id.linePlus).performClick();
                first.findViewById(R.id.modeNone).performClick();
                first.onBackPressed();
                first.onEdge(true);
            });
            assertEquals(18, App.prefs().getInt("r_text", 0));
            assertEquals(165, App.prefs().getInt("r_line", 0));
            assertEquals(PageView.NONE, App.prefs().getInt("r_mode", -1));
            assertFalse(Ui.get(() -> first.findViewById(R.id.btnPrev).isShown()));
            assertEquals(0, site.hits("/paper/b"));
            tap(first, R.id.btnNext);
            ArticleReader second = shown(first);
            assertEquals("Second letter", second.bookTitle());
            assertEquals(1, site.hits("/paper/b"));
            tap(second, R.id.btnNext);
            // Simulate a late automatic sniffer callback from before the button updated the text.
            Ui.main(() -> tab.scheduleSniff(5, 2));
            ArticleReader last = shown(second);
            assertEquals("Last letter", last.bookTitle());
            Ui.main(last::onCenterTap);
            assertFalse(Ui.get(() -> last.findViewById(R.id.btnNext).isShown()));
            assertEquals(1, site.hits("/paper/b"));
            tap(last, R.id.btnPrev);
            ArticleReader again = shown(last);
            assertEquals("First letter", again.bookTitle());
            Ui.main(again::dismiss);
            assertTrue(Ui.waitFor(3000, () -> browser.reading.reader == null && browser.hasWindowFocus()));
            assertTrue(Db.books(null, null).isEmpty());
            assertSame(tab, Ui.get(browser::current));
        }
    }

    @Test public void splitArticleKeepsPageAndChapterControlsSeparateEvenForScriptButtons() throws Exception {
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("auto_sniff", false).apply();
            open(site, "/paper/split");
            Ui.main(() -> browser.reading.open(tab));
            ArticleReader first = shown(null);
            Ui.main(first::onCenterTap);
            int[] ids = {R.id.btnPrev, R.id.btnNext, R.id.btnPrevPage, R.id.btnNextPage};
            int[] labels = {R.string.rt_act_prev_chapter, R.string.rt_act_next_chapter,
                    R.string.article_previous, R.string.article_next};
            for (int i = 0; i < ids.length; i++) {
                TextView v = first.findViewById(ids[i]);
                assertTrue(Ui.get(v::isShown));
                assertEquals(browser.getString(labels[i]), Ui.get(() -> v.getText().toString()));
            }
            assertEquals(0, site.hits("/paper/a"));
            tap(first, R.id.btnNextPage);
            ArticleReader second = shown(first);
            assertEquals("New page", second.bookTitle());
            tap(second, R.id.btnNext);
            ArticleReader third = shown(second);
            assertEquals("New chapter", third.bookTitle());
            tap(third, R.id.btnPrev);
            ArticleReader fourth = shown(third);
            assertEquals("Previous chapter", fourth.bookTitle());
            tap(fourth, R.id.btnPrevPage);
            assertEquals("First letter", shown(fourth).bookTitle());
            assertEquals(1, site.hits("/paper/split"));
            assertEquals(1, site.hits("/paper/a"));
            assertEquals(0, site.hits("/paper/unwanted"));
            assertTrue(Db.books(null, null).isEmpty());
        }
    }

    @Test public void aRemovedWebButtonDoesNotReopenTheSameTextAsANewPage() throws Exception {
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("auto_sniff", false).apply();
            open(site, "/paper/split");
            Ui.main(() -> browser.reading.open(tab));
            ArticleReader original = shown(null);
            Ui.main(() -> tab.web.evaluateJavascript("document.querySelector('span[onclick]').remove()", null));
            tap(original, R.id.btnNextPage);
            assertTrue(Ui.waitFor(3000, () -> original.findViewById(R.id.btnReload).isShown()));
            assertSame(original, Ui.get(() -> browser.reading.reader));
            assertEquals(1, site.hits("/paper/split"));
            assertEquals(0, site.hits("/paper/unwanted"));
        }
    }

    @Test public void readerRefreshKeepsItsPlaceAndFailedReloadCanBeRetried() throws Exception {
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("auto_sniff", false).putInt("r_mode", PageView.NONE).apply();
            open(site, "/paper/refresh");
            Ui.main(() -> browser.reading.open(tab));
            ArticleReader original = shown(null);
            assertEquals("Revision 1", original.bookTitle());
            Ui.main(() -> ((PageView) original.findViewById(R.id.page)).turn(true));
            assertTrue(Ui.waitFor(3000, () -> original.currentOffset() > 0));
            int offset = Ui.get(original::currentOffset);
            tap(original, R.id.btnReload);
            Ui.main(() -> {
                assertTrue(original.isShowing() && original.findViewById(R.id.articleLoading).isShown());
                original.findViewById(R.id.btnReload).performClick();
            });
            boolean retained = Ui.waitFor(6500, () -> site.hits("/paper/refresh") == 2 && !tab.busy()
                    && original.findViewById(R.id.btnReload).isShown());
            assertTrue(Ui.get(() -> "hits=" + site.hits("/paper/refresh") + " busy=" + tab.busy()
                    + " title=" + tab.title + " visible=" + original.isShowing() + " current="
                    + (browser.reading.reader == null ? "none" : browser.reading.reader.bookTitle())), retained);
            assertEquals("Revision 1", original.bookTitle());
            assertEquals(offset, (int) Ui.get(original::currentOffset));
            tap(original, R.id.btnReload);
            ArticleReader fresh = shown(original);
            assertEquals("Revision 3", fresh.bookTitle());
            assertEquals(offset, (int) Ui.get(fresh::currentOffset));
            assertEquals(3, site.hits("/paper/refresh"));
            assertEquals(0, site.hits("/paper/b"));
            assertTrue(Db.books(null, null).isEmpty());
            tap(fresh, R.id.btnReload);
            Ui.main(fresh::onBackPressed);
            assertTrue(Ui.waitFor(5000, () -> !tab.busy() && site.hits("/paper/refresh") == 4));
            Ui.sleep(2000);
            assertNull(Ui.get(() -> browser.reading.reader));
        }
    }

    @Test public void recognizedChapterUsesNativeLayoutButDoesNotLoadContentsOrNeighbors() throws Exception {
        try (MiniSite site = new MiniSite()) {
            open(site, "/b/1.html");
            assertTrue(Ui.waitFor(8000, () -> tab.sniffed != null));
            // The source page labels a link to the contents as the previous chapter at the boundary.
            Ui.main(() -> tab.web.evaluateJavascript("document.querySelector('.bottem1').insertAdjacentHTML("
                    + "'afterbegin','<a href=/b/>上一章</a>')", null));
            Ui.main(() -> browser.reading.open(tab));
            ArticleReader reader = shown(null);
            assertTrue(reader.bookTitle(), reader.bookTitle().contains(MiniSite.title(1)));
            Ui.main(reader::onCenterTap);
            assertFalse(Ui.get(() -> reader.findViewById(R.id.btnPrev).isShown()));
            tap(reader, R.id.btnNext);
            ArticleReader next = shown(reader);
            assertTrue(next.bookTitle(), next.bookTitle().contains(MiniSite.title(2)));
            assertEquals(0, site.hits("/b/"));
            assertEquals(1, site.hits("/b/1.html"));
            assertEquals(1, site.hits("/b/2.html"));
            assertEquals(0, site.hits("/b/3.html"));
            assertTrue(Db.books(null, null).isEmpty());
        }
    }

    @Test public void displayedInlineCharactersSurviveSavingWithoutAnExtraRequest() throws Exception {
        try (MiniSite site = new MiniSite()) {
            open(site, "/inline/1.html");
            assertTrue(Ui.waitFor(8000, () -> tab.sniffed != null && tab.sniffed.chapter != null
                    && !tab.sniffed.chapter.glyphPixels.isEmpty()));
            assertEquals(1, site.hits("/glyphs/cloud.png"));
            Ui.main(() -> browser.reading.open(tab));
            ArticleReader reader = shown(null);
            assertTrue(Db.books(null, null).isEmpty());
            tap(reader, R.id.btnShelf);
            Ui.waitForText(browser.getString(R.string.save));
            Ui.tapText(browser.getString(R.string.save));
            Ui.waitForText(browser.getString(R.string.sh_import_success));
            Book saved = Db.books(null, null).get(0);
            assertTrue(saved.local());
            Ui.tapText(browser.getString(R.string.ok));
            Ui.main(reader::dismiss);
            String text = Library.loadChapter(saved, Db.chapterAt(saved.id, 0), false);
            assertTrue(text, text.indexOf(GlyphImages.OBJECT) >= 0);
            assertTrue(text, text.indexOf(GlyphImages.OBJECT) < text.lastIndexOf(GlyphImages.OBJECT));
            assertEquals(1, GlyphImages.images(saved.id, text).size());
            assertEquals(1, site.hits("/inline/1.html"));
            assertEquals(1, site.hits("/glyphs/cloud.png"));
            assertEquals(0, site.hits("/inline/2.html"));
        }
    }

    @Test public void savingTheCurrentDocumentMakesOnlyTheChosenLocalBook() throws Exception {
        try (MiniSite site = new MiniSite()) {
            open(site, "/paper/a");
            Ui.main(() -> browser.reading.save(tab));
            Ui.waitForText(browser.getString(R.string.page_to_book));
            Ui.type("Saved letter");
            Ui.tapText(browser.getString(R.string.save));
            assertTrue(Ui.waitFor(5000, () -> Db.books(null, null).size() == 1));
            Book saved = Db.books(null, null).get(0);
            assertTrue(saved.local() && saved.inShelf);
            assertEquals("Saved letter", saved.title);
            String text = Library.loadChapter(saved, Db.chapterAt(saved.id, 0), false);
            assertTrue(text, text.contains("visitor on the shore"));
            assertFalse(text.contains("Next page"));
            assertEquals(1, site.hits("/paper/a"));
            assertEquals(0, site.hits("/paper/b"));
            Ui.tapText(browser.getString(R.string.ok));
        }
    }
}
