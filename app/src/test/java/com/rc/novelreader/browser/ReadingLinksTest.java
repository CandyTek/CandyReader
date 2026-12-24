package com.rc.novelreader.browser;

import com.rc.novelreader.sniff.PageResult.ChapterContent;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class ReadingLinksTest {
    private static final String BASE = "https://library.invalid/novel/10_2.html";

    @Test public void bothKindsCanBeShownInBothDirections() {
        JSONObject links = ReadingLinks.parse("{\"prevChapter\":[\"9.html\"],\"nextChapter\":[\"11.html\"],"
                + "\"prevPage\":[\"10.html\"],\"nextPage\":[\"10_3.html\"]}");
        ChapterContent c = new ChapterContent();
        c.nextUrl = "https://library.invalid/novel/10_3.html";
        c.nextInChapter = true;
        c.prevUrl = "https://library.invalid/novel/9.html";
        ReadingLinks prev = new ReadingLinks(BASE, c, links, false);
        ReadingLinks next = new ReadingLinks(BASE, c, links, true);
        assertEquals("https://library.invalid/novel/10.html", prev.page);
        assertEquals(c.prevUrl, prev.chapter);
        assertEquals(c.nextUrl, next.page);
        assertEquals("https://library.invalid/novel/11.html", next.chapter);
    }

    @Test public void controlsIgnoreAdsSelfLinksAndContentsBeforePickingARealCandidate() {
        ChapterContent c = new ChapterContent();
        c.tocUrl = "https://library.invalid/novel/";
        c.prevUrl = c.tocUrl;
        JSONObject links = ReadingLinks.parse("{\"prevChapter\":[\"./\"],\"prevPage\":[\"\"],"
                + "\"nextChapter\":[\"https://elsewhere.invalid/offer\", \"10_2.html#same\", \"index.html\", \"11.html\"],"
                + "\"nextPage\":[\"javascript:bad()\", \"data:text/html,hi\"]}");
        ReadingLinks prev = new ReadingLinks(BASE, c, links, false);
        ReadingLinks next = new ReadingLinks(BASE, c, links, true);
        assertNull(prev.chapter);
        assertEquals("", prev.page);
        assertEquals("https://library.invalid/novel/11.html", next.chapter);
        assertNull(next.page);
    }

    @Test public void noDuplicateForSamePageAndSeparateScriptButtonsAreKept() {
        ChapterContent c = new ChapterContent();
        c.nextUrl = "https://library.invalid/novel/11.html";
        ReadingLinks link = new ReadingLinks(BASE, c, ReadingLinks.parse("{\"nextPage\":[\"11.html\"]}"), true);
        assertEquals(c.nextUrl, link.page);
        assertNull(link.chapter);
        ReadingLinks both = new ReadingLinks(BASE, null,
                ReadingLinks.parse("{\"nextChapter\":[\"\"],\"nextPage\":[\"\"]}"), true);
        assertEquals("", both.page);
        assertEquals("", both.chapter);
        assertEquals(c.nextUrl, new ReadingLinks(BASE, c, ReadingLinks.parse("null"), true).chapter);
    }
}
