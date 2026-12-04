package com.rc.novelreader.reader;

import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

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

public class HideSelectionTest {
    private static final String WORD = "Watermark";
    private ReaderActivity reader;

    private void open(long id) {
        reader = Ui.launch(new Intent(App.I, ReaderActivity.class).putExtra("book", id).putExtra("chapter", 1));
        assertTrue(Ui.waitFor(10000, () -> reader.shownText(0) != null && reader.shownText(1) != null
                && reader.shownText(2) != null && !reader.page.isLoading()));
    }

    private static View findLabel(View view, String label) {
        if (view instanceof TextView && label.contentEquals(((TextView) view).getText()) && view.isShown()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findLabel(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void touch(long down, int action, int[] point) {
        Ui.main(() -> {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point[0], point[1], 0);
            reader.page.dispatchTouchEvent(event);
            event.recycle();
        });
    }

    @Test public void hidingAWordKeepsAdjacentLinesAndTheReadingPosition() throws Exception {
        StringBuilder book = new StringBuilder();
        String opening = "门外的风渐渐安静下来了。";
        for (int chapter = 1; chapter <= 3; chapter++) {
            book.append("第").append(chapter).append("章 归来\n\n").append(opening).append('\n');
            book.append("左岸 ").append(WORD).append(" 右岸\n");
            for (int i = 0; i < 60; i++) book.append("山路边有一间木屋，第").append(chapter).append("天亮起了第")
                    .append(i).append("盏灯。\n");
        }
        File file = new File(App.I.getCacheDir(), "hide-selection.txt");
        long id;
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(book.toString().getBytes(StandardCharsets.UTF_8));
            }
            id = LocalBooks.importFile(App.I, Uri.fromFile(file));
        } finally {
            file.delete();
        }
        try {
            open(id);
            String before = Ui.get(() -> reader.shownText(1));
            assertTrue(before.contains(opening));
            int target = before.indexOf(WORD);
            assertTrue(target > 0);
            int anchor = target + WORD.length() + 4;
            Ui.main(() -> reader.jump(1, anchor));
            assertTrue(Ui.waitFor(5000, () -> !reader.page.isLoading()));
            int[] point = Ui.get(() -> {
                PageView p = reader.page;
                for (int y = 0; y < p.getHeight(); y += 5)
                    for (int x = 0; x < p.getWidth(); x += 8)
                        if (p.hit(x, y) == target + 2) return new int[]{x,y};
                return null;
            });
            assertNotNull(point);
            long down = SystemClock.uptimeMillis();
            touch(down, MotionEvent.ACTION_DOWN, point);
            assertTrue(Ui.waitFor(3000, () -> WORD.equals(reader.page.selectedText())));
            touch(down, MotionEvent.ACTION_UP, point);
            View hide = Ui.get(() -> findLabel(reader.getWindow().getDecorView(), reader.getString(R.string.rd_hide)));
            assertNotNull(hide);
            Ui.main(hide::performClick);
            assertTrue(Ui.waitFor(5000, () -> !reader.page.isLoading() && reader.shownText(1) != null));
            String expected = before.replace(WORD, "");
            assertEquals(expected, Ui.get(() -> reader.shownText(1)));
            assertEquals(anchor - WORD.length(), (int) Ui.get(() -> reader.page.currentOffset()));
            assertFalse(Ui.get(() -> reader.page.hasSelection()));
            assertTrue(Library.cachedText(Db.chapters(id).get(1)).contains(WORD));
            Ui.finish(reader);
            reader = null;
            open(id);
            assertEquals(expected, Ui.get(() -> reader.shownText(1)));
        } finally {
            Ui.finish(reader);
            for (int i = TextRules.all().size() - 1; i >= 0; i--) {
                if (TextRules.all().get(i).book == id) TextRules.all().remove(i);
            }
            TextRules.save();
            Library.deleteBook(id);
        }
    }
}
