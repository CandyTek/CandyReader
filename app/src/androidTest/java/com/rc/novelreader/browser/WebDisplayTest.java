package com.rc.novelreader.browser;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.SystemClock;
import android.preference.ListPreference;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.FontFiles;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

public class WebDisplayTest {
    private BrowserActivity browser;
    private Tab tab;

    @After public void clean() {
        Ui.finish(browser);
        Db.clearHistory();
        App.prefs().edit().remove("web_blank_turn").remove("web_font").remove("text_zoom").commit();
    }

    private void open(MiniSite site) {
        browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/links/")));
        tab = Ui.get(browser::current);
        assertTrue(Ui.waitFor(10000, () -> "Links".equals(tab.title) && !tab.busy()));
    }

    private String js(String expression) throws Exception {
        ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
        Ui.main(() -> tab.web.evaluateJavascript(expression, result::offer));
        return result.poll(3, TimeUnit.SECONDS);
    }

    private static void click(SettingsActivity.Prefs prefs, String key) {
        Ui.main(() -> prefs.onPreferenceTreeClick(prefs.getPreferenceScreen(), prefs.findPreference(key)));
    }

    @Test public void exactZoomIsSharedWithToolsAndCancelledPreviewsAreUndone() throws Exception {
        App.prefs().edit().putInt("text_zoom", 115).apply();
        try (MiniSite site = new MiniSite()) {
            open(site);
            assertEquals(115, (int) Ui.get(() -> tab.web.getSettings().getTextZoom()));
            SettingsActivity settings = Ui.launch(SettingsActivity.class);
            try {
                SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "content_settings");
                assertEquals(settings.getString(R.string.web_font_percent, 115),
                        Ui.get(() -> prefs.findPreference("text_zoom").getSummary()));
                click(prefs, "text_zoom");
                Ui.type("201");
                Ui.tapText(settings.getString(R.string.ok));
                assertEquals(115, WebTextSize.percent());
                Ui.type("123");
                Ui.tapText(settings.getString(R.string.ok));
                assertTrue(Ui.waitFor(3000, () -> WebTextSize.percent() == 123 &&
                        settings.getString(R.string.web_font_percent, 123).equals(prefs.findPreference("text_zoom").getSummary())));
            } finally {
                Ui.finish(settings);
            }
            assertEquals(123, (int) Ui.get(() -> tab.web.getSettings().getTextZoom()));
            Ui.main(() -> WebTextSize.show(browser, zoom -> tab.web.getSettings().setTextZoom(zoom)));
            Ui.type("151");
            assertTrue(Ui.waitFor(3000, () -> tab.web.getSettings().getTextZoom() == 151));
            Ui.tapText(browser.getString(R.string.cancel));
            assertTrue(Ui.waitFor(3000, () -> tab.web.getSettings().getTextZoom() == 123));
            Ui.main(() -> WebTextSize.show(browser, zoom -> tab.web.getSettings().setTextZoom(zoom)));
            Ui.tapText(browser.getString(R.string.web_font_percent, 100));
            assertTrue(Ui.waitFor(3000, () -> tab.web.getSettings().getTextZoom() == 100));
            assertEquals(100, WebTextSize.percent());
            assertEquals(1, site.hits("/links/"));
        }
    }

    @Test public void systemFamilyAndDeviceFileCanChangeOnTheOpenPage() throws Exception {
        assertNull(FontFiles.system("../etc/fonts.xml", false));
        assertNull(FontFiles.system("/system/fonts/Roboto-Regular.ttf", false));
        assertNull(FontFiles.system("not-a-font.xml", false));
        int imports = FontFiles.list().length;
        try (MiniSite site = new MiniSite()) {
            open(site);
            String original = js("getComputedStyle(document.body).fontFamily");
            SettingsActivity settings = Ui.launch(SettingsActivity.class);
            try {
                SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "content_settings");
                click(prefs, "web_font");
                Ui.tapText(settings.getString(R.string.rd_font_mono));
                assertTrue(Ui.waitFor(3000, () -> WebFont.Family.MONO.key.equals(App.prefs().getString("web_font", ""))));
            } finally {
                Ui.finish(settings);
            }
            assertEquals("\"monospace\"", js("getComputedStyle(document.body).fontFamily"));
            String[] names = FontFiles.systemNames(false);
            if (names.length > 0) {
                String name = FontFiles.system("Roboto-Regular.ttf", false) != null ? "Roboto-Regular.ttf" : names[0];
                settings = Ui.launch(SettingsActivity.class);
                try {
                    SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "content_settings");
                    click(prefs, "web_font");
                    Ui.tapText(settings.getString(R.string.web_font_more));
                    // Leave out the suffix so the full label matches the result row alone.
                    Ui.type(name.substring(0, name.lastIndexOf('.')).toLowerCase(java.util.Locale.ROOT));
                    Ui.tapText(name);
                    assertTrue(Ui.waitFor(3000, () -> (FontFiles.SYSTEM_FILE + name).equals(App.prefs().getString("web_font", ""))));
                } finally {
                    Ui.finish(settings);
                }
                expectFont(true);
                assertEquals(imports, FontFiles.list().length);
            }
            Ui.main(() -> {
                App.prefs().edit().putString("web_font", WebFont.Family.SERIF.key).apply();
                tab.applySettings();
            });
            expectFont(false);
            assertEquals("\"serif\"", js("getComputedStyle(document.body).fontFamily"));
            Ui.main(() -> {
                App.prefs().edit().remove("web_font").apply();
                tab.applySettings();
            });
            assertEquals(original, js("getComputedStyle(document.body).fontFamily"));
            assertEquals(1, site.hits("/links/"));
        }
    }

    @Test public void tapRegionsUpgradeTheSwitchAndUpdateTheOpenPage() throws Exception {
        App.prefs().edit().putBoolean("web_blank_turn", false).apply();
        WebPaging.migrate(App.prefs());
        assertEquals(0, WebPaging.tapDivisor());
        try (MiniSite site = new MiniSite()) {
            open(site);
            assertEquals("\"undefined\"", js("document.body.innerHTML='';document.body.style.cssText='height:800vh;margin:0';"
                    + "document.documentElement.style.overflow='auto';typeof window.__novelBlankTap"));
            SettingsActivity settings = Ui.launch(SettingsActivity.class);
            try {
                SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "controls_settings");
                Ui.get(() -> {
                    ListPreference zones = (ListPreference) prefs.findPreference("web_blank_turn");
                    assertEquals(5, zones.getEntries().length);
                    assertEquals(settings.getString(R.string.web_blank_down), zones.getEntries()[zones.findIndexOfValue("1")]);
                    assertEquals("0", zones.getValue());
                    zones.setValue("4");
                    return true;
                });
            } finally {
                Ui.finish(settings);
            }
            assertEquals("\"function\"", js("typeof window.__novelBlankTap"));
            int step = Ui.get(() -> Math.round(tab.web.getHeight() * WebPaging.percent() / 100f));
            for (int divisor : new int[]{4, 3, 2}) {
                Ui.main(() -> {
                    App.prefs().edit().putString("web_blank_turn", String.valueOf(divisor)).apply();
                    tab.applySettings();
                });
                if (divisor > 2) {
                    BrowserScreenTest.tapLink(tab, divisor == 4 ? .70f : .60f);
                    Ui.sleep(450);
                    assertEquals(0, (int) Ui.get(() -> tab.web.getScrollY()));
                }
                float y = divisor == 4 ? .82f : divisor == 3 ? .70f : .60f;
                BrowserScreenTest.tapLink(tab, y);
                assertTrue("down 1/" + divisor, Ui.waitFor(3000, () -> Math.abs(tab.web.getScrollY() - step) < 6));
                BrowserScreenTest.tapLink(tab, 1 - y);
                assertTrue("up 1/" + divisor, Ui.waitFor(3000, () -> tab.web.getScrollY() < 6));
            }
            Ui.main(() -> {
                App.prefs().edit().putString("web_blank_turn", "1").apply();
                tab.applySettings();
            });
            int turns = 0;
            for (float y : new float[]{.1f, .5f, .9f}) {
                BrowserScreenTest.tapLink(tab, y);
                int expected = ++turns * step;
                assertTrue("down at " + y, Ui.waitFor(3000, () -> Math.abs(tab.web.getScrollY() - expected) < 10));
            }
            Ui.main(() -> {
                App.prefs().edit().putString("web_blank_turn", "0").apply();
                tab.applySettings();
            });
            assertEquals("\"undefined\"", js("typeof window.__novelBlankTap"));
            assertEquals(1, site.hits("/links/"));
        }
    }

    @Test public void rapidTapsAdvanceOneViewportEachEvenWithSmoothScrolling() throws Exception {
        App.prefs().edit().putString("web_blank_turn", "4").apply();
        try (MiniSite site = new MiniSite()) {
            open(site);
            js("document.documentElement.style.scrollBehavior='smooth';"
                    + "document.body.style.cssText='height:1400vh;margin:0';document.body.innerHTML=''");
            int step = Ui.get(() -> Math.round(tab.web.getHeight() * WebPaging.percent() / 100f));
            Ui.sleep(200);
            for (int i = 0; i < 6; i++) {
                BrowserScreenTest.tapLink(tab, .85f);
                Ui.sleep(95);
            }
            assertTrue("scroll Y " + Ui.get(() -> tab.web.getScrollY()) + " expected " + 6 * step,
                    Ui.waitFor(1500, () -> Math.abs(tab.web.getScrollY() - 6 * step) < 20));
            assertEquals("\"manipulation\"", js("document.documentElement.style.touchAction"));
            Ui.main(() -> WebPaging.configureTaps(tab.web, 0));
            assertEquals("\"\"", js("document.documentElement.style.touchAction"));
            js("document.documentElement.style.touchAction='pan-y'");
            Ui.main(() -> WebPaging.configureTaps(tab.web, 4));
            assertEquals("\"pan-y\"", js("document.documentElement.style.touchAction"));
            assertEquals(1, site.hits("/links/"));
        }
    }

    @Test public void tapZonesTurnOnBodyTextButRespectLinksAndSelection() throws Exception {
        App.prefs().edit().putString("web_blank_turn", "4").apply();
        try (MiniSite site = new MiniSite()) {
            open(site);
            // Center each line so the taps land on glyphs, not on paragraph padding.
            js("document.body.style.cssText='margin:0;text-align:center;font:32px/10vh sans-serif';"
                    + "document.body.innerHTML='<p style=\"margin:0\"><span>窗外的雨停了。</span></p>'.repeat(40)");
            int step = Ui.get(() -> Math.round(tab.web.getHeight() * WebPaging.percent() / 100f));
            BrowserScreenTest.tapLink(tab, .85f);
            assertTrue("down on text", Ui.waitFor(3000, () -> Math.abs(tab.web.getScrollY() - step) < 6));
            BrowserScreenTest.tapLink(tab, .15f);
            assertTrue("up on text", Ui.waitFor(3000, () -> tab.web.getScrollY() < 6));

            Ui.main(() -> {
                App.prefs().edit().putString("web_blank_turn", "1").apply();
                tab.applySettings();
            });
            js("document.body.children[4].addEventListener('click',function(e){e.preventDefault()})");
            BrowserScreenTest.tapLink(tab, .45f);
            Ui.sleep(450);
            assertEquals(0, (int) Ui.get(() -> tab.web.getScrollY()));
            js("document.body.children[8].innerHTML='<a style=\"display:inline\" href=\"#next\"><span>下一章</span></a>'");
            BrowserScreenTest.tapLink(tab, .85f);
            assertTrue("follow link", Ui.waitFor(3000, () -> tab.web.getUrl().endsWith("#next")));
            assertEquals(0, (int) Ui.get(() -> tab.web.getScrollY()));

            js("document.body.children[9].addEventListener('click',function(e){getSelection().selectAllChildren(e.target)})");
            BrowserScreenTest.tapLink(tab, .95f);
            Ui.sleep(450);
            assertEquals("\"窗外的雨停了。\"", js("getSelection().toString().trim()"));
            assertEquals(0, (int) Ui.get(() -> tab.web.getScrollY()));
            assertEquals(1, site.hits("/links/"));
        }
    }

    private void expectFont(boolean active) throws Exception {
        long until = SystemClock.uptimeMillis() + 5000;
        String state;
        do {
            state = js("(function(){var loaded=false;document.fonts.forEach(function(f){"
                    + "if(f.family==='CandyWebFont'&&f.status==='loaded')loaded=true});"
                    + "return [loaded,getComputedStyle(document.body).fontFamily.includes('CandyWebFont')]})()");
            if (("[" + active + "," + active + "]").equals(state)) return;
            Ui.sleep(100);
        } while (SystemClock.uptimeMillis() < until);
        fail("Expected a loaded and applied font=" + active + ", got " + state);
    }

    @Test public void importedFontAppliesWithoutReloadAndCanBeRemoved() throws Exception {
        File ttf = new File("/system/fonts/Roboto-Regular.ttf");
        if (!ttf.isFile()) ttf = new File("/system/fonts").listFiles(f -> f.getName().endsWith(".ttf"))[0];
        IntentFilter filter = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        String readerFont = App.prefs().getString("r_font", "");
        try (MiniSite site = new MiniSite()) {
            open(site);
            expectFont(false);
            String original = js("getComputedStyle(document.body).fontFamily");
            SettingsActivity settings = Ui.launch(SettingsActivity.class);
            Instrumentation.ActivityMonitor picker = SuiteRunner.I.addMonitor(filter,
                    new Instrumentation.ActivityResult(Activity.RESULT_OK, new Intent().setData(Uri.fromFile(ttf))), true);
            try {
                SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "content_settings");
                click(prefs, "web_font");
                Ui.tapText(settings.getString(R.string.rd_font_import));
                assertTrue(Ui.waitFor(5000, () -> !App.prefs().getString("web_font", "").isEmpty()));
                assertEquals(1, picker.getHits());
            } finally {
                SuiteRunner.I.removeMonitor(picker);
                Ui.finish(settings);
            }
            File font = FontFiles.find(App.prefs().getString("web_font", ""));
            assertNotNull(font);
            try {
                assertEquals(readerFont, App.prefs().getString("r_font", ""));
                assertNull(FontFiles.find("../databases/novel.db"));
                File bad = File.createTempFile("empty", ".ttf", App.I.getCacheDir());
                try {
                    assertNull(FontFiles.importFile(Uri.fromFile(bad)));
                } finally {
                    bad.delete();
                }
                expectFont(true);
                assertEquals(1, site.hits("/links/"));
                Ui.main(() -> tab.load(site.url("/portal/")));
                assertTrue(Ui.waitFor(5000, () -> !tab.busy() && site.url("/portal/").equals(tab.url)));
                expectFont(true);
                Ui.main(() -> tab.web.goBack());
                assertTrue(Ui.waitFor(5000, () -> !tab.busy() && "Links".equals(tab.title)));
                expectFont(true);
                int hits = site.totalHits();
                Ui.main(() -> {
                    App.prefs().edit().remove("web_font").apply();
                    tab.applySettings();
                });
                expectFont(false);
                assertEquals(original, js("getComputedStyle(document.body).fontFamily"));
                assertEquals(hits, site.totalHits());
            } finally {
                font.delete();
            }
        }
    }
}
