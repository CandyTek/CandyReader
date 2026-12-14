package com.rc.novelreader.reader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import com.rc.novelreader.R;

/** Intercept before PageView can start a turn (and possibly request the preceding chapter). */
public final class TocDrawerLayout extends FrameLayout {
    private final TocSwipe swipe;
    private final int maxWidth;
    private PageView page;
    private View body, scrim;
    private Runnable prepare, opened, closed;
    private int backInset, width;
    private boolean dragging, open;
    private float fraction;
    private VelocityTracker velocity;
    private ValueAnimator animator;

    public TocDrawerLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        maxWidth = Math.round(520 * density);
        swipe = new TocSwipe(density, ViewConfiguration.get(context).getScaledTouchSlop());
    }

    void bind(Runnable prepare, Runnable opened, Runnable closed) {
        page = findViewById(R.id.page);
        body = findViewById(R.id.tocBody);
        scrim = findViewById(R.id.tocScrim);
        this.prepare = prepare;
        this.opened = opened;
        this.closed = closed;
    }

    void setBackInset(int left) {
        backInset = left;
    }

    boolean isContentsOpen() {
        return open;
    }

    @Override protected void onMeasure(int w, int h) {
        if (body != null) {
            // The panel is GONE until the first drag. Know its travel before its first layout.
            width = Math.min(maxWidth, MeasureSpec.getSize(w) * 5 / 6);
            body.getLayoutParams().width = width;
        }
        super.onMeasure(w, h);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (page == null) return false;
        if (animator != null) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (swipe.start(e.getX(), e.getY(), open, backInset, ReaderPrefs.edgeContents)) {
                    if (velocity == null) velocity = VelocityTracker.obtain();
                    velocity.clear();
                    velocity.addMovement(e);
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (swipe.claim(e.getX(), e.getY()) && (open || page.canSwipeContents())) {
                    dragging = true;
                    velocity.addMovement(e);
                    if (!open) prepare.run();
                    move(swipe.fraction(e.getX(), width));
                    return true;
                }
                break;
            default:
                swipe.cancel();
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!dragging) return true;
        velocity.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                move(swipe.fraction(e.getX(), width));
                break;
            case MotionEvent.ACTION_UP:
                velocity.computeCurrentVelocity(1000);
                animateTo(swipe.shouldOpen(e.getX(), width, velocity.getXVelocity()));
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                animateTo(open);
                break;
        }
        return true;
    }

    private void move(float value) {
        fraction = value;
        body.setTranslationX((value - 1) * width);
        scrim.setAlpha(value);
    }

    private void animateTo(boolean target) {
        stopMotion();
        boolean opening = target && !open;
        open = target;
        if (opening) opened.run();
        float end = open ? 1 : 0;
        if (fraction == end) {
            if (!open) closed.run();
            return;
        }
        animator = ValueAnimator.ofFloat(fraction, end);
        animator.setDuration(90 + Math.round(140 * Math.abs(end - fraction)));
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> move((float) a.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator != animation) return;
                animator = null;
                if (!open) closed.run();
            }
        });
        animator.start();
    }

    void showContents() {
        stopMotion();
        prepare.run();
        open = true;
        move(1);
        opened.run();
    }

    void hideContents() {
        stopMotion();
        open = false;
    }

    private void stopMotion() {
        swipe.cancel();
        dragging = false;
        if (velocity != null) velocity.recycle();
        velocity = null;
        if (animator != null) {
            ValueAnimator old = animator;
            animator = null;
            old.cancel();
        }
    }

    /** Discard an unfinished drag, but honour a release even if its animation was cut short. */
    void settle() {
        boolean moving = dragging || animator != null;
        stopMotion();
        if (!moving) return;
        if (open) move(1);
        else closed.run();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        settle();
    }

    @Override protected void onDetachedFromWindow() {
        stopMotion();
        super.onDetachedFromWindow();
    }
}
