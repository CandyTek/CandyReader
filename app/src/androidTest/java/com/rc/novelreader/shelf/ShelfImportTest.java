package com.rc.novelreader.shelf;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.SystemClock;
import android.widget.GridView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.ScanActivity;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;

public class ShelfImportTest {
    private ShelfActivity shelf;

    @Before public void start() {
        shelf = Ui.launch(ShelfActivity.class);
        assertTrue(Ui.waitFor(5000, shelf::hasWindowFocus));
    }

    @After public void clean() {
        Ui.finish(shelf);
        for (Book b : Db.books(null, null)) Library.deleteBook(b.id);
        Db.clearHistory();
    }

    private void shown(int label) {
        Ui.waitForText(shelf.getString(label));
    }

    private void tap(int label) throws Exception {
        Ui.tapText(shelf.getString(label));
    }

    private void done() throws Exception {
        tap(R.string.ok);
        assertTrue(Ui.waitFor(4000, shelf::hasWindowFocus));
    }

    private void importLink(String link) throws Exception {
        Ui.main(() -> ShelfImport.link(shelf, link));
        tap(R.string.sh_import_now);
    }

    private void recreateShelf() {
        Instrumentation.ActivityMonitor monitor = SuiteRunner.I.addMonitor(ShelfActivity.class.getName(), null, false);
        try {
            ShelfActivity old = shelf;
            Ui.main(old::recreate);
            // Android 7 may report the original instance once more before delivering the replacement.
            long deadline = SystemClock.uptimeMillis() + 5000;
            Activity next;
            do {
                next = monitor.waitForActivityWithTimeout(Math.max(1, deadline - SystemClock.uptimeMillis()));
            } while (next == old && SystemClock.uptimeMillis() < deadline);
            assertNotNull(next);
            assertNotSame(old, next);
            shelf = (ShelfActivity) next;
        } finally {
            SuiteRunner.I.removeMonitor(monitor);
        }
    }

