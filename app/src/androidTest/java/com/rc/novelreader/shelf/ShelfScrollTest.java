package com.rc.novelreader.shelf;

import android.database.DataSetObserver;
import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.GridView;
import android.widget.ImageView;
import android.graphics.drawable.BitmapDrawable;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.testing.Ui;
import com.rc.novelreader.testing.MiniSite;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class ShelfScrollTest {
    private ShelfActivity shelf;
    private GridView grid;

    @Before public void setup() {
        SQLiteDatabase db = Db.get();
        db.beginTransaction();
        try {
            for (int i = 0; i < 307; i++) {
                Book b = new Book();
                b.urlKey = "local:scroll-test-" + i;
                b.title = (i % 2 == 0 ? "海上来信" : "沿着山间小路走到海边以后才读到的那一封很长很长的信") + i;
                b.rating = i % 2 == 0 ? 0 : 5;
                b.inShelf = true;
                b.lastReadAt = 10000 - i;
                Db.insert(b);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        shelf = Ui.launch(ShelfActivity.class);
        grid = shelf.findViewById(R.id.grid);
        assertTrue(Ui.waitFor(5000, () -> grid.getChildCount() >= 3));
    }

    @After public void cleanup() {
        Ui.finish(shelf);
        Db.get().delete("books", "urlKey LIKE 'local:scroll-test-%'", null);
    }

    @Test public void titlesKeepProgressCloseWithoutChangingRowHeight() {
        Ui.main(() -> {
            View a = grid.getChildAt(0), b = grid.getChildAt(1);
            assertEquals(a.getHeight(), b.getHeight(), 1);
            for (View cell : new View[]{a, b}) {
                android.widget.TextView title = cell.findViewById(R.id.title);
                View progress = cell.findViewById(R.id.sub);
                assertTrue(title.getHeight() < (title.getLineCount() + 1) * title.getLineHeight());
                assertTrue(progress.getTop() - title.getBottom() <= App.dp(4));
            }
        });
    }

    @Test public void longPressRatesAndClearsWithoutRemovingTheBook() throws Exception {
        long id = Ui.get(() -> {
            long first = grid.getItemIdAtPosition(0);
            grid.getOnItemLongClickListener().onItemLongClick(grid, grid.getChildAt(0), 0, first);
            return first;
        });
        Ui.tapText(shelf.getString(R.string.sh_stars, 4));
        assertTrue(Ui.waitFor(3000, () -> Db.book(id).rating == 4));
        Ui.tapText(shelf.getString(R.string.sh_clear_rating));
        assertTrue(Ui.waitFor(3000, () -> Db.book(id).rating == 0));
        Ui.tapText(shelf.getString(R.string.pin));
        assertTrue(Ui.waitFor(3000, () -> Db.book(id).pinned));
    }

    private void touch(long down, int action, float y) {
        touch(down, action, .5f, y);
    }

    private void touch(long down, int action, float x, float y) {
        Ui.main(() -> {
            MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, grid.getWidth() * x,
                    grid.getHeight() * y, 0);
            grid.dispatchTouchEvent(e);
            e.recycle();
        });
    }

    private void swipe(float from, float to, int steps, long delay, boolean progress) {
        long down = SystemClock.uptimeMillis();
        touch(down, MotionEvent.ACTION_DOWN, from);
        for (int i = 1; i <= steps; i++) {
            Ui.sleep(delay);
            touch(down, MotionEvent.ACTION_MOVE, from + (to - from) * i / steps);
            if (progress) Events.post(Events.CACHE, 1);
        }
        touch(down, MotionEvent.ACTION_UP, to);
    }

    private void flingToEdge(int direction) {
        float from = direction > 0 ? .85f : .12f;
        // Scrollbar offsets round to the edge while some padding is still off-screen.
        for (int i = 0; i < 80 && Ui.get(() -> grid.canScrollList(direction)); i++)
            swipe(from, .97f - from, 4, 15, false);
        assertTrue("flings reach the edge", Ui.waitFor(5000, () -> !grid.canScrollList(direction)));
    }

    @Test public void reverseWithoutLiftingAtBothEdges() {
        for (int direction : new int[]{-1, 1}) {
            flingToEdge(direction);
            long down = SystemClock.uptimeMillis();
            touch(down, MotionEvent.ACTION_DOWN, .5f);
            float turn = .5f - direction * .24f;
            touch(down, MotionEvent.ACTION_MOVE, turn);
            touch(down, MotionEvent.ACTION_MOVE, turn - direction * .05f);
            // Reverse just a short distance, still well beyond the original down point.
            touch(down, MotionEvent.ACTION_MOVE, turn + direction * .03f);
            assertTrue("first inward move at edge " + direction, Ui.get(() -> grid.canScrollList(direction)));
            touch(down, MotionEvent.ACTION_UP, turn + direction * .03f);
        }
    }

    @Test public void freshDragFromEdgePaddingMovesTheFirstTime() {
        for (int direction : new int[]{-1, 1}) {
            flingToEdge(direction);
            long down = SystemClock.uptimeMillis();
            float start = Ui.get(() -> direction < 0 ? (grid.getPaddingTop() - 1f) / grid.getHeight()
                    : 1f - (grid.getPaddingBottom() - 1f) / grid.getHeight());
            touch(down, MotionEvent.ACTION_DOWN, start);
            // Move outward, then back into the shelf on the same contact.
            touch(down, MotionEvent.ACTION_MOVE, start - direction * .16f);
            touch(down, MotionEvent.ACTION_MOVE, start - direction * .04f);
            assertTrue("a drag beginning in edge padding must leave edge " + direction,
                    Ui.get(() -> grid.canScrollList(direction)));
            touch(down, MotionEvent.ACTION_UP, start - direction * .04f);
        }
    }

    @Test public void newTouchDragsAwayAsSoonAsAFlingReachesEitherEnd() {
        for (int direction : new int[]{1, -1, 1, -1}) {
            flingToEdge(direction);
            long down = SystemClock.uptimeMillis();
            touch(down, MotionEvent.ACTION_DOWN, .5f);
            touch(down, MotionEvent.ACTION_MOVE, .5f + direction * .04f);
            touch(down, MotionEvent.ACTION_MOVE, .5f + direction * .08f);
            assertTrue("fresh inward drag at edge " + direction, Ui.get(() -> grid.canScrollList(direction)));
            touch(down, MotionEvent.ACTION_UP, .5f + direction * .08f);
        }
    }

    @Test public void touchStopsFlingWhileEdgePaddingIsOnlyPartlyVisible() {
        for (int direction : new int[]{-1, 1}) {
            flingToEdge(direction);
            long down = SystemClock.uptimeMillis();
            int top = Ui.get(() -> {
                grid.smoothScrollBy(0, 0);
                int padding = direction < 0 ? grid.getPaddingTop() : grid.getPaddingBottom();
                grid.scrollListBy(-direction * padding / 2);
                assertTrue(grid.canScrollList(direction));
                int position = grid.getChildAt(0).getTop();
                grid.fling(direction * 5000);
                // Catch the fling before its first animation frame.
                MotionEvent e = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN,
                        grid.getWidth() / 2f, grid.getHeight() / 2f, 0);
                grid.dispatchTouchEvent(e);
                e.recycle();
                return position;
            });
            Ui.sleep(80);
            assertEquals("old fling moved under the new finger at edge " + direction,
                    top, (int) Ui.get(() -> grid.getChildAt(0).getTop()));
            touch(down, MotionEvent.ACTION_MOVE, .5f + direction * .08f);
            assertTrue(Ui.get(() -> direction * (top - grid.getChildAt(0).getTop()) < 0));
            touch(down, MotionEvent.ACTION_UP, .5f + direction * .08f);
        }
    }

    private void press(float x, float y, boolean hold) {
        long down = SystemClock.uptimeMillis();
        touch(down, MotionEvent.ACTION_DOWN, x, y);
        Ui.sleep(hold ? ViewConfiguration.getLongPressTimeout() + 150 : 40);
        touch(down, MotionEvent.ACTION_UP, x, y);
        Ui.sleep(ViewConfiguration.getPressedStateDuration() + 60);
    }

    @Test public void edgePaddingCannotClickOrLongPressABook() {
        AtomicInteger clicks = new AtomicInteger(), holds = new AtomicInteger();
        Ui.main(() -> {
            grid.setOnItemClickListener((p, v, pos, id) -> clicks.incrementAndGet());
            grid.setOnItemLongClickListener((p, v, pos, id) -> {
                holds.incrementAndGet();
                return true;
            });
        });
        for (int direction : new int[]{-1, 1}) {
            flingToEdge(direction);
            float gap = direction < 0 ? .001f : .999f;
            press(.5f, gap, false);
            press(.5f, gap, true);
        }
        assertEquals(0, clicks.get());
        assertEquals(0, holds.get());
        float[] book = Ui.get(() -> {
            View last = grid.getChildAt(grid.getChildCount() - 1);
            return new float[]{last.getX() / grid.getWidth() + last.getWidth() * .5f / grid.getWidth(),
                    (last.getTop() + last.getHeight() * .5f) / grid.getHeight()};
        });
        press(book[0], book[1], false);
        press(book[0], book[1], true);
        assertEquals(1, clicks.get());
        assertEquals(1, holds.get());
    }

    @Test public void slowDragAndFastReversalsStayWithinTheShelf() {
        swipe(.80f, .18f, 16, 22, true);
        assertTrue("a slow drag must move past the first row", Ui.get(() -> grid.getFirstVisiblePosition()) > 0);
        for (int i = 0; i < 4; i++) {
            swipe(.85f, .12f, 4, 15, false);
            swipe(.12f, .85f, 4, 15, false);
        }
        flingToEdge(1);
        assertEquals(306, (int) Ui.get(() -> grid.getLastVisiblePosition()));
        flingToEdge(-1);
        assertTrue("flings return to the first row", Ui.waitFor(5000, () -> !grid.canScrollVertically(-1)
                && grid.getScrollY() == 0));
        assertEquals(0, (int) Ui.get(() -> grid.getFirstVisiblePosition()));
        assertEquals((int) Ui.get(() -> grid.getPaddingTop()), (int) Ui.get(() -> grid.getChildAt(0).getTop()));
        int spread = Ui.get(() -> {
            int height = grid.getChildAt(0).getHeight();
            int delta = 0;
            for (int i = 1; i < grid.getChildCount(); i++)
                delta = Math.max(delta, Math.abs(height - grid.getChildAt(i).getHeight()));
            return delta;
        });
        assertEquals("book cell heights differ (px)", 0, spread);
    }

    @Test public void progressUpdatesDoNotRebindTheGridDuringADrag() {
        AtomicInteger changes = new AtomicInteger();
        Ui.main(() -> grid.getAdapter().registerDataSetObserver(new DataSetObserver() {
            @Override public void onChanged() { changes.incrementAndGet(); }
        }));
        swipe(.80f, .18f, 16, 22, true);
        assertEquals("cache progress must not invalidate the entire shelf", 0, changes.get());
    }

    @Test public void bookChangesWaitForTheFingerAndThenUpdateTheShelf() {
        long down = SystemClock.uptimeMillis();
        touch(down, MotionEvent.ACTION_DOWN, .85f);
        touch(down, MotionEvent.ACTION_MOVE, .70f);
        touch(down, MotionEvent.ACTION_MOVE, .55f);
        Db.get().execSQL("UPDATE books SET inShelf=0 WHERE urlKey='local:scroll-test-306'");
        Events.post(Events.SHELF, 0);
        Ui.sleep(100);
        assertEquals(307, (int) Ui.get(() -> grid.getCount()));
        touch(down, MotionEvent.ACTION_UP, .55f);
        assertTrue(Ui.waitFor(5000, () -> grid.getCount() == 306));
    }

    @Test public void aShortShelfStaysAtTheTopWhenPulled() {
        Db.get().execSQL("UPDATE books SET inShelf=0 WHERE urlKey LIKE 'local:scroll-test-%' AND urlKey<>'local:scroll-test-0'");
        Events.post(Events.SHELF, 0);
        assertTrue(Ui.waitFor(5000, () -> grid.getCount() == 1 && grid.getChildCount() == 1));
        long down = SystemClock.uptimeMillis();
        touch(down, MotionEvent.ACTION_DOWN, .12f);
        touch(down, MotionEvent.ACTION_MOVE, .40f);
        touch(down, MotionEvent.ACTION_MOVE, .85f);
        assertEquals((int) Ui.get(() -> grid.getPaddingTop()),
                (int) Ui.get(() -> grid.getChildAt(0).getTop() - grid.getScrollY()));
        touch(down, MotionEvent.ACTION_UP, .85f);
    }

    @Test public void shelfUsesSavedCoversWithoutFetchingEvenWithLegacyPreference() throws Exception {
        boolean old = App.prefs().getBoolean("load_covers", false);
        try (MiniSite site = new MiniSite()) {
            App.prefs().edit().putBoolean("load_covers", true).commit();
            Book jacket = new Book(), plain = new Book();
            jacket.title = "海边";
            jacket.cover = site.url("/covers/jacket.png");
            jacket.detailUrl = site.url("/b/");
            plain.title = "山里";
            ImageView first = Ui.get(() -> new ImageView(grid.getContext()));
            ImageView second = Ui.get(() -> new ImageView(grid.getContext()));
            Ui.main(() -> {
                Covers.store(jacket.cover, android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), 0);
                Covers.load(first, jacket);
                Covers.load(second, jacket);
                Covers.load(first, plain);
            });
            assertTrue(Ui.waitFor(10000, () -> second.getDrawable() instanceof BitmapDrawable));
            assertTrue(Ui.get(() -> first.getDrawable() instanceof Covers.TitleCover));
            assertEquals(0, site.hits("/covers/jacket.png"));
        } finally {
            App.prefs().edit().putBoolean("load_covers", old).commit();
        }
    }
}
