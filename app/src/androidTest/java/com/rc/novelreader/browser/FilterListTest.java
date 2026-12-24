package com.rc.novelreader.browser;

import android.content.Intent;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.rc.novelreader.App;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;

import org.junit.Test;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class FilterListTest {
    @Test public void proceduralFiltersKeepReadingLinksOnOlderWebViews() throws Exception {
        String filter = RuleStore.readAsset(App.I, "adblock/cosmetics.js");
        try (MiniSite site = new MiniSite()) {
            BrowserActivity browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/links/")));
            try {
                assertTrue(Ui.waitFor(10000, () -> "Links".equals(browser.current().title) && !browser.current().busy()));
                String fixture = "document.body.innerHTML='<div><a href=\"/portal/\">Ad</a><a href=\"/b/2.html\">Next chapter</a></div>';"
                        + filter + "({css:'',actions:[{selector:[{type:'css-selector',arg:'div a'},"
                        + "{type:'has-text',arg:'Ad'}]}]});"
                        + "document.links.length===2 && document.links[0].style.display==='none'"
                        + " && document.links[1].style.display!=='none'";
                ArrayBlockingQueue<String> answer = new ArrayBlockingQueue<>(1);
                Ui.main(() -> browser.current().web.evaluateJavascript(fixture, answer::offer));
                assertEquals("true", answer.poll(5, TimeUnit.SECONDS));
                assertEquals(1, site.hits("/links/"));
                assertEquals(0, site.hits("/b/2.html"));
            } finally {
                Ui.finish(browser);
                Db.clearHistory();
            }
        }
    }

    @Test(timeout = 90000) public void pickBannerAndAdjustItsScopeWithoutReloading() throws Exception {
        AdFilterLists.awaitReady();
        String previous = AdFilterLists.custom();
        try (MiniSite site = new MiniSite()) {
            BrowserActivity browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/links/")));
            try {
                assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title)));
                // Old WebViews draw the highlight but cannot enumerate animations. Inspect its outline there.
                String fixture = "function picked(selector){var e=document.querySelector(selector);"
                        + "return e.getAnimations?e.getAnimations().length===1:getComputedStyle(e).outlineStyle==='solid'}"
                        + "document.body.innerHTML='<div id=pickerFixture><a href=/portal/>Picker banner</a></div>"
                        + "<p id=keep>Other content</p>';true";
                assertTrue(visibleResult(browser, fixture));
                Ui.main(browser::pickAdElement);
                tapBanner(browser);
                tapButton(browser, com.rc.novelreader.R.string.pick_larger);
                assertTrue(visibleResult(browser, "picked('#pickerFixture')"));
                tapButton(browser, com.rc.novelreader.R.string.pick_next);
                assertTrue(visibleResult(browser, "picked('#keep')"));
                tapButton(browser, com.rc.novelreader.R.string.pick_previous);
                assertTrue(visibleResult(browser, "picked('#pickerFixture')"));
                tapButton(browser, com.rc.novelreader.R.string.pick_smaller);
                assertTrue(visibleResult(browser, "picked('#pickerFixture a')"));
                assertTrue(visibleResult(browser, "document.querySelector('a').style.setProperty('display','flex','important');true"));
                tapButton(browser, com.rc.novelreader.R.string.pick_hide);
                assertTrue(visibleResult(browser, "document.querySelector('a').getClientRects().length===0"));
                assertEquals(previous, AdFilterLists.custom());
                tapButton(browser, com.rc.novelreader.R.string.pick_undo);
                String restored = "document.querySelector('a').style.display==='flex' && "
                        + "document.querySelector('a').style.getPropertyPriority('display')==='important'";
                assertTrue(visibleResult(browser, restored + " && picked('a')"));
                tapButton(browser, com.rc.novelreader.R.string.pick_hide);
                tapButton(browser, com.rc.novelreader.R.string.pick_larger);
                assertTrue(visibleResult(browser, restored + " && picked('#pickerFixture')"));
                tapButton(browser, com.rc.novelreader.R.string.pick_hide);
                assertTrue(visibleResult(browser, "document.getElementById('pickerFixture').style.display==='none'"));
                Ui.main(browser::onBackPressed);
                assertEquals(previous, AdFilterLists.custom());
                assertTrue(visibleResult(browser, "(document.getAnimations?document.getAnimations().length===0:"
                        + "!picked('a')&&!picked('#pickerFixture')&&!picked('#keep'))"
                        + " && document.getElementById('pickerFixture').style.display===''"));
                Ui.main(browser::pickAdElement);
                tapBanner(browser);
                tapButton(browser, com.rc.novelreader.R.string.pick_hide);
                assertTrue(visibleResult(browser, "document.querySelector('a').getClientRects().length===0"));
                tapButton(browser, com.rc.novelreader.R.string.cancel);
                assertTrue(visibleResult(browser, restored + " && !window.__candyElementPicker"));
                assertEquals(previous, AdFilterLists.custom());

                // A site can shadow the animation API. Selection must still work through
                // a boxless layout wrapper and a link with a duplicate class.
                assertTrue(visibleResult(browser, "document.getElementById('pickerFixture').innerHTML="
                        + "'<span style=\"display:contents\"><a href=/portal/>Banner</a><a>Keep</a></span>';"
                        + "Element.prototype.animate=undefined;true"));
                Ui.main(browser::pickAdElement);
                tapBanner(browser);
                assertTrue(visibleResult(browser, "document.querySelector('a').style.outlineStyle==='solid'"));
                tapButton(browser, com.rc.novelreader.R.string.pick_larger);
                // Without display:contents support, the span has its own box and is a separate stop.
                ArrayBlockingQueue<String> boxed = new ArrayBlockingQueue<>(1);
                Ui.main(() -> browser.current().web.evaluateJavascript(
                        "document.querySelector('#pickerFixture span').getClientRects().length>0", boxed::offer));
                if ("true".equals(boxed.poll(2, TimeUnit.SECONDS))) {
                    assertTrue(visibleResult(browser, "document.querySelector('#pickerFixture span').style.outlineStyle==='solid'"));
                    tapButton(browser, com.rc.novelreader.R.string.pick_larger);
                }
                assertTrue(visibleResult(browser, "document.getElementById('pickerFixture').style.outlineStyle==='solid'"));
                tapButton(browser, com.rc.novelreader.R.string.pick_hide);
                tapButton(browser, com.rc.novelreader.R.string.ok);
                assertTrue(visibleResult(browser, "!window.__candyElementPicker && getComputedStyle(document.getElementById('pickerFixture')).display==='none'"
                        + " && getComputedStyle(document.getElementById('keep')).display!=='none'"));
                assertEquals(1, site.hits("/links/"));
                assertEquals(0, site.hits("/portal/"));
                assertTrue(AdFilterLists.custom().contains("127.0.0.1###pickerFixture"));
                assertFalse(new org.json.JSONObject(FilterEngine.pageRules("https://other.invalid/"))
                        .getString("css").contains("#pickerFixture{"));
            } finally {
                Ui.finish(browser);
                AdFilterLists.setCustom(previous);
                Db.clearHistory();
            }
        }
    }

    @Test(timeout = 120000)
    public void manualMarksWorkWithAutomaticHidingOff() throws Exception {
        AdFilterLists.awaitReady();
        String previous = AdFilterLists.custom();
        boolean automatic = App.prefs().getBoolean("cosmetic", true);
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("cosmetic", false).apply();
            AdBlocker.reload();
            AdFilterLists.setCustom("###here\nother.invalid##a");
            BrowserActivity browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/links/")));
            try {
                assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title)));
                Ui.main(browser::pickAdElement);
                tapBanner(browser);
                tapButton(browser, com.rc.novelreader.R.string.pick_hide);
                tapButton(browser, com.rc.novelreader.R.string.ok);
                String onlyMarked = "!window.__candyElementPicker && document.querySelectorAll('a').length===3 && "
                        + "getComputedStyle(document.querySelector('a')).display==='none' && "
                        + "getComputedStyle(document.querySelectorAll('a')[1]).display!=='none' && "
                        + "getComputedStyle(document.getElementById('here')).display!=='none'";
                assertTrue(visibleResult(browser, onlyMarked));
                assertEquals(1, site.hits("/links/"));
                assertEquals(0, site.hits("/redir"));
                AdFilterLists.init();
                Ui.main(() -> browser.current().reload());
                assertTrue(Ui.waitFor(8000, () -> site.hits("/links/") == 2 && !browser.current().busy()));
                assertTrue(visibleResult(browser, onlyMarked));
                AdFilterLists.setCustom("###here");
                Ui.main(() -> browser.current().injectFilters());
                assertTrue(visibleResult(browser, "getComputedStyle(document.querySelector('a')).display!=='none'"));
                assertFalse(App.prefs().getBoolean("cosmetic", true));
            } finally {
                Ui.finish(browser);
                Db.clearHistory();
            }
        } finally {
            App.prefs().edit().putBoolean("cosmetic", automatic).apply();
            AdBlocker.reload();
            AdFilterLists.setCustom(previous);
        }
    }

    @Test(timeout = 120000)
    public void subscriptionFiltersRealRequestsAndDynamicElements() throws Exception {
        AdFilterLists.awaitReady();
        if (!BuildConfig.ADBLOCK) {
            liteSubscriptionAndSameSiteAds();
            return;
        }
        assertTrue("Bundled EasyList compiles offline", AdFilterLists.counts().get(AdFilterLists.EASYLIST) > 50000);
        try (MiniSite site = new MiniSite()) {
            String list = site.url("/filters.txt");
            assertTrue(AdFilterLists.update(list) >= 5);
            BrowserActivity browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/filter-demo/")));
            try {
                assertTrue(Ui.waitFor(12000, () -> site.hits("/candy-filter-allowed.js") == 1));
                assertEquals(0, site.hits("/candy-filter-blocked.js"));
                assertTrue(visibleResult(browser,
                        "window.fixtureLoaded && window.candyFiltered === true && getComputedStyle(document.querySelector('.candy-hidden')).display==='none'"
                        + " && getComputedStyle(document.querySelector('.candy-visible')).display!=='none'"));
                Ui.main(() -> browser.current().web.evaluateJavascript("var p=document.createElement('p');"
                        + "p.id='later';p.className='candy-hidden';document.body.appendChild(p);", null));
                assertTrue(visibleResult(browser, "getComputedStyle(document.getElementById('later')).display==='none'"));
                try {
                    AdFilterLists.update(site.url("/portal/"));
                    fail("HTML accepted as a subscription");
                } catch (IOException expected) {
                    assertTrue(AdFilterLists.counts().containsKey(list));
                }
                assertEquals(0, site.hits("/candy-replace.js"));
                assertTrue(FilterEngine.match(site.url("/candy-replace.js"), site.url("/"), "script", "GET")
                        .startsWith("data:application/javascript;base64,"));
                assertEquals("allow", FilterEngine.match(site.url("/candy-replace.js"), "https://exempt.invalid/", "script", "GET"));
                assertEquals("block", FilterEngine.match(site.url("/popup-fixture"), site.url("/"), "popup", "GET"));
                assertNull(FilterEngine.match(site.url("/popup-fixture"), site.url("/"), "document", "GET"));
                assertEquals("block", FilterEngine.match(site.url("/candy-filter-blocked.js"), site.url("/"), "script", "GET"));
                assertNull(FilterEngine.match(site.url("/candy-filter-blocked.js"), site.url("/"), "image", "GET"));
                AdBlocker.setSiteOff("127.0.0.1", true);
                Ui.main(() -> browser.current().reload());
                assertTrue(Ui.waitFor(12000, () -> site.hits("/candy-filter-blocked.js") == 1));
                assertTrue(visibleResult(browser, "getComputedStyle(document.querySelector('.candy-hidden')).display!=='none'"));
                assertEquals(1, site.hits("/filters.txt"));
            } finally {
                Ui.finish(browser);
                Db.clearHistory();
                AdBlocker.setSiteOff("127.0.0.1", false);
                AdFilterLists.remove(list);
            }
            assertNull(FilterEngine.match(site.url("/candy-filter-blocked.js"), site.url("/"), "script", "GET"));
        }
    }

    private void liteSubscriptionAndSameSiteAds() throws Exception {
        assertFalse(AdFilterLists.counts().containsKey(AdFilterLists.EASYLIST));
        assertTrue(AdFilterLists.totalCount() > 100);
        try (MiniSite site = new MiniSite()) {
            String list = site.url("/hosts.txt");
            assertEquals(5, AdFilterLists.update(list));
            BrowserActivity browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/lite-demo/")));
            try {
                assertTrue(visibleResult(browser, "window.fixtureLoaded && !window.bannerLoaded"
                        + " && getComputedStyle(document.querySelector('.ad-banner')).display==='none'"
                        + " && getComputedStyle(document.querySelector('.candy-hidden')).display==='none'"
                        + " && getComputedStyle(document.querySelector('.candy-visible')).display!=='none'"));
                assertEquals(0, site.hits("/ads/banner.js"));
                assertEquals(1, site.hits("/candy-filter-allowed.js"));
                assertTrue(visibleResult(browser, "var p=document.createElement('div');p.id='hijack';"
                        + "p.style.cssText='position:fixed;top:0;bottom:0;left:0;right:0;opacity:.01;z-index:9000';"
                        + "var dialog=p.cloneNode();dialog.id='login';dialog.setAttribute('role','dialog');"
                        + "document.body.appendChild(dialog);document.body.appendChild(p);true"));
                assertTrue(visibleResult(browser, "getComputedStyle(document.querySelector('#hijack')).display==='none'"));
                assertTrue(visibleResult(browser, "getComputedStyle(document.querySelector('#login')).display!=='none'"));
                App.prefs().edit().putBoolean("adblock", false).apply();
                AdBlocker.reload();
                Ui.main(() -> browser.current().injectFilters());
                assertTrue(visibleResult(browser, "!window.__nsStop && getComputedStyle(document.querySelector('#hijack')).display!=='none'"
                        + " && getComputedStyle(document.querySelector('.ad-banner')).display!=='none'"));
                assertEquals(1, site.hits("/lite-demo/"));
                App.prefs().edit().putBoolean("adblock", true).apply();
                AdBlocker.reload();
                Ui.main(() -> browser.current().injectFilters());
                assertTrue(visibleResult(browser, "getComputedStyle(document.querySelector('#hijack')).display==='none'"));
                try {
                    AdFilterLists.update(site.url("/portal/"));
                    fail("HTML accepted as a subscription");
                } catch (IOException expected) {
                    assertTrue(AdFilterLists.counts().containsKey(list));
                }
                String ad = "https://cdn.track.fiction.invalid/tag";
                assertTrue(AdBlocker.shouldBlockNavigation(ad, site.url("/"), true, false));
                assertFalse(AdBlocker.shouldBlockNavigation("https://safe.track.fiction.invalid/", site.url("/"), true, false));
                AdBlocker.setSiteOff("127.0.0.1", true);
                assertFalse(AdBlocker.shouldBlockNavigation(ad, site.url("/"), true, false));
                Ui.main(() -> browser.current().reload());
                assertTrue(Ui.waitFor(10000, () -> site.hits("/ads/banner.js") == 1));
                assertTrue(visibleResult(browser, "window.bannerLoaded && getComputedStyle(document.querySelector('.ad-banner')).display!=='none'"));
                assertEquals(1, site.hits("/hosts.txt"));
            } finally {
                Ui.finish(browser);
                Db.clearHistory();
                AdBlocker.setSiteOff("127.0.0.1", false);
                App.prefs().edit().putBoolean("adblock", true).apply();
                AdBlocker.reload();
                AdFilterLists.remove(list);
            }
            assertNull(FilterEngine.match("https://track.fiction.invalid/tag", site.url("/"), "image", "GET"));
        }
    }

    @Test(timeout = 90000)
    public void customFiltersSurviveReloadAndRetainTheirScope() throws Exception {
        AdFilterLists.awaitReady();
        String previous = AdFilterLists.custom();
        String url = "https://media.fiction.invalid/v/banner.js";
        String other = "https://story.example/";
        try {
            String network = BuildConfig.ADBLOCK ? "||media.fiction.invalid/v/$script,third-party,domain=story.example\n"
                    + "@@||media.fiction.invalid/v/allowed.js$script\n"
                    + "||retired.invalid^\n||retired.invalid^$badfilter\n"
                    : "||media.fiction.invalid^$third-party\n@@||allowed.media.fiction.invalid^\n"
                    + "||retired.invalid^$script,domain=story.example\n";
            AdFilterLists.setCustom(network
                    + "##.fiction-sponsor\nstory.example#@#.fiction-sponsor");
            AdFilterLists.init();
            assertTrue(AdFilterLists.custom().startsWith(network));
            assertEquals("block", FilterEngine.match(url, other, "script", "GET"));
            if (BuildConfig.ADBLOCK) assertNull(FilterEngine.match(url, "https://unrelated.test/", "script", "GET"));
            assertNull(FilterEngine.match(url, "https://media.fiction.invalid/", "script", "GET"));
            String exempt = BuildConfig.ADBLOCK ? "https://media.fiction.invalid/v/allowed.js" : "https://allowed.media.fiction.invalid/v/";
            assertEquals("allow", FilterEngine.match(exempt, other, "script", "GET"));
            assertNull(FilterEngine.match("https://retired.invalid/", other, "script", "GET"));
            assertTrue(new org.json.JSONObject(FilterEngine.pageRules("https://unrelated.test/")).getString("css")
                    .contains(".fiction-sponsor{"));
            assertFalse(new org.json.JSONObject(FilterEngine.pageRules(other)).getString("css").contains(".fiction-sponsor{"));
        } finally {
            AdFilterLists.setCustom(previous);
        }
    }

    private void tapBanner(BrowserActivity browser) {
        Ui.main(() -> {
            View web = browser.current().web;
            long time = SystemClock.uptimeMillis();
            // The /links/ fixture gives its first link the top quarter of the viewport.
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent event = MotionEvent.obtain(time, time, action, web.getWidth() / 2f, web.getHeight() / 8f, 0);
                web.dispatchTouchEvent(event);
                event.recycle();
            }
        });
    }

    private void tapButton(BrowserActivity browser, int label) {
        assertTrue(browser.getString(label), Ui.waitFor(4000, () -> {
            java.util.ArrayList<View> views = new java.util.ArrayList<>();
            browser.getWindow().getDecorView().findViewsWithText(views, browser.getString(label),
                    View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            for (View view : views) if (view instanceof android.widget.Button && view.isShown() && view.isEnabled())
                return view.performClick();
            return false;
        }));
    }

    private boolean visibleResult(BrowserActivity browser, String expression) throws Exception {
        long end = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < end) {
            ArrayBlockingQueue<String> answer = new ArrayBlockingQueue<>(1);
            Ui.main(() -> browser.current().web.evaluateJavascript(expression, answer::offer));
            if ("true".equals(answer.poll(2, TimeUnit.SECONDS))) return true;
            Ui.sleep(100);
        }
        ArrayBlockingQueue<String> diagnostic = new ArrayBlockingQueue<>(1);
        Ui.main(() -> browser.current().web.evaluateJavascript("JSON.stringify([location.href,window.fixtureLoaded,"
                + "window.__candyFilterVersion,window.candyFiltered,document.adoptedStyleSheets&&document.adoptedStyleSheets.length,"
                + "getComputedStyle(document.querySelector('.candy-hidden')).display,"
                + "getComputedStyle(document.querySelector('.candy-visible')).display])", diagnostic::offer));
        throw new AssertionError(expression + " " + diagnostic.poll(2, TimeUnit.SECONDS));
    }
}
