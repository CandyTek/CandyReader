package com.rc.novelreader.browser;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Switch;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;
import com.rc.novelreader.testing.SuiteRunner;
import org.junit.Test;

import static org.junit.Assert.*;

public class BrowserToolsTest {
    @Test public void pagedToolsFollowTheFingerThenSettleOrCancelWithoutClicking() {
        int[] selected = {0}, taps = {0};
        ToolsPager pager = Ui.get(() -> {
            android.widget.FrameLayout parent = new android.widget.FrameLayout(App.I);
            ToolsPager pages = new ToolsPager(App.I, 0, page -> selected[0] = page);
            parent.addView(pages, 1000, 400);
            for (int i = 0; i < 3; i++) {
                View tile = new View(App.I);
                tile.setOnClickListener(v -> taps[0]++);
                pages.addView(tile);
            }
            parent.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
            parent.layout(0, 0, 1000, 400);
            long t = SystemClock.uptimeMillis();
            touch(pages, t, 0, MotionEvent.ACTION_DOWN, 800);
            touch(pages, t, 100, MotionEvent.ACTION_MOVE, 400);
            assertEquals(-400f, pages.getChildAt(0).getTranslationX(), 1f);
            assertEquals(600f, pages.getChildAt(1).getTranslationX(), 1f);
            assertEquals(View.VISIBLE, pages.getChildAt(1).getVisibility());
            assertEquals(0, selected[0]);
            touch(pages, t, 200, MotionEvent.ACTION_UP, 150);
            return pages;
        });
        assertTrue(Ui.waitFor(2000, () -> pager.getChildAt(1).getTranslationX() == 0));
        assertEquals(1, selected[0]);
        Ui.main(() -> {
            long t = SystemClock.uptimeMillis();
            touch(pager, t, 0, MotionEvent.ACTION_DOWN, 200);
            touch(pager, t, 160, MotionEvent.ACTION_MOVE, 650);
            touch(pager, t, 170, MotionEvent.ACTION_CANCEL, 650);
        });
        assertTrue(Ui.waitFor(2000, () -> pager.getChildAt(1).getTranslationX() == 0));
        assertEquals(1, selected[0]);
        assertEquals(0, taps[0]);
        Ui.main(() -> pager.turn(-1));
        assertTrue(Ui.waitFor(2000, () -> pager.getChildAt(0).getTranslationX() == 0));
        assertEquals(0, selected[0]);
    }

    private static void touch(View view, long t, int elapsed, int action, int x) {
        MotionEvent event = MotionEvent.obtain(t, t + elapsed, action, x, 180, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    @Test public void scriptsRunIndependentlyAndReturnPageResults() throws Exception {
        try (MiniSite site = new MiniSite()) {
            UserScripts.Script invalid = new UserScripts.Script(), valid = new UserScripts.Script();
            String address = site.url("/links/");
            valid.match = invalid.match = address;
            invalid.on = valid.on = true;
            invalid.code = "var = ;";
            valid.code = "document.title='Script '+(window.count=(window.count || 0)+1);";
            UserScripts.Script manual = new UserScripts.Script();
            manual.name = "Read page title";
            manual.match = address;
            manual.on = false;
            manual.code = "return document.title + ' manual';";
            Ui.main(() -> {
                UserScripts.all().add(invalid);
                UserScripts.all().add(valid);
                UserScripts.all().add(manual);
            });
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, address));
            try {
                Tab tab = Ui.get(a::current);
                assertTrue(Ui.waitFor(8000, () -> "Script 1".equals(tab.web.getTitle())));
                int document = Ui.get(() -> tab.pageSeq);
                java.util.concurrent.atomic.AtomicReference<String> result = new java.util.concurrent.atomic.AtomicReference<>();
                Ui.main(() -> tab.runScript(address, document, "return document.title", result::set));
                assertTrue(Ui.waitFor(3000, () -> result.get() != null));
                assertEquals("Script 1", new org.json.JSONArray(result.get()).getString(1));
                result.set(null);
                Ui.main(() -> tab.runScript(address, document, "throw Error('test')", result::set));
                assertTrue(Ui.waitFor(3000, () -> result.get() != null));
                assertEquals("error", new org.json.JSONArray(result.get()).getString(0));
                assertFalse(Ui.get(() -> tab.scriptPage(address, document - 1)));
                Ui.main(() -> PageInfoSheet.scripts(a, tab));
                Ui.tapText(a.getString(R.string.script_disabled_name, manual.name));
                scriptDialogNode("Script 1 manual");
                assertTrue(scriptDialogNode(a.getString(R.string.ok)).performAction(AccessibilityNodeInfo.ACTION_CLICK));
                assertEquals(R.string.script_error, (int) Ui.get(() -> tab.scripts.runs.get(invalid.id).state));
                assertEquals(R.string.js_success, (int) Ui.get(() -> tab.scripts.runs.get(valid.id).state));
                // WebView 44 and 52 support Promises but cannot parse an async function.
                result.set(null);
                Ui.main(() -> tab.web.evaluateJavascript("(async function(){}) instanceof Function", result::set));
                assertTrue(Ui.waitFor(3000, () -> result.get() != null));
                String await = "true".equals(result.get()) ? "await " : "";
                result.set(null);
                Ui.main(() -> tab.runScript(address, document, "console.log('async'); return " + await + "Promise.resolve(42);", result::set));
                assertTrue(Ui.waitFor(3000, () -> result.get() != null));
                org.json.JSONArray async = new org.json.JSONArray(result.get());
                assertEquals("42", async.getString(1));
                assertTrue(async.getString(2).contains("async"));
                result.set(null);
                Ui.main(() -> tab.runScript(address, document, "return 'x'.repeat(17000)", result::set));
                assertTrue(Ui.waitFor(3000, () -> result.get() != null));
                assertTrue(new org.json.JSONArray(result.get()).getBoolean(3));
                Ui.main(() -> tab.web.getSettings().setJavaScriptEnabled(false));
                assertFalse(Ui.get(() -> tab.scriptPage(address, document)));
            } finally {
                Ui.main(() -> {
                    UserScripts.all().remove(valid);
                    UserScripts.all().remove(invalid);
                    UserScripts.all().remove(manual);
                });
                Ui.finish(a);
            }
        }
    }

