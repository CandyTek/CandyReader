package com.rc.novelreader.shelf;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.rc.novelreader.data.Book;

/** Reveal the reader from the shelf cover while turning that cover around its spine. */
public final class BookOpening {
    private BookOpening() {}

    public static void show(Activity activity, Book book) {
        int[] source = activity.getIntent().getIntArrayExtra("coverBounds");
        activity.getIntent().removeExtra("coverBounds");
        if (source == null || source.length != 4 || source[2] <= 0 || source[3] <= 0) return;
        FrameLayout root = activity.findViewById(android.R.id.content);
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
                turn.setDuration(320);
                turn.addUpdateListener(a -> {
                    float t = (float) a.getAnimatedValue();
                    int x = Math.round(left * (1 - t)), y = Math.round(top * (1 - t));
                    int width = Math.round(source[2] + (w - source[2]) * t);
                    int height = Math.round(source[3] + (h - source[3]) * t);
                    root.setClipBounds(new Rect(x, y, x + width, y + height));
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
                    }
                });
                turn.start();
                return true;
            }
        });
    }
}
