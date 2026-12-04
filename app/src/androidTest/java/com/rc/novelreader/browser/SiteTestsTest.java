package com.rc.novelreader.browser;

import android.content.Context;
import android.content.SharedPreferences;

import com.rc.novelreader.App;

import org.junit.Test;

import static org.junit.Assert.*;

public class SiteTestsTest {
    private static SiteTests.Entry entryFor(int state, String host) {
        for (SiteTests.Entry entry : SiteTests.list(state)) {
            if (host.equals(entry.host)) return entry;
        }
        return null;
    }

    @Test
    public void nonNovelReplacesOlderMarksAcrossSubdomains() {
        String host = "books.example";
        String oldUrl = "https://m.books.example/one";
        String newUrl = "https://www.books.example/two";
        SharedPreferences prefs = App.I.getSharedPreferences("site_tests", Context.MODE_PRIVATE);
        try {
            prefs.edit().putString(host, "1|42|" + oldUrl).commit();
            assertEquals(SiteTests.PASS, SiteTests.state(newUrl));
            prefs.edit().putString(host, "2|43|" + oldUrl).commit();
            assertEquals(SiteTests.FAIL, SiteTests.state(newUrl));

            SiteTests.mark(newUrl, SiteTests.NON_NOVEL);
            assertEquals(SiteTests.NON_NOVEL, SiteTests.state(oldUrl));
            assertNull(entryFor(SiteTests.FAIL, host));
            SiteTests.Entry entry = entryFor(SiteTests.NON_NOVEL, host);
            assertNotNull(entry);
            assertEquals(newUrl, entry.url);
            assertTrue(prefs.getString(host, "").startsWith("3|"));

            SiteTests.mark(oldUrl, SiteTests.PASS);
            assertEquals(SiteTests.PASS, SiteTests.state(newUrl));
            assertNull(entryFor(SiteTests.NON_NOVEL, host));
            SiteTests.mark(newUrl, SiteTests.NON_NOVEL);
            SiteTests.mark(oldUrl, SiteTests.NONE);
            assertEquals(SiteTests.NONE, SiteTests.state(newUrl));
            assertFalse(prefs.contains(host));
        } finally {
            prefs.edit().remove(host).commit();
        }
    }
}
