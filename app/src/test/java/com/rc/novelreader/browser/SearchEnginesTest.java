package com.rc.novelreader.browser;

import org.junit.Test;
import static org.junit.Assert.*;

public class SearchEnginesTest {
    @Test public void acceptsHttpTemplatesWithAHostAndKeyword() {
        assertTrue(SearchEngines.validTemplate("http://127.0.0.1:8080/查找/%s"));
        assertTrue(SearchEngines.validTemplate("https://书.example/find?q=%s&tag=a%20b"));
        for (String bad : new String[]{"http:///search?q=%s", "https://site.example/", "file:///books/%s",
                "https://two hosts/?q=%s", "httpx://site.example/?q=%s"})
            assertFalse(bad, SearchEngines.validTemplate(bad));
    }

    @Test public void encodesWordsInPathAndQueryWithoutChangingTemplateEscapes() {
        assertEquals("https://site.example/%E4%B9%A6%20%2B%26%2F?q=%E4%B9%A6%20%2B%26%2F&tag=a%20b",
                SearchEngines.queryUrl("https://site.example/%s?q=%s&tag=a%20b", "书 +&/"));
    }
}
