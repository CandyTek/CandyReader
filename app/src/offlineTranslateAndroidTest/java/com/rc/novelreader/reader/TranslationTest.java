package com.rc.novelreader.reader;

import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.testing.Ui;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class TranslationTest {
    private ReaderActivity reader;

    private void open(long id) {
        reader = Ui.launch(new Intent(App.I, ReaderActivity.class).putExtra("book", id).putExtra("chapter", 0));
    }

    @Test public void readerStreamsChaptersKeepsOriginalAndRemembersThisBook() throws Exception {
        StringBuilder novel = new StringBuilder("Chapter 1 The House\n\n");
        for (int i = 1; i <= 18; ++i)
            novel.append("When she opened the door, a little white cat was sitting on the stairs in front of room ")
                    .append(i).append(".\n");
        novel.append("\nChapter 2 A Secret\n\n\"Please don't tell my father,\" she whispered.\n");
        File file = new File(App.I.getCacheDir(), "translation-test.txt");
        long id;
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(novel.toString().getBytes(StandardCharsets.UTF_8));
            }
            id = LocalBooks.importFile(App.I, Uri.fromFile(file));
        } finally {
            file.delete();
        }
        try {
            assertEquals(2, Db.chapters(id).size());
            open(id);
            assertTrue(Ui.waitFor(5000, () -> reader.shownText(0) != null));
            assertFalse(Ui.get(reader::translatingEnglish));
            String original = Ui.get(() -> reader.shownText(0));
            Ui.main(() -> {
                reader.jump(0, original.indexOf('\n') + 1);
            });
            assertTrue(Ui.waitFor(5000, () -> !reader.page.isLoading()));
            Ui.main(() -> {
                reader.page.settleMotion();
                reader.findViewById(R.id.btnMore).performClick();
            });
            Ui.tapText(App.I.getString(R.string.rd_offline_translate));
            assertTrue(Ui.waitFor(30000, () -> reader.page.translating() && reader.shownText(0).contains("猫")));
            assertEquals(Ui.get(() -> reader.shownText(0)).indexOf('\n') + 1, (int) Ui.get(() -> reader.page.currentOffset()));
            assertTrue(Ui.waitFor(30000, () -> !reader.page.translating() && reader.shownText(0).contains("18")));
            assertEquals(original, Library.cachedText(Db.chapters(id).get(0)));
            Ui.main(() -> reader.jump(1, 0));
            assertTrue(Ui.waitFor(15000, () -> reader.shownText(1) != null && reader.shownText(1).contains("父亲")));
            Ui.finish(reader);
            open(id);
            assertTrue(Ui.get(reader::translatingEnglish));
            // Switching back during a running translation must also discard any queued prefixes.
            assertTrue(Ui.waitFor(30000, () -> reader.page.translating()));
            Ui.main(() -> reader.translateEnglish(false));
            assertTrue(Ui.waitFor(5000, () -> original.equals(reader.shownText(0))));
            Ui.sleep(500);
            assertEquals(original, Ui.get(() -> reader.shownText(0)));
        } finally {
            Ui.finish(reader);
            Library.deleteBook(id);
        }
    }

    @Test public void narrativeAndDialogueUseBundledModel() {
        OfflineTranslation mt = new OfflineTranslation();
        try {
            long start = SystemClock.elapsedRealtime();
            String output = mt.translate("When she opened the door, a little white cat was sitting on the stairs.\n"
                    + "\"Please don't tell my father,\" she whispered.\n"
                    + "The clock in the hall struck twelve, and the lights went out one by one.\n"
                    + "He had promised to return before winter, but the river was already frozen.\n"
                    + "“Where have you been?” the old man asked.\n"
                    + "原文保留。", (n, size, prefix) -> true);
            Log.i("TranslationTest", (SystemClock.elapsedRealtime() - start) + " ms\n" + output);
            String[] lines = output.split("\n");
            assertEquals(6, lines.length);
            assertTrue(output, lines[0].contains("猫") && lines[0].contains("门") && lines[0].contains("楼梯"));
            assertTrue(output, lines[1].contains("父亲") || lines[1].contains("爸爸"));
            assertTrue(output, lines[3].contains("河") && lines[3].contains("冬"));
            assertEquals("原文保留。", lines[5]);
        } finally {
            mt.close();
        }
    }
}
