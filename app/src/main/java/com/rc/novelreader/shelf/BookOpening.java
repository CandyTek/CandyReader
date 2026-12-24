package com.rc.novelreader.shelf;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.rc.novelreader.App;
import com.rc.novelreader.data.Book;

import java.lang.ref.WeakReference;

/** Reveal the reader from the shelf cover while turning that cover around its spine. */
public final class BookOpening {
    private BookOpening() {}

    private static WeakReference<View> sourceShelf, liftedCover;

    public static final String STYLE_KEY = "debug_book_opening";

    public static String style() {
        String saved = App.prefs().getString(STYLE_KEY, null);
        return "dissolve".equals(saved) || hinged(saved) ? saved : "replica100";
    }

    private static boolean hinged(String style) {
        return "replica180".equals(style) || "replica100".equals(style);
    }

    public static ActivityOptions transition(Activity activity, View cover) {
        sourceShelf = new WeakReference<>(activity.getWindow().getDecorView());
        liftedCover = hinged(style()) ? new WeakReference<>(cover) : null;
        return ActivityOptions.makeCustomAnimation(activity, 0, 0);
    }

    public static void show(Activity activity, Book book) {
        int[] source = activity.getIntent().getIntArrayExtra("coverBounds");
        activity.getIntent().removeExtra("coverBounds");
        if (source == null || source.length != 4 || source[2] <= 0 || source[3] <= 0) return;
        float scale = Settings.Global.getFloat(activity.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        if (scale <= 0 || (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
            liftedCover = sourceShelf = null;
            return;
        }
        FrameLayout root = activity.findViewById(android.R.id.content);
        String style = style();
        View decor = activity.getWindow().getDecorView();
        Drawable originalBackground = decor.getBackground();
        BitmapDrawable shelf = shelfBackground(activity);
        if (shelf != null) activity.getWindow().setBackgroundDrawable(shelf);
        Runnable restore = () -> {
            if (shelf != null) activity.getWindow().setBackgroundDrawable(originalBackground);
        };
        if (hinged(style)) {
            HingedOpening opening = new HingedOpening(activity, root.getChildAt(0), book, source, style);
            root.addView(opening, new FrameLayout.LayoutParams(-1, -1));
            new Frames(opening, scale * ("replica180".equals(style) ? 760 : 660), opening::position, restore);
            return;
        }
        ImageView cover = new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.FIT_XY);
        Covers.load(cover, book);
        root.addView(cover, new FrameLayout.LayoutParams(source[2], source[3]));
        cover.setPivotX(0);
        cover.setPivotY(0);
        int[] location = new int[2];
        Rect clip = new Rect();
        new Frames(cover, scale * 340, t -> {
            root.getLocationOnScreen(location);
            int x = Math.round((source[0] - location[0]) * (1 - t));
            int y = Math.round((source[1] - location[1]) * (1 - t));
            int width = Math.round(source[2] + (root.getWidth() - source[2]) * t);
            int height = Math.round(source[3] + (root.getHeight() - source[3]) * t);
            clip.set(x, y, x + width, y + height);
            root.setClipBounds(clip);
            drawDissolve(cover, t, clip);
        }, () -> {
            root.setClipBounds(null);
            restore.run();
        });
    }

    private interface Frame { void draw(float progress); }

    /** Window startup and the first chapter layout can take longer than the entire animation.
     * Count visible frames only and bound the jump after a slow draw. */
    private static final class Frames implements ViewTreeObserver.OnPreDrawListener,
            ViewTreeObserver.OnWindowFocusChangeListener, View.OnAttachStateChangeListener {
        private final View cover;
        private final float duration;
        private final Frame frame;
        private final Runnable restore;
        private final AccelerateDecelerateInterpolator curve = new AccelerateDecelerateInterpolator();
        private long previous;
        private float elapsed;

        Frames(View cover, float duration, Frame frame, Runnable restore) {
            this.cover = cover;
            this.duration = duration;
            this.frame = frame;
            this.restore = restore;
            cover.addOnAttachStateChangeListener(this);
            if (cover.isAttachedToWindow()) onViewAttachedToWindow(cover);
        }

        @Override public void onViewAttachedToWindow(View v) {
            v.getViewTreeObserver().addOnPreDrawListener(this);
            v.getViewTreeObserver().addOnWindowFocusChangeListener(this);
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            previous = 0;
            if (focused) cover.postInvalidateOnAnimation();
        }

        @Override public boolean onPreDraw() {
            if (cover.getWidth() <= 0 || cover.getHeight() <= 0) return true;
            if (cover.hasWindowFocus()) {
                long now = AnimationUtils.currentAnimationTimeMillis();
                if (previous != 0) elapsed += Math.min(40, Math.max(0, now - previous));
                previous = now;
                if (elapsed >= duration) {
                    ((ViewGroup) cover.getParent()).removeView(cover);
                    return true;
                }
                cover.postInvalidateOnAnimation();
            }
            frame.draw(curve.getInterpolation(elapsed / duration));
            return true;
        }

        @Override public void onViewDetachedFromWindow(View v) {
            v.removeOnAttachStateChangeListener(this);
            ViewTreeObserver observer = v.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.removeOnPreDrawListener(this);
                observer.removeOnWindowFocusChangeListener(this);
            }
            restore.run();
        }
    }

