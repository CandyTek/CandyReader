package com.rc.novelreader.shelf;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.Settings;
import android.view.PixelCopy;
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

    private static WeakReference<View> capturing;
    private static Snapshot pending;
    private static final Runnable discard = () -> pending = null;

    public static final String STYLE_KEY = "debug_book_opening";

    public static String style() {
        String saved = App.prefs().getString(STYLE_KEY, null);
        return "dissolve".equals(saved) || hinged(saved) ? saved : "replica100";
    }

    private static boolean hinged(String style) {
        return "replica180".equals(style) || "replica100".equals(style);
    }

    private static float animationScale(Activity activity) {
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return 0;
        return Settings.Global.getFloat(activity.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
    }

    static void cancelCapture(Activity activity) {
        if (capturing != null && capturing.get() == activity.getWindow().getDecorView()) capturing = null;
    }

    public static void start(Activity activity, Intent intent, View cover) {
        View shelf = activity.getWindow().getDecorView();
        if (capturing != null && capturing.get() == shelf) return;
        if (animationScale(activity) <= 0 || cover.getWidth() == 0 || cover.getHeight() == 0) {
            activity.startActivity(intent, ActivityOptions.makeCustomAnimation(activity, 0, 0).toBundle());
            return;
        }
        int[] xy = new int[2];
        cover.getLocationOnScreen(xy);
        intent.putExtra("coverBounds", new int[]{xy[0], xy[1], cover.getWidth(), cover.getHeight()});
        View lifted = hinged(style()) ? cover : null;
        Snapshot shot = snapshot(shelf, Build.VERSION.SDK_INT >= 26);
        if (Build.VERSION.SDK_INT >= 26 && shot != null && shelf.isAttachedToWindow()) {
            // Window pixels include hardware outline clips, elevation shadows and the actual image crop.
            WeakReference<View> request = new WeakReference<>(shelf);
            capturing = request;
            try {
                PixelCopy.request(activity.getWindow(), shot.bitmap, result -> {
                    if (capturing != request) return;
                    capturing = null;
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (shelf.getWidth() != shot.width || shelf.getHeight() != shot.height) {
                        intent.removeExtra("coverBounds");
                        launch(activity, intent, null);
                    } else {
                        launch(activity, intent, shot.render(shelf, lifted, result == PixelCopy.SUCCESS));
                    }
                }, App.MAIN);
                return;
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                capturing = null;
            }
        }
        launch(activity, intent, shot == null ? null : shot.render(shelf, lifted, false));
    }

    private static void launch(Activity activity, Intent intent, Snapshot shot) {
        // Keep the frame out of the Intent and discard it if the reader cannot open this book.
        pending = shot;
        App.MAIN.removeCallbacks(discard);
        if (shot != null) App.MAIN.postDelayed(discard, 5000);
        activity.startActivity(intent, ActivityOptions.makeCustomAnimation(activity, 0, 0).toBundle());
    }

    public static void show(Activity activity, Book book) {
        int[] source = activity.getIntent().getIntArrayExtra("coverBounds");
        activity.getIntent().removeExtra("coverBounds");
        if (source == null || source.length != 4 || source[2] <= 0 || source[3] <= 0) return;
        Snapshot shot = pending;
        pending = null;
        App.MAIN.removeCallbacks(discard);
        float scale = animationScale(activity);
        if (scale <= 0) return;
        FrameLayout root = activity.findViewById(android.R.id.content);
        String style = style();
        View decor = activity.getWindow().getDecorView();
        Drawable originalBackground = decor.getBackground();
        BitmapDrawable shelf = shot == null ? null : shot.background(activity);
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
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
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

    /** Keep the text pixel-aligned on phone screens. One opaque RGB_565 frame costs about 4 MiB
     * at 1080p. On larger displays or a crowded heap, scale both axes by the same amount. */
    static double snapshotScale(int width, int height, long availableBytes) {
        long bytes = Math.min(6L * 1024 * 1024, availableBytes / 4);
        return Math.min(1, Math.sqrt(bytes / (2.0 * width * height)));
    }

    static BitmapDrawable shelfBackground(Activity activity, View shelf, View cover) {
        Snapshot shot = snapshot(shelf, false);
        return shot == null || shot.render(shelf, cover, false) == null ? null : shot.background(activity);
    }

    // A window copy in RGB_565 bands the gradients on generated jackets. Keep all color
    // channels when the native frame fits in one eighth of free memory (at most 12 MiB).
    static Bitmap.Config windowFormat(int width, int height, long available) {
        return 4L * width * height <= Math.min(12L * 1024 * 1024, available / 8)
                ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
    }

    private static Snapshot snapshot(View shelf, boolean copyWindow) {
        if (shelf == null || shelf.getWidth() < 2 || shelf.getHeight() < 2) return null;
        try {
            Runtime runtime = Runtime.getRuntime();
            long available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory();
            int w = shelf.getWidth(), h = shelf.getHeight();
            if (copyWindow && windowFormat(w, h, available) == Bitmap.Config.ARGB_8888) {
                try {
                    return new Snapshot(shelf, 1, Bitmap.Config.ARGB_8888);
                } catch (OutOfMemoryError ignored) {
                    // Retry at the smaller opaque frame budget.
                }
            }
            double scale = snapshotScale(w, h, available);
            return scale > 0 ? new Snapshot(shelf, scale, Bitmap.Config.RGB_565) : null;
        } catch (OutOfMemoryError | RuntimeException ignored) {
            return null;
        }
    }

    private static final class Snapshot {
        final Bitmap bitmap;
        final int[] origin = new int[2];
        final int width, height;

        Snapshot(View shelf, double scale, Bitmap.Config format) {
            shelf.getLocationOnScreen(origin);
            width = shelf.getWidth();
            height = shelf.getHeight();
            bitmap = Bitmap.createBitmap(Math.max(1, (int) (width * scale)),
                    Math.max(1, (int) (height * scale)), format);
            bitmap.setHasAlpha(false);
        }

        Snapshot render(View shelf, View cover, boolean copied) {
            boolean hide = cover != null && cover.getRootView() == shelf && cover.getVisibility() == View.VISIBLE;
            try {
                if (!copied || hide) {
                    Canvas canvas = new Canvas(bitmap);
                    canvas.scale((float) bitmap.getWidth() / width, (float) bitmap.getHeight() / height);
                    if (copied) {
                        // Only repaint the lifted book's slot, including its shadow. Never hide
                        // the book on screen while waiting for the window copy.
                        int[] xy = new int[2];
                        cover.getLocationOnScreen(xy);
                        int x = xy[0] - origin[0], y = xy[1] - origin[1], pad = App.dp(5);
                        canvas.clipRect(x - pad, y - pad, x + cover.getWidth() + pad, y + cover.getHeight() + pad);
                    }
                    if (hide) cover.setVisibility(View.INVISIBLE);
                    shelf.draw(canvas);
                }
                bitmap.prepareToDraw();
                return this;
            } catch (OutOfMemoryError | RuntimeException ignored) {
                return null;
            } finally {
                if (hide) cover.setVisibility(View.VISIBLE);
            }
        }

        BitmapDrawable background(Activity activity) {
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
            background.setFilterBitmap(bitmap.getWidth() != width || bitmap.getHeight() != height);
            return background;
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
