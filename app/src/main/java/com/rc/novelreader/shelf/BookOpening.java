package com.rc.novelreader.shelf;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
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
        FrameLayout root = activity.findViewById(android.R.id.content);
        String style = style();
        View decor = activity.getWindow().getDecorView();
        Drawable originalBackground = decor.getBackground();
        BitmapDrawable shelf = shelfBackground(activity);
        if (shelf != null) activity.getWindow().setBackgroundDrawable(shelf);
        if (hinged(style)) {
            HingedOpening opening = new HingedOpening(activity, root.getChildAt(0), book, source, style, () -> {
                if (shelf != null) activity.getWindow().setBackgroundDrawable(originalBackground);
            });
            root.addView(opening, new FrameLayout.LayoutParams(-1, -1));
            return;
        }
        ImageView cover = new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.FIT_XY);
        Covers.load(cover, book);
        root.addView(cover, new FrameLayout.LayoutParams(source[2], source[3]));
        root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                int[] location = new int[2];
                root.getLocationOnScreen(location);
                int left = source[0] - location[0], top = source[1] - location[1];
                int w = root.getWidth(), h = root.getHeight();
                cover.setPivotX(0);
                cover.setPivotY(0);
                ValueAnimator turn = ValueAnimator.ofFloat(0f, 1f);
                turn.setDuration(340);
                Rect clip = new Rect();
                turn.addUpdateListener(a -> {
                    float t = (float) a.getAnimatedValue();
                    int x = Math.round(left * (1 - t)), y = Math.round(top * (1 - t));
                    int width = Math.round(source[2] + (w - source[2]) * t);
                    int height = Math.round(source[3] + (h - source[3]) * t);
                    clip.set(x, y, x + width, y + height);
                    root.setClipBounds(clip);
                    drawDissolve(cover, t, clip);
                });
                turn.addListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator a) {
                        root.setClipBounds(null);
                        root.removeView(cover);
                        if (shelf != null) activity.getWindow().setBackgroundDrawable(originalBackground);
                    }
                });
                turn.start();
                return true;
            }
        });
    }

    private static BitmapDrawable shelfBackground(Activity activity) {
        View shelf = sourceShelf == null ? null : sourceShelf.get();
        View cover = liftedCover == null ? null : liftedCover.get();
        sourceShelf = null;
        liftedCover = null;
        return shelfBackground(activity, shelf, cover);
    }

    static BitmapDrawable shelfBackground(Activity activity, View shelf, View cover) {
        if (shelf == null || shelf.getWidth() < 2 || shelf.getHeight() < 2) return null;
        boolean hide = cover != null && cover.getRootView() == shelf && cover.getVisibility() == View.VISIBLE;
        try {
            int[] origin = new int[2];
            shelf.getLocationOnScreen(origin);
            int width = shelf.getWidth(), height = shelf.getHeight();
            Bitmap bitmap = Bitmap.createBitmap((width + 1) / 2, (height + 1) / 2, Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale((float) bitmap.getWidth() / width, (float) bitmap.getHeight() / height);
            // Once the spine moves, the space the book occupied on the shelf becomes visible again.
            if (hide) cover.setVisibility(View.INVISIBLE);
            shelf.draw(canvas);
            // The immersive reader can extend into a cutout that the shelf window avoided.
            // Keep the captured rectangle in screen coordinates, just like the lifted cover.
            View decor = activity.getWindow().getDecorView();
            return new BitmapDrawable(activity.getResources(), bitmap) {
                private final int[] location = new int[2];
                private final Rect target = new Rect(0, 0, width, height);

                @Override public void draw(Canvas c) {
                    decor.getLocationOnScreen(location);
                    target.offsetTo(origin[0] - location[0], origin[1] - location[1]);
                    c.drawColor(android.graphics.Color.BLACK);
                    c.drawBitmap(getBitmap(), null, target, getPaint());
                }
            };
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
