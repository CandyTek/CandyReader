package com.rc.novelreader.browser;

import static org.junit.Assert.*;

import android.content.Intent;
import android.view.View;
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

    @After public void clean() {
        Ui.finish(browser);
        Db.clearHistory();
        for (Book book : Db.books(null, null)) Library.deleteBook(book.id);
        App.prefs().edit().remove("auto_sniff").remove("r_text").remove("r_mode").remove("r_line").commit();
        Ui.main(ReaderPrefs::load);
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
