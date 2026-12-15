package com.rc.novelreader.browser;

import static com.rc.novelreader.browser.BrowserScreenTest.tapLink;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Intent;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.rc.novelreader.App;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Test;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

public class StrictClickTest {
    private MiniSite site;
    private BrowserActivity browser;

    private void open(String path) throws Exception {
        site = new MiniSite();
        browser = Ui.launch(new Intent(App.I, BrowserActivity.class).putExtra(BrowserActivity.EXTRA_QUERY, site.url(path)));
    }

    @After public void close() {
        Ui.finish(browser);
        Db.clearHistory();
        if (site != null) site.close();
    }

    @Test(timeout = 30000)
    public void blacklistProtectsBothModesAndEachGlobalSwitchKeepsItsOwnExceptions() throws Exception {
        App.prefs().edit().putString("tools_order", "strict_click_add,strict_navigation_add").commit();
        try {
            open("/strict-click/");
            Tab tab = Ui.get(browser::current);
            assertTrue(Ui.waitFor(10000, () -> "Clicks".equals(tab.title) && !tab.busy()));
            String source = site.url("/strict-click/"), other = source.replace("127.0.0.1", "localhost");
            tool(R.string.strict_blacklist_add);
            assertTrue(Tab.offSiteClick(source, other));
            assertFalse(Tab.offSiteClick(other, source));
            assertTrue(StrictSites.NAVIGATION.enabled(source));
            assertFalse(StrictSites.NAVIGATION.enabled(other));
            tapLink(tab, .1f);
            assertTrue(Ui.waitFor(3000, () -> tab.blocked > 0));
            int before = Ui.get(() -> tab.blocked);
            Ui.main(() -> tab.web.evaluateJavascript("document.forms[0].submit()", null));
            assertTrue(Ui.waitFor(3000, () -> tab.blocked > before));
            assertEquals(0, site.hits("/portal/"));
            App.prefs().edit().putBoolean("strict_click", true).commit();
            tool(R.string.strict_click_except);
            assertFalse(Tab.offSiteClick(source, other));
            assertTrue(Tab.offSiteClick(other, source));
            assertTrue(StrictSites.NAVIGATION.enabled(source));
            assertFalse(StrictSites.NAVIGATION.enabled(other));
            tool(R.string.strict_blacklist_remove);
            assertFalse(StrictSites.NAVIGATION.enabled(source));
            tool(R.string.strict_blacklist_add);
            assertFalse(Tab.offSiteClick(source, other));
            App.prefs().edit().putBoolean("strict_navigation", true).commit();
            tool(R.string.strict_navigation_except);
            assertFalse(StrictSites.NAVIGATION.enabled(source));
            assertTrue(StrictSites.NAVIGATION.enabled(other));
            App.prefs().edit().putBoolean("strict_click", false).putBoolean("strict_navigation", false).commit();
            assertTrue(Tab.offSiteClick(source, other));
            assertTrue(StrictSites.NAVIGATION.enabled(source));
            tool(R.string.strict_blacklist_remove);
            assertFalse(Tab.offSiteClick(source, other));
            assertFalse(StrictSites.NAVIGATION.enabled(source));
            assertEquals(1, site.hits("/strict-click/"));
        } finally {
            App.prefs().edit().remove("tools_order").remove("strict_click").remove("strict_navigation")
                    .remove("strict_blacklist")
                    .remove("strict_click_exceptions").remove("strict_navigation_exceptions").commit();
        }
    }

    @Test public void oldStrictListsMergeOnceAndDoNotReappearAfterRemoval() {
        android.content.SharedPreferences prefs = App.prefs();
        try {
            prefs.edit().putStringSet("strict_click_sites", java.util.Collections.singleton("one.example"))
                    .putStringSet("strict_navigation_sites", java.util.Collections.singleton("two.example")).commit();
            StrictSites.migrate(prefs);
            for (StrictSites mode : StrictSites.values()) {
                assertTrue(mode.enabled("https://one.example/book"));
                assertTrue(mode.enabled("https://two.example/book"));
                assertFalse(mode.enabled("https://other.example/book"));
            }
            StrictSites.BLACKLIST.save(java.util.Collections.emptySet());
            StrictSites.migrate(prefs);
            assertTrue(StrictSites.BLACKLIST.hosts().isEmpty());
        } finally {
            prefs.edit().remove("strict_click_sites").remove("strict_navigation_sites").remove("strict_blacklist").commit();
        }
    }

