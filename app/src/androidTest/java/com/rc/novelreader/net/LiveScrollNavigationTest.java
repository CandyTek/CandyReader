package com.rc.novelreader.net;

import com.rc.novelreader.App;
import com.rc.novelreader.sniff.PageResult;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.util.Scanner;

import static org.junit.Assert.*;

/** Explicit live replay of a supplied case.json. Deliberately outside SuiteRunner's offline ALL list. */
public class LiveScrollNavigationTest {
    @Test public void followsTheRecordedScrollDestination() throws Exception {
        File fixture = new File(App.I.getCacheDir(), "scroll-case.json");
        JSONArray pages;
        try (Scanner input = new Scanner(fixture, "UTF-8").useDelimiter("\\A")) {
            pages = new JSONObject(input.next()).getJSONArray("pages");
        }
        int checked = 0;
        for (int i = 0; i < pages.length(); i++) {
            JSONObject page = pages.getJSONObject(i);
            if (!page.has("afterScroll")) continue;
            String url = page.getString("url");
            boolean[] probed = {false};
            PageResult result;
            PageFetcher.watch((stage, attempt) -> {
                if (stage == PageFetcher.Watcher.FIND_NEXT) probed[0] = true;
            });
            try {
                result = PageFetcher.fetch(url, null, true, true);
            } finally {
                PageFetcher.watch(null);
            }
            assertEquals(url, PageResult.Type.CHAPTER, result.type);
            assertEquals(page.getString("chapterTitle"), result.chapter.title);
            assertTrue("Expected a rendered navigation probe for " + url, probed[0]);
            assertFalse(result.chapter.nextInChapter);
            assertFalse(result.chapter.nextHijacked);
            assertEquals(page.getJSONObject("afterScroll").getString("nextChapter"), result.chapter.nextUrl);
            checked++;
        }
        assertTrue("No afterScroll expectation in the supplied fixture", checked > 0);
    }
}
