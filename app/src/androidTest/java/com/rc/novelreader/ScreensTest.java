package com.rc.novelreader;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.ClipData;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.preference.EditTextPreference;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;

import com.rc.novelreader.browser.LibraryActivity;
import com.rc.novelreader.browser.UserScripts;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.data.PrivateFolder;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.reader.ReplaceActivity;
import com.rc.novelreader.settings.RulesActivity;
import com.rc.novelreader.settings.ScriptsActivity;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.shelf.ShelfActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Every other screen: opens with nothing in the app and with a lot in it, and survives being turned. */
public class ScreensTest {
    @Test public void importedScriptIsReviewedBeforeSaving() throws Exception {
        String source = "// ==UserScript==\n// @name Import sample\n// @match https://books.example/*\n"
                + "// @exclude https://books.example/archive/*\n// ==/UserScript==\nreturn document.title;";
        File file = File.createTempFile("sample", ".user.js", App.I.getCacheDir());
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(source.getBytes(StandardCharsets.UTF_8));
        }
        IntentFilter filter = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        ScriptsActivity manager = Ui.launch(ScriptsActivity.class);
        int before = Ui.get(() -> UserScripts.all().size());
        Instrumentation.ActivityMonitor picker = SuiteRunner.I.addMonitor(filter,
                new Instrumentation.ActivityResult(Activity.RESULT_OK, new Intent().setData(Uri.fromFile(file))), true);
        try {
            assertTrue(SuiteRunner.I.invokeMenuActionSync(manager, 2, 0));
            assertTrue(Ui.waitFor(3000, () -> !manager.hasWindowFocus()));
            assertEquals(before, (int) Ui.get(() -> UserScripts.all().size()));
            Ui.tapText(manager.getString(R.string.save));
            assertTrue(Ui.waitFor(3000, () -> UserScripts.all().size() == before + 1));
            UserScripts.Script imported = Ui.get(() -> UserScripts.all().get(before));
            assertEquals("Import sample", imported.name);
            assertEquals("https://books.example/*", imported.match);
            assertEquals("https://books.example/archive/*", imported.exclude);
            assertEquals(source, imported.code);
        } finally {
            SuiteRunner.I.removeMonitor(picker);
            Ui.main(() -> {
                if (UserScripts.all().size() > before) UserScripts.all().remove(before);
                UserScripts.save();
            });
            Ui.finish(manager);
            file.delete();
        }
    }

    @Test public void shelfImportsClipOnlySelectionOncePerFileAndContinuesPastErrors() throws Exception {
        Intent selection = new Intent();
        ClipData clip = null;
        for (String name : new String[]{"first.txt", "damaged.epub", "first.txt", "second.txt"}) {
            File f = new File(App.I.getCacheDir(), name);
            try (OutputStream out = new FileOutputStream(f)) {
                out.write(MiniSite.paragraph(1).getBytes(StandardCharsets.UTF_8));
            }
            Uri uri = Uri.fromFile(f);
            if (clip == null) clip = ClipData.newRawUri("", uri);
            else clip.addItem(new ClipData.Item(uri));
        }
        selection.setClipData(clip);
        IntentFilter pick = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.addDataType("*/*");
        ShelfActivity shelf = Ui.launch(ShelfActivity.class);
        Instrumentation.ActivityMonitor picker = SuiteRunner.I.addMonitor(pick,
                new Instrumentation.ActivityResult(Activity.RESULT_OK, selection), true);
        try {
            Ui.main(() -> shelf.findViewById(R.id.btnMenu).performClick());
            Ui.tapText(shelf.getString(R.string.sh_import));
            Ui.tapText(shelf.getString(R.string.sh_import_file));
            assertTrue(Ui.waitFor(5000, () -> Db.count("SELECT COUNT(*) FROM books WHERE inShelf=1") == 2));
            Ui.tapText(shelf.getString(R.string.ok));
            assertTrue(Ui.waitFor(3000, shelf::hasWindowFocus));
            assertEquals(1, picker.getHits());
        } finally {
            SuiteRunner.I.removeMonitor(picker);
            Ui.finish(shelf);
            for (String name : new String[]{"first.txt", "damaged.epub", "second.txt"})
                new File(App.I.getCacheDir(), name).delete();
        }
    }

    @Test public void shelfWaitsForTheConfiguredIntervalAndOnlyChecksWhenEnabled() throws Exception {
        ShelfActivity shelf = null;
        try (MiniSite site = new MiniSite()) {
            long id = Library.openFromChapter(PageFetcher.fetch(site.url("/solo/4.html"), null, true))[0];
            Library.setShelf(id, true);
            site.soloChapters++;
            site.resetHits();
            shelf = Ui.launch(ShelfActivity.class);
            Ui.finish(shelf);
            shelf = null;
            assertEquals(0, site.totalHits());
            SettingsActivity settings = Ui.launch(SettingsActivity.class);
            try {
                SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "loading_settings");
                Ui.get(() -> {
                    assertTrue(prefs.findPreference("check_at_end") == null);
                    SwitchPreference toggle = (SwitchPreference) prefs.findPreference("auto_check_updates");
                    EditTextPreference minutes = (EditTextPreference) prefs.findPreference("auto_check_interval");
                    assertFalse(toggle.isChecked());
                    assertFalse(minutes.isEnabled());
                    assertEquals("120", minutes.getText());
                    toggle.setChecked(true);
                    assertTrue(minutes.isEnabled());
                    assertFalse(minutes.getOnPreferenceChangeListener().onPreferenceChange(minutes, "0"));
                    assertTrue(minutes.getOnPreferenceChangeListener().onPreferenceChange(minutes, "1"));
                    minutes.setText("1");
                    return null;
                });
            } finally {
                Ui.finish(settings);
            }
            // Leave just enough of the minute to observe a foreground check without reopening the shelf.
            App.prefs().edit().putLong("last_update_check", System.currentTimeMillis() - 57000).apply();
            shelf = Ui.launch(ShelfActivity.class);
            assertEquals(0, site.totalHits());
            assertTrue(Ui.waitFor(10000, () -> Db.book(id).newCount == 1));
            assertEquals(1, site.hits("/solo/4.html"));
            assertEquals(1, site.totalHits());
        } finally {
            Ui.finish(shelf);
            App.prefs().edit().remove("auto_check_updates").remove("auto_check_interval").remove("last_update_check").apply();
        }
    }

    @Test public void preloadDistanceCanBeTypedBeyondTen() {
        App.prefs().edit().putBoolean("preload_chapters", true).commit();
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        try {
            SettingsActivity.Prefs prefs = Ui.openSettingsPage(settings, "loading_settings");
            Ui.get(() -> {
                EditTextPreference distance = (EditTextPreference) prefs.findPreference("reader_distance");
                PreferenceScreen screen = prefs.getPreferenceScreen();
                android.widget.ListAdapter items = screen.getRootAdapter();
                int index = 0;
                while (index < items.getCount() && items.getItem(index) != distance) index++;
                assertTrue(index < items.getCount());
                android.widget.ListView list = settings.findViewById(android.R.id.list);
                screen.onItemClick(list, null, index, index);
                distance.getEditText().setText("25");
                ((AlertDialog) distance.getDialog()).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                return null;
            });
            assertTrue(Ui.waitFor(2000, () -> "25".equals(App.prefs().getString("reader_distance", ""))));
            Ui.main(settings::onBackPressed);
            assertTrue(Ui.waitFor(2000, () -> settings.getTitle().equals(settings.getString(R.string.settings))));
        } finally {
            Ui.finish(settings);
            App.prefs().edit().remove("reader_distance").remove("preload_chapters").commit();
        }
    }

    @After
    public void clean() {
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
        Db.clearHistory();
        for (String[] b : Db.bookmarks()) Db.removeBookmark(b[0]);
    }

    private static void show(Intent i) {
        Activity a = Ui.launch(i);
        Ui.sleep(600);
        Ui.rotate(a, 2);
        assertFalse(a.getClass().getSimpleName() + " closed itself", a.isFinishing());
        Ui.finish(a);
    }

    private static Intent of(Class<?> c) {
        return new Intent(App.I, c);
    }

    private static long importBook(String title, int chapters) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= chapters; i++) sb.append("第").append(i).append("章 行路\n\n").append(MiniSite.paragraph(i)).append("\n\n");
        File f = new File(App.I.getCacheDir(), title + ".txt");
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        try {
            return LocalBooks.importFile(App.I, Uri.fromFile(f));
        } finally {
            f.delete();
        }
    }

    @Test public void emptyShelfOffersSearchAndImportWithoutRevealingPrivateBooks() throws Exception {
        Book book = new Book();
        book.inShelf = true;
        book.urlKey = "local:private-book";
        book.title = "Private book";
        book.folderId = PrivateFolder.ID;
        Db.insert(book);
        ShelfActivity shelf = Ui.launch(ShelfActivity.class);
        IntentFilter filter = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        Instrumentation.ActivityMonitor picker = SuiteRunner.I.addMonitor(filter,
                new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true);
        try {
            android.widget.TextView count = shelf.findViewById(R.id.bookCount);
            assertEquals("", Ui.get(() -> count.getText().toString()));
            assertEquals(0, (int) Ui.get(() -> ((android.widget.GridView) shelf.findViewById(R.id.grid)).getCount()));
            assertTrue(Ui.get(() -> shelf.findViewById(R.id.emptyImport).isShown()));
            Ui.main(() -> shelf.findViewById(R.id.emptyImport).performClick());
            Ui.tapText(shelf.getString(R.string.sh_import_file));
            assertTrue(Ui.waitFor(3000, () -> picker.getHits() == 1 && shelf.hasWindowFocus()));
            Ui.main(() -> shelf.findViewById(R.id.emptyAction).performClick());
            assertTrue(Ui.get(() -> shelf.findViewById(R.id.search).hasFocus()));
        } finally {
            SuiteRunner.I.removeMonitor(picker);
            Ui.finish(shelf);
        }
    }

    @Test(timeout = 300000)
    public void shelfCombinesFolderStatusAndRating() throws Exception {
        long folder = Db.saveFolder(0, "Mystery");
        ShelfActivity shelf = null;
        try {
            long match = 0;
            for (int i = 0; i < 4; i++) {
                Book book = new Book();
                book.inShelf = true;
                book.urlKey = "local:shelf-filter-" + i;
                book.title = "Book " + i;
                book.folderId = i == 1 ? 0 : folder;
                book.finished = i != 2;
                book.rating = i == 3 ? 4 : 5;
                Db.insert(book);
                if (i == 0) match = book.id;
            }
            App.prefs().edit().putLong("shelf_folder", folder).putInt("shelf_status", 1).putInt("shelf_rating", 5).commit();
            shelf = Ui.launch(ShelfActivity.class);
            android.widget.GridView grid = shelf.findViewById(R.id.grid);
            assertEquals(1, (int) Ui.get(grid::getCount));
            android.widget.TextView count = shelf.findViewById(R.id.bookCount);
            assertEquals(shelf.getResources().getQuantityString(R.plurals.shelf_book_count, 1, 1),
                    Ui.get(() -> count.getText().toString()));
            assertEquals(match, (long) Ui.get(() -> grid.getAdapter().getItemId(0)));
            Ui.finish(shelf);
            App.prefs().edit().putInt("shelf_rating", 1).commit();
            shelf = Ui.launch(ShelfActivity.class);
            android.widget.GridView emptyGrid = shelf.findViewById(R.id.grid);
            android.view.View clear = shelf.findViewById(R.id.clearFilters);
            android.view.View rating = shelf.findViewById(R.id.filterRating);
            assertEquals(0, (int) Ui.get(emptyGrid::getCount));
            assertTrue(Ui.get(() -> clear.isEnabled() && clear.isShown() && rating.isSelected()));
            Ui.main(clear::performClick);
            assertEquals(4, (int) Ui.get(emptyGrid::getCount));
            assertFalse(Ui.get(() -> clear.isEnabled() || clear.isShown() || rating.isSelected()));
        } finally {
            Ui.finish(shelf);
            Db.deleteFolder(folder);
            App.prefs().edit().remove("shelf_folder").remove("shelf_status").remove("shelf_rating").commit();
        }
    }

    @Test(timeout = 300000)
    public void emptyApp() {
        show(of(ShelfActivity.class));
        show(of(SettingsActivity.class));
        show(of(RulesActivity.class));
        show(of(ScriptsActivity.class));
        for (int tab = 0; tab < 4; tab++) show(of(LibraryActivity.class).putExtra("tab", tab));
    }

    @Test(timeout = 600000)
    public void fullApp() throws Exception {
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 300; i++) longName.append("长");
        long first = 0;
        for (int i = 0; i < 120; i++) {
            long id = importBook(i == 7 ? "x" : "书" + i, 2);
            if (i == 0) first = id;
            if (i == 7) {
                // a title no site should send but one will
                android.content.ContentValues v = new android.content.ContentValues();
                v.put("title", longName.toString());
                v.put("author", longName.toString());
                Db.updateBook(id, v);
            }
        }
        Db.get().beginTransaction();
        try {
            for (int i = 0; i < 1500; i++) {
                Db.addHistory("http://site" + i + ".example/page/" + i, i % 9 == 0 ? longName.toString() : "Page " + i);
                if (i < 400) Db.addBookmark("http://mark" + i + ".example/", i % 7 == 0 ? "" : "Mark " + i);
            }
            Db.get().setTransactionSuccessful();
        } finally {
            Db.get().endTransaction();
        }
        long t = System.currentTimeMillis();
        show(of(ShelfActivity.class));
        assertTrue("the shelf with 120 books took " + (System.currentTimeMillis() - t) + " ms", System.currentTimeMillis() - t < 30000);
        for (int tab = 0; tab < 4; tab++) show(of(LibraryActivity.class).putExtra("tab", tab));
        show(of(ReplaceActivity.class).putExtra("book", first));
        show(of(SettingsActivity.class));
    }

    @Test(timeout = 120000)
    public void screensOpenedWithNonsense() {
        // a book that does not exist, a tab that does not exist, a file that is not there
        for (Intent i : new Intent[]{
                of(com.rc.novelreader.reader.ReaderActivity.class).putExtra("book", 987654321L),
                of(com.rc.novelreader.reader.ReaderActivity.class),
                of(ReplaceActivity.class).putExtra("book", -5L),
                of(LibraryActivity.class).putExtra("tab", 99),
                of(ShelfActivity.class).setAction(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///no/such/book.txt"), "text/plain"),
        }) {
            Activity a = Ui.launch(i);
            Ui.sleep(1200);
            Ui.finish(a);
        }
    }
}