    private void tool(int label) {
        Ui.main(() -> browser.findViewById(R.id.btnMenu).performClick());
        chooseMenuItem(label);
        assertTrue(Ui.waitFor(3000, browser::hasWindowFocus));
    }

    @Test(timeout = 30000)
    public void allSitesNeedsConfirmationOnlyWhenEnabling() throws Exception {
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        try {
            SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "ad_settings");
            for (String key : new String[]{"adblock", "ad_list", "ad_custom", "block_popups", "marked_ad_pages"})
                assertEquals(key, BuildConfig.ADBLOCK, Ui.get(() -> prefs.findPreference(key) != null));
            for (StrictSites mode : StrictSites.values()) {
                Runnable toggle = () -> {
                    android.preference.PreferenceScreen screen = prefs.getPreferenceScreen();
                    android.widget.ListAdapter rows = screen.getRootAdapter();
                    int index = 0;
                    while (index < rows.getCount() && rows.getItem(index) != prefs.findPreference(mode.key)) index++;
                    assertTrue(index < rows.getCount());
                    screen.onItemClick(settings.findViewById(android.R.id.list), null, index, index);
                };
                Ui.main(toggle);
                assertFalse(mode.allSites());
                int exception = mode == StrictSites.CLICK ? R.string.strict_click_except : R.string.strict_navigation_except;
                android.app.UiAutomation ui = SuiteRunner.I.getUiAutomation();
                ui.waitForIdle(400, 5000);
                AccessibilityNodeInfo dialog = ui.getRootInActiveWindow();
                assertFalse(dialog.findAccessibilityNodeInfosByText(settings.getString(exception)).isEmpty());
                assertFalse(dialog.findAccessibilityNodeInfosByText(settings.getString(R.string.strict_blacklist_add)).isEmpty());
                Ui.tapText(settings.getString(R.string.cancel));
                assertTrue(Ui.waitFor(3000, settings::hasWindowFocus));
                assertFalse(mode.allSites());
                Ui.main(toggle);
                Ui.tapText(settings.getString(R.string.strict_enable));
                assertTrue(Ui.waitFor(3000, () -> settings.hasWindowFocus() && mode.allSites()));
                Ui.main(toggle);
                assertFalse(mode.allSites());
            }
        } finally {
            Ui.finish(settings);
            App.prefs().edit().remove("strict_click").remove("strict_navigation").commit();
        }
    }

    @Test(timeout = 30000)
    public void visibleDocumentBlocksAutomaticGetAndPostButAllowsTap() throws Exception {
        App.prefs().edit().putBoolean("strict_navigation", true).putBoolean("links_new_tab", false).commit();
        try {
            open("/strict-navigation/");
            Tab tab = Ui.get(browser::current);
            assertTrue("timer ran before the slow image finished", Ui.waitFor(10000,
                    () -> "interactive".equals(tab.title) && !tab.busy()));
            assertEquals(0, site.hits("/b/2.html"));
            ArrayBlockingQueue<String> ready = new ArrayBlockingQueue<>(1);
            Ui.main(() -> tab.web.evaluateJavascript("addEventListener('touchstart',function(){"
                    + "document.title='Touched';location.assign('/b/3.html')},{once:true});true", ready::offer));
            assertEquals("true", ready.poll(5, TimeUnit.SECONDS));
            Ui.main(() -> {
                long down = SystemClock.uptimeMillis();
                float x = tab.web.getWidth() / 2f, y = tab.web.getHeight() * .8f;
                for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
                    MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x,
                            action == MotionEvent.ACTION_DOWN ? y : y / 2, 0);
                    tab.web.dispatchTouchEvent(e);
                    e.recycle();
                }
            });
            assertTrue(Ui.waitFor(4000, () -> "Touched".equals(tab.title)));
            int before = Ui.get(() -> tab.blocked);
            Ui.main(() -> tab.web.evaluateJavascript("document.forms[0].submit()", null));
            assertTrue("automatic POST blocked", Ui.waitFor(5000, () -> tab.blocked > before));
            assertEquals(0, site.hits("/portal/"));
            assertEquals(0, site.hits("/b/3.html"));
            assertEquals(site.url("/strict-navigation/"), Ui.get(tab::address));
            tapLink(tab, .3f);
            assertTrue("manual next link opened", Ui.waitFor(8000, () -> "Links".equals(tab.title)));
        } finally {
            App.prefs().edit().remove("strict_navigation").remove("links_new_tab").commit();
        }
    }

    @Test(timeout = 40000)
    public void manualLinksSurviveBlockedPopupAndDelayedNavigation() throws Exception {
        App.prefs().edit().putBoolean("strict_navigation", true).putBoolean("links_new_tab", false)
                .putBoolean("block_popups", true).commit();
        AdBlocker.reload();
        try {
            open("/strict-click/");
            Tab tab = Ui.get(browser::current);
            assertTrue(Ui.waitFor(10000, () -> "Clicks".equals(tab.title) && !tab.busy()));
            ArrayBlockingQueue<String> ready = new ArrayBlockingQueue<>(1);
            if (BuildConfig.ADBLOCK) {
                Ui.main(() -> tab.web.evaluateJavascript("document.links[3].onclick=function(){"
                        + "window.open('/portal/')};true", ready::offer));
                assertEquals("true", ready.poll(5, TimeUnit.SECONDS));
            }
            tapLink(tab, .7f);
            assertTrue("popup cannot consume the next-page click",
                    Ui.waitFor(5000, () -> "Links".equals(tab.title) && !tab.busy()));
            assertEquals(0, site.hits("/portal/"));
            Ui.main(() -> tab.web.evaluateJavascript("document.links[0].onclick=function(e){"
                    + "e.preventDefault();setTimeout(()=>location.assign('/portal/'),950);"
                    + "setTimeout(()=>location.assign(this.href),1200)};true", ready::offer));
            assertEquals("true", ready.poll(5, TimeUnit.SECONDS));
            tapLink(tab, .125f);
            assertTrue("delayed clicked URL and its HTTP redirect complete",
                    Ui.waitFor(8000, () -> site.url("/b/1.html").equals(tab.address())));
            assertEquals(1, site.hits("/redir"));
            assertEquals(0, site.hits("/portal/"));
        } finally {
            App.prefs().edit().remove("strict_navigation").remove("links_new_tab").remove("block_popups").commit();
            AdBlocker.reload();
        }
    }

    @Test(timeout = 40000)
    public void strictClicksKeepExternalLinksBehindTheirMenu() throws Exception {
        App.prefs().edit().putBoolean("strict_click", true).putBoolean("strict_navigation", true)
                .putBoolean("block_popups", false).putBoolean("links_new_tab", false).commit();
        AdBlocker.reload();
        try {
            open("/strict-click/");
            Tab tab = Ui.get(browser::current);
            assertTrue(Ui.waitFor(10000, () -> "Clicks".equals(tab.title) && !tab.busy()));
            for (float y : new float[]{.1f, .3f, .5f, .9f}) {
                int before = Ui.get(() -> tab.blocked);
                tapLink(tab, y);
                assertTrue("blocked at " + y, Ui.waitFor(5000, () -> tab.blocked > before));
                assertEquals(0, site.hits("/portal/"));
                assertEquals(site.url("/strict-click/"), Ui.get(tab::address));
                assertSame(tab, Ui.get(browser::current));
            }
            assertEquals(1, site.hits("/strict-redirect"));

            App.prefs().edit().putBoolean("links_new_tab", true).commit();
            tapLink(tab, .1f);
            assertTrue(Ui.waitFor(4000, () -> tab.blocked > 4));
            assertEquals(0, site.hits("/portal/"));
            tapLink(tab, .7f);
            assertTrue(Ui.waitFor(8000, () -> browser.current() != tab && "Links".equals(browser.current().title)));
            Ui.main(() -> browser.closeTab(browser.current()));

            rightClick(tab, .1f);
            chooseMenuItem(R.string.open_current_tab);
            assertTrue("context menu opens external link", Ui.waitFor(8000,
                    () -> browser.current() == tab && site.hits("/portal/") == 1));
        } finally {
            App.prefs().edit().remove("strict_click").remove("strict_navigation").remove("block_popups")
                    .remove("links_new_tab").commit();
            AdBlocker.reload();
        }
    }

    @Test(timeout = 30000)
    public void strictClickWorksIndependentlyAndCanBeSwitchedOff() throws Exception {
        assertFalse(App.prefs().getBoolean("strict_click", false));
        App.prefs().edit().putBoolean("strict_click", true).putBoolean("links_new_tab", true).commit();
        try {
            open("/strict-click/");
            Tab source = Ui.get(browser::current);
            assertTrue(Ui.waitFor(10000, () -> "Clicks".equals(source.title) && !source.busy()));
            ArrayBlockingQueue<String> ready = new ArrayBlockingQueue<>(1);
            Ui.main(() -> source.web.evaluateJavascript("document.links[0].onclick=function(event){"
                    + "event.preventDefault();location.assign(this.href)};"
                    + "document.forms[0].action='/strict-redirect';true", ready::offer));
            assertEquals("true", ready.poll(5, TimeUnit.SECONDS));
            tapLink(source, .1f);
            assertTrue("scripted click blocked", Ui.waitFor(5000, () -> source.blocked > 0));
            assertEquals(0, site.hits("/portal/"));
            tapLink(source, .9f);
            assertTrue("form redirect blocked", Ui.waitFor(5000, () -> source.blocked > 1));
            assertEquals(0, site.hits("/portal/"));
            tapLink(source, .5f);
            assertTrue("redirect in child tab blocked", Ui.waitFor(5000,
                    () -> browser.current() != source && browser.current().blocked > 0));
            assertEquals(0, site.hits("/portal/"));
            Ui.main(() -> browser.closeTab(browser.current()));
            App.prefs().edit().putBoolean("strict_click", false).commit();
            tapLink(source, .1f);
            assertTrue("external click allowed after switch off", Ui.waitFor(8000,
                    () -> browser.current() != source && site.hits("/portal/") == 1));
            Ui.main(() -> browser.closeTab(browser.current()));
        } finally {
            App.prefs().edit().remove("strict_click").remove("links_new_tab").commit();
        }
    }

    private void rightClick(Tab tab, float heightFraction) {
        Ui.main(() -> {
            MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
            pointer.toolType = MotionEvent.TOOL_TYPE_MOUSE;
            MotionEvent.PointerCoords point = new MotionEvent.PointerCoords();
            point.x = tab.web.getWidth() / 2f;
            point.y = tab.web.getHeight() * heightFraction;
            long down = SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1,
                        new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{point},
                        0, action == MotionEvent.ACTION_DOWN ? MotionEvent.BUTTON_SECONDARY : 0,
                        1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
                tab.web.dispatchTouchEvent(e);
                e.recycle();
            }
        });
    }

    private void chooseMenuItem(int label) {
        long until = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo root = SuiteRunner.I.getUiAutomation().getRootInActiveWindow();
            if (root != null) for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(App.I.getString(label))) {
                while (node != null && !node.isClickable()) node = node.getParent();
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            }
            Ui.sleep(100);
        }
        fail("Missing menu action: " + App.I.getString(label));
    }

}