    private static BitmapDrawable shelfBackground(Activity activity) {
        View shelf = sourceShelf == null ? null : sourceShelf.get();
        View cover = liftedCover == null ? null : liftedCover.get();
        sourceShelf = null;
        liftedCover = null;
        return shelfBackground(activity, shelf, cover);
    }

    /** Keep the text pixel-aligned on phone screens. One opaque RGB_565 frame costs about 4 MiB
     * at 1080p. On larger displays or a crowded heap, scale both axes by the same amount. */
    static double snapshotScale(int width, int height, long availableBytes) {
        long bytes = Math.min(6L * 1024 * 1024, availableBytes / 4);
        return Math.min(1, Math.sqrt(bytes / (2.0 * width * height)));
    }

    static BitmapDrawable shelfBackground(Activity activity, View shelf, View cover) {
        if (shelf == null || shelf.getWidth() < 2 || shelf.getHeight() < 2) return null;
        boolean hide = cover != null && cover.getRootView() == shelf && cover.getVisibility() == View.VISIBLE;
        try {
            int[] origin = new int[2];
            shelf.getLocationOnScreen(origin);
            int width = shelf.getWidth(), height = shelf.getHeight();
            Runtime runtime = Runtime.getRuntime();
            long available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory();
            double scale = snapshotScale(width, height, available);
            if (scale <= 0) return null;
            Bitmap bitmap = Bitmap.createBitmap(Math.max(1, (int) (width * scale)),
                    Math.max(1, (int) (height * scale)), Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(bitmap);
            if (scale < 1) canvas.scale((float) bitmap.getWidth() / width, (float) bitmap.getHeight() / height);
            // Once the spine moves, the space the book occupied on the shelf becomes visible again.
            if (hide) cover.setVisibility(View.INVISIBLE);
            shelf.draw(canvas);
            bitmap.prepareToDraw();
            // The immersive reader can extend into a cutout that the shelf window avoided.
            // Keep the captured rectangle in screen coordinates, just like the lifted cover.
            View decor = activity.getWindow().getDecorView();
            BitmapDrawable background = new BitmapDrawable(activity.getResources(), bitmap) {
                private final int[] location = new int[2];
                private final Rect target = new Rect(0, 0, width, height);

                @Override public void draw(Canvas c) {
                    decor.getLocationOnScreen(location);
                    target.offsetTo(origin[0] - location[0], origin[1] - location[1]);
                    c.drawColor(android.graphics.Color.BLACK);
                    c.drawBitmap(getBitmap(), null, target, getPaint());
                }
            };
            background.setFilterBitmap(scale < 1);
            return background;
        } catch (OutOfMemoryError | RuntimeException ignored) {
            return null;
        } finally {
            if (hide) cover.setVisibility(View.VISIBLE);
        }
    }

    private static void drawDissolve(ImageView cover, float t, Rect clip) {
        // Keep the jacket's proportions as the shelf rectangle grows into the reader window.
        float scale = Math.max((float) clip.width() / cover.getWidth(), (float) clip.height() / cover.getHeight());
        float left = clip.exactCenterX() - cover.getWidth() * scale / 2;
        float top = clip.exactCenterY() - cover.getHeight() * scale / 2;
        cover.setScaleX(scale);
        cover.setScaleY(scale);
        cover.setAlpha(1f - t);
        cover.setTranslationX(left);
        cover.setTranslationY(top);
    }
}
