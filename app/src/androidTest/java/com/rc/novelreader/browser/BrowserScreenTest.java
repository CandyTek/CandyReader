package com.rc.novelreader.browser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.app.AlertDialog;
import android.app.DialogFragment;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.SystemClock;
import android.net.Uri;
import android.preference.SwitchPreference;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ListView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;
import com.rc.novelreader.util.Urls;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The real browser with real WebViews on the site inside the test. */
public class BrowserScreenTest {
    private MiniSite site;
    private BrowserActivity browser;

    @Before
    public void up() throws Exception {
        site = new MiniSite();
    }

    @After
    public void down() {
        if (browser != null) {
            Ui.main(() -> {
                while (browser.tabs.size() > 1) browser.closeTab(browser.tabs.get(browser.tabs.size() - 1));
            });
        }
        Ui.finish(browser);
        Db.clearHistory();
        site.close();
    }

    private void open(String path) {
        browser = Ui.launch(new Intent(App.I, BrowserActivity.class).putExtra(BrowserActivity.EXTRA_QUERY, site.url(path)));
    }

    private boolean sniffedAs(final PageResult.Type type, long ms) {
        return Ui.waitFor(ms, () -> {
            Tab t = browser.current();
            return t != null && t.sniffed != null && t.sniffed.type == type;
        });
    }

    private int live() {
        return Ui.get(() -> {
            int n = 0;
            for (Tab t : browser.tabs) if (t.web != null) n++;
            return n;
        });
    }

