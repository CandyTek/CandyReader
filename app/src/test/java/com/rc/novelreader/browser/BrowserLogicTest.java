package com.rc.novelreader.browser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;

/** The pure parts of the browser: block-list parsing and user-script matching. */
public class BrowserLogicTest {
    @Test public void tabLookupDistinguishesPortsAndRecognizesTheDefaultPort() {
        String address = "https://story.invalid/books/";
        assertEquals(com.rc.novelreader.util.Urls.tabKey(address),
                com.rc.novelreader.util.Urls.tabKey("https://story.invalid:443/books/"));
        assertFalse(com.rc.novelreader.util.Urls.tabKey(address).equals(
                com.rc.novelreader.util.Urls.tabKey("https://story.invalid:8443/books/")));
    }

    @Test
    public void blockListFormatsAreUnderstood() {
        String list = "# a hosts file\n"
                + "0.0.0.0 ads.example.com\n"
                + "127.0.0.1 tracker.example.net # trailing comment\n"
                + "127.0.0.1 localhost\n"
                + "0.0.0.0 localhost.localdomain\n"
                + "plain-domain.org\r\n"
                + "! an Adblock comment\n"
                + "[Adblock Plus 2.0]\n"
                + "||pop.example.cn^\n"
                + "||third.example.io^$third-party\n"
                + "@@||allowed.example.com^\n"
                + "||example.com/banner/*\n"
                + "example.com##.ad-box\n"
                + "/ads/*$script\n";
        String rules = AdFilterLists.normalize(list);
        assertTrue(rules.contains("||ads.example.com^\n"));
        assertTrue(rules.contains("||tracker.example.net^\n"));
        assertTrue(rules.contains("||plain-domain.org^\n"));
        assertFalse(rules.contains("localhost"));
        assertTrue(rules.contains("||third.example.io^$third-party\n"));
        assertFalse(rules.contains("||third.example.io^\n"));
        assertTrue(rules.contains("@@||allowed.example.com^\n"));
        assertTrue(rules.contains("example.com##.ad-box\n"));
        assertTrue(rules.contains("||example.com/banner/*\n"));
        assertFalse(rules.contains("||example.com^\n"));
    }

    @Test public void resourceTypeUsesDestinationBeforeExtension() {
        assertEquals("script", AdBlocker.resourceType("https://s.invalid/serve.png",
                Collections.singletonMap("sec-fetch-dest", "script")));
        assertEquals("image", AdBlocker.resourceType("https://s.invalid/serve", Collections.singletonMap("accept", "image/webp,*/*")));
        assertEquals("stylesheet", AdBlocker.resourceType("https://s.invalid/main.css?v=2", null));
    }

    @Test
    public void userScriptPatterns() {
        assertTrue(UserScripts.matches("*", "https://a.example.com/x"));
        assertTrue(UserScripts.matches("example.com", "https://www.example.com/book/1.html"));
        assertTrue(UserScripts.matches("example.com", "http://example.com"));
        assertFalse(UserScripts.matches("example.com", "https://example.org/"));
        assertTrue(UserScripts.matches("https://*.example.com/book/*", "https://m.example.com/book/12/3.html"));
        assertFalse(UserScripts.matches("https://*.example.com/book/*", "https://m.example.com/list/"));
        assertTrue(UserScripts.matches("a.com, b.com\nc.com", "https://c.com/page"));
        assertFalse(UserScripts.matches("", "https://c.com/page"));
    }

    @Test public void newScriptsNeedExplicitAutomationAndPrivateAccess() {
        UserScripts.Script s = UserScripts.metadata("return 42;");
        assertFalse(s.on);
        assertFalse(s.allowed("https://a.invalid/", true));
        s.match = "*.a.invalid";
        assertTrue(s.applies("https://m.a.invalid/x"));
        assertFalse(s.applies("https://not-a.invalid/"));
        s.match = "a.invalid/book/*";
        assertTrue(s.applies("https://a.invalid/book/1?next=2"));
        assertFalse(s.applies("https://a.invalid/home"));
        s.match = "=https://a.invalid/book/1,2#p";
        assertTrue(s.applies("https://a.invalid/book/1,2#p"));
        assertFalse(s.applies("https://a.invalid/book/1,2#q"));
        s.enabled = false;
        assertFalse(s.allowed("https://a.invalid/book/1,2#p", false));
        assertFalse(UserScripts.matches("https://a.invalid/book/1,2","https://a.invalid/book/1"));
    }

    @Test public void scopeSurvivesHeaderRemovalAndRoundTrip() throws Exception {
        UserScripts.Header h = UserScripts.parse("// ==UserScript==\n// @name Test\n// @version 2.1\n"
                + "// @match https://a.invalid/*\n// @author Reader\n// @run-at document-start\n"
                + "// @grant GM_getValue\n// @grant GM_other\n// @require https://a.invalid/lib.js\n// ==/UserScript==\nreturn 1;");
        assertEquals("2.1", h.version);
        assertEquals("Reader", h.author);
        assertEquals(UserScripts.START, h.defaults.timing);
        assertTrue(h.dependencies());
        assertEquals(Collections.singletonList("GM_other"), h.unsupported);
        UserScripts.Script s = h.defaults;
        s.code = "return 2;";
        s.on = s.privateTabs = s.favorite = s.pinned = s.changes = s.tool = true;
        s.group = "Reading";
        UserScripts.Script copy = UserScripts.Script.from(new org.json.JSONObject(s.json().toString()));
        assertEquals(s.id, copy.id);
        assertEquals("Reading", copy.group);
        assertTrue(copy.on && copy.favorite && copy.pinned && copy.changes && copy.tool);
        assertTrue(copy.allowed("https://a.invalid/test", true));
        assertFalse(copy.allowed("https://b.invalid/test", false));
        UserScripts.Script legacy = UserScripts.Script.from(new org.json.JSONObject().put("code", "return 1;"));
        assertTrue(legacy.on);
        assertFalse(legacy.privateTabs);
    }

    @Test
    public void userScriptHeaderIsRead() {
        UserScripts.Script s = UserScripts.metadata("// ==UserScript==\n// @name   Hide footer\n// @match  https://*.example.com/*\n"
                + "// @include https://example.org/*\n// ==/UserScript==\ndocument.title = 'x';");
        assertEquals("Hide footer", s.name);
        assertEquals("https://*.example.com/*\nhttps://example.org/*", s.match);
    }

    @Test public void scriptScopeHonorsHostBoundariesAndHeaderExclusions() {
        UserScripts.Script s = UserScripts.metadata("// ==UserScript==\r\n// @match *://*.example.org/Book/*\r\n"
                + "// @exclude-match *://*.example.org/Book/private/*\r\n// ==/UserScript==\r\n// @include *");
        assertTrue(s.applies("https://EXAMPLE.ORG:8080/Book/1?q=1#here"));
        assertTrue(s.applies("http://books.example.org/Book/2"));
        assertFalse(s.applies("https://badexample.org/Book/1"));
        assertFalse(s.applies("https://example.org@other.test/Book/1"));
        assertFalse(s.applies("https://example.org/Book/private/1"));
        assertFalse(s.applies("https://example.org/book/1"));
        assertFalse(UserScripts.matches("example.org", "https://badexample.org/path"));
        assertFalse(UserScripts.matches("*", "file:///local.html"));
    }
}
