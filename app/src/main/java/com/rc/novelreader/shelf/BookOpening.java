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
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.rc.novelreader.App;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.data.Book;

import java.lang.ref.WeakReference;

/** Reveal the reader from the shelf cover while turning that cover around its spine. */
public final class BookOpening {
    private BookOpening() {}

    private static WeakReference<View> sourceShelf, liftedCover;

    private static String style() {
        return BuildConfig.DEBUG ? App.prefs().getString("debug_book_opening", "original") : "original";
    }

    private static boolean hinged(String style) {
        return "spine".equals(style) || "replica180".equals(style) || "replica90".equals(style)
                || "replica100".equals(style);
    }

    public static ActivityOptions transition(Activity activity, View cover) {
        String style = style();
        if (BuildConfig.DEBUG && !"original".equals(style)) {
            sourceShelf = new WeakReference<>(activity.getWindow().getDecorView());
            liftedCover = hinged(style) ? new WeakReference<>(cover) : null;
            return ActivityOptions.makeCustomAnimation(activity, 0, 0);
        }
        return ActivityOptions.makeScaleUpAnimation(cover, 0, 0, cover.getWidth(), cover.getHeight());
    }

    public static void show(Activity activity, Book book) {
        int[] source = activity.getIntent().getIntArrayExtra("coverBounds");
        activity.getIntent().removeExtra("coverBounds");
        if (source == null || source.length != 4 || source[2] <= 0 || source[3] <= 0) return;
        FrameLayout root = activity.findViewById(android.R.id.content);
        String style = style();
        View decor = activity.getWindow().getDecorView();
        Drawable originalBackground = decor.getBackground();
        BitmapDrawable shelf = BuildConfig.DEBUG && !"original".equals(style) ? shelfBackground(activity) : null;
        if (shelf != null) activity.getWindow().setBackgroundDrawable(shelf);
        if (BuildConfig.DEBUG && hinged(style)) {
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
                cover.setCameraDistance(12f * Math.max(w, h));
                ValueAnimator turn = ValueAnimator.ofFloat(0f, 1f);
                turn.setDuration("original".equals(style) ? 320 : 340);
                Rect clip = new Rect();
                turn.addUpdateListener(a -> {
                    float t = (float) a.getAnimatedValue();
                    int x = Math.round(left * (1 - t)), y = Math.round(top * (1 - t));
                    int width = Math.round(source[2] + (w - source[2]) * t);
                    int height = Math.round(source[3] + (h - source[3]) * t);
                    clip.set(x, y, x + width, y + height);
                    root.setClipBounds(clip);
                    if (BuildConfig.DEBUG && !"original".equals(style)) {
                        drawCandidate(cover, style, t, clip);
                        return;
                    }
                    cover.setTranslationX(x);
                    cover.setTranslationY(y);
                    cover.setScaleX((float) width / source[2]);
                    cover.setScaleY((float) height / source[3]);
                    cover.setRotationY(-90 * t);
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
        if (shelf == null || shelf.getWidth() < 2 || shelf.getHeight() < 2) return null;
        boolean hide = cover != null && cover.getRootView() == shelf && cover.getVisibility() == View.VISIBLE;
        try {
            Bitmap bitmap = Bitmap.createBitmap(shelf.getWidth() / 2, shelf.getHeight() / 2, Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(.5f, .5f);
            // Once the spine moves, the space the book occupied on the shelf becomes visible again.
            if (hide) cover.setVisibility(View.INVISIBLE);
            shelf.draw(canvas);
            BitmapDrawable drawable = new BitmapDrawable(activity.getResources(), bitmap);
            drawable.setGravity(Gravity.FILL);
            return drawable;
        } catch (OutOfMemoryError | RuntimeException ignored) {
            return null;
        } finally {
            if (hide) cover.setVisibility(View.VISIBLE);
        }
    }

    private static void drawCandidate(ImageView cover, String style, float t, Rect clip) {
        // Keep the jacket's proportions as the shelf rectangle grows into the reader window.
        float scale = Math.max((float) clip.width() / cover.getWidth(), (float) clip.height() / cover.getHeight());
        float left = clip.exactCenterX() - cover.getWidth() * scale / 2;
        float top = clip.exactCenterY() - cover.getHeight() * scale / 2;
        cover.setScaleX(scale);
        cover.setScaleY(scale);
        if ("lift".equals(style)) {
            top -= t * t * cover.getHeight() * scale;
            cover.setAlpha(1f - 0.25f * t);
        } else cover.setAlpha(1f - t);
        cover.setTranslationX(left);
        cover.setTranslationY(top);
    }
}
