package com.rc.novelreader.browser;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import com.rc.novelreader.App;

/** Keep taps with the tiles and vertical drags with the surrounding ScrollView.
 * Built in code only. The header's accessible Previous and Next buttons invoke the same turn(). */
@android.annotation.SuppressLint("ViewConstructor")
final class ToolsPager extends FrameLayout {
    interface Listener { void changed(int page); }

    private final Listener listener;
    private final int slop;
    private int page;
    private float position, downX, downY, start;
    private boolean dragging, multiTouch;
    private VelocityTracker velocity;
    private ValueAnimator motion;

    ToolsPager(Context context, int initial, Listener listener) {
        super(context);
        page = initial;
        position = initial;
        this.listener = listener;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        move(position);
    }

    private void move(float value) {
        position = Math.max(0, Math.min(getChildCount() - 1, value));
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            child.setTranslationX((i - position) * getWidth());
            child.setVisibility(Math.abs(i - position) < 1 ? VISIBLE : INVISIBLE);
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                multiTouch = false;
                downX = e.getX();
                downY = e.getY();
                start = position;
                dragging = motion != null;
                cancelMotion();
                break;
            case MotionEvent.ACTION_MOVE:
                drag(e);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                multiTouch = true;
                return true;
        }
        return dragging;
    }

    private void drag(MotionEvent e) {
        if (multiTouch) return;
        float dx = e.getX() - downX;
        if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getY() - downY)) {
            dragging = true;
        }
        if (!dragging || getWidth() == 0) return;
        getParent().requestDisallowInterceptTouchEvent(true);
        if (velocity == null) velocity = VelocityTracker.obtain();
        velocity.addMovement(e);
        move(Math.max(page - 1, Math.min(page + 1, start - dx / getWidth())));
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                drag(e);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                multiTouch = true;
                if (dragging) {
                    endDrag();
                    turn(0);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    int delta = 0;
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        drag(e);
                        float speed = 0;
                        if (velocity != null) {
                            velocity.computeCurrentVelocity(1000);
                            speed = -velocity.getXVelocity();
                        }
                        if (Math.abs(speed) > App.dp(500) && Math.abs(e.getX() - downX) > slop * 2) {
                            if (speed * (position - page) > 0) delta = speed > 0 ? 1 : -1;
                        } else if (Math.abs(position - page) >= .35f) {
                            delta = position > page ? 1 : -1;
                        }
                    }
                    endDrag();
                    turn(delta);
                }
                break;
        }
        return true;
    }

    void turn(int delta) {
        if (dragging) return;
        cancelMotion();
        int target = Math.max(0, Math.min(getChildCount() - 1, page + delta));
        if (target != page) {
            page = target;
            listener.changed(page);
        }
        if (position == page) return;
        motion = ValueAnimator.ofFloat(position, page);
        motion.setDuration(120 + (int) (160 * Math.abs(position - page)));
        motion.setInterpolator(new DecelerateInterpolator());
        motion.addUpdateListener(a -> move((Float) a.getAnimatedValue()));
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) { motion = null; }
        });
        motion.start();
    }

    private void cancelMotion() {
        if (motion != null) motion.cancel();
    }

    private void endDrag() {
        dragging = false;
        if (velocity != null) velocity.recycle();
        velocity = null;
    }

    @Override protected void onDetachedFromWindow() {
        cancelMotion();
        endDrag();
        super.onDetachedFromWindow();
    }
}
