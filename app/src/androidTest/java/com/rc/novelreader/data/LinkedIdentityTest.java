package com.rc.novelreader.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.sniff.Sniffer;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.util.Urls;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

public class LinkedIdentityTest {
    private MiniSite site;
    private final Sniffer sniffer = new Sniffer();

    @Before public void setup() throws Exception { site = new MiniSite(); }
    @After public void teardown() {
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
        site.close();
    }

    private PageResult chapter(String path, String book, String heading, String next) {
        String html = "<title>" + heading + " - " + book + " - 书屋</title><h1>" + heading
                + "</h1><article><p>" + MiniSite.paragraph(1) + "</p><p>" + MiniSite.paragraph(2)
                + "</p></article>" + (next == null ? "" : "<a href='" + next + "'>下一章</a>");
        PageResult page = sniffer.analyze(site.url(path), html);
        assertNotNull(page.chapter);
        assertEquals(book, page.chapter.bookTitle);
        return page;
    }

    @Test public void independentBooksInOneDirectoryKeepSeparateChains() {
        long first = Library.openFromChapter(chapter("/read/703", "山间来信", "第一章", "/read/215"))[0];
        Library.openFromChapter(chapter("/read/215", "山间来信", "第二章", null));
        site.resetHits();
        long other = Library.openFromChapter(chapter("/read/894", "海上灯塔", "第1章 风声", "/read/532"))[0];
        assertNotEquals("opening a different novel appended it to the first", first, other);
        assertEquals(2, Db.chapters(first).size());
        assertEquals(2, Db.chapters(other).size());
        assertEquals(0, site.totalHits());
        assertEquals(first, Library.openFromChapter(chapter("/read/215", "山间来信", "第二章", "/read/618"))[0]);
        assertEquals(site.url("/read/618"), Db.chapters(first).get(2).url);
    }

    @Test public void openingTrueContentsRepairsLegacyMixedShelfBook() throws Exception {
        PageResult start = chapter("/b/1.html", "万古剑神", "第一章", "/b/2.html");
        long id = Library.openFromChapter(start)[0];
        Book legacy = Db.book(id);
        legacy.urlKey = Urls.normalize(site.url("/read/"));
        legacy.tocUrl = legacy.detailUrl = site.url("/read/");
        Db.update(legacy);
        long foreign = Db.insertChapter(id, 2, "第一章 风声", site.url("/read/894"), Urls.normalize(site.url("/read/894")));
        Library.setShelf(id, true);
        Library.saveProgress(id, 0, 17);
        Chapter first = Db.chapters(id).get(0);
        String cached = Library.cachedText(first);
        PageResult contents = PageFetcher.fetch(site.url("/b/"), null, false);
        site.resetHits();
        assertEquals("repair the existing shelf entry", id, Library.openFromDetail(contents));
        List<Chapter> chapters = Db.chapters(id);
        assertEquals(12, chapters.size());
        assertEquals(first.id, chapters.get(0).id);
        assertEquals(cached, Library.cachedText(chapters.get(0)));
        assertEquals(17, Db.book(id).curOffset);
        assertTrue(Db.book(id).inShelf);
        assertNull(Db.chapter(foreign));
        assertEquals(site.url("/b/3.html"), chapters.get(2).url);
        assertEquals(0, site.totalHits());
    }

    @Test public void unrelatedContentsCannotClaimALinkedBookByChapterTitle() throws Exception {
        PageResult first = chapter("/read/703", "山间来信", "第一章", null);
        long id = Library.openFromChapter(first)[0];
        Book legacy = Db.book(id);
        legacy.tocUrl = site.url("/b/");
        Chapter original = Db.firstChapter(id);
        PageResult other = PageFetcher.fetch(legacy.tocUrl, null, false);
        android.content.ContentValues title = new android.content.ContentValues();
        title.put("title", other.toc.get(0).title);
        Db.get().update("chapters", title, "id=?", new String[]{String.valueOf(original.id)});
        Library.refreshToc(legacy);
        assertTrue(Db.book(id).linked);
        assertEquals(1, Db.chapters(id).size());
        assertEquals(original.id, Db.firstChapter(id).id);
    }

    @Test public void manualRefreshRepairsFifthToSixthChapterAndPreservesPosition() throws Exception {
        long id = Library.openFromChapter(chapter("/shared/1.html", "山间来信", "第一章", null))[0];
        Book legacy = Db.book(id);
        legacy.tocUrl = legacy.detailUrl = site.url("/shared/");
        legacy.urlKey = Urls.normalize(legacy.tocUrl);
        legacy.chapterCount = 6;
        Db.update(legacy);
        for (int i = 2; i <= 5; i++) {
            String url = site.url("/shared/" + i + ".html");
            Db.insertChapter(id, i - 1, "第" + i + "章", url, Urls.normalize(url));
        }
        String wrong = site.url("/read/894");
        Db.insertChapter(id, 5, "第1章 风声", wrong, Urls.normalize(wrong));
        Chapter fifth = Db.chapters(id).get(4);
        String text = Library.loadChapter(legacy, fifth, false);
        Library.saveProgress(id, 4, 27);
        site.resetHits();
        Library.refreshToc(Db.book(id), true);
        List<Chapter> cs = Db.chapters(id);
        assertEquals(12, cs.size());
        assertEquals(site.url("/works/71"), Db.book(id).tocUrl);
        assertEquals(4, Db.book(id).curIdx);
        assertEquals(27, Db.book(id).curOffset);
        assertEquals(fifth.id, cs.get(4).id);
        assertEquals(text, Library.cachedText(cs.get(4)));
        assertEquals(site.url("/shared/6.html"), cs.get(5).url);
        assertEquals(2, site.totalHits());
        assertTrue(Library.loadChapter(Db.book(id), cs.get(5), false).contains(MiniSite.paragraph(6000)));
    }
}
