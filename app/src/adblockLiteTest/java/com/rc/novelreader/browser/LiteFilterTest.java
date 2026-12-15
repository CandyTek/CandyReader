package com.rc.novelreader.browser;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class LiteFilterTest {
    private static final String BOOK = "https://m.story.invalid/chapter";

    private int load(String rules) throws Exception {
        int[] counts = new int[2];
        try (FilterEngine engine = new FilterEngine(new byte[][]{new byte[0],
                rules.getBytes(StandardCharsets.UTF_8)}, counts)) {
            engine.publish();
        }
        return counts[1];
    }

    private String match(String url) {
        return FilterEngine.match(url, BOOK, "script", "GET");
    }

    @Test public void hostsAreCaseInsensitiveAndExceptionsApplyToSubdomains() throws Exception {
        assertEquals(5, load("\ufeff0.0.0.0 Ad.Fiction.invalid # comment\r\n127.0.0.1 tracking.example\n"
                + "::1 affiliate.example\nplain.invalid\n@@||images.ad.fiction.invalid^\n"
                + "# ignored\n! ignored\n127.0.0.1 localhost\nlocalhost.localdomain\n"));
        assertEquals("block", match("https://cdn.ad.fiction.invalid.:8443/tag.js"));
        assertEquals("block", match("https://tracking.example/"));
        assertEquals("block", match("https://affiliate.example/"));
        assertEquals("block", match("https://plain.invalid/"));
        assertEquals("allow", match("https://a.images.ad.fiction.invalid/ads.js"));
        assertNull(match("https://bad.fiction.invalid/"));
        assertNull(match("https://ad.fiction.invalid.other.example/"));
    }

    @Test public void neverExpandScopedRulesToHostBans() throws Exception {
        assertEquals(2, load("[Adblock Plus 2.0]\n||static.story.invalid^$third-party\n"
                + "@@||safe.static.story.invalid^$third-party\n||cdn.invalid/ad/*\n"
                + "||cdn.invalid^$script,domain=story.invalid\n||cdn.invalid^$badfilter\n"
                + "0.0.0.0 invalid.example extra.example\n||invalid.example^^\n"));
        assertNull(match("https://cdn.invalid/book.js"));
        assertNull(match("https://static.story.invalid/book.js"));
        assertEquals("block", FilterEngine.match("https://static.story.invalid/x", "https://other.example/", "image", "GET"));
        assertEquals("allow", FilterEngine.match("https://safe.static.story.invalid/x", "https://other.example/", "image", "GET"));
        assertNull(match("https://safe.static.story.invalid/x"));
    }

    @Test public void firstPartySignalsAreLimitedToAdResources() throws Exception {
        load("");
        assertEquals("block", match("https://m.story.invalid/js/Ads.js?v=5"));
        assertEquals("block", match("https://m.story.invalid/ads/banner.js"));
        assertNull(match("https://m.story.invalid/chapters/read.js?return=/ads/"));
        assertNull(match("https://m.story.invalid/downloads/banner.js"));
        assertNull(FilterEngine.match("https://m.story.invalid/ads/chapter.html", BOOK, "document", "GET"));
        assertNull(FilterEngine.match("https://m.story.invalid/ads/info", BOOK, "xmlhttprequest", "GET"));
    }

    @Test public void thirdPartyBannersAndAdLabelsDoNotBlockSiteArtworkOrLinks() throws Exception {
        load("@@||ads.exempt.invalid^");
        assertEquals("block", match("https://ads.other.invalid/t.js"));
        assertEquals("allow", match("https://ads.exempt.invalid/t.js"));
        assertNull(match("https://downloads.other.invalid/t.js"));
        assertNull(match("https://ads.story.invalid/t.js"));
        assertEquals("block", FilterEngine.match("https://other.invalid/banner.gif?x=1", BOOK, "image", "GET"));
        assertNull(FilterEngine.match("https://img.story.invalid/banner.gif", BOOK, "image", "GET"));
        assertNull(FilterEngine.match("https://ads.other.invalid/", BOOK, "document", "GET"));
    }

    @Test public void scopedCssRespectsExceptionsAndRejectsScriptAndStyleInjection() throws Exception {
        assertEquals(4, load("##.ad-banner\nstory.invalid#@#.ad-banner\nstory.invalid###promo\n"
                + "story.invalid##div.sale > img:nth-of-type(2)\n"
                + "story.invalid##+js(set, foo, true)\n##.x{background:url(https://other.invalid/)}\n"
                + "story.invalid,~m.story.invalid##.other\n##.hidden:style(color:red)\n"));
        String css = new JSONObject(FilterEngine.pageRules(BOOK)).getString("css");
        assertTrue(css.contains("#promo{"));
        assertTrue(css.contains("div.sale > img:nth-of-type(2){"));
        assertFalse(css.contains(".ad-banner{"));
        String other = new JSONObject(FilterEngine.pageRules("https://backstory.invalid/")).getString("css");
        assertTrue(other.contains(".ad-banner{"));
        assertFalse(other.contains("#promo{"));
    }
}
