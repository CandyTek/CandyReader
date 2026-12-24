package com.rc.novelreader.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.testing.MiniSite;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;

/** Fetching and sniffing together, the way the reader and the caching job use them (HTTP, then the hidden WebView). */
public class PageFetcherTest {
    @Test public void followsAClientDirectoryWhenTheSiteRestoresAnEarlierChapter() throws Exception {
        String base = site.url("/client-directory?view=mobile&chapterIndex=");
        String first = base + "0&chapterId=37", second = base + "1&chapterId=651";
        PageResult r = PageFetcher.fetch(first, null, true, true);
        assertEquals(second, r.chapter.nextUrl);
        PageResult next = PageFetcher.fetch(second, first, true, true);
        assertEquals("第二章 船", next.chapter.title);
        assertTrue(next.chapter.text.contains(MiniSite.paragraph(220)));
        assertEquals(base + "2&chapterId=83", next.chapter.nextUrl);
        assertEquals(first, next.chapter.prevUrl);
    }

    @Test public void clientDirectoryPreservesUnrelatedQueryFields() throws Exception {
        String base = site.url("/client-directory?view=a%20b&view=two&token=x%26y%3Dz&chapterIndex=");
        PageResult first = PageFetcher.fetch(base + "0&chapterId=37", null, true, true);
        assertEquals(base + "1&chapterId=651", first.chapter.nextUrl);
    }

    private static MiniSite site;

    @BeforeClass
    public static void up() throws Exception {
        site = new MiniSite();
    }

    @AfterClass
    public static void down() {
        site.close();
    }

    @Test
    public void discoversTheNextChapterOnlyAfterPullingAtTheBottom() throws Exception {
        String url = site.url("/pull/37.html").replace("127.0.0.1", "localhost");
        site.resetHits();
        PageResult first = PageFetcher.fetch(url, null, true);
        assertEquals(PageResult.Type.CHAPTER, first.type);
        assertNull(first.chapter.nextUrl);
        assertEquals(1, site.hits("/pull/37.html"));

        PageResult withNext = PageFetcher.fetch(url, null, true, true);
        assertEquals(first.chapter.text, withNext.chapter.text);
        assertEquals(first.chapter.title, withNext.chapter.title);
        assertEquals(site.url("/pull/913.html").replace("127.0.0.1", "localhost"), withNext.chapter.nextUrl);
        assertFalse(withNext.chapter.nextInChapter);
        assertEquals(0, site.hits("/pull/913.html"));
    }

    @Test
    public void readsChapterAlreadyRenderedInAnEmbeddedDocument() throws Exception {
        PageResult r = PageFetcher.fetch(site.url("/frame/1.html"), null, true);
        assertEquals(PageResult.Type.CHAPTER, r.type);
        assertEquals("山中来信", r.chapter.bookTitle);
        assertEquals("第一章 山路", r.chapter.title);
        assertTrue(r.chapter.text.contains(MiniSite.paragraph(8401)));
        assertEquals(site.url("/frame/2.html"), r.chapter.nextUrl);
    }

    @Test
    public void usesRenderedParagraphOrderAndReadsTheNextControlWithoutFollowingIt() throws Exception {
        String url = site.url("/layout/41801");
        String next = site.url("/layout/41801_1.html");
        site.resetHits();
        PageResult r = PageFetcher.fetch(url, null, true, true);
        assertEquals(PageResult.Type.CHAPTER, r.type);
        String glyph = "\uFFFC\uE000";
        assertEquals(MiniSite.paragraph(8301) + glyph + "\n" + MiniSite.paragraph(8302) + glyph + "\n"
                + MiniSite.paragraph(8303) + glyph, r.chapter.text);
        assertEquals(java.util.Collections.singletonList(site.url("/covers/jacket.png")), r.chapter.glyphs);
        assertEquals(next, r.chapter.nextUrl);
        assertTrue(r.chapter.nextInChapter);
        assertEquals(0, site.hits("/layout/41801_1.html"));
    }

