package com.rc.novelreader.shelf;

import android.app.Instrumentation.ActivityMonitor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.reader.PageView;
import com.rc.novelreader.reader.ReaderActivity;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.SuiteRunner;
import com.rc.novelreader.testing.Ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HingedOpeningTest {
    @Test public void shelfSnapshotClipsWideArtworkToTheSameRoundedCenterCrop() {
        ShelfActivity activity = Ui.launch(ShelfActivity.class);
        try {
            Ui.get(() -> {
                FrameLayout shelf = new FrameLayout(activity);
                shelf.setClipChildren(false);
                shelf.setBackgroundColor(Color.WHITE);
                CoverView cover = new CoverView(activity, null);
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                Bitmap art = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888);
                art.eraseColor(Color.RED);
                // Only the central 90 pixels fit the 3:4 shelf cover.
                android.graphics.Paint paint = new android.graphics.Paint();
                paint.setColor(Color.BLUE);
                new Canvas(art).drawRect(75, 0, 165, 120, paint);
                cover.setImageBitmap(art);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(90, 120);
                lp.leftMargin = 30;
                shelf.addView(cover, lp);
                shelf.measure(View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY));
                shelf.layout(0, 0, 150, 120);
                Bitmap frame = BookOpening.shelfBackground(activity, shelf, null).getBitmap();
                assertEquals(Color.WHITE, frame.getPixel(30, 0));
                assertEquals(Color.WHITE, frame.getPixel(119, 119));
                assertEquals(Color.WHITE, frame.getPixel(29, 60));
                assertEquals(Color.WHITE, frame.getPixel(120, 60));
                assertEquals(Color.BLUE, frame.getPixel(32, 60));
                assertEquals(Color.BLUE, frame.getPixel(117, 60));
                return null;
            });
        } finally {
            Ui.finish(activity);
        }
    }

    @Test public void shelfFrameKeepsFineDetailWithoutUnboundedBitmapAllocations() {
        long mib = 1024 * 1024;
        assertEquals(Bitmap.Config.ARGB_8888, BookOpening.windowFormat(1080, 2400, 128 * mib));
        assertEquals(Bitmap.Config.RGB_565, BookOpening.windowFormat(1080, 2400, 32 * mib));
        assertEquals(Bitmap.Config.RGB_565, BookOpening.windowFormat(3840, 2160, 512 * mib));
        assertEquals(1, BookOpening.snapshotScale(1080, 2400, 64 * mib), 0);
        double large = BookOpening.snapshotScale(3840, 2160, 128 * mib);
        assertTrue(large > .5 && 3840 * 2160 * large * large * 2 <= 6 * mib + 1);
        double tight = BookOpening.snapshotScale(1080, 1920, 8 * mib);
        assertTrue(tight > 0 && 1080 * 1920 * tight * tight * 2 <= 2 * mib + 1);
        ShelfActivity activity = Ui.launch(ShelfActivity.class);
        try {
            Ui.get(() -> {
                FrameLayout shelf = new FrameLayout(activity);
                shelf.setBackgroundColor(Color.WHITE);
                View stroke = new View(activity);
                stroke.setBackgroundColor(Color.BLACK);
                shelf.addView(stroke, 1, 80);
                View cover = new View(activity);
                cover.setBackgroundColor(Color.RED);
                shelf.addView(cover, 50, 80);
                shelf.measure(View.MeasureSpec.makeMeasureSpec(121, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(101, View.MeasureSpec.EXACTLY));
                shelf.layout(0, 0, 121, 101);
                BitmapDrawable frame = BookOpening.shelfBackground(activity, shelf, cover);
                assertNotNull(frame);
                Bitmap pixels = frame.getBitmap();
                assertEquals(121, pixels.getWidth());
                assertEquals(101, pixels.getHeight());
                assertEquals(Color.BLACK, pixels.getPixel(0, 10));
                assertEquals(Color.WHITE, pixels.getPixel(1, 10));
                assertEquals(View.VISIBLE, cover.getVisibility());
                return null;
            });
        } finally {
            Ui.finish(activity);
        }
    }

    @Test public void shelfOpeningCandidatesReachTheReaderAndReleaseTheCover() throws Exception {
        try (MiniSite site = new MiniSite()) {
            long id = Library.openFromDetail(PageFetcher.fetch(site.url("/b/"), null, false));
            Library.setShelf(id, true);
            ShelfActivity shelf = Ui.launch(ShelfActivity.class);
            GridView grid = shelf.findViewById(R.id.grid);
            try {
                assertTrue(Ui.waitFor(5000, () -> grid.getChildCount() == 1));
                // A hardware-only color distinguishes the displayed window from a software redraw.
                View marker = new View(shelf) {
                    @Override protected void onDraw(Canvas canvas) {
                        canvas.drawColor(canvas.isHardwareAccelerated() ? Color.BLUE : Color.RED);
                    }
                };
                Ui.main(() -> shelf.addContentView(marker, new FrameLayout.LayoutParams(40, 40, android.view.Gravity.CENTER)));
                assertTrue(Ui.waitFor(3000, () -> marker.getWidth() == 40 && marker.hasWindowFocus()));
                App.prefs().edit().remove(BookOpening.STYLE_KEY).commit();
                assertEquals("replica100", BookOpening.style());
                App.prefs().edit().putString(BookOpening.STYLE_KEY, "original").commit();
                assertEquals("replica100", BookOpening.style());
                String[] styles = {"dissolve", "replica180", "replica100"};
                float scale = android.provider.Settings.Global.getFloat(shelf.getContentResolver(),
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                for (int attempt = 0; attempt < 10; attempt++) {
                    String style = styles[attempt % styles.length];
                    App.prefs().edit().putString(BookOpening.STYLE_KEY, style).commit();
                    assertEquals(style, BookOpening.style());
                    ActivityMonitor monitor = SuiteRunner.I.addMonitor(ReaderActivity.class.getName(), null, false);
                    ReaderActivity reader = null;
                    try {
                        Ui.main(() -> grid.performItemClick(grid.getChildAt(0), 0, id));
                        reader = (ReaderActivity) monitor.waitForActivityWithTimeout(6000);
                        assertNotNull(style, reader);
                        FrameLayout root = reader.findViewById(android.R.id.content);
                        PageView page = reader.findViewById(R.id.page);
                        if (attempt < 2 && scale >= .5f && android.os.Build.VERSION.SDK_INT >= 26) {
                            Ui.get(() -> {
                                android.graphics.drawable.Drawable bg = root.getRootView().getBackground();
                                if (bg instanceof android.graphics.drawable.InsetDrawable)
                                    bg = ((android.graphics.drawable.InsetDrawable) bg).getDrawable();
                                assertTrue(style, bg instanceof BitmapDrawable);
                                Bitmap pixels = ((BitmapDrawable) bg).getBitmap();
                                int[] xy = new int[2];
                                marker.getLocationInWindow(xy);
                                int x = (xy[0] + 20) * pixels.getWidth() / marker.getRootView().getWidth();
                                int y = (xy[1] + 20) * pixels.getHeight() / marker.getRootView().getHeight();
                                assertEquals(style, marker.isHardwareAccelerated() ? Color.BLUE : Color.RED, pixels.getPixel(x, y));
                                return null;
                            });
                        }
                        // Opening used to finish before the window was visible, especially on busy launches.
                        int[] movingFrames = {0};
                        boolean[] busy = {attempt == 1 || attempt == 3};
                        ViewTreeObserver.OnDrawListener check = () -> {
                            if (!root.hasWindowFocus() || root.getChildCount() < 2) return;
                            android.graphics.Rect clip = root.getClipBounds();
                            float progress = clip == null ? root.getChildAt(0).getScaleX() : (float) clip.width() / root.getWidth();
                            if (busy[0] && progress < .4f) {
                                busy[0] = false;
                                android.os.SystemClock.sleep(450); // Simulate a long chapter arriving during startup.
                            }
                            if (progress > .4f && progress < .98f) movingFrames[0]++;
                        };
                        Ui.main(() -> root.getViewTreeObserver().addOnDrawListener(check));
                        assertTrue(style, Ui.waitFor(10000, () -> {
                            View content = root.getChildAt(0);
                            return root.getChildCount() == 1 && root.getClipBounds() == null && page.isShown()
                                    && !page.isLoading() && !page.isError()
                                    && content.getScaleX() == 1 && content.getScaleY() == 1 && content.getClipBounds() == null
                                    && content.getTranslationX() == 0 && content.getTranslationY() == 0;
                        }));
                        Ui.main(() -> root.getViewTreeObserver().removeOnDrawListener(check));
                        if (scale >= .5f) assertTrue(style + " attempt " + attempt, movingFrames[0] > 0);
                    } finally {
                        Ui.finish(reader);
                        SuiteRunner.I.removeMonitor(monitor);
                    }
                }
            } finally {
                App.prefs().edit().remove(BookOpening.STYLE_KEY).commit();
                Ui.finish(shelf);
                Library.deleteBook(id);
            }
        }
    }

    @Test public void solidCoverProjectsOutsideTheGrowingPageAndTurnsOver() {
        Ui.get(() -> {
            int width = 360, height = 600;
            for (String style : new String[]{"replica100", "replica180"}) {
                View page = new View(App.I);
                page.layout(0, 0, width, height);
                HingedOpening cover = new HingedOpening(App.I, page, new Book(), new int[]{160, 200, 150, 200}, style);
                cover.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                cover.layout(0, 0, width, height);
                Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(image);
                float t = "replica180".equals(style) ? .25f : .5f;
                cover.position(t);
                cover.draw(canvas);
                assertTrue(page.getScaleX() > .25f && page.getScaleX() < 1);
                assertEquals(page.getScaleX(), page.getScaleY(), .001f);
                // Above the flat paper the hinge stays clear, but the free corner must be visible and solid.
                float[] hinge = {0, 0};
                page.getMatrix().mapPoints(hinge);
                assertEquals(style, 160 * (1 - t), hinge[0], .01f);
                int row = Math.round(hinge[1]) - 4;
                assertEquals(0, Color.alpha(image.getPixel(Math.round(hinge[0]), row)));
                assertTrue(style, opaquePixelsOnRow(image, row) > 10);
                image.eraseColor(Color.TRANSPARENT);
                cover.position("replica180".equals(style) ? .55f : .75f);
                cover.draw(canvas);
                // A corner pinned to the screen just touches its border. An overhanging cover crosses it.
                assertTrue(style + " above viewport", opaquePixelsOnRow(image, 0) > 2);
                assertTrue(style + " below viewport", opaquePixelsOnRow(image, height - 1) > 2);
                image.eraseColor(Color.TRANSPARENT);
                cover.position("replica100".equals(style) ? .95f : .75f);
                cover.draw(canvas);
                hinge[0] = hinge[1] = 0;
                page.getMatrix().mapPoints(hinge);
                assertEquals(255, Color.alpha(image.getPixel((int) hinge[0] - 4, height / 2)));
                assertEquals(0, Color.alpha(image.getPixel((int) hinge[0] + 12, height / 2)));
                image.recycle();
            }
            return null;
        });
    }

    private static int opaquePixelsOnRow(Bitmap image, int row) {
        int count = 0;
        for (int x = 0; x < image.getWidth(); x++) {
            if (Color.alpha(image.getPixel(x, row)) == 255) count++;
        }
        return count;
    }
}
