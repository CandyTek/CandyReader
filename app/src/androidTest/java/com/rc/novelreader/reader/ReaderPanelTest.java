package com.rc.novelreader.reader;

import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.WindowInsets;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** A local book keeps the system-bar checks runnable on older Android releases. */
public class ReaderPanelTest {
    private static boolean labelsFit(ReaderActivity reader, int... ids) {
        for (int id : ids) {
            TextView action = reader.findViewById(id);
            if (action.getLineCount() != 1 || action.getLayout().getEllipsisCount(0) != 0) return false;
            int width = action.getWidth() - action.getCompoundPaddingLeft() - action.getCompoundPaddingRight();
            if (action.getLayout().getLineWidth(0) > width + 1) return false;
        }
        return true;
    }

    @Test public void readerControlsClearTheSystemBars() throws Exception {
        File file = File.createTempFile("panels", ".txt", App.I.getCacheDir());
        long id;
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(MiniSite.paragraph(1).getBytes(StandardCharsets.UTF_8));
            }
            id = LocalBooks.importFile(App.I, Uri.fromFile(file));
        } finally {
            file.delete();
        }
        ReaderActivity reader = Ui.launch(new Intent(App.I, ReaderActivity.class).putExtra("book", id));
        try {
            assertTrue(Ui.waitFor(10000, () -> !reader.page.isLoading() && reader.page.currentLayout() != null));
            Ui.main(reader::onCenterTap);
            assertTrue(Ui.waitFor(3000, () -> {
                WindowInsets bars = reader.page.getRootWindowInsets();
                View back = reader.findViewById(R.id.btnBack);
                View display = reader.findViewById(R.id.btnDisplay);
                if (bars == null || !back.isShown() || !display.isShown() || display.getHeight() == 0) return false;
                int[] pos = new int[2];
                back.getLocationInWindow(pos);
                if (pos[1] < bars.getStableInsetTop()) return false;
                display.getLocationInWindow(pos);
                return pos[1] + display.getHeight() <= display.getRootView().getHeight() - bars.getStableInsetBottom()
                        && labelsFit(reader, R.id.btnToc, R.id.btnNight, R.id.btnDisplay, R.id.btnSpeak, R.id.btnMore);
            }));
            Ui.main(() -> reader.findViewById(R.id.btnDisplay).performClick());
            assertTrue(Ui.waitFor(3000, () -> {
                View panel = reader.findViewById(R.id.displayPanel);
                WindowInsets bars = panel.getRootWindowInsets();
                return panel.isShown() && bars != null && panel.getPaddingBottom() >= bars.getStableInsetBottom()
                        && panel.getPaddingLeft() >= bars.getStableInsetLeft()
                        && panel.getPaddingRight() >= bars.getStableInsetRight()
                        && reader.findViewById(R.id.brightSeek).getWidth() >= App.dp(100)
                        && labelsFit(reader, R.id.brightSystem, R.id.modeCover, R.id.modeSlide, R.id.modeCurl,
                               R.id.modeNone, R.id.modeScroll, R.id.optVolume, R.id.optFont, R.id.optLayout);
            }));
        } finally {
            Ui.finish(reader);
            Library.deleteBook(id);
        }
    }
}
