package com.rc.novelreader.reader;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.GridView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.FontFiles;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.shelf.ShelfActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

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

    @Test public void systemFontInReaderSurvivesReopeningAndKeepsTheCharacter() throws Exception {
        String[] system = FontFiles.systemNames(true);
        assertTrue(system.length > 0);
        String name = system[0];
        for (String file : system) {
            if (file.endsWith(".ttc")) {
                name = file;
                assertNull(FontFiles.system(file, false));
                break;
            }
        }
        String key = FontFiles.SYSTEM_FILE + name;
        String previous = App.prefs().getString("r_font", "");
        String web = App.prefs().getString("web_font", "");
        int imports = FontFiles.list().length;
        File text = new File(App.I.getCacheDir(), "font-test.txt");
        try {
            try (FileOutputStream out = new FileOutputStream(text)) {
                for (int i = 0; i < 100; i++) out.write((MiniSite.paragraph(i) + "\n\n").getBytes(StandardCharsets.UTF_8));
            }
            long id = LocalBooks.importFile(App.I, Uri.fromFile(text));
            Library.saveProgress(id, 0, 2307);
            App.prefs().edit().putString("r_font", "").apply();
            Intent open = new Intent(App.I, ReaderActivity.class).putExtra("book", id);
            ReaderActivity first = Ui.launch(open);
            try {
                assertTrue(Ui.waitFor(10000, () -> first.page.chapterPageCount() > 0));
                ChapterLayout original = Ui.get(first.page::currentLayout);
                Ui.main(() -> {
                    first.onCenterTap();
                    first.findViewById(R.id.btnDisplay).callOnClick();
                    first.findViewById(R.id.optFont).callOnClick();
                });
                Ui.tapText(first.getString(R.string.web_font_more));
                Ui.type(name.substring(0, name.lastIndexOf('.')).toLowerCase(java.util.Locale.ROOT));
                Ui.tapText(name);
                assertTrue(Ui.waitFor(5000, () -> key.equals(ReaderPrefs.font)));
                assertNotSame(original, Ui.get(first.page::currentLayout));
                assertNotSame(Typeface.DEFAULT, Ui.get(ReaderPrefs::typeface));
                assertEquals(2307, (int) Ui.get(first.page::currentOffset));
                assertEquals(key, App.prefs().getString("r_font", ""));
            } finally {
                Ui.finish(first);
            }
            // Evict the selected face so the second open must resolve the saved key.
            Ui.main(() -> {
                ReaderPrefs.font = "";
                ReaderPrefs.typeface();
            });
            ReaderActivity second = Ui.launch(open);
            try {
                assertTrue(Ui.waitFor(10000, () -> second.page.chapterPageCount() > 0));
                assertEquals(key, Ui.get(() -> ReaderPrefs.font));
                assertNotSame(Typeface.DEFAULT, Ui.get(ReaderPrefs::typeface));
                assertEquals(2307, (int) Ui.get(second.page::currentOffset));
                Ui.main(() -> second.findViewById(R.id.optFont).callOnClick());
                windowWith(name);
                Ui.tapText(second.getString(R.string.rd_font_system));
                assertTrue(Ui.waitFor(3000, () -> ReaderPrefs.typeface() == Typeface.DEFAULT));
                assertEquals(2307, (int) Ui.get(second.page::currentOffset));
                assertEquals(web, App.prefs().getString("web_font", ""));
                assertEquals(imports, FontFiles.list().length);
            } finally {
                Ui.finish(second);
            }
        } finally {
            text.delete();
            App.prefs().edit().putString("r_font", previous).apply();
            Ui.main(ReaderPrefs::load);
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
