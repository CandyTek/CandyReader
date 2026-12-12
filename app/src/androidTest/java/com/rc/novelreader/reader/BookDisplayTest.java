package com.rc.novelreader.reader;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.GridView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.shelf.ShelfActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Test;

/** Cross-screen checks for native sheets, reader appearance and bundled notices. */
public class BookDisplayTest {
    @After public void clean() {
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
    }

    private AccessibilityNodeInfo windowWith(String text) throws Exception {
        UiAutomation ui = SuiteRunner.I.getUiAutomation();
        ui.waitForIdle(400, 5000);
        for (int i = 0; i < 40; i++) {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null && !root.findAccessibilityNodeInfosByText(text).isEmpty()) return root;
            Ui.sleep(100);
        }
        throw new AssertionError("Missing text: " + text);
    }

    @Test public void aboutOpensBundledLicense() throws Exception {
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        try {
            SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "about_settings");
            Ui.main(() -> prefs.onPreferenceTreeClick(prefs.getPreferenceScreen(), prefs.findPreference("licenses")));
            Ui.tapText(settings.getString(R.string.oss_jsoup));
            windowWith("Jonathan Hedley");
            Ui.tapText(settings.getString(R.string.ok));
        } finally {
            Ui.finish(settings);
        }
    }

    @Test public void longDescriptionFitsInScrollableHalfScreen() throws Exception {
        try (MiniSite site = new MiniSite()) {
            long id = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
            Library.setShelf(id, true);
            String intro = MiniSite.paragraph(4) + MiniSite.paragraph(5) + MiniSite.paragraph(6);
            Db.get().execSQL("UPDATE books SET intro=? WHERE id=?", new Object[]{intro + intro + "FinalLine", id});
            ReaderActivity reader = Ui.launch(new android.content.Intent(App.I, ReaderActivity.class)
                    .putExtra("book", id).putExtra("chapter", 0));
            try {
                assertTrue(Ui.waitFor(10000, () -> !reader.page.isLoading()));
                Ui.main(() -> reader.findViewById(R.id.bookTitle).performClick());
                AccessibilityNodeInfo root = windowWith("FinalLine");
                Rect bounds = new Rect();
                root.getBoundsInScreen(bounds);
                int half = reader.getResources().getDisplayMetrics().heightPixels / 2;
                assertTrue(bounds.toString(), bounds.height() <= Math.max(half, App.dp(312)));
                AccessibilityNodeInfo description = root.findAccessibilityNodeInfosByText("FinalLine").get(0);
                assertTrue(description.isScrollable());
                assertTrue(description.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD));
                assertTrue(description.refresh());
                assertTrue(description.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD));
                assertFalse(root.findAccessibilityNodeInfosByText(reader.getString(R.string.cache_all)).isEmpty());
                SuiteRunner.I.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            } finally {
                Ui.finish(reader);
            }
        }
    }

    @Test public void shelfMoreSavesAnIndependentInterval() throws Exception {
        try (MiniSite site = new MiniSite()) {
            long id = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
            Library.setShelf(id, true);
            ShelfActivity shelf = Ui.launch(ShelfActivity.class);
            try {
                GridView grid = shelf.findViewById(R.id.grid);
                assertTrue(Ui.waitFor(3000, () -> grid.getChildCount() > 0));
                Ui.main(() -> grid.getOnItemLongClickListener().onItemLongClick(grid, grid.getChildAt(0), 0, id));
                Ui.tapText(shelf.getString(R.string.more));
                Ui.tapText(shelf.getString(R.string.sh_book_interval));
                Ui.tapText(shelf.getString(R.string.save));
                assertTrue(Ui.waitFor(3000, () -> shelf.hasWindowFocus()));
                int saved = Library.readerInterval(id);
                android.content.SharedPreferences prefs = App.prefs();
                String old = prefs.getString("reader_interval", null);
                try {
                    prefs.edit().putString("reader_interval", String.valueOf(saved + 1)).apply();
                    assertEquals(saved, Library.readerInterval(id));
                } finally {
                    prefs.edit().putString("reader_interval", old).apply();
                }
            } finally {
                Ui.finish(shelf);
            }
        }
    }

    @Test public void paperTintPersistsAndChargingChangesTheFooter() throws Exception {
        try (MiniSite site = new MiniSite()) {
            long id = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
            Library.setShelf(id, true);
            ReaderActivity reader = Ui.launch(new android.content.Intent(App.I, ReaderActivity.class)
                    .putExtra("book", id).putExtra("chapter", 0));
            ReaderPrefs.Theme previous = Ui.get(ReaderPrefs::theme);
            ReaderPrefs.Theme custom = Ui.get(previous::copy);
            custom.key = "c-test";
            custom.image = "";
            custom.paper = Backgrounds.papers().get(0).file;
            custom.overlay = 0xc0ff00ff;
            try {
                assertTrue(Ui.waitFor(10000, () -> !reader.page.isLoading()));
                Ui.main(() -> {
                    ReaderPrefs.put(custom);
                    ReaderPrefs.select(custom);
                    ReaderPrefs.save();
                    ReaderPrefs.load();
                    reader.themesChanged();
                });
                assertEquals(custom.overlay, (int) Ui.get(() -> ReaderPrefs.theme().copy().overlay));
                android.graphics.Bitmap frame = android.graphics.Bitmap.createBitmap(reader.page.getWidth(),
                        reader.page.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas = new android.graphics.Canvas(frame);
                assertTrue(Ui.waitFor(5000, () -> {
                    reader.page.draw(canvas);
                    int color = frame.getPixel(2, frame.getHeight() / 2);
                    return android.graphics.Color.green(color) < 70 && android.graphics.Color.red(color) >= 190;
                }));
                assertTrue(Ui.get(() -> {
                    reader.page.setBattery(78, false);
                    reader.page.draw(canvas);
                    int h = frame.getHeight();
                    android.graphics.Bitmap before = android.graphics.Bitmap.createBitmap(frame, 0, h * 3 / 4,
                            frame.getWidth() / 2, h / 4);
                    reader.page.setBattery(78, true);
                    reader.page.draw(canvas);
                    return !before.sameAs(android.graphics.Bitmap.createBitmap(frame, 0, h * 3 / 4,
                            frame.getWidth() / 2, h / 4));
                }));
            } finally {
                Ui.main(() -> {
                    ReaderPrefs.remove(custom);
                    ReaderPrefs.select(previous);
                    ReaderPrefs.save();
                });
                Ui.finish(reader);
            }
        }
    }
}
