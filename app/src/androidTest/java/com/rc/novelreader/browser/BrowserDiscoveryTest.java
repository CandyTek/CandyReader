package com.rc.novelreader.browser;

import static org.junit.Assert.*;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.content.Intent;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.webkit.WebView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

public class BrowserDiscoveryTest {
    private BrowserActivity browser;
    private MiniSite site;

    @Before public void setUp() throws Exception { site = new MiniSite(); }
    @After public void clean() {
        Ui.finish(browser);
        App.prefs().edit().remove("restore_tabs").remove("restore_cache").remove("restore_deferred").remove("launch_browser")
                .remove("tabs_json").remove("tabs_current").remove("browser_front").commit();
        for (Book book : Db.books(null, null)) Library.deleteBook(book.id);
        Db.clearHistory();
        site.close();
    }

    private void open(String path) {
        browser = Ui.launch(new Intent(App.I, BrowserActivity.class).putExtra(BrowserActivity.EXTRA_QUERY, site.url(path)));
    }

    private String js(String script) throws Exception {
        ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
        Ui.main(() -> browser.current().web.evaluateJavascript(script, v -> result.offer(v)));
        String value = result.poll(5, TimeUnit.SECONDS);
        assertNotNull(value);
        return value;
    }

    private void clickDialog(String id) {
        UiAutomation automation = SuiteRunner.I.getUiAutomation();
        AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        automation.setServiceInfo(info);
        long end = SystemClock.uptimeMillis() + 5000;
        do {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByViewId(id)) {
                    if (id.endsWith("/btnShelf") && !App.I.getString(R.string.add_to_shelf).contentEquals(
                            node.getText() == null ? "" : node.getText())) continue;
                    if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                }
            }
            Ui.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        fail("No clickable dialog item " + id);
    }

    private void tapPageCenter() {
        Ui.main(() -> {
            WebView w = browser.current().web;
            long down = SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent e = MotionEvent.obtain(down, down + action, action, w.getWidth() / 2f, w.getHeight() / 2f, 0);
                w.dispatchTouchEvent(e);
                e.recycle();
            }
        });
    }

    @Test public void freshDiscoverySheetPicksFromThePageAndKeepsTheUserChoices() throws Exception {
        open("/b/");
        assertTrue(Ui.waitFor(10000, () -> browser.current().sniffed != null));
        js("document.querySelector('h1').textContent='更新书名';document.querySelector('#list dd a').textContent='第一章 修订'");
        Ui.main(() -> browser.findViewById(R.id.fab).performClick());
        clickDialog("com.rc.novelreader:id/btnShelf");
        assertTrue(Ui.waitFor(5000, () -> browser.current().onShelf));
        Book book = Db.books("inShelf=1", "id").get(0);
        assertEquals("更新书名", book.title);
        assertEquals(1, Db.chapters(book.id).size());
        assertEquals(site.url("/b/1.html"), Db.chapters(book.id).get(0).url);
        // A full-screen fixed image matches the browser's click-hijacker filter.
        String insert = "var el=document.createElement('%s');el.style.cssText='position:fixed;left:35%%;top:35%%;width:30%%;height:30%%;z-index:10';%s;document.body.appendChild(el)";
        clickDialog("com.rc.novelreader:id/title");
        js(String.format(java.util.Locale.ROOT, insert, "span", "el.textContent='我选的书名'"));
        tapPageCenter();
        clickDialog("android:id/button1");
        assertTrue(Ui.waitFor(4000, () -> Db.book(book.id).title.equals("我选的书名")));
        clickDialog("com.rc.novelreader:id/cover");
        js(String.format(java.util.Locale.ROOT, insert, "img", "el.src='/covers/jacket.png'"));
        // Inserting an image only starts the request. The picker copies already decoded pixels.
        long deadline = SystemClock.uptimeMillis() + 4000;
        while (!"true".equals(js("el.complete && el.naturalWidth > 0"))) {
            if (SystemClock.uptimeMillis() >= deadline) fail("Cover did not load");
            Ui.sleep(50);
        }
        tapPageCenter();
        assertTrue(Ui.waitFor(4000, () -> Db.book(book.id).cover.equals(site.url("/covers/jacket.png"))));
        assertTrue(Ui.waitFor(4000, () -> com.rc.novelreader.shelf.Covers.inMemory(site.url("/covers/jacket.png"))));
        SuiteRunner.I.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        Ui.main(() -> browser.findViewById(R.id.fab).performLongClick());
        assertEquals(View.GONE, (int) Ui.get(() -> browser.findViewById(R.id.fab).getVisibility()));
        Ui.main(() -> browser.current().reload());
        assertTrue(Ui.waitFor(10000, () -> browser.findViewById(R.id.fab).getVisibility() == View.VISIBLE && browser.current().onShelf));
        assertEquals("我选的书名", Db.book(book.id).title);
        assertEquals(site.url("/covers/jacket.png"), Db.book(book.id).cover);
        assertTrue(com.rc.novelreader.shelf.Covers.inMemory(site.url("/covers/jacket.png")));
        assertEquals(1, site.hits("/covers/jacket.png"));
    }

    @Test public void homeBackPreservesForwardChainUntilNewNavigation() {
        open("/links/");
        assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title) && !browser.current().busy()));
        Ui.main(() -> browser.current().load(site.url("/cacheable/")));
        assertTrue(Ui.waitFor(8000, () -> "Saved locally".equals(browser.current().title) && !browser.current().busy()));
        Ui.main(() -> browser.findViewById(R.id.btnBack).performClick());
        assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title) && !browser.current().busy()));
        Ui.main(() -> browser.findViewById(R.id.btnBack).performClick());
        assertTrue(Ui.get(() -> browser.current().isHome() && browser.findViewById(R.id.btnForward).getAlpha() == 1f));
        Ui.main(() -> browser.findViewById(R.id.btnForward).performClick());
        assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title) && browser.current().canGoForward()));
        Ui.main(() -> browser.findViewById(R.id.btnForward).performClick());
        assertTrue(Ui.waitFor(8000, () -> "Saved locally".equals(browser.current().title) && !browser.current().busy()));
        Ui.main(() -> browser.findViewById(R.id.btnHome).performClick());
        assertFalse(Ui.get(() -> browser.current().canGoForward()));
    }

    @Test public void everyRestoredTabWaitsForItsOwnRefresh() {
        open("/cacheable/");
        assertTrue(Ui.waitFor(8000, () -> "Saved locally".equals(browser.current().title) && !browser.current().busy()));
        Ui.main(() -> browser.openTab(site.url("/b/"), null, false, true));
        Ui.finish(browser);
        site.resetHits();
        App.prefs().edit().putBoolean("restore_tabs", true).putBoolean("restore_deferred", true).commit();
        browser = Ui.launch(BrowserActivity.class);
        Tab first = Ui.get(browser::current);
        Tab second = Ui.get(() -> browser.tabs.get(browser.tabs.size() - 1));
        Ui.main(() -> browser.switchTo(second));
        assertTrue(Ui.get(() -> first != second && second.deferred && second.web == null && first.web == null));
        assertEquals(0, site.hits("/b/"));
        Ui.main(() -> browser.findViewById(R.id.btnReload).performClick());
        assertTrue(Ui.waitFor(8000, () -> site.hits("/b/") == 1 && !second.busy()));
        Ui.main(() -> browser.switchTo(first));
        assertTrue(Ui.get(() -> first.deferred && first.web == null && !second.deferred));
        assertEquals(0, site.hits("/cacheable/"));
        Ui.main(() -> browser.findViewById(R.id.loadRestored).performClick());
        assertTrue(Ui.waitFor(8000, () -> site.hits("/cacheable/") == 1 && !first.busy()));
        assertEquals(android.webkit.WebSettings.LOAD_DEFAULT, (int) Ui.get(() -> first.web.getSettings().getCacheMode()));
    }

    @Test public void cacheHitTakesPriorityOverPreview() throws Exception {
        open("/cacheable/");
        assertTrue(Ui.waitFor(10000, () -> "Saved locally".equals(browser.current().title) && !browser.current().busy()));
        Ui.finish(browser);
        site.resetHits();
        App.prefs().edit().putBoolean("restore_tabs", true).putBoolean("restore_cache", true)
                .putBoolean("restore_deferred", true).commit();
        browser = Ui.launch(BrowserActivity.class);
        assertTrue(Ui.waitFor(8000, () -> browser.current().web != null && !browser.current().busy()
                && "Saved locally".equals(browser.current().title)));
        assertNull(Ui.get(() -> browser.findViewById(R.id.loadRestored)));
        assertEquals(site.url("/cacheable/"), Ui.get(() -> browser.current().address()));
        // An uncached subresource must not cover the cached document with a preview.
        js("var i=new Image();i.onerror=function(){document.title='Missing image'};i.src='/no-store/'");
        assertTrue(Ui.waitFor(5000, () -> "Missing image".equals(browser.current().title)));
        assertFalse(Ui.get(() -> browser.current().deferred));
        assertEquals(0, site.totalHits());
        Ui.main(() -> browser.current().load(site.url("/b/")));
        assertTrue(Ui.waitFor(6000, () -> site.hits("/b/") == 1));
    }

    @Test public void cacheMissShowsLastScreenshotUntilOneTapLoadsOnline() {
        open("/no-store/");
        assertTrue(Ui.waitFor(8000, () -> "Online only".equals(browser.current().title) && !browser.current().busy()));
        Ui.finish(browser);
        site.resetHits();
        App.prefs().edit().putBoolean("restore_tabs", true).putBoolean("restore_cache", true)
                .putBoolean("restore_deferred", true).commit();
        browser = Ui.launch(BrowserActivity.class);
        assertTrue(Ui.waitFor(8000, () -> {
            android.widget.ImageView picture = browser.findViewById(R.id.restoredPreview);
            return picture != null && picture.isShown() && picture.getDrawable() != null;
        }));
        Tab tab = Ui.get(browser::current);
        assertTrue(Ui.get(() -> tab.deferred && tab.web == null && !tab.busy()));
        assertEquals(site.url("/no-store/"), Ui.get(tab::address));
        assertEquals("Online only", Ui.get(() -> tab.title));
        assertEquals(0, site.totalHits());
        Ui.main(() -> browser.findViewById(R.id.loadRestored).performClick());
        assertTrue(Ui.waitFor(8000, () -> !tab.deferred && !tab.busy() && "Online only".equals(tab.title)));
        assertEquals(1, site.hits("/no-store/"));
        assertNull(Ui.get(() -> browser.findViewById(R.id.loadRestored)));
    }

    @Test public void restoreOffStartsWithOneHomeEvenWithOldSessionFlags() throws Exception {
        saveSession("/links/", "/b/");
        App.prefs().edit().putBoolean("restore_tabs", false).putBoolean("browser_front", true)
                .putBoolean("restore_cache", true).putBoolean("restore_deferred", true).commit();
        browser = Ui.launch(BrowserActivity.class);
        assertTrue(Ui.get(() -> browser.tabs.size() == 1 && browser.current().isHome() && browser.current().web == null));
        assertEquals(0, site.totalHits());
    }

    @Test public void plainRestoreLoadsOnlyTheSelectedTab() throws Exception {
        saveSession("/links/", "/b/");
        App.prefs().edit().putBoolean("restore_tabs", true).commit();
        browser = Ui.launch(BrowserActivity.class);
        assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title)));
        assertEquals(1, site.hits("/links/"));
        assertEquals(0, site.hits("/b/"));
        assertTrue(Ui.get(() -> browser.tabs.size() == 2 && browser.tabs.get(1).web == null));
    }

    @Test public void addressSourcesCanBeDisabledIndependently() {
        String b = site.url("/needle/bookmark"), h = site.url("/needle/history");
        Db.addBookmark(b, "needle");
        Db.addHistory(h, "needle");
        try {
            browser = Ui.launch(BrowserActivity.class);
            android.widget.EditText address = browser.findViewById(R.id.url);
            android.widget.ListView suggestions = browser.findViewById(R.id.suggest);
            int prefix = 2;
            for (boolean bookmarks : new boolean[]{false,true}) for (boolean history : new boolean[]{false,true}) {
                App.prefs().edit().putBoolean("suggest_bookmarks", bookmarks).putBoolean("suggest_history", history).commit();
                String query = "needle".substring(0, prefix++);
                Ui.main(() -> {
                    address.requestFocus();
                    address.setText(query);
                });
                assertTrue(Ui.waitFor(4000, () -> {
                    boolean foundQuery = false, foundBookmark = false, foundHistory = false;
                    for (int i = 0; i < suggestions.getCount(); i++) {
                        String[] row = (String[]) suggestions.getItemAtPosition(i);
                        foundQuery |= row[0].equals("q") && row[2].equals(query);
                        foundBookmark |= row[0].equals("b") && row[2].equals(b);
                        foundHistory |= row[0].equals("h") && row[2].equals(h);
                    }
                    return foundQuery && foundBookmark == bookmarks && foundHistory == history;
                }));
            }
        } finally {
            App.prefs().edit().remove("suggest_bookmarks").remove("suggest_history").commit();
            Db.removeBookmark(b);
        }
    }

    @Test public void profileReviewOpensFromToolsWithoutFetchingTheMarkedChapter() throws Exception {
        String chapter = site.url("/b/1.html"), profile = site.url("/b/");
        App.prefs().edit().putString("tools_order", "site_test_bind_profile,site_test_lists").commit();
        try {
            SiteTests.mark(chapter, SiteTests.FAIL);
            open("/b/");
            assertTrue(Ui.waitFor(8000, () -> profile.equals(browser.current().url) && browser.current().sniffed != null));
            js("document.querySelector('h1').textContent='《新书名》'");
            Ui.main(() -> browser.findViewById(R.id.btnMenu).performClick());
            Ui.tapText(browser.getString(R.string.site_test_bind_profile));
            AccessibilityNodeInfo review = waitForReview("#info h1");
            for (String text : new String[]{"新书名", "青山客", "开始阅读", "少年自山中来",
                    browser.getString(R.string.site_test_no_match)}) {
                assertFalse(text, review.findAccessibilityNodeInfosByText(text).isEmpty());
            }
            // The chapter address is also in the header. Check the separate button target.
            boolean foundTarget = false;
            for (AccessibilityNodeInfo item : review.findAccessibilityNodeInfosByText(chapter)) {
                if (chapter.contentEquals(item.getText())) foundTarget = true;
            }
            assertTrue(foundTarget);
            for (int label : new int[]{R.string.site_test_author, R.string.site_test_start}) {
                assertTrue(review.findAccessibilityNodeInfosByText(browser.getString(label)).get(0)
                        .performAction(AccessibilityNodeInfo.ACTION_CLICK));
            }
            Ui.tapText(browser.getString(R.string.save));
            assertTrue(Ui.waitFor(3000, browser::hasWindowFocus));
            SiteTests.Entry saved = SiteTests.entry(chapter);
            assertEquals(profile, saved.profile);
            assertEquals(java.util.EnumSet.of(SiteTests.Check.AUTHOR, SiteTests.Check.START), saved.checks);
            Ui.main(() -> browser.findViewById(R.id.btnMenu).performClick());
            Ui.tapText(browser.getString(R.string.site_test_lists));
            Ui.tapText(browser.getString(R.string.site_test_results, 2, 5));
            Ui.tapText(browser.getString(R.string.site_test_unbind));
            assertTrue(Ui.waitFor(2000, () -> SiteTests.entry(chapter).profile == null));
            assertEquals(SiteTests.FAIL, SiteTests.state(chapter));
            assertEquals(0, site.hits("/b/1.html"));
            assertEquals(1, site.hits("/b/"));
            Ui.tapText(browser.getString(android.R.string.ok));
        } finally {
            SiteTests.mark(chapter, SiteTests.NONE);
            App.prefs().edit().remove("tools_order").commit();
        }
    }

    private static AccessibilityNodeInfo waitForReview(String selector) {
        UiAutomation ui = SuiteRunner.I.getUiAutomation();
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null && !root.findAccessibilityNodeInfosByText(selector).isEmpty()) return root;
            Ui.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Missing profile preview " + selector);
    }

    @Test public void shelfReturnReleasesTheCardAndPreservesTheLivePage() {
        open("/links/");
        Tab tab = Ui.get(browser::current);
        assertTrue(Ui.waitFor(8000, () -> "Links".equals(tab.title) && !tab.busy()));
        WebView page = Ui.get(() -> tab.web);
        android.app.Instrumentation.ActivityMonitor monitor = SuiteRunner.I.addMonitor(
                com.rc.novelreader.shelf.ShelfActivity.class.getName(), null, false);
        android.app.Activity shelf = null;
        try {
            Ui.main(() -> browser.findViewById(R.id.btnShelf).performClick());
            shelf = SuiteRunner.I.waitForMonitorWithTimeout(monitor, 6000);
            assertNotNull(shelf);
            android.view.ViewGroup content = shelf.findViewById(android.R.id.content);
            assertTrue(Ui.waitFor(5000, () -> content.hasWindowFocus() && content.getChildCount() == 1));
            assertNull(Ui.get(BrowserActivity::takeShelfCard));
            Ui.main(() -> content.findViewById(R.id.btnBrowser).performClick());
            android.view.ViewGroup browserContent = browser.findViewById(android.R.id.content);
            assertTrue(Ui.waitFor(5000, () -> browser.hasWindowFocus() && browserContent.getChildAt(0).getTranslationX() == 0));
            assertSame(tab, Ui.get(browser::current));
            assertSame(page, Ui.get(() -> tab.web));
            assertEquals(1, site.hits("/links/"));
        } finally {
            SuiteRunner.I.removeMonitor(monitor);
            Ui.finish(shelf);
        }
    }

    @Test public void launcherCanOpenBrowserAndLastHomeBackOptionOpensShelf() {
        App.prefs().edit().putBoolean("launch_browser", true).remove("last_tab_to_shelf").remove("tabs_json").commit();
        android.app.Instrumentation.ActivityMonitor monitor = SuiteRunner.I.addMonitor(BrowserActivity.class.getName(), null, false);
        com.rc.novelreader.shelf.ShelfActivity shelf = null;
        try {
            shelf = Ui.launch(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClass(App.I, com.rc.novelreader.shelf.ShelfActivity.class));
            browser = (BrowserActivity) SuiteRunner.I.waitForMonitorWithTimeout(monitor, 6000);
            assertNotNull(browser);
            assertTrue(Ui.waitFor(5000, browser::hasWindowFocus));
            Ui.main(() -> browser.findViewById(R.id.btnHome).performClick());
            Ui.main(browser::onBackPressed);
            final android.app.Activity shelfScreen = shelf;
            assertTrue(Ui.get(browser::hasWindowFocus));
            assertEquals(1, (int) Ui.get(() -> browser.tabs.size()));
            App.prefs().edit().putBoolean("last_tab_to_shelf", true).commit();
            Ui.main(browser::onBackPressed);
            assertTrue(Ui.waitFor(5000, shelfScreen::hasWindowFocus));
            assertFalse(browser.isFinishing());
        } finally {
            App.prefs().edit().remove("last_tab_to_shelf").commit();
            SuiteRunner.I.removeMonitor(monitor);
            Ui.finish(shelf);
        }
    }

    private void saveSession(String... paths) throws Exception {
        org.json.JSONArray tabs = new org.json.JSONArray();
        for (String path : paths) tabs.put(new org.json.JSONObject().put("u", site.url(path)));
        App.prefs().edit().putString("tabs_json", tabs.toString()).putInt("tabs_current", 0).commit();
    }

    private void restoreCachedTabs(String... paths) throws Exception {
        saveSession(paths);
        App.prefs().edit().putBoolean("restore_tabs", true).putBoolean("restore_cache", true).commit();
        browser = Ui.launch(BrowserActivity.class);
        assertTrue(Ui.waitFor(8000, () -> browser.current().deferred
                || (browser.current().web != null && !browser.current().busy())));
    }

    @Test public void switchingToRestoredBackgroundTabAlsoUsesCacheOnly() throws Exception {
        restoreCachedTabs("/links/", "/cacheable/?background");
        Tab second = Ui.get(() -> browser.tabs.get(1));
        assertNull(Ui.get(() -> second.web));
        Ui.main(() -> browser.switchTo(second));
        assertTrue(Ui.waitFor(8000, () -> second.deferred && second.web == null));
        assertEquals(0, site.hits("/cacheable/"));
        Ui.main(() -> browser.findViewById(R.id.btnReload).performClick());
        assertTrue(Ui.waitFor(8000, () -> site.hits("/cacheable/") == 1 && "Saved locally".equals(second.title)));
    }

    @Test public void cacheOnlySurvivesWebViewEviction() throws Exception {
        open("/cacheable/?sleeping");
        assertTrue(Ui.waitFor(8000, () -> "Saved locally".equals(browser.current().title) && !browser.current().busy()));
        Ui.finish(browser);
        site.resetHits();
        restoreCachedTabs("/cacheable/?sleeping");
        Tab first = Ui.get(browser::current);
        assertNotNull(Ui.get(() -> first.web));
        assertEquals(0, site.hits("/cacheable/"));
        Ui.main(() -> {
            browser.openTab(null, null, false, false);
            first.sleep();
            browser.switchTo(first);
        });
        assertTrue(Ui.waitFor(8000, () -> first.web != null && !first.busy()));
        assertEquals(0, site.hits("/cacheable/"));
    }

    @Test public void openingLinkInAnotherTabKeepsRestoredPageOffline() throws Exception {
        open("/cacheable/");
        assertTrue(Ui.waitFor(8000, () -> "Saved locally".equals(browser.current().title) && !browser.current().busy()));
        Ui.finish(browser);
        site.resetHits();
        restoreCachedTabs("/cacheable/");
        Tab source = Ui.get(browser::current);
        assertEquals("Saved locally", Ui.get(() -> source.title));
        assertEquals(0, site.hits("/cacheable/"));
        js("document.body.innerHTML='<a href=/links/ style=display:block;height:95vh>Open</a>'");
        App.prefs().edit().putBoolean("links_new_tab", true).commit();
        try {
            BrowserScreenTest.tapLink(source, .3f);
            assertTrue(Ui.waitFor(8000, () -> browser.current() != source && site.hits("/links/") == 1));
            assertEquals(android.webkit.WebSettings.LOAD_CACHE_ONLY, (int) Ui.get(() -> source.web.getSettings().getCacheMode()));
        } finally {
            App.prefs().edit().remove("links_new_tab").commit();
        }
        Ui.main(() -> browser.switchTo(source));
        BrowserScreenTest.tapLink(source, .3f);
        assertTrue(Ui.waitFor(8000, () -> "Links".equals(source.title)));
    }

    @Test public void automaticCacheRestoreDoesNotFetchOnMissAndAllowsExplicitReload() throws Exception {
        restoreCachedTabs("/cacheable/?cold");
        assertTrue(Ui.get(() -> browser.current().deferred && browser.findViewById(R.id.loadRestored).isShown()));
        assertEquals(0, site.hits("/cacheable/"));
        Ui.main(() -> browser.findViewById(R.id.btnReload).performClick());
        assertTrue(Ui.waitFor(8000, () -> site.hits("/cacheable/") == 1 && "Saved locally".equals(browser.current().title)));
    }
}