    @Test(timeout = 30000)
    public void pageIconFollowsTheDisplayedPage() {
        open("/with-icon/");
        assertTrue("The loaded site's icon is cached", Ui.waitFor(10000, () ->
                Favicons.get(site.url("/")) != null && browser.current().pageIcon() != null));
        Tab tab = Ui.get(browser::current);
        Bitmap first = Ui.get(tab::pageIcon);
        String other = site.url("/portal/").replace("127.0.0.1", "localhost");
        assertTrue("Navigating to another host drops the old tab icon immediately", Ui.get(() -> {
            tab.load(other);
            return tab.pageIcon() == null;
        }));
        assertTrue(Ui.waitFor(8000, () -> other.equals(tab.web.getUrl()) && !tab.busy()));
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            assertTrue("A delayed bitmap cannot be saved under the new host", Ui.get(() -> {
                tab.web.getWebChromeClient().onReceivedIcon(tab.web, first);
                return Favicons.get(other) == null && tab.pageIcon() == null;
            }));
        }
        Ui.main(() -> tab.load(site.url("/with-icon/")));
        assertTrue(Ui.waitFor(8000, () -> tab.pageIcon() != null && !tab.busy()));
        assertTrue(Ui.get(() -> {
            browser.findViewById(R.id.btnHome).performClick();
            return tab.isHome() && tab.pageIcon() == null;
        }));
    }

    @Test(timeout = 30000)
    public void searchTemplateUsesItsMobileIconWithoutBorrowingFromOtherEngines() {
        Ui.main(() -> {
            Bitmap mobile = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            mobile.eraseColor(0xFF117755);
            Favicons.put("https://m.find.invalid/results", mobile);
            SearchEngines.Engine engine = new SearchEngines.Engine("fixture", "Find",
                    "https://www.find.invalid/?q=%s", -1);
            assertTrue(mobile.sameAs(SearchEngines.cachedIcon(engine)));
            assertTrue(SearchEngines.cachedIcon(new SearchEngines.Engine("other", "Other",
                    "https://other.find.invalid/?q=%s", -1)) == null);
            Bitmap exact = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            exact.eraseColor(0xFFCC3300);
            Favicons.put("https://www.find.invalid/", exact);
            assertTrue(exact.sameAs(SearchEngines.cachedIcon(engine)));
        });
    }

    @Test(timeout = 30000)
    public void googleSearchBoxIgnoresAMisfiledLegacyBingIcon() throws Exception {
        SearchEngines.Engine previous = Ui.get(SearchEngines::current);
        SearchEngines.Engine google = engine("google"), bing = engine("bing");
        Bitmap bingIcon = Ui.get(() -> SearchEngines.icon(App.I, bing, App.dp(40)));
        File dir = new File(App.I.getFilesDir(), "favicons");
        dir.mkdirs();
        File misfiled = new File(dir, Urls.host(google.url) + ".png");
        try {
            try (FileOutputStream out = new FileOutputStream(misfiled)) {
                assertTrue(bingIcon.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
            Ui.main(() -> SearchEngines.select(google));
            browser = Ui.launch(BrowserActivity.class);
            Ui.main(() -> browser.findViewById(R.id.btnHome).performClick());
            assertTrue(Ui.get(() -> {
                ImageButton button = browser.findViewById(R.id.siteIcon);
                Bitmap displayed = ((BitmapDrawable) button.getDrawable()).getBitmap();
                return button.getContentDescription().toString().contains(google.label(browser))
                        && !displayed.sameAs(bingIcon);
            }));
        } finally {
            misfiled.delete();
            Ui.main(() -> SearchEngines.select(previous));
        }
    }

    private SearchEngines.Engine engine(String id) {
        return Ui.get(() -> {
            for (SearchEngines.Engine e : SearchEngines.all()) if (e.id.equals(id)) return e;
            throw new AssertionError(id);
        });
    }

    @Test(timeout = 45000)
    public void visitingAProfileEnrichesOnlyInANormalTab() throws Exception {
        PageResult seed = PageFetcher.fetch(site.url("/b/1.html"), null, false);
        seed.chapter.bookTitle = "临时书名";
        long id = Library.openFromChapter(seed)[0];
        Library.setShelf(id, true);
        Library.saveProgress(id, 0, 31);
        try {
            site.resetHits();
            open("/links/?shelf");
            Ui.main(() -> browser.openTab(site.url("/b/?private"), browser.current(), true, false));
            assertTrue(sniffedAs(PageResult.Type.DETAIL, 10000));
            assertTrue(Ui.get(() -> browser.current().incognito));
            assertEquals("临时书名", Db.book(id).title);
            assertEquals(0, Db.count("SELECT COUNT(*) FROM profile_links WHERE profile=?", site.url("/b/?private")));
            Ui.main(() -> browser.openTab(site.url("/b/?normal"), browser.current(), false, false));
            assertTrue(sniffedAs(PageResult.Type.DETAIL, 10000));
            assertTrue(Ui.waitFor(10000, () -> Db.book(id).title.equals("万古剑神")));
            assertEquals(2, Db.book(id).chapterCount);
            assertEquals("万古剑神", Db.book(id).title);
            assertEquals(0, Db.book(id).curIdx);
            assertEquals(31, Db.book(id).curOffset);
            assertEquals(0, site.hits("/b/5.html"));
            assertEquals(0, site.hits("/b/6.html"));
        } finally {
            Library.deleteBook(id);
        }
    }

    @Test(timeout = 45000)
    public void followingTheProfileCatalogueDoesNotImportItsChapterList() throws Exception {
        PageResult seed = PageFetcher.fetch(site.url("/b/7.html"), null, false);
        seed.chapter.tocUrl = seed.chapter.detailUrl = null;
        seed.chapter.bookTitle = "未识别";
        long id = Library.openFromChapter(seed)[0];
        Library.setShelf(id, true);
        try {
            site.resetHits();
            open("/profile/river");
            assertTrue(sniffedAs(PageResult.Type.DETAIL, 10000));
            assertEquals(0, site.hits("/b/"));
            assertEquals("未识别", Db.book(id).title);
            Ui.main(() -> browser.current().web.evaluateJavascript("document.querySelector('a').click()", null));
            assertTrue(Ui.waitFor(12000, () -> site.url("/b/").equals(browser.current().address())
                    && browser.current().sniffed != null));
            assertEquals(2, Db.book(id).chapterCount);
            assertEquals(0, Db.book(id).curIdx);
            assertEquals(1, site.hits("/b/"));
            assertEquals(0, site.hits("/river-cover.jpg"));
        } finally {
            Library.deleteBook(id);
        }
    }

    @Test(timeout = 20000)
    public void manualLinkSelectionUsesThePageAndRestoresTheLink() throws Exception {
        open("/links/");
        assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title) && !browser.current().busy()));
        LinkWebView web = Ui.get(() -> (LinkWebView) browser.current().web);
        Ui.main(() -> {
            long now = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                    web.getWidth() / 2f, web.getHeight() / 8f, 0);
            web.onTouchEvent(down);
            down.setAction(MotionEvent.ACTION_CANCEL);
            web.onTouchEvent(down);
            down.recycle();
            web.selectAtPress();
        });
        Ui.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 900L);
        ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
        Ui.main(() -> web.evaluateJavascript("getSelection().toString().trim().length>0"
                + "&&document.querySelector('a').getAttribute('href')==='/redir'", result::offer));
        assertEquals("true", result.poll(4, TimeUnit.SECONDS));
        assertEquals(0, site.hits("/redir"));
    }

    static void tapLink(Tab tab, float heightFraction) {
        Ui.main(() -> {
            WebView view = tab.web;
            long down = SystemClock.uptimeMillis();
            float x = view.getWidth() / 2f, y = view.getHeight() * heightFraction;
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
                view.dispatchTouchEvent(event);
                event.recycle();
            }
        });
    }

    private void toggleLinkSetting(boolean enable) {
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        try {
            SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "tabs_settings");
            Ui.get(() -> {
                SwitchPreference all = (SwitchPreference) prefs.findPreference("links_new_tab");
                SwitchPreference same = (SwitchPreference) prefs.findPreference("new_window_same_tab");
                assertEquals(!enable, all.isChecked());
                all.setChecked(enable);
                assertEquals(!enable, same.isEnabled());
                assertTrue(same.isChecked());
                return null;
            });
        } finally {
            Ui.finish(settings);
        }
    }

    @Test(timeout = 30000)
    public void chapterKeepsItsReadingButtonAcrossEarlyAndLateScriptJumps() {
        open("/jump/chapter");
        Tab tab = Ui.get(browser::current);
        assertTrue(sniffedAs(PageResult.Type.CHAPTER, 10000));
        assertTrue("jump during detection", Ui.waitFor(4000, () -> tab.blocked > 0));
        int before = Ui.get(() -> tab.blocked);
        String target = site.url("/portal/").replace("127.0.0.1", "localhost");
        Ui.main(() -> tab.web.evaluateJavascript("location.href='" + target + "'", null));
        assertTrue("jump after detection", Ui.waitFor(4000, () -> tab.blocked > before));
        assertEquals(0, site.hits("/portal/"));
        assertTrue(Ui.get(() -> browser.findViewById(R.id.fab).isShown()));
        Ui.main(() -> tab.web.evaluateJavascript("location.href='/links/'", null));
        assertTrue("same-site navigation", Ui.waitFor(5000, () -> "Links".equals(tab.title)));
        assertTrue(AdBlocker.isStrict(tab.pageHost));
        AdBlocker.setSiteOff("127.0.0.1", true);
        try {
            Ui.main(() -> tab.load(site.url("/jump/plain")));
            assertTrue("a site exception also turns off strict filtering", Ui.waitFor(5000, () -> target.equals(tab.url)));
            assertEquals(1, site.hits("/portal/"));
        } finally {
            AdBlocker.setSiteOff("127.0.0.1", false);
        }
    }

    @Test(timeout = 40000)
    public void markedPagesAndPopupSettingStopNavigationBeforeARequest() {
        String popup = site.url("/b/2.html");
        open("/links/");
        Tab tab = Ui.get(browser::current);
        try {
            assertTrue(Ui.waitFor(10000, () -> "Links".equals(tab.title) && !tab.busy()));
            AdBlocker.setMarked(popup + "#banner", true);
            AdBlocker.reload();
            assertEquals("block", AdBlocker.decision(popup, tab.url, null, "GET"));
            assertEquals(null, AdBlocker.decision(popup + "?chapter=2", tab.url, null, "GET"));
            tapLink(tab, 0.375f);
            assertTrue(Ui.waitFor(5000, () -> tab.blocked > 0));
            assertEquals(0, site.hits("/b/2.html"));

            AdBlocker.setMarked(popup, false);
            App.prefs().edit().putBoolean("block_popups", true).apply();
            AdBlocker.reload();
            int before = tab.blocked;
            tapLink(tab, 0.375f);
            assertTrue(Ui.waitFor(5000, () -> tab.blocked > before));
            assertSame(tab, Ui.get(browser::current));
            assertEquals(0, site.hits("/b/2.html"));

            AdBlocker.setMarked(site.url("/redir"), true);
            int beforeLink = tab.blocked;
            tapLink(tab, 0.125f);
            assertTrue(Ui.waitFor(5000, () -> tab.blocked > beforeLink));
            assertEquals(0, site.hits("/redir"));
            AdBlocker.setMarked(site.url("/redir"), false);
            App.prefs().edit().putBoolean("hide_sniff_buttons", true).apply();
            tapLink(tab, 0.125f);
            assertTrue(sniffedAs(PageResult.Type.CHAPTER, 10000));
            assertEquals(1, site.hits("/b/1.html"));
            assertFalse(Ui.get(() -> browser.findViewById(R.id.btnRead).isShown()));
            assertFalse(Ui.get(() -> browser.findViewById(R.id.fab).isShown()));
        } finally {
            AdBlocker.setMarked(popup, false);
            AdBlocker.setMarked(site.url("/redir"), false);
            App.prefs().edit().remove("block_popups").remove("hide_sniff_buttons").apply();
            AdBlocker.reload();
        }
    }

    @Test(timeout = 40000)
    public void browserPageTurnsShareTheConfiguredDistance() throws Exception {
        App.prefs().edit().putBoolean("web_volume_turn", true).putBoolean("web_blank_turn", true)
                .putBoolean("web_float_turn", true).putString("web_turn_percent", "50").commit();
        try {
            WebPaging.migrate(App.prefs());
            assertEquals(4, WebPaging.tapDivisor());
            open("/links/");
            Tab tab = Ui.get(browser::current);
            assertTrue(Ui.waitFor(10000, () -> "Links".equals(tab.title) && !tab.busy()));
            ArrayBlockingQueue<String> ready = new ArrayBlockingQueue<>(1);
            Ui.main(() -> tab.web.evaluateJavascript("document.body.innerHTML='';"
                    + "document.body.style.height='600vh';document.body.style.margin='0';"
                    + "document.documentElement.style.overflow='auto';document.body.style.overflow='visible';"
                    + "typeof window.__novelBlankTap", ready::offer));
            assertEquals("\"function\"", ready.poll(3, TimeUnit.SECONDS));
            int half = Ui.get(() -> tab.web.getHeight() / 2);
            tapLink(tab, .85f);
            assertTrue("blank tap", Ui.waitFor(3000, () -> Math.abs(tab.web.getScrollY() - half) < 6));
            Ui.main(() -> browser.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_VOLUME_UP)));
            assertTrue("volume key", Ui.waitFor(3000, () -> tab.web.getScrollY() < 6));
            Ui.main(() -> {
                java.util.ArrayList<View> buttons = new java.util.ArrayList<>();
                browser.getWindow().getDecorView().findViewsWithText(buttons, browser.getString(R.string.web_down),
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                assertEquals(1, buttons.size());
                assertTrue(buttons.get(0).isShown());
                buttons.get(0).performClick();
            });
            assertTrue("floating button", Ui.waitFor(3000, () -> Math.abs(tab.web.getScrollY() - half) < 6));
            Ui.main(() -> {
                App.prefs().edit().putBoolean("web_float_down_only", true).apply();
                browser.onTabChanged(tab);
                java.util.ArrayList<View> buttons = new java.util.ArrayList<>();
                browser.getWindow().getDecorView().findViewsWithText(buttons, browser.getString(R.string.web_down),
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                assertTrue(buttons.get(0).isShown());
                assertFalse(((android.view.ViewGroup) buttons.get(0).getParent()).getChildAt(0).isShown());
                assertSame(browser.findViewById(R.id.webHolder).getParent(),
                        browser.findViewById(R.id.progress).getParent());
            });
        } finally {
            App.prefs().edit().remove("web_volume_turn").remove("web_blank_turn")
                    .remove("web_float_turn").remove("web_float_down_only").remove("web_turn_percent").commit();
        }
    }

    private void tabGesture(long down, int action, float x, float y) {
        Ui.main(() -> {
            MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
            browser.dispatchTouchEvent(e);
            e.recycle();
        });
    }

    @Test(timeout = 45000)
    public void holdingTheTabButtonAtEitherEdgeContinuesUntilRelease() {
        open("/links/?carousel");
        assertTrue(Ui.waitFor(10000, () -> "Links".equals(browser.current().title) && !browser.current().busy()));
        Tab original = Ui.get(browser::current);
        int[] bar = Ui.get(() -> {
            View button = browser.findViewById(R.id.btnTabs);
            int[] at = new int[2];
            button.getLocationInWindow(at);
            int width = browser.getWindow().getDecorView().getWidth();
            int perSide = width / App.dp(TabSwitcher.BUTTON_SWIPE_STEP_DP) + 15;
            for (int i = 0; i < 2 * perSide; i++) {
                Tab tab = new Tab(browser, false);
                tab.pendingUrl = site.url("/portal/?tab=" + i);
                browser.tabs.add(i < perSide ? 0 : browser.tabs.size(), tab);
            }
            return new int[]{at[0] + button.getWidth() / 2, at[1] + button.getHeight() / 2, width};
        });
        int originalIndex = Ui.get(() -> browser.tabs.indexOf(original));
        for (int edge : new int[]{1, bar[2] - 1}) {
            Ui.main(() -> browser.switchTo(original));
            int hits = site.hits("/portal/");
            long down = SystemClock.uptimeMillis();
            tabGesture(down, MotionEvent.ACTION_DOWN, bar[0], bar[1]);
            tabGesture(down, MotionEvent.ACTION_MOVE, edge, bar[1]);
            Ui.sleep(1300);
            assertEquals(original, Ui.get(browser::current));
            assertEquals(hits, site.hits("/portal/"));
            tabGesture(down, MotionEvent.ACTION_UP, edge, bar[1]);
            assertTrue(Ui.waitFor(4000, () -> browser.current() != original));
            float direct = (bar[0] - edge) / (float) App.dp(TabSwitcher.BUTTON_SWIPE_STEP_DP);
            int delta = Ui.get(() -> browser.tabs.indexOf(browser.current())) - originalIndex;
            assertTrue("edge scroll beyond finger travel: " + delta + " vs " + direct,
                    (delta - direct) * Math.signum(direct) >= 2);
            assertTrue(Ui.waitFor(5000, () -> site.hits("/portal/") == hits + 1));
            Ui.sleep(350);
        }
        Ui.main(() -> browser.switchTo(original));
        long down = SystemClock.uptimeMillis();
        tabGesture(down, MotionEvent.ACTION_DOWN, bar[0], bar[1]);
        tabGesture(down, MotionEvent.ACTION_MOVE, 1, bar[1]);
        Ui.sleep(350);
        tabGesture(down, MotionEvent.ACTION_CANCEL, 1, bar[1]);
        Ui.sleep(850);
        assertEquals(original, Ui.get(browser::current));
        down = SystemClock.uptimeMillis();
        tabGesture(down, MotionEvent.ACTION_DOWN, bar[0], bar[1]);
        tabGesture(down, MotionEvent.ACTION_MOVE, 1, bar[1]);
        Ui.sleep(1100);
        tabGesture(down, MotionEvent.ACTION_MOVE, bar[0], bar[1]);
        Ui.sleep(1300);
        tabGesture(down, MotionEvent.ACTION_UP, bar[0], bar[1]);
        assertTrue(Ui.waitFor(4000, () -> browser.current() != original));
        int gained = Ui.get(() -> browser.tabs.indexOf(browser.current())) - originalIndex;
        assertTrue("moving out of the edge stops its extra travel: " + gained, gained >= 2 && gained <= 7);
        Ui.sleep(350);
        Ui.main(() -> {
            browser.switchTo(original);
            for (int i = browser.tabs.size() - 1; i >= 0; i--) {
                if (browser.tabs.get(i) != original) browser.closeTab(browser.tabs.get(i));
            }
        });
    }

    @Test(timeout = 40000)
    public void savedArchiveShowsItsSourceAndUserAgentReflectsGlobalAndTabMode() throws Exception {
        open("/links/?archive");
        assertTrue("source page did not load", Ui.waitFor(10000, () -> "Links".equals(browser.current().title) && !browser.current().busy()));
        Tab tab = Ui.get(browser::current);
        File archive = new File(Tab.offlineDir(), "source-indicator.mht");
        try {
            ArrayBlockingQueue<Boolean> saved = new ArrayBlockingQueue<>(1);
            Ui.main(() -> tab.web.saveWebArchive(archive.getAbsolutePath(), false, path -> saved.offer(path != null)));
            assertEquals(Boolean.TRUE, saved.poll(10, TimeUnit.SECONDS));
            Ui.main(() -> browser.openTab(Uri.fromFile(archive).toString(), tab, false, false));
            assertTrue("saved archive missing its indicator", Ui.waitFor(10000, () -> !browser.current().busy() && browser.getString(R.string.offline_page)
                    .contentEquals(browser.findViewById(R.id.siteIcon).getContentDescription())));
            String offline = Uri.fromFile(archive).toString();
            Ui.main(() -> browser.findViewById(R.id.btnStar).performClick());
            assertTrue(Db.isBookmarked(offline));
            Ui.main(() -> browser.findViewById(R.id.btnStar).performClick());
            assertFalse(Db.isBookmarked(offline));
            Ui.main(() -> browser.switchTo(tab));
            assertEquals(browser.getString(R.string.page_info), Ui.get(() -> browser.findViewById(R.id.siteIcon).getContentDescription()));
            App.prefs().edit().putString("ua", "desktop").commit();
            Ui.main(tab::applySettings);
            assertTrue(Ui.get(tab::desktopMode));
            assertEquals(Tab.DESKTOP_UA, Ui.get(() -> tab.web.getSettings().getUserAgentString()));
            Ui.main(tab::toggleUserAgent);
            assertFalse(Ui.get(tab::desktopMode));
            assertEquals(App.UA, Ui.get(() -> tab.web.getSettings().getUserAgentString()));
            Ui.main(tab::toggleUserAgent);
            assertTrue(Ui.get(tab::desktopMode));
            assertTrue(Ui.waitFor(8000, () -> !tab.busy()));
            ArrayBlockingQueue<String> width = new ArrayBlockingQueue<>(1);
            long deadline = SystemClock.elapsedRealtime() + 5000;
            String measured;
            do {
                Ui.main(() -> tab.web.evaluateJavascript("JSON.stringify([matchMedia('(min-width:1099px)').matches,"
                        + "innerWidth,document.documentElement.clientWidth,document.querySelector('meta[name=viewport]').content])", width::offer));
                measured = width.poll(3, TimeUnit.SECONDS);
                if (measured != null && measured.contains("[true,")) break;
                Ui.sleep(100);
            } while (SystemClock.elapsedRealtime() < deadline);
            assertTrue("Desktop layout in CSS pixels: " + measured, measured != null && measured.contains("[true,"));
        } finally {
            App.prefs().edit().remove("ua").commit();
            archive.delete();
        }
    }

    @Test(timeout = 60000)
    public void startPageReusesItsTabForTilesAndLibraryLinksEvenForAnOpenUrl() {
        String address = site.url("/links/");
        App.prefs().edit().putBoolean("links_new_tab", true).commit();
        Db.addHomeFavorite(address, "StartPageTestLink");
        try {
            open("/links/");
            assertTrue(Ui.waitFor(8000, () -> "Links".equals(browser.current().title)));
            Tab home = Ui.get(() -> browser.openTab(null, null, true, false));
            int count = Ui.get(() -> browser.tabs.size());
            java.util.ArrayList<View> labels = new java.util.ArrayList<>();
            assertTrue(Ui.waitFor(4000, () -> {
                browser.findViewById(R.id.home).findViewsWithText(labels, "StartPageTestLink", View.FIND_VIEWS_WITH_TEXT);
                return !labels.isEmpty();
            }));
            Ui.main(() -> ((View) labels.get(0).getParent()).performClick());
            assertTrue(Ui.waitFor(8000, () -> "Links".equals(home.title) && !home.busy()));
            assertSame(home, Ui.get(browser::current));
            assertEquals(count, (int) Ui.get(() -> browser.tabs.size()));
            Ui.main(() -> {
                browser.findViewById(R.id.btnHome).performClick();
                browser.startActivity(new Intent(browser, BrowserActivity.class)
                        .putExtra(BrowserActivity.EXTRA_QUERY, address)
                        .putExtra(BrowserActivity.EXTRA_LIBRARY_LINK, true));
            });
            assertTrue(Ui.waitFor(8000, () -> "Links".equals(home.title) && !home.busy()));
            assertSame(home, Ui.get(browser::current));
            assertEquals(count, (int) Ui.get(() -> browser.tabs.size()));
        } finally {
            Db.removeHomeFavorite(address);
            App.prefs().edit().remove("links_new_tab").commit();
        }
    }

    @Test(timeout = 60000)
    public void linkSettingOpensOneChildAndBackOnItsFirstPageOpensHome() {
        App.prefs().edit().remove("links_new_tab").putBoolean("new_window_same_tab", true).commit();
        try {
            open("/portal/");
            toggleLinkSetting(true);
            Tab parent = Ui.get(() -> browser.openTab(site.url("/links/"), browser.current(), true, false));
            assertTrue(Ui.waitFor(10000, () -> "Links".equals(parent.title) && !parent.busy()));
            int count = Ui.get(() -> browser.tabs.size());
            tapLink(parent, 0.625f);
            assertTrue(Ui.waitFor(5000, () -> parent.web.getUrl().endsWith("#here")));
            assertEquals(count, (int) Ui.get(() -> browser.tabs.size()));

            String[] paths = {"/b/1.html", "/b/2.html"};
            float[] targets = {0.125f, 0.375f};
            for (int i = 0; i < paths.length; i++) {
                String destination = site.url(paths[i]);
                tapLink(parent, targets[i]);
                assertTrue(Ui.waitFor(10000, () -> browser.current().parent == parent
                        && destination.equals(browser.current().web.getUrl()) && !browser.current().busy()));
                assertEquals(count + 1, (int) Ui.get(() -> browser.tabs.size()));
                assertTrue(Ui.get(() -> browser.current().incognito));
                Ui.main(browser::onBackPressed);
                assertTrue(Ui.get(() -> browser.current().isHome() && browser.current() != parent));
                Ui.main(() -> browser.closeTab(browser.current()));
                assertTrue(Ui.waitFor(5000, () -> browser.current() == parent));
                assertEquals(site.url("/links/#here"), Ui.get(() -> parent.web.getUrl()));
            }
            assertEquals(1, site.hits("/redir"));
            assertEquals(1, site.hits("/b/1.html"));
            Ui.main(() -> browser.startActivity(new Intent(browser, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/portal/"))
                    .putExtra(BrowserActivity.EXTRA_LIBRARY_LINK, true)));
            assertTrue(Ui.waitFor(10000, () -> browser.current().parent == parent
                    && site.url("/portal/").equals(browser.current().address()) && !browser.current().busy()));
            assertTrue(Ui.get(() -> browser.current().incognito));
            Ui.main(browser::onBackPressed);
            assertTrue(Ui.get(() -> browser.current().isHome()));
            Ui.main(() -> browser.closeTab(browser.current()));
            assertTrue(Ui.waitFor(5000, () -> browser.current() == parent));
            toggleLinkSetting(false);
            tapLink(parent, 0.375f);
            assertTrue(Ui.waitFor(10000, () -> site.url("/b/2.html").equals(parent.web.getUrl()) && !parent.busy()));
            assertEquals(count, (int) Ui.get(() -> browser.tabs.size()));
        } finally {
            App.prefs().edit().remove("links_new_tab").remove("new_window_same_tab").commit();
        }
    }

    @Test(timeout = 60000)
    public void managesMultipleSearchEnginesAndSearchesWithTheSelectedOne() {
        String legacy = site.url("/portal/?old=%s");
        App.prefs().edit().remove("search_engines").putString("search_engine", "custom")
                .putString("search_custom", legacy).commit();
        SearchEnginesActivity manager = Ui.launch(SearchEnginesActivity.class);
        try {
            assertEquals(legacy, Ui.get(() -> SearchEngines.current().url));
            assertFalse(App.prefs().contains("search_custom"));
            ListView list = manager.findViewById(android.R.id.list);
            int before = Ui.get(list::getCount);
            assertEquals(16, before); // 15 built-ins and the migrated custom engine
            for (SearchEngines.Engine e : Ui.get(SearchEngines::all)) assertTrue(SearchEngines.validTemplate(e.url));
            Ui.main(() -> manager.getWindow().performPanelIdentifierAction(0, 1, 0));
            assertTrue(Ui.waitFor(3000, () -> manager.getFragmentManager().findFragmentByTag("editor") != null));
            Ui.main(() -> {
                DialogFragment editor = (DialogFragment) manager.getFragmentManager().findFragmentByTag("editor");
                AlertDialog dialog = (AlertDialog) editor.getDialog();
                EditText name = dialog.findViewById(android.R.id.text1);
                EditText url = dialog.findViewById(android.R.id.text2);
                name.setText("Library");
                url.setText(site.url("/portal/?q=%s"));
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            assertEquals(before + 1, (int) Ui.get(list::getCount));
            assertEquals(legacy, Ui.get(() -> SearchEngines.current().url));
            Ui.main(() -> list.performItemClick(null, before, before));
            String id = Ui.get(() -> SearchEngines.current().id);
            assertEquals("Library", Ui.get(() -> SearchEngines.current().name));
            Ui.main(() -> SearchEngines.save(id, "Edited", site.url("/portal/?find=%s")));
            browser = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, "书 +&/"));
            assertTrue(Ui.waitFor(10000, () -> site.hits("/portal/") > 0
                    && browser.current().address().equals(site.url("/portal/?find=%E4%B9%A6%20%2B%26%2F"))));
            Ui.main(() -> SearchEngines.remove(id));
            assertEquals("bing", Ui.get(() -> SearchEngines.current().id));
            assertEquals(before, (int) Ui.get(() -> SearchEngines.all().size()));
        } finally {
            Ui.finish(manager);
            App.prefs().edit().remove("search_custom").remove("search_engines").remove("search_engine").commit();
        }
    }

    @Test(timeout = 300000)
    public void novelPagesAreRecognised() {
        site.resetHits();
        open("/b/3.html");
        assertTrue("the chapter was not recognised", sniffedAs(PageResult.Type.CHAPTER, 30000));
        assertTrue(Ui.get(() -> browser.current().sniffed.chapter.text).contains(MiniSite.paragraph(3000)));
        // looking at a page reads the DOM; it must not ask the site again, nor fetch the next chapter
        Ui.sleep(4000);
        assertEquals(1, site.hits("/b/3.html"));
        assertEquals(0, site.hits("/b/4.html"));
        Ui.rotate(browser, 2);

        Ui.main(() -> browser.current().load(site.url("/b/")));
        assertTrue("the contents page was not recognised", sniffedAs(PageResult.Type.DETAIL, 30000));
        assertEquals(0, (int) Ui.get(() -> browser.current().sniffed.toc.size()));
        assertEquals(site.url("/b/1.html"), Ui.get(() -> browser.current().sniffed.bookEntryUrls.get(0)));

        Ui.main(() -> browser.current().load(site.url("/portal/")));
        Ui.waitFor(15000, () -> !browser.current().busy() && browser.current().address().contains("/portal/"));
        Ui.sleep(5000);
        String seen = Ui.get(() -> {
            PageResult r = browser.current().sniffed;
            return r == null || !r.isNovel() ? null : r.type + " " + r.confidence() + " at " + browser.current().address();
        });
        assertTrue("a portal page was taken for a novel: " + seen, seen == null);
        boolean inHistory = false;
        for (String[] h : Db.history()) inHistory |= h[0].contains("/b/3.html");
        assertTrue("the visit is missing from the history", inHistory);
    }

    @Test(timeout = 300000)
    public void manyTabsKeepFewWebViews() {
        open("/b/1.html");
        assertTrue(sniffedAs(PageResult.Type.CHAPTER, 30000));
        // tabs of an earlier run wait unloaded in the list: only this one may be alive
        assertEquals(1, live());
        Ui.main(() -> {
            for (int i = browser.tabs.size() - 1; i >= 0; i--) if (browser.tabs.get(i) != browser.current()) browser.closeTab(browser.tabs.get(i));
        });
        for (int i = 2; i <= 14; i++) {
            final String u = site.url("/b/" + (i % 12 + 1) + ".html?tab=" + i);
            Ui.main(() -> browser.openTab(u, null, false, false));
            Ui.sleep(400);
        }
        assertEquals(14, (int) Ui.get(() -> browser.tabs.size()));
        assertTrue(live() + " WebViews alive", live() <= 6);
        // a tab that was put to sleep comes back when it is shown
        Ui.main(() -> browser.switchTo(browser.tabs.get(0)));
        assertTrue("the first tab did not come back", sniffedAs(PageResult.Type.CHAPTER, 30000));
        Ui.rotate(browser, 2);
        // tabs opened in the background cost nothing until shown
        final int before = site.totalHits();
        Ui.main(() -> {
            for (int i = 0; i < 20; i++) browser.openTab(site.url("/b/2.html?bg=" + i), browser.current(), false, true);
        });
        Ui.sleep(2500);
        assertEquals("background tabs made requests", before, site.totalHits());
        assertTrue(live() <= 6);
        // closing all of them, the one in front first
        Ui.main(() -> {
            while (browser.tabs.size() > 1) browser.closeTab(browser.current());
        });
        Ui.sleep(1000);
        assertNotNull(Ui.get(() -> browser.current()));
        assertTrue(live() <= 1);
    }

    @Test(timeout = 300000)
    public void incognitoTabLeavesNoHistory() {
        open("/b/5.html");
        assertTrue(sniffedAs(PageResult.Type.CHAPTER, 30000));
        Ui.main(() -> browser.openTab(site.url("/b/6.html"), null, true, false));
        assertTrue(sniffedAs(PageResult.Type.CHAPTER, 30000));
        Ui.sleep(1500);
        for (String[] h : Db.history()) assertFalse("an incognito visit is in the history", h[0].contains("/b/6.html"));
    }

    @Test(timeout = 300000)
    public void pagesThatAreNotPages() {
        open("/empty.html");
        for (String p : new String[]{"/junk.html", "/deep.html", "/big.html", "/para.html", "/check.html", "/nothing.html", "/loop", "/cut.html"}) {
            Ui.main(() -> browser.current().load(site.url(p)));
            Ui.waitFor(20000, () -> !browser.current().busy());
            Ui.sleep(3500);
        }
        // a port nobody listens on, and addresses that are not addresses
        for (String u : new String[]{"http://127.0.0.1:9/", "http://[::bad", "about:blank", "javascript:void(0)", "data:text/html,<h1>x</h1>"}) {
            Ui.main(() -> browser.current().load(u));
            Ui.sleep(2500);
        }
        Ui.main(() -> browser.current().load(site.url("/b/2.html")));
        assertTrue("the browser no longer recognises a chapter after the broken pages", sniffedAs(PageResult.Type.CHAPTER, 30000));
    }
}
