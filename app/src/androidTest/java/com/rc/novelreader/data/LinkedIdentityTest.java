package com.rc.novelreader.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.database.Cursor;

import com.rc.novelreader.App;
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
        App.prefs().edit().remove("complete_shelf_toc").commit();
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
        site.close();
    }

    @Test public void visibleProfileRepairsMiddleChapterBookWithoutMovingReadingPlaces() throws Exception {
        PageResult detail = PageFetcher.fetch(site.url("/b/"), null, false);
        detail.book.cover = "/art/real.jpg";
        long id = Library.openFromChapter(chapter("/b/5.html", "误识书名", "第五章", "/b/6.html"))[0];
        Book b = Db.book(id);
        b.cover = site.url("/art/wrong.jpg");
        b.pinned = b.inShelf = true;
        Db.update(b);
        android.content.ContentValues edit = new android.content.ContentValues();
        edit.put("rating", 4);
        edit.put("finished", 1);
        Db.updateBook(id, edit);
        long folder = Db.createFolderForBook(id, "旧藏");
        try {
            Chapter fifth = Db.firstChapter(id);
            String savedText = Library.cachedText(fifth);
            assertFalse(savedText.isEmpty());
            ReadingPlaces.saveProgress(fifth, 81);
            ReadingPlaces.add(fifth, 77, ReadingPlaces.MANUAL, "旧书签");
            ReadingPlaces.add(fifth, 81, ReadingPlaces.CLOSED, "");
            long lastRead = Db.book(id).lastReadAt;
            site.resetHits();
            Library.observeShelfDetail(detail);
            b = Db.book(id);
            assertEquals("万古剑神", b.title);
            assertEquals("青山客", b.author);
            assertEquals(detail.book.intro, b.intro);
            assertEquals(site.url("/art/real.jpg"), b.cover);
            assertEquals(site.url("/b/"), b.detailUrl);
            assertEquals(12, b.chapterCount);
            assertFalse(b.linked);
            assertTrue(b.inShelf && b.finished && b.pinned);
            assertEquals(4, b.rating);
            assertEquals(folder, b.folderId);
            assertEquals(lastRead, b.lastReadAt);
            assertEquals(4, b.curIdx);
            assertEquals(81, b.curOffset);
            Chapter restored = Db.chapters(id).get(4);
            assertEquals(fifth.id, restored.id);
            assertEquals(savedText, Library.cachedText(restored));
            for (boolean history : new boolean[]{true, false}) {
                try (Cursor places = ReadingPlaces.list(history, id)) {
                    assertEquals(history ? 1 : 2, places.getCount());
                    while (places.moveToNext()) {
                        assertEquals(4, places.getInt(places.getColumnIndexOrThrow("idx")));
                        assertEquals(fifth.id, places.getLong(places.getColumnIndexOrThrow("chapterId")));
                    }
                }
            }
            ReadingPlaces.saveProgress(fifth, 85);
            Library.observeShelfDetail(detail);
            assertEquals(4, Db.book(id).curIdx);
            assertEquals(85, Db.book(id).curOffset);
            assertEquals(b.lastCheckAt, Db.book(id).lastCheckAt);
            assertEquals(0, Db.book(id).newCount);
            assertEquals(1, Db.books(null, null).size());
            assertEquals(0, site.totalHits());
        } finally {
            Db.deleteFolder(folder);
        }
    }

    @Test public void partialProfilePreservesChainAndOnlyFetchesCatalogueWhenEnabled() throws Exception {
        long id = Library.openFromChapter(chapter("/b/5.html", "误识书名", "第五章", null))[0];
        Library.setShelf(id, true);
        String profile = site.url("/profile/77");
        PageResult r = sniffer.analyze(profile, "<meta property='og:novel:book_name' content='万古剑神'>"
                + "<meta property='og:novel:latest_chapter_url' content='/b/5.html'><meta property='og:image' content='/cover.jpg'>"
                + "<h1>万古剑神</h1><p>作者:青山客</p><div id='intro'>" + MiniSite.paragraph(1)
                + "</div><a href='/b/'>全部章节</a>");
        site.resetHits();
        assertEquals(PageResult.Type.DETAIL, r.type);
        Library.observeShelfDetail(r);
        Book b = Db.book(id);
        assertEquals("万古剑神", b.title);
        assertEquals(profile, b.detailUrl);
        assertEquals(site.url("/b/"), b.tocUrl);
        assertTrue(b.linked);
        assertEquals(1, Db.chapters(id).size());
        assertEquals(0, site.totalHits());
        App.prefs().edit().putBoolean("complete_shelf_toc", true).commit();
        r.moreTocUrl = site.url("/links/");
        Library.observeShelfDetail(r);
        assertTrue(Db.book(id).linked);
        assertEquals(1, Db.chapters(id).size());
        site.resetHits();
        r.moreTocUrl = site.url("/b/");
        Library.observeShelfDetail(r);
        b = Db.book(id);
        assertEquals(12, b.chapterCount);
        assertFalse(b.linked);
        assertEquals(profile, b.detailUrl);
        assertEquals(site.url("/b/"), b.tocUrl);
        assertEquals(site.url("/cover.jpg"), b.cover);
        assertEquals(1, site.hits("/b/"));
        assertEquals(1, site.totalHits());
        // Later visits to the standalone catalogue keep the richer profile.
        PageResult catalogue = PageFetcher.fetch(site.url("/b/"), null, false);
        catalogue.book.title = "章节目录";
        Library.observeShelfDetail(catalogue);
        assertEquals(profile, Db.book(id).detailUrl);
        assertEquals("万古剑神", Db.book(id).title);
    }

    @Test public void commonTitleAndMisleadingAddressCannotClaimAnotherBook() throws Exception {
        PageResult detail = PageFetcher.fetch(site.url("/b/"), null, false);
        long id = Library.openFromChapter(chapter("/read/703", "万古剑神", "第一章", null))[0];
        Book b = Db.book(id);
        b.inShelf = true;
        b.detailUrl = detail.url;
        Db.update(b);
        Library.observeShelfDetail(detail);
        assertTrue(Db.book(id).author.isEmpty());
        assertEquals(1, Db.chapters(id).size());
        long offShelf = Library.openFromChapter(chapter("/b/5.html", "错误书名", "第五章", null))[0];
        Library.observeShelfDetail(detail);
        assertEquals("错误书名", Db.book(offShelf).title);
        assertEquals(2, Db.books(null, null).size());
    }

    @Test public void separateCatalogueCanIdentifyAnUnknownMiddleChapterOnlyAfterVerification() throws Exception {
        long id = Library.openFromChapter(chapter("/b/8.html", "临时名称", "第八章", null))[0];
        Library.setShelf(id, true);
        PageResult profile = new PageResult();
        profile.type = PageResult.Type.DETAIL;
        profile.url = site.url("/profiles/river");
        profile.book.title = "河上";
        profile.moreTocUrl = site.url("/b/");
        Library.observeShelfDetail(profile);
        assertEquals(0, site.totalHits());
        assertEquals("临时名称", Db.book(id).title);
        App.prefs().edit().putBoolean("complete_shelf_toc", true).commit();
        profile.moreTocUrl = site.url("/works/71");
        Library.observeShelfDetail(profile);
        assertEquals("临时名称", Db.book(id).title);
        assertTrue(Db.book(id).linked);
        profile.moreTocUrl = site.url("/b/");
        Library.observeShelfDetail(profile);
        assertEquals("河上", Db.book(id).title);
        assertEquals(profile.url, Db.book(id).detailUrl);
        assertEquals(12, Db.book(id).chapterCount);
        assertEquals(7, Db.book(id).curIdx);
        assertEquals(2, site.totalHits());
    }

    @Test public void visitingTheMiddleOfAPaginatedCatalogueReusesItAndRestoresTheWholeOrder() throws Exception {
        long id = Library.openFromChapter(chapter("/b/6.html", "临时名称", "第六章", null))[0];
        Library.setShelf(id, true);
        PageResult middle = PageFetcher.fetch(site.url("/parts/2.html"), null, false);
        assertEquals(site.url("/parts/1.html"), middle.tocPrevUrl);
        assertEquals(site.url("/parts/3.html"), middle.tocNextUrl);
        site.resetHits();
        Library.observeShelfDetail(middle);
        assertTrue(Db.book(id).linked);
        assertEquals(0, site.totalHits());
        App.prefs().edit().putBoolean("complete_shelf_toc", true).commit();
        Library.observeShelfDetail(middle);
        List<Chapter> chapters = Db.chapters(id);
        assertEquals(12, chapters.size());
        for (int i = 0; i < 12; i++) assertEquals(site.url("/b/" + (i + 1) + ".html"), chapters.get(i).url);
        assertEquals(5, Db.book(id).curIdx);
        assertEquals(site.url("/parts/1.html"), Db.book(id).tocUrl);
        assertEquals(0, site.hits("/parts/2.html"));
        assertEquals(2, site.totalHits());
    }

    @Test public void partialLatestListAndAmbiguousShelfEntriesKeepOriginalChapters() throws Exception {
        PageResult detail = PageFetcher.fetch(site.url("/b/"), null, false);
        long id = Library.openFromChapter(chapter("/b/5.html", "临时名称", "第五章", "/b/6.html"))[0];
        Library.setShelf(id, true);
        detail.toc = detail.toc.subList(4, 9);
        detail.tocPreview = true;
        Library.observeShelfDetail(detail);
        assertTrue(Db.book(id).linked);
        assertEquals(2, Db.chapters(id).size());
        Book duplicate = new Book();
        duplicate.urlKey = "chap:duplicate";
        duplicate.title = "另一本书";
        duplicate.inShelf = duplicate.linked = true;
        duplicate.detailUrl = site.url("/b/7.html");
        Db.insert(duplicate);
        Db.insertChapter(duplicate.id, 0, "第七章", duplicate.detailUrl, Urls.normalize(duplicate.detailUrl));
        detail.tocPreview = false;
        detail.book.title = "不确定";
        Library.observeShelfDetail(detail);
        assertEquals(2, Db.chapters(id).size());
        assertEquals("万古剑神", Db.book(id).title);
        assertEquals("另一本书", Db.book(duplicate.id).title);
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

    @Test public void browserProfileIdentifiesJumpsWithoutImportingOrFetchingTheCatalogue() {
        String url = site.url("/profile/one");
        StringBuilder html = new StringBuilder("<h1>夜航</h1><a href='/read/1'>开始阅读</a>");
        for (int i = 1; i <= 12; i++) html.append("<a href='/read/").append(i).append("'>第").append(i).append("章</a>");
        PageResult page = sniffer.analyzeReadingPage(url, html.toString());
        Library.observeShelfDetail(page);
        assertTrue(Db.books(null, null).isEmpty());
        long id = Library.openFromReadingEntry(page);
        assertEquals(1, Db.chapters(id).size());
        Db.closeAll();
        long[] jump = Library.openFromChapter(chapter("/read/9", "夜航", "第九章", "/read/10"));
        assertEquals(id, jump[0]);
        assertEquals(3, Db.chapters(id).size());
        Chapter ninth = Db.chapterAt(id, (int) jump[1]);
        assertTrue(ninth.cached);
        Library.saveProgress(id, ninth.idx, 26);
        assertEquals(id, Library.openFromChapter(chapter("/read/4", "夜航", "第四章", null))[0]);
        assertEquals(ninth.id, Db.chapterAt(id, Db.book(id).curIdx).id);
        assertEquals(26, Db.book(id).curOffset);
        assertEquals(site.url("/read/4"), Db.chapterAt(id, 1).url);
        assertEquals(id, Library.openFromChapter(chapter("/read/1", "夜航", "第一章", "/read/2"))[0]);
        assertEquals(site.url("/read/2"), Db.chapterAt(id, 1).url);
        assertEquals(ninth.id, Db.chapterAt(id, Db.book(id).curIdx).id);
        assertTrue(Db.book(id).linked);
        assertNotEquals(id, Library.openFromChapter(chapter("/read/99", "夜航", "第四章", null))[0]);
        assertEquals(0, site.totalHits());
        Db.deleteHistory(url);
        assertEquals(0, Db.count("SELECT COUNT(*) FROM profile_links WHERE profile=?", url));
    }

    @Test public void hiddenUrlsJoinTwoChaptersEvenWhenProfileWasOnlyViewed() {
        PageResult profile = sniffer.analyzeReadingPage(site.url("/profile/two"),
                "<h1>夜航</h1><a href='/r/1'>开始阅读</a><a href='/r/3'>第三章</a><a href='/r/8'>第八章</a>");
        Library.observeShelfDetail(profile);
        long id = Library.openFromChapter(chapter("/r/3", "夜航", "第三章", null))[0];
        assertEquals(id, Library.openFromChapter(chapter("/r/8", "夜航", "第八章", null))[0]);
        assertEquals(id, Library.openFromReadingEntry(profile));
        assertEquals(2, Db.chapters(id).size());
        assertEquals(0, site.totalHits());
    }

    @Test public void conflictingProfilesNeverJoinExistingBooks() {
        String html = "<h1>夜航</h1><a href='/r/1'>开始阅读</a><a href='/r/3'>第三章</a>";
        PageResult one = sniffer.analyzeReadingPage(site.url("/profile/a"), html);
        PageResult two = sniffer.analyzeReadingPage(site.url("/profile/b"), html.replace("/r/1", "/r/2"));
        Library.observeShelfDetail(one);
        Library.observeShelfDetail(two);
        long a = Library.openFromReadingEntry(one);
        long b = Library.openFromReadingEntry(two);
        assertNotEquals(a, b);
        long jump = Library.openFromChapter(chapter("/r/3", "夜航", "第三章", null))[0];
        assertNotEquals(a, jump);
        assertNotEquals(b, jump);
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

    @Test public void originalWebPageFollowsReadingUntilAProfileIsDiscovered() throws Exception {
        long id = Library.openFromChapter(chapter("/b/5.html", "临时书名", "第五章", "/b/6.html"))[0];
        Library.saveProgress(id, 1, 7);
        assertEquals(site.url("/b/6.html"), Library.originalPage(id));
        Library.setShelf(id, true);
        PageResult detail = PageFetcher.fetch(site.url("/b/"), null, false);
        Library.observeShelfDetail(detail);
        assertEquals(detail.url, Library.originalPage(id));
        android.content.ContentValues edit = new android.content.ContentValues();
        edit.put("pickedTitle", "手选书名");
        edit.put("pickedCover", site.url("/picked.jpg"));
        Db.updateBook(id, edit);
        detail.toc.set(4, new PageResult.ChapterRef("第五章 新标题", detail.toc.get(4).url));
        assertEquals(id, Library.openFromDetail(detail));
        assertEquals("第五章 新标题", Db.chapters(id).get(4).title);
        assertEquals("手选书名", Db.book(id).title);
        assertEquals(site.url("/picked.jpg"), Db.book(id).cover);
        assertEquals(detail.url, Library.originalPage(id));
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