    private void paste(String content) throws Exception {
        Ui.main(() -> {
            ClipboardManager clipboard = (ClipboardManager) shelf.getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("Test", content));
            shelf.findViewById(R.id.btnMenu).performClick();
        });
        tap(R.string.sh_import);
        tap(R.string.sh_import_clipboard);
    }

    @Test public void clipboardTextBecomesLocalChaptersAndCanBeRenamed() throws Exception {
        paste("第一章 开始\n" + MiniSite.paragraph(2) + "\n第二章 结尾\n" + MiniSite.paragraph(5));
        shown(R.string.save);
        Ui.type("Letters");
        tap(R.string.save);
        shown(R.string.sh_import_success);
        done();
        Book book = Db.books(null, null).get(0);
        assertTrue(book.inShelf && book.local());
        assertEquals("Letters", book.title);
        assertEquals(2, book.chapterCount);
        assertFalse(Library.renameBook(book.id, "    "));
        GridView grid = shelf.findViewById(R.id.grid);
        assertTrue(Ui.waitFor(4000, () -> grid.getChildCount() == 1));
        Ui.main(() -> grid.getOnItemLongClickListener().onItemLongClick(grid, grid.getChildAt(0), 0, book.id));
        tap(R.string.sh_rename_book);
        shown(R.string.save);
        Ui.type(" Renamed ");
        tap(R.string.save);
        assertTrue(Ui.waitFor(3000, () -> "Renamed".equals(Db.book(book.id).title)));
        assertTrue(Library.loadChapter(book, Db.chapterAt(book.id, 1), false).contains(MiniSite.paragraph(5)));
    }

    @Test public void recreatingShelfKeepsEditedTitleAndDoesNotRestartALinkRequest() throws Exception {
        paste("A letter from the harbor");
        shown(R.string.save);
        Ui.type("New title");
        Ui.waitForText("New title");
        recreateShelf();
        Ui.waitForText("New title");
        tap(R.string.save);
        shown(R.string.sh_import_success);
        done();
        assertEquals("New title", Db.books(null, null).get(0).title);
        try (MiniSite site = new MiniSite()) {
            importLink(site.url("/slow.html"));
            assertTrue(Ui.waitFor(5000, () -> site.hits("/slow.html") > 0));
            recreateShelf();
            shown(R.string.sh_import_success);
            done();
            assertEquals(1, site.hits("/slow.html"));
            assertEquals(2, Db.books(null, null).size());
        }
    }

    @Test public void clipboardLinkRendersScriptAndReimportKeepsOneBookAndItsLabel() throws Exception {
        try (MiniSite site = new MiniSite()) {
            String url = site.url("/rendered-entry");
            paste(url);
            shown(R.string.sh_link_explain);
            assertEquals(0, site.hits("/rendered-entry"));
            tap(R.string.sh_import_now);
            shown(R.string.sh_import_success);
            done();
            Book book = Db.books(null, null).get(0);
            assertTrue(book.inShelf && !book.local());
            assertTrue(Library.loadChapter(book, Db.chapterAt(book.id, 0), false).contains(MiniSite.paragraph(42)));
            assertEquals(1, site.hits("/rendered-entry"));
            assertEquals(0, site.hits("/rendered-entry-2"));
            assertEquals(0, site.hits("/favicon.ico"));
            Library.renameBook(book.id, "My title");
            importLink(url);
            shown(R.string.sh_already_imported);
            done();
            assertEquals(1, Db.books(null, null).size());
            assertEquals("My title", Db.book(book.id).title);
            assertEquals(0, site.hits("/rendered-entry-2"));
        }
    }

    @Test public void catalogueLinkDoesNotFetchChaptersOrSaveBrowsingHistory() throws Exception {
        try (MiniSite site = new MiniSite()) {
            importLink(site.url("/parts/1.html"));
            shown(R.string.sh_import_success);
            done();
            assertEquals(1, Db.books(null, null).size());
            Book book = Db.books(null, null).get(0);
            assertEquals(4, book.chapterCount);
            assertEquals(0, Db.cachedCount(book.id));
            assertEquals(1, site.hits("/parts/1.html"));
            assertEquals(0, site.hits("/parts/2.html"));
            assertEquals(0, site.hits("/b/1.html"));
            assertEquals(0, Db.count("SELECT COUNT(*) FROM history"));
        }
    }

    @Test public void qrImageResultGoesThroughLinkConfirmationAndTheSameBackgroundBrowser() throws Exception {
        try (MiniSite site = new MiniSite()) {
            String link = site.url("/rendered-entry");
            int side = 240;
            BitMatrix code = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, side, side);
            Bitmap image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < side; y++) for (int x = 0; x < side; x++)
                image.setPixel(x, y, code.get(x, y) ? 0xff000000 : 0xffffffff);
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            image.compress(Bitmap.CompressFormat.PNG, 100, png);
            image.recycle();
            String decoded = ScanActivity.decode(png.toByteArray());
            assertEquals(link, decoded);
            // Supply the real decoder result at the camera activity boundary. Never touch a live camera.
            Intent reply = new Intent().putExtra(ScanActivity.EXTRA_TEXT, decoded);
            Instrumentation.ActivityMonitor monitor = SuiteRunner.I.addMonitor(ScanActivity.class.getName(),
                    new Instrumentation.ActivityResult(Activity.RESULT_OK, reply), true);
            try {
                Ui.main(() -> shelf.findViewById(R.id.emptyImport).performClick());
                tap(R.string.sh_import_qr);
                shown(R.string.sh_link_explain);
                assertEquals(1, monitor.getHits());
                assertEquals(0, site.hits("/rendered-entry"));
                tap(R.string.sh_import_now);
                shown(R.string.sh_import_success);
                done();
                assertEquals(1, site.hits("/rendered-entry"));
                assertEquals(0, site.hits("/rendered-entry-2"));
                assertEquals(1, Db.books(null, null).size());
            } finally {
                SuiteRunner.I.removeMonitor(monitor);
            }
        }
    }

    @Test public void folderPickerOpensFromShelfAndFilterStartsAtTheSearchField() throws Exception {
        assertTrue(Ui.get(() -> {
            int[] search = new int[2], chip = new int[2];
            ((android.view.View) shelf.findViewById(R.id.search).getParent()).getLocationOnScreen(search);
            shelf.findViewById(R.id.filterFolder).getLocationOnScreen(chip);
            return search[0] == chip[0];
        }));
        Instrumentation.ActivityMonitor monitor = SuiteRunner.I.addMonitor(FolderActivity.class.getName(), null, false);
        FolderActivity picker = null;
        try {
            Ui.main(() -> shelf.findViewById(R.id.btnMenu).performClick());
            tap(R.string.sh_import_folder);
            picker = (FolderActivity) monitor.waitForActivityWithTimeout(5000);
            assertNotNull(picker);
            assertNotNull(picker.findViewById(R.id.folderList));
            assertNotNull(picker.findViewById(R.id.folderRecursive));
            assertTrue(Db.books(null, null).isEmpty());
        } finally {
            Ui.finish(picker);
            SuiteRunner.I.removeMonitor(monitor);
        }
    }

    @Test public void storageScanHasItsOwnScreenAndCanFallBackToTheSystemPicker() throws Exception {
        IntentFilter filter = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        Instrumentation.ActivityMonitor picker = SuiteRunner.I.addMonitor(filter,
                new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true);
        Instrumentation.ActivityMonitor screen = SuiteRunner.I.addMonitor(BookScanActivity.class.getName(), null, false);
        BookScanActivity scan = null;
        try {
            Ui.main(() -> shelf.findViewById(R.id.btnMenu).performClick());
            tap(R.string.sh_scan_books);
            scan = (BookScanActivity) screen.waitForActivityWithTimeout(5000);
            assertNotNull(scan);
            assertNotNull(scan.findViewById(R.id.search));
            assertNotNull(scan.findViewById(R.id.scanSort));
            assertNotNull(scan.findViewById(R.id.scanFormat));
            assertNotNull(scan.findViewById(R.id.scanMinimum));
            // Either the permission rationale or the toolbar has an explicit file-picker shortcut.
            tap(R.string.sh_import_file);
            assertTrue(Ui.waitFor(5000, () -> picker.getHits() == 1 && shelf.hasWindowFocus()));
            assertTrue(Db.books(null, null).isEmpty());
        } finally {
            Ui.finish(scan);
            SuiteRunner.I.removeMonitor(screen);
            SuiteRunner.I.removeMonitor(picker);
        }
    }

    @Test public void fileSubmenuKeepsTheBatchPickerAndDeduplicatesSelection() throws Exception {
        File a = File.createTempFile("first", ".txt", App.I.getCacheDir());
        File b = File.createTempFile("second", ".txt", App.I.getCacheDir());
        try (FileOutputStream one = new FileOutputStream(a); FileOutputStream two = new FileOutputStream(b)) {
            one.write(MiniSite.paragraph(1).getBytes("UTF-8"));
            two.write(MiniSite.paragraph(2).getBytes("UTF-8"));
        }
        ClipData files = ClipData.newRawUri("Books", Uri.fromFile(a));
        files.addItem(new ClipData.Item(Uri.fromFile(b)));
        Intent reply = new Intent().setData(Uri.fromFile(a));
        reply.setClipData(files);
        IntentFilter filter = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        Instrumentation.ActivityMonitor picker = SuiteRunner.I.addMonitor(filter,
                new Instrumentation.ActivityResult(Activity.RESULT_OK, reply), true);
        try {
            Ui.main(() -> shelf.findViewById(R.id.emptyImport).performClick());
            tap(R.string.sh_import_file);
            assertTrue(Ui.waitFor(6000, () -> picker.getHits() == 1 && Db.books(null, null).size() == 2
                    && shelf.getFragmentManager().findFragmentByTag("bookImport") == null));
            for (Book b1 : Db.books(null, null)) assertTrue(b1.inShelf && b1.local());
        } finally {
            SuiteRunner.I.removeMonitor(picker);
            a.delete();
            b.delete();
        }
    }

    @Test public void cancelAndFailedRecognitionLeaveNoBookAndReleaseTheRenderer() throws Exception {
        try (MiniSite site = new MiniSite()) {
            importLink(site.url("/slow.html"));
            assertTrue(Ui.waitFor(3000, () -> site.hits("/slow.html") == 1));
            tap(R.string.cancel);
            assertTrue(Ui.waitFor(4000, shelf::hasWindowFocus));
            importLink(site.url("/portal/"));
            shown(R.string.sh_import_error);
            done();
            assertTrue(Db.books(null, null).isEmpty());
            importLink(site.url("/b/1.html"));
            shown(R.string.sh_import_success);
            done();
            assertEquals(1, Db.books(null, null).size());
            assertEquals(1, site.hits("/b/1.html"));
            assertEquals(0, site.hits("/b/2.html"));
            assertEquals(0, site.hits("/b/"));
        }
    }
}
