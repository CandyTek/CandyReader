package com.rc.novelreader.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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