    @Test public void scriptsHaveExplicitDownloadsAndPageScopedState() throws Exception {
        try (MiniSite site = new MiniSite()) {
            String url = site.url("/links/");
            String source = site.url("/test.user.js");
            App.prefs().edit().remove("script_dependencies").remove("script_network").remove("script_updates").apply();
            UserScripts.Script s = com.rc.novelreader.net.ScriptFiles.download(source);
            assertFalse(s.on);
            assertEquals(1, site.hits("/test.user.js"));
            assertNull(com.rc.novelreader.net.ScriptFiles.update(s));
            s.code = s.code.replace("1.1\n", "1.0\n");
            assertNotNull(com.rc.novelreader.net.ScriptFiles.update(s));
            assertEquals(0, site.hits("/script-lib.js"));
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, url));
            try {
                Tab tab = Ui.get(a::current);
                assertTrue(Ui.waitFor(8000, () -> tab.scriptPage(url, tab.pageSeq) && !tab.busy()));
                ScriptRunner.Run missing = Ui.get(() -> tab.scripts.run(s, url, -1, false, null));
                assertTrue(Ui.waitFor(3000, () -> missing.state == R.string.script_error));
                assertEquals(0, site.hits("/script-lib.js"));
                App.prefs().edit().putBoolean("script_dependencies", true).apply();
                com.rc.novelreader.net.ScriptFiles.dependencies(s, UserScripts.parse(s.code), true);
                App.prefs().edit().remove("script_dependencies").apply();
                ScriptRunner.Run run = Ui.get(() -> tab.scripts.run(s, url, -1, false, null));
                assertTrue(Ui.waitFor(3000, () -> !run.running()));
                assertEquals("dependency resource 42", run.message);
                assertEquals("Example", run.commands.get(0));
                ScriptRunner.Run menu = Ui.get(() -> tab.scripts.run(s, url, 0, false, null));
                assertTrue(Ui.waitFor(3000, () -> !menu.running()));
                assertEquals("9", menu.message);
                assertEquals(1, site.hits("/script-lib.js"));
                assertEquals(1, site.hits("/script-text"));
                s.code = "return new Promise(function(resolve){setTimeout(resolve,4000)})";
                ScriptRunner.Run waiting = Ui.get(() -> tab.scripts.run(s, url, -1, false, null));
                Ui.sleep(200);
                Ui.main(waiting::stop);
                assertEquals(R.string.js_stopped, waiting.state);
                s.code = "// ==UserScript==\n// @grant GM_xmlhttpRequest\n// ==/UserScript==\n"
                        + "GM_xmlhttpRequest({url:'/script-text'});";
                ScriptRunner.Run denied = Ui.get(() -> tab.scripts.run(s, url, -1, false, null));
                assertTrue(Ui.waitFor(3000, () -> denied.state == R.string.script_error));
                assertEquals(1, site.hits("/script-text"));
                App.prefs().edit().putBoolean("script_network", true).apply();
                ScriptRunner.Run granted = Ui.get(() -> tab.scripts.run(s, url, -1, false, null));
                assertTrue(Ui.waitFor(3000, () -> granted.state == R.string.js_success));
                assertEquals(2, site.hits("/script-text"));
            } finally {
                App.prefs().edit().remove("script_network").apply();
                Ui.finish(a);
            }
        }
    }

    @Test public void scriptsRespectRoutesPauseAndPrivateTabs() throws Exception {
        try (MiniSite site = new MiniSite()) {
            String url = site.url("/links/");
            UserScripts.Script s = new UserScripts.Script();
            s.on = s.changes = true;
            s.timing = UserScripts.DOM;
            s.match = url + "*";
            s.code = "return window.steps = (window.steps || 0) + 1;";
            Ui.main(() -> UserScripts.all().add(s));
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class).putExtra(BrowserActivity.EXTRA_QUERY, url));
            try {
                Tab tab = Ui.get(a::current);
                assertTrue(Ui.waitFor(8000, () -> tab.scripts.runs.containsKey(s.id)
                        && "1".equals(tab.scripts.runs.get(s.id).message)));
                Ui.main(() -> tab.web.evaluateJavascript("history.pushState({},'', '#one')", null));
                assertTrue(Ui.waitFor(3000, () -> tab.scripts.runs.containsKey(s.id)
                        && "2".equals(tab.scripts.runs.get(s.id).message)));
                Ui.main(() -> {
                    UserScripts.pauseSite(url, true);
                    tab.web.evaluateJavascript("history.pushState({},'', '#two')", null);
                });
                assertTrue(Ui.waitFor(3000, () -> tab.address().endsWith("#two")));
                Ui.sleep(300);
                assertEquals("2", Ui.get(() -> tab.scripts.runs.get(s.id).message));
                Ui.main(() -> UserScripts.pauseSite(url, false));
                Tab other = Ui.get(() -> a.openTab(url, null, true, false));
                assertTrue(Ui.waitFor(8000, () -> other.scriptPage(url, other.pageSeq) && !other.busy()));
                assertFalse(Ui.get(() -> other.scripts.runs.containsKey(s.id)));
                long recent = s.recent();
                Ui.main(() -> { s.privateTabs = true; other.reload(); });
                assertTrue(Ui.waitFor(8000, () -> other.scripts.runs.containsKey(s.id)
                        && "1".equals(other.scripts.runs.get(s.id).message)));
                assertEquals(recent, s.recent());
            } finally {
                Ui.main(() -> { UserScripts.pauseSite(url, false); UserScripts.all().remove(s); });
                Ui.finish(a);
            }
        }
    }

    @Test public void scriptEditorCanTryWithoutOverwritingAndSaveWithoutWideningScope() throws Exception {
        try (MiniSite site = new MiniSite()) {
            String url = site.url("/links/");
            UserScripts.Script s = UserScripts.metadata("// ==UserScript==\n// @name Edit example\n// @match "
                    + url + "\n// ==/UserScript==\nreturn 1;");
            Ui.main(() -> UserScripts.all().add(s));
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, url));
            try {
                Tab tab = Ui.get(a::current);
                assertTrue(Ui.waitFor(8000, () -> tab.scriptPage(url, tab.pageSeq) && !tab.busy()));
                Ui.main(() -> ScriptEditor.page(a, tab, s, false));
                AccessibilityNodeInfo code = scriptDialogNode(s.code);
                android.os.Bundle text = new android.os.Bundle();
                text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "return 1234;");
                assertTrue(code.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text));
                Ui.tapText(a.getString(R.string.js_run));
                assertTrue(Ui.waitFor(3500, () -> tab.scripts.runs.containsKey(s.id)
                        && "1234".equals(tab.scripts.runs.get(s.id).message)));
                assertTrue(s.code.contains("@match"));
                Ui.tapText(a.getString(R.string.save));
                assertTrue(Ui.waitFor(3000, () -> UserScripts.find(s.id) != s));
                UserScripts.Script updated = Ui.get(() -> UserScripts.find(s.id));
                assertEquals(url, updated.match);
                assertEquals("return 1234;", updated.code);
                assertFalse(updated.on);
                assertFalse(updated.applies(site.url("/other/")));
                Ui.main(() -> ScriptEditor.confirmDelete(a, updated, () -> {}));
                Ui.tapText(a.getString(R.string.cancel));
                assertSame(updated, Ui.get(() -> UserScripts.find(s.id)));
            } finally {
                Ui.main(() -> { UserScripts.all().remove(UserScripts.find(s.id)); UserScripts.save(); });
                Ui.finish(a);
            }
        }
    }

    @Test public void userScriptLinkNeedsReviewAndDoesNotDownloadDependencies() throws Exception {
        try (MiniSite site = new MiniSite()) {
            String url = site.url("/test.user.js");
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, url));
            int before = Ui.get(() -> UserScripts.all().size());
            android.app.Instrumentation.ActivityMonitor monitor = SuiteRunner.I.addMonitor(
                    com.rc.novelreader.settings.ScriptsActivity.class.getName(), null, false);
            android.app.Activity manager = null;
            try {
                scriptDialogNode(url);
                assertEquals(0, site.hits("/test.user.js"));
                Ui.tapText(a.getString(R.string.js_review));
                manager = monitor.waitForActivityWithTimeout(4000);
                assertNotNull(manager);
                scriptDialogNode("Test script");
                assertEquals(before, (int) Ui.get(() -> UserScripts.all().size()));
                Ui.tapText(a.getString(R.string.save));
                assertTrue(Ui.waitFor(3000, () -> UserScripts.all().size() == before + 1));
                UserScripts.Script installed = Ui.get(() -> UserScripts.all().get(before));
                assertFalse(installed.on);
                assertFalse(installed.privateTabs);
                assertEquals(url, installed.source);
                assertEquals(1, site.hits("/test.user.js"));
                assertEquals(0, site.hits("/script-lib.js"));
                assertEquals(0, site.hits("/script-text"));
            } finally {
                SuiteRunner.I.removeMonitor(monitor);
                Ui.main(() -> {
                    if (UserScripts.all().size() > before) UserScripts.all().remove(before);
                    UserScripts.save();
                });
                Ui.finish(manager);
                Ui.finish(a);
            }
        }
    }

    @Test public void scriptStagesAreOrderedAndPendingWorkCannotFollowNavigation() throws Exception {
        try (MiniSite site = new MiniSite()) {
            String url = site.url("/links/");
            java.util.List<UserScripts.Script> ordered = new java.util.ArrayList<>();
            for (int timing : new int[]{UserScripts.LOAD, UserScripts.START, UserScripts.DOM, UserScripts.LOAD, UserScripts.DELAY}) {
                UserScripts.Script s = new UserScripts.Script();
                s.on = true;
                s.match = url;
                s.timing = timing;
                s.delay = 350;
                s.code = "return window.order = (window.order || '') + '" + ordered.size() + "';";
                ordered.add(s);
            }
            Ui.main(() -> UserScripts.all().addAll(ordered));
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class).putExtra(BrowserActivity.EXTRA_QUERY, url));
            try {
                Tab t = Ui.get(a::current);
                String id = ordered.get(4).id;
                assertTrue(Ui.waitFor(8000, () -> t.scripts.runs.containsKey(id)
                        && "12034".equals(t.scripts.runs.get(id).message)));
                assertEquals(5, (int) Ui.get(t.scripts::count));
                Ui.main(() -> {
                    ordered.get(4).delay = 1000;
                    t.reload();
                });
                assertTrue(Ui.waitFor(8000, () -> t.scripts.count() == 4));
                Ui.main(() -> t.load(site.url("/cacheable/")));
                assertTrue(Ui.waitFor(5000, () -> t.address().endsWith("/cacheable/") && !t.busy()));
                Ui.sleep(1100);
                assertEquals(0, (int) Ui.get(t.scripts::count));
            } finally {
                Ui.main(() -> UserScripts.all().removeAll(ordered));
                Ui.finish(a);
            }
        }
    }

    private static AccessibilityNodeInfo scriptDialogNode(String text) {
        long end = SystemClock.uptimeMillis() + 5000;
        AccessibilityNodeInfo root = null;
        while (SystemClock.uptimeMillis() < end) {
            root = SuiteRunner.I.getUiAutomation().getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
                    if (text.contentEquals(node.getText() == null ? "" : node.getText())) return node;
                }
            }
            Ui.sleep(100);
        }
        StringBuilder labels = new StringBuilder();
        collectText(root, labels);
        throw new AssertionError("Expected " + text + " in " + labels);
    }

    private static void collectText(AccessibilityNodeInfo node, StringBuilder labels) {
        if (node == null) return;
        if (node.getText() != null) labels.append(" [").append(node.getText()).append(']');
        for (int i = 0; i < node.getChildCount(); i++) collectText(node.getChild(i), labels);
    }

    @Test public void homeBackReturnsToLastViewedTabAndEditingConsumesNavigation() throws Exception {
        try (MiniSite site = new MiniSite()) {
            BrowserActivity a = Ui.launch(BrowserActivity.class);
            try {
                Tab first = Ui.get(a::current);
                Tab other = Ui.get(() -> a.openTab(null, null, false, false));
                Ui.main(() -> a.switchTo(first));
                Tab child = Ui.get(() -> a.openTab(null, other, false, false));
                EditText field = a.findViewById(R.id.url);
                LibrarySections links = a.findViewById(R.id.homeQuick);
                assertTrue(Ui.waitFor(3000, () -> links.getHeight() > 0 && links.getChildCount() == 4));
                for (int button : new int[]{R.id.btnBack, R.id.btnHome, R.id.searchPanel}) {
                    Ui.main(() -> a.findViewById(R.id.homeBanner).performClick());
                    assertTrue(Ui.get(field::hasFocus));
                    Ui.main(() -> {
                        field.setText("unfinished");
                        a.findViewById(button).performClick();
                    });
                    assertSame(child, Ui.get(a::current));
                    assertFalse(Ui.get(field::hasFocus));
                }
                Ui.main(() -> {
                    field.requestFocus();
                    field.setText(site.url("/links/"));
                    a.findViewById(R.id.btnReload).performClick();
                });
                assertTrue(Ui.waitFor(8000, () -> "Links".equals(child.title)));
                Ui.main(a::onBackPressed);
                assertTrue(Ui.get(child::isHome));
                Ui.main(a::onBackPressed);
                assertSame(first, Ui.get(a::current));
                Ui.main(() -> {
                    for (Tab t : new java.util.ArrayList<>(a.tabs)) if (t != first) a.closeTab(t);
                    a.onBackPressed();
                });
                assertSame(first, Ui.get(a::current));
                assertFalse(a.isFinishing());
            } finally { Ui.finish(a); }
        }
    }

    @Test public void compactHistoryOnlyGroupsConsecutiveSites() {
        Db.clearHistory();
        App.prefs().edit().remove("history_compact").commit();
        for (String host : new String[]{"a.example", "m.a.example", "b.example", "a.example"}) {
            Db.addHistory("https://" + host + "/" + SystemClock.elapsedRealtime(), host);
            SystemClock.sleep(4);
        }
        LibraryActivity library = Ui.launch(new Intent(App.I, LibraryActivity.class).putExtra("tab", 1));
        try {
            ListView list = library.findViewById(android.R.id.list);
            Switch compact = library.findViewById(android.R.id.toggle);
            LibrarySections tabs = library.findViewById(android.R.id.tabs);
            assertTrue(Ui.waitFor(3000, () -> list.getCount() == 4));
            assertTrue(Ui.waitFor(3000, () -> tabs.getHeight() > 0 && tabs.getChildCount() == 4
                    && tabs.getChildAt(1).isSelected() && tabs.getChildAt(3).getBottom() <= tabs.getHeight()));
            Ui.main(compact::performClick);
            assertTrue(Ui.waitFor(3000, () -> list.getCount() == 3));
            assertEquals(4, Db.history().size());
            Ui.main(compact::performClick);
            assertTrue(Ui.waitFor(3000, () -> list.getCount() == 4));
            Ui.main(() -> tabs.getChildAt(3).performClick());
            assertTrue(Ui.get(() -> tabs.getChildAt(3).isSelected() && !compact.isShown()));
            assertEquals(library.getString(R.string.offline_pages), Ui.get(library::getTitle));
        } finally { Ui.finish(library); Db.clearHistory(); }
    }

    @Test public void pageThemeImageModesClipboardAndPullRefresh() throws Exception {
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("page_colors", true).commit();
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/links/")));
            try {
                Tab tab = Ui.get(a::current);
                assertTrue(Ui.waitFor(6000, () -> "Links".equals(tab.title) && !tab.busy()));
                App.prefs().edit().putBoolean("page_colors", true).putBoolean("pull_refresh", true)
                        .putString("image_mode", "none").commit();
                Ui.main(() -> {
                    tab.applyImages();
                    tab.web.evaluateJavascript("document.body.style.backgroundColor='#24574d'", null);
                });
                assertTrue(Ui.get(() -> tab.web.getSettings().getBlockNetworkImage()));
                assertTrue(Ui.waitFor(4000, () -> ((ColorDrawable)a.findViewById(R.id.topBar)
                        .getBackground()).getColor() == Color.rgb(36,87,77)));
                assertEquals(0xff24574d, (int) Ui.get(() -> a.getWindow().getStatusBarColor()));
                assertEquals(0xff24574d, (int) Ui.get(() -> a.getWindow().getNavigationBarColor()));
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    assertEquals(0, (int) Ui.get(() -> a.getWindow().getInsetsController().getSystemBarsAppearance() & mask));
                    Ui.main(() -> tab.web.evaluateJavascript("document.body.style.backgroundColor='#fafad2'", null));
                    assertTrue(Ui.waitFor(4000, () -> a.getWindow().getStatusBarColor() == 0xfffafad2
                            && a.getWindow().getNavigationBarColor() == 0xfffafad2
                            && (a.getWindow().getInsetsController().getSystemBarsAppearance() & mask) == mask));
                }
                App.prefs().edit().putBoolean("page_colors", false).commit();
                Ui.main(a::updateChromeColor);
                assertEquals(a.getColor(R.color.surface), (int) Ui.get(() -> a.getWindow().getStatusBarColor()));
                int nav = android.os.Build.VERSION.SDK_INT < 26 ? R.color.text_primary : R.color.surface;
                assertEquals(a.getColor(nav), (int) Ui.get(() -> a.getWindow().getNavigationBarColor()));
                App.prefs().edit().putString("image_mode", "all").commit();
                Ui.main(tab::applyImages);
                assertFalse(Ui.get(() -> tab.web.getSettings().getBlockNetworkImage()));
                int[] xy = new int[2];
                int refreshDrag = App.dp(PageSwipeIndicator.Action.REFRESH.thresholdDp + 18);
                Ui.main(() -> tab.web.getLocationOnScreen(xy));
                int before = site.hits("/links/");
                View indicator = a.findViewById(R.id.pageSwipeIndicator);
                float x = xy[0] + App.dp(80), y = xy[1] + App.dp(12);
                Ui.get(() -> {
                    long down = touch(a, MotionEvent.ACTION_DOWN, x, y, SystemClock.uptimeMillis());
                    touch(a, MotionEvent.ACTION_MOVE, x, y + App.dp(40), down);
                    assertTrue(indicator.isShown());
                    touch(a, MotionEvent.ACTION_UP, x, y + App.dp(40), down);
                    assertFalse(tab.busy());
                    return null;
                });
                assertTrue(Ui.waitFor(2000, () -> !indicator.isShown()));
                assertEquals(before, site.hits("/links/"));

                Ui.get(() -> {
                    long down = touch(a, MotionEvent.ACTION_DOWN, x, y, SystemClock.uptimeMillis());
                    touch(a, MotionEvent.ACTION_MOVE, x, y + refreshDrag, down);
                    assertTrue(indicator.isShown());
                    assertFalse(tab.busy());
                    touch(a, MotionEvent.ACTION_MOVE, x, y + App.dp(36), down);
                    touch(a, MotionEvent.ACTION_UP, x, y + App.dp(36), down);
                    assertFalse(tab.busy());
                    return null;
                });
                assertTrue(Ui.waitFor(2000, () -> !indicator.isShown()));
                assertEquals(before, site.hits("/links/"));

                Ui.get(() -> {
                    long down = touch(a, MotionEvent.ACTION_DOWN, x, y, SystemClock.uptimeMillis());
                    touch(a, MotionEvent.ACTION_MOVE, x, y + refreshDrag, down);
                    assertFalse(tab.busy());
                    touch(a, MotionEvent.ACTION_UP, x, y + refreshDrag, down);
                    assertTrue(tab.busy());
                    return null;
                });
                assertTrue(Ui.waitFor(5000, () -> site.hits("/links/") > before && !tab.busy()));
                assertEquals(before + 1, site.hits("/links/"));
                String copied = "https://clipboard.example/a/long/novel/title";
                Ui.main(() -> {
                    a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("", copied));
                    EditText field = a.findViewById(R.id.url);
                    field.requestFocus();
                    field.setText("");
                });
                ListView suggestions = a.findViewById(R.id.suggest);
                assertTrue(Ui.waitFor(4000, () -> suggestions.getCount() > 0
                        && copied.equals(((String[]) suggestions.getItemAtPosition(0))[2])));
            } finally {
                Ui.finish(a);
                App.prefs().edit().remove("page_colors").remove("pull_refresh").remove("image_mode").commit();
                Db.clearHistory();
            }
        }
    }

    @Test public void edgeSwipesShowFeedbackAndNavigateOnlyOnRelease() throws Exception {
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("edge_back", true).commit();
            String first = site.url("/links/?first"), second = site.url("/links/?second");
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, first));
            try {
                Tab tab = Ui.get(a::current);
                assertTrue(Ui.waitFor(8000, () -> first.equals(tab.url) && !tab.busy()));
                Ui.main(() -> tab.load(second));
                assertTrue(Ui.waitFor(8000, () -> second.equals(tab.url) && !tab.busy() && tab.web.canGoBack()));
                int[] bounds = Ui.get(() -> {
                    int[] at = new int[2];
                    tab.web.getLocationOnScreen(at);
                    return new int[]{at[0], at[1], tab.web.getWidth()};
                });
                float left = bounds[0] + App.dp(8), right = bounds[0] + bounds[2] - App.dp(8);
                float y = bounds[1] + App.dp(90);
                View indicator = a.findViewById(R.id.pageSwipeIndicator);

                Ui.get(() -> {
                    // With no forward history, the right edge belongs to the page.
                    long down = touch(a, MotionEvent.ACTION_DOWN, right, y, SystemClock.uptimeMillis());
                    touch(a, MotionEvent.ACTION_MOVE, right - App.dp(84), y, down);
                    assertFalse(indicator.isShown());
                    touch(a, MotionEvent.ACTION_UP, right - App.dp(84), y, down);

                    down = touch(a, MotionEvent.ACTION_DOWN, left, y, SystemClock.uptimeMillis());
                    touch(a, MotionEvent.ACTION_MOVE, left + App.dp(30), y, down);
                    assertTrue(indicator.isShown());
                    touch(a, MotionEvent.ACTION_MOVE, left + App.dp(84), y, down);
                    assertFalse(tab.web.canGoForward());
                    touch(a, MotionEvent.ACTION_CANCEL, left + App.dp(84), y, down);
                    return null;
                });
                assertTrue(Ui.waitFor(2000, () -> !indicator.isShown()));
                assertEquals(second, Ui.get(() -> tab.url));

                Ui.get(() -> {
                    long down = touch(a, MotionEvent.ACTION_DOWN, left, y, SystemClock.uptimeMillis());
                    touch(a, MotionEvent.ACTION_MOVE, left + App.dp(84), y, down);
                    assertTrue(indicator.isShown());
                    assertFalse(tab.web.canGoForward());
                    touch(a, MotionEvent.ACTION_UP, left + App.dp(84), y, down);
                    return null;
                });
                assertTrue(Ui.waitFor(8000, () -> first.equals(tab.url) && !tab.busy() && tab.web.canGoForward()));

                Ui.get(() -> {
                    long down = touch(a, MotionEvent.ACTION_DOWN, right, y, SystemClock.uptimeMillis());
                    touch(a, MotionEvent.ACTION_MOVE, right - App.dp(84), y, down);
                    assertTrue(indicator.isShown());
                    assertTrue(tab.web.canGoForward());
                    touch(a, MotionEvent.ACTION_UP, right - App.dp(84), y, down);
                    return null;
                });
                assertTrue(Ui.waitFor(8000, () -> second.equals(tab.url) && !tab.busy() && !tab.web.canGoForward()));
                assertTrue(Ui.waitFor(2000, () -> !indicator.isShown()));
            } finally {
                Ui.finish(a);
                App.prefs().edit().remove("edge_back").commit();
                Db.clearHistory();
            }
        }
    }

    private static long touch(BrowserActivity browser, int action, float x, float y, long down) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        browser.dispatchTouchEvent(event);
        event.recycle();
        return down;
    }
}
