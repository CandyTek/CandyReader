package com.rc.novelreader.browser;

import java.util.Arrays;
import java.util.HashSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class AdPageRulesTest {
    private AdPageRules rules(String... entries) {
        return new AdPageRules(new HashSet<>(Arrays.asList(entries)));
    }

    @Test public void exactUrlsKeepQueriesAndIgnoreFragments() {
        String url = "https://book.invalid/p?id=1";
        assertEquals(url, rules(url).match(url + "#heading"));
        assertNull(rules(url).match("https://book.invalid/p?id=2"));
    }

    @Test public void portRulesUseTheEffectivePortAndExactHost() {
        String key = AdPageRules.hostRule("http://BOOK.invalid:443/first", true);
        AdPageRules marked = rules(key);
        assertEquals(key, marked.match("https://book.invalid/second"));
        assertNull(marked.match("http://book.invalid/second"));
        assertNull(marked.match("https://book.invalid.other.invalid/"));
        assertNull(marked.match("https://book.invalid@other.invalid/"));
        key = AdPageRules.hostRule("http://[::1]:8000/first", false);
        assertEquals(key, rules(key).match("http://[::1]:9000/second"));
    }

    @Test public void regexFindsSubstringsInTheAddressOnly() {
        String pattern = "regex:/banner/\\d+$";
        AdPageRules marked = rules(pattern, "regex:(");
        assertEquals(pattern, marked.match("https://news.invalid/banner/123#anchor"));
        assertNull(marked.match("https://news.invalid/#/banner/123"));
        assertNull(marked.match("file:///banner/123"));
    }
}
