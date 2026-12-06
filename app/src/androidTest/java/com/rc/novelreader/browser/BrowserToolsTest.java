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
                Ui.main(() -> tab.web.getLocationOnScreen(xy));
                int before = site.hits("/links/");
                long down = SystemClock.uptimeMillis();
                Ui.main(() -> {
                    for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
                        float y = xy[1] + App.dp(action == MotionEvent.ACTION_DOWN ? 12 : 120);
                        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, xy[0] + App.dp(80), y, 0);
                        a.dispatchTouchEvent(e);
                        e.recycle();
                    }
                });
                assertTrue(Ui.waitFor(5000, () -> site.hits("/links/") > before && !tab.busy()));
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
}
