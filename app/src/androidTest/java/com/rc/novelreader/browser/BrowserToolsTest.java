package com.rc.novelreader.browser;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Switch;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;
import org.junit.Test;

import static org.junit.Assert.*;

public class BrowserToolsTest {
    @Test public void homeBackReturnsToLastViewedTabAndEditingConsumesNavigation() throws Exception {
        try (MiniSite site = new MiniSite()) {
            BrowserActivity a = Ui.launch(BrowserActivity.class);
            try {
                Tab first = Ui.get(a::current);
                Tab other = Ui.get(() -> a.openTab(null, null, false, false));
                Ui.main(() -> a.switchTo(first));
                Tab child = Ui.get(() -> a.openTab(null, other, false, false));
                EditText field = a.findViewById(R.id.url);
                for (int button : new int[]{R.id.btnBack, R.id.btnHome, R.id.searchPanel}) {
                    Ui.main(() -> {
                        field.requestFocus();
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
            assertTrue(Ui.waitFor(3000, () -> list.getCount() == 4));
            Ui.main(compact::performClick);
            assertTrue(Ui.waitFor(3000, () -> list.getCount() == 3));
            assertEquals(4, Db.history().size());
            Ui.main(compact::performClick);
            assertTrue(Ui.waitFor(3000, () -> list.getCount() == 4));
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
