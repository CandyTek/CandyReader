package com.rc.novelreader.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

import com.rc.novelreader.util.BookFiles.Entry;
import com.rc.novelreader.util.BookFiles.Format;
import com.rc.novelreader.util.BookFiles.Order;

import static org.junit.Assert.*;

public class BookFilesTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    private File make(File root, String path) throws IOException {
        File book = new File(root, path);
        book.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(book)) { out.write(1); }
        return book.getCanonicalFile();
    }

    @Test public void walkFindsSupportedBooksAcrossVolumesAndDoesNotDuplicateNestedPaths() throws Exception {
        File first = storage.newFolder("main"), card = storage.newFolder("card");
        File txt = make(first, "Download/books/First.TxT");
        File epub = make(first, "Android/media/app/Second.epub");
        File docx = make(card, "Third.DOCX");
        File pdf = make(card, "books/Fourth.pdf");
        make(first, "Android/data/app/private.txt");
        make(first, "Android/obb/app/private.epub");
        make(first, "Download/book.txt.bak");
        make(first, "Download/.trashed-1234-book.pdf");
        storage.newFile("main/Empty.epub");
        List<BookFiles.Entry> books = BookFiles.find(Arrays.asList(first, card, null, txt.getParentFile(), first),
                count -> true);
        assertEquals(4, books.size());
        assertEquals(txt, books.get(0).file);
        assertEquals(pdf, books.get(1).file);
        assertEquals(epub, books.get(2).file);
        assertEquals(docx, books.get(3).file);
        assertEquals(1, books.get(0).size);
        assertEquals(Format.TXT, books.get(0).format);
        assertEquals(Format.PDF, books.get(1).format);
        assertEquals(Format.EPUB, books.get(2).format);
        assertEquals(Format.DOCX, books.get(3).format);
        assertEquals(txt.lastModified(), books.get(0).modified);
    }

    @Test public void folderSearchStaysInsideTheSelectedPathAndRecursionIsOptional() throws Exception {
        File root = storage.newFolder("shared").getCanonicalFile();
        File direct = make(root, "Books/First.txt");
        make(root, "Books/Other/Second.epub");
        make(root, "Elsewhere/Third.docx");
        File chosen = direct.getParentFile();
        List<File> volumes = Collections.singletonList(root);
        assertTrue(BookFiles.sharedFolder(volumes, root));
        assertTrue(BookFiles.sharedFolder(volumes, chosen));
        assertFalse(BookFiles.sharedFolder(volumes, storage.newFolder("shared2").getCanonicalFile()));
        assertFalse(BookFiles.sharedFolder(volumes, direct));
        assertFalse(BookFiles.sharedFolder(volumes, new File(chosen, "../Elsewhere")));
        List<File> scope = Collections.singletonList(chosen);
        List<Entry> books = BookFiles.find(scope, false, count -> true);
        assertEquals(1, books.size());
        assertEquals(direct, books.get(0).file);
        assertEquals(2, BookFiles.find(scope, true, count -> true).size());
    }

    @Test public void filterUsesMetadataAndCombinesNameFolderTypeAndInclusiveSize() {
        Entry a = new Entry(new File("Reading/a.TxT"), 1023, 50, Format.TXT);
        Entry b = new Entry(new File("Reading/B.epub"), 1024, 40, Format.EPUB);
        Entry c = new Entry(new File("Reading/c.pdf"), 4096, 30, Format.PDF);
        Entry d = new Entry(new File("Other/D.epub"), 2048, 20, Format.EPUB);
        Entry e = new Entry(new File("Other/reading.EPUB"), 4096, 10, Format.EPUB);
        List<Entry> all = Arrays.asList(a, b, c, d, e);
        assertEquals(Arrays.asList(e, b), BookFiles.filter(all, "  rEaDinG ", EnumSet.of(Format.TXT, Format.EPUB),
                1024, Order.SIZE_DESC));
        assertEquals(Arrays.asList(a, b, c, d, e), all);
        assertTrue(BookFiles.filter(all, "missing", Collections.emptySet(), 0, Order.DATE_ASC).isEmpty());
    }

    @Test public void ascendingDescendingAndStableTiesForEveryOrder() {
        Entry a = new Entry(new File("x/A.txt"), 2048, 30, Format.TXT);
        Entry b = new Entry(new File("x/B.txt"), 1024, 50, Format.TXT);
        Entry c = new Entry(new File("y/B.txt"), 1024, 50, Format.TXT);
        Entry d = new Entry(new File("y/C.txt"), 4096, 20, Format.TXT);
        List<Entry> all = Arrays.asList(d, a, c, b);
        assertEquals(Arrays.asList(a, b, c, d), ordered(all, Order.NAME_ASC));
        assertEquals(Arrays.asList(d, c, b, a), ordered(all, Order.NAME_DESC));
        assertEquals(Arrays.asList(d, a, b, c), ordered(all, Order.SIZE_DESC));
        assertEquals(Arrays.asList(b, c, a, d), ordered(all, Order.SIZE_ASC));
        assertEquals(Arrays.asList(b, c, a, d), ordered(all, Order.DATE_DESC));
        assertEquals(Arrays.asList(d, a, b, c), ordered(all, Order.DATE_ASC));
    }

    private static List<Entry> ordered(List<Entry> all, Order order) {
        return BookFiles.filter(all, "", Collections.emptySet(), 0, order);
    }

    @Test public void minimumSizeHandlesDecimalsBoundariesAndBadInput() {
        assertEquals(0, BookFiles.minimumBytes("0", true));
        assertEquals(1024, BookFiles.minimumBytes("1", false));
        assertEquals(103, BookFiles.minimumBytes(".1", false));
        assertEquals(1572864, BookFiles.minimumBytes("1.5", true));
        assertEquals(1572864, BookFiles.minimumBytes("1,5", true));
        assertEquals(BookFiles.MAX_BYTES, BookFiles.minimumBytes("200", true));
        assertEquals(BookFiles.MAX_BYTES, BookFiles.minimumBytes("204800", false));
        for (String value : Arrays.asList("", ".", "-1", "1.2.3", "NaN", "1e9", "200.001", "99999999999999"))
            assertEquals(value, -1, BookFiles.minimumBytes(value, true));
    }

    @Test public void cancelDiscardsPartialResults() throws Exception {
        File root = storage.getRoot();
        make(root, "One.txt");
        make(root, "sub/Two.txt");
        assertTrue(BookFiles.find(Collections.singletonList(root), count -> count == 0).isEmpty());
    }

    @Test public void shelfLinksDoNotStartSearchesOrAcceptNonWebQrCodes() {
        assertEquals("http://book.invalid/42", Urls.bookAddress(" book.invalid/42 "));
        assertEquals("https://book.invalid:8043/read?c=2", Urls.bookAddress("https://book.invalid:8043/read?c=2"));
        for (String input : new String[]{null, "", "a chapter", "line one\nline two", "file:///folder",
                "javascript:alert(1)", "https://", "http://user@book.invalid", "https://a.invalid:70000",
                "http://book.invalid/a\\b", "https://book.invalid/a b", "content://books/23"})
            assertNull(input, Urls.bookAddress(input));
    }
}
