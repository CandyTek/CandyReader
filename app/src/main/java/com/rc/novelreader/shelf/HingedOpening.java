package com.rc.novelreader.shelf;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.rc.novelreader.data.Book;

/** The live reader is the right-hand page. Its cover can swing outside the page on either side of the spine. */
final class HingedOpening extends FrameLayout implements ViewTreeObserver.OnPreDrawListener {
    private final View page;
    private final ImageView jacket;
    private final int[] source;
    private final int[] location = new int[2];
    private final boolean fullTurn, delayedTurn;
    private final Runnable restoreWindow;
    private final Matrix projection = new Matrix();
    private final float[] flat, corners = new float[8];
    private final Rect pageClip = new Rect();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean needsPaper;
    private final ValueAnimator turn = ValueAnimator.ofFloat(0f, 1f);
    private float angle, spine, top, height, edge;
    private boolean finished;

    HingedOpening(Context context, View page, Book book, int[] source, String style, Runnable restoreWindow) {
        super(context);
        this.page = page;
        this.source = source;
        this.restoreWindow = restoreWindow;
        fullTurn = "replica180".equals(style);
        delayedTurn = "spine".equals(style);
        flat = new float[]{0, 0, source[2], 0, source[2], source[3], 0, source[3]};
        jacket = new ImageView(context);
        jacket.setBackgroundColor(0xFFF1E9DB); // artwork may contain transparent pixels
        jacket.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Covers.load(jacket, book);
        addView(jacket, new LayoutParams(source[2], source[3]));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        needsPaper = page.getBackground() == null;
        if (needsPaper) {
            TypedValue color = new TypedValue();
            context.getTheme().resolveAttribute(android.R.attr.colorBackground, color, true);
            page.setBackgroundColor(color.data);
        }
        turn.setDuration(delayedTurn ? 440 : fullTurn ? 760 : 660);
        turn.addUpdateListener(a -> position((float) a.getAnimatedValue()));
        turn.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (getParent() != null) ((ViewGroup) getParent()).removeView(HingedOpening.this);
            }
        });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!finished) getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override public boolean onPreDraw() {
        getViewTreeObserver().removeOnPreDrawListener(this);
        getLocationOnScreen(location);
        position(0);
        turn.start();
        return true;
    }

    void position(float t) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float width = source[2] + (w - source[2]) * t;
        height = source[3] + (h - source[3]) * t;
        top = (source[1] - location[1]) * (1 - t);
        spine = (source[0] - location[0]) * (1 - t);
        if (fullTurn) {
            // Make room for the inside cover on the left, then settle on the right-hand page.
            float arc = (float) Math.sin(Math.PI * t);
            spine += Math.min(Math.max(0, w - width - spine), w * .24f * arc * arc);
        }
        // Scale the actual typeset page once per frame. A separate clip on the page keeps glyphs proportional.
        float scale = Math.max(width / w, height / h);
        page.setScaleX(scale);
        page.setScaleY(scale);
        page.setTranslationX(spine - page.getPivotX() * (1 - scale));
        page.setTranslationY(top - page.getPivotY() * (1 - scale));
        pageClip.set(0, 0, Math.round(width / scale), Math.round(height / scale));
        page.setClipBounds(pageClip);

        float fold = delayedTurn ? Math.max(0, (t - .28f) / .72f) : t;
        angle = (float) Math.toRadians((fullTurn ? 180 : 90) * fold);
        float depth = (float) Math.sin(angle);
        float perspective = 1f / (1f - .32f * depth);
        edge = spine + width * (float) Math.cos(angle) * perspective;
        // Project both ends around the spine's midpoint, even when the free corners leave the viewport.
        float overhang = height * .5f * (perspective - 1);
        corners[0] = corners[6] = spine;
        corners[2] = corners[4] = edge;
        corners[1] = top;
        corners[3] = top - overhang;
        corners[5] = top + height + overhang;
        corners[7] = top + height;
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (finished) return;
        if (Math.abs(edge - spine) <= 1) {
            paint.setColor(0xFF89775F);
            canvas.drawLine(spine, top, spine, top + height, paint);
            return;
        }
        if (!projection.setPolyToPoly(flat, 0, corners, 0, 4)) return;
        int save = canvas.save();
        canvas.concat(projection);
        int w = source[2], h = source[3];
        if (edge > spine) {
            jacket.draw(canvas);
            paint.setColor(Math.round(46 * (float) Math.sin(angle)) << 24);
            canvas.drawRect(0, 0, w, h, paint);
        } else {
            paint.setColor(0xFFEBE0CB);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setColor(0xFFC8B99F);
            canvas.drawRect(0, 0, w * .035f, h, paint);
        }
        canvas.restoreToCount(save);
    }

    @Override protected void onDetachedFromWindow() {
        finished = true;
        getViewTreeObserver().removeOnPreDrawListener(this);
        turn.removeAllListeners();
        turn.cancel();
        page.setClipBounds(null);
        page.setTranslationX(0);
        page.setTranslationY(0);
        page.setScaleX(1);
        page.setScaleY(1);
        if (needsPaper) page.setBackground(null);
        restoreWindow.run();
        super.onDetachedFromWindow();
    }
}