    @Test
    public void chapterCostsOneRequest() throws Exception {
        site.resetHits();
        PageResult r = PageFetcher.fetch(site.url("/b/3.html"), site.url("/b/"), true);
        assertEquals(PageResult.Type.CHAPTER, r.type);
        assertTrue(r.chapter.title, r.chapter.title.contains("山门3"));
        assertTrue(r.chapter.text.contains(MiniSite.paragraph(3000)));
        assertFalse(r.chapter.text.contains("排行榜"));
        assertNotNull(r.chapter.nextUrl);
        assertTrue(r.chapter.nextUrl, r.chapter.nextUrl.endsWith("/b/4.html"));
        assertEquals(1, site.totalHits());
    }

    @Test
    public void contentsPageIsABook() throws Exception {
        PageResult r = PageFetcher.fetch(site.url("/b/"), null, false);
        assertEquals(PageResult.Type.DETAIL, r.type);
        assertEquals(site.chapters, r.toc.size());
        assertEquals("万古剑神", r.book.title);
    }

    @Test
    public void gbkChapter() throws Exception {
        PageResult r = PageFetcher.fetch(site.url("/gbk/1.html"), null, true);
        assertEquals(PageResult.Type.CHAPTER, r.type);
        assertTrue(r.chapter.text.contains(MiniSite.paragraph(7000)));
    }

    @Test(timeout = 120000)
    public void veryLongChapterAndVeryLongParagraph() throws Exception {
        PageResult big = PageFetcher.fetch(site.url("/big.html"), null, true);
        assertEquals(PageResult.Type.CHAPTER, big.type);
        assertTrue("" + big.chapter.text.length(), big.chapter.text.length() > 100000);
        PageResult para = PageFetcher.fetch(site.url("/para.html"), null, true);
        assertTrue("" + para.chapter.text.length(), para.chapter.text.length() > 150000);
    }

    @Test(timeout = 120000)
    public void deeplyNestedPageDoesNotOverflow() throws Exception {
        try {
            PageResult r = PageFetcher.fetch(site.url("/deep.html"), null, true);
            assertNotNull(r);
        } catch (IOException fine) {
            // not being able to read it is acceptable, dying of it is not
        }
    }

    @Test(timeout = 120000)
    public void missingChapterIsAnError() throws Exception {
        try {
            PageResult r = PageFetcher.fetch(site.url("/b/999.html"), site.url("/b/"), true);
            fail("an error page was taken as " + r.type);
        } catch (FetchError e) {
            assertTrue("kind " + e.kind, e.kind == FetchError.HTTP || e.kind == FetchError.ERROR_PAGE);
        }
    }

    @Test(timeout = 120000)
    public void humanCheckIsReportedAsSuch() throws Exception {
        try {
            PageFetcher.fetch(site.url("/check.html"), null, true);
            fail("the check was taken as a chapter");
        } catch (IOException e) {
            assertTrue(String.valueOf(e), FetchError.captcha(e));
        }
    }

    @Test(timeout = 180000)
    public void emptyAndBinaryPagesAreErrors() throws Exception {
        for (String p : new String[]{"/empty.html", "/junk.html"}) {
            try {
                PageResult r = PageFetcher.fetch(site.url(p), null, true);
                assertFalse(p + " became a chapter", r != null && r.type == PageResult.Type.CHAPTER);
            } catch (IOException expected) {
            }
        }
    }

    @Test(timeout = 60000)
    public void slowSiteIsWaitedFor() throws Exception {
        assertEquals(PageResult.Type.CHAPTER, PageFetcher.fetch(site.url("/slow.html"), null, true).type);
    }

    @Test(timeout = 120000)
    public void portalIsNoNovel() throws Exception {
        try {
            PageResult r = PageFetcher.fetch(site.url("/portal/"), null, false);
            assertFalse(r != null && r.type == PageResult.Type.CHAPTER);
        } catch (IOException fine) {
        }
    }
}
