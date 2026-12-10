package com.rc.novelreader.browser;

import android.content.Context;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.webkit.WebView;

/** Routes a mouse right-click through WebView's link hit test and long-press menu, even with JS off. */
final class LinkWebView extends WebView {
    private final GestureDetector taps;
    private final java.util.concurrent.atomic.AtomicLong lastTap = new java.util.concurrent.atomic.AtomicLong(-1);
    private boolean secondary;
    private MotionEvent press;
    private final Runnable cancelPress = () -> {
        if (press == null) return;
        press.setAction(MotionEvent.ACTION_CANCEL);
        super.onTouchEvent(press);
        press.recycle();
        press = null;
    };

    LinkWebView(Context context) {
        super(context);
        taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapUp(MotionEvent e) {
                lastTap.set(e.getEventTime());
                return true;
            }
        });
        taps.setOnDoubleTapListener(null);
    }

    // Chromium may flag a touchstart handler or a swipe as a user gesture. Require a completed
    // tap too. Request interception (POST) and window/navigation callbacks can race for it.
    boolean consumeTap() {
        return claimTap(recentTap());
    }

    long recentTap() {
        return tapWithin(ViewConfiguration.getDoubleTapTimeout() + 500L);
    }

    private long tapWithin(long maxAge) {
        long when = lastTap.get();
        return SystemClock.uptimeMillis() - when <= maxAge ? when : -1;
    }

    boolean claimTap(long when) {
        return when >= 0 && lastTap.compareAndSet(when, -1);
    }

    // A site may finish a click asynchronously after Chromium has dropped the gesture flag.
    // Only the exact HTTP link under the completed tap gets the longer allowance.
    boolean consumeLinkTap(String url, boolean gesture) {
        if (gesture && consumeTap()) return true;
        if (lastTap.get() < 0 || !(url.startsWith("https://") || url.startsWith("http://"))) return false;
        HitTestResult hit = getHitTestResult();
        return hit != null && hit.getType() == HitTestResult.SRC_ANCHOR_TYPE
                && url.equals(hit.getExtra()) && claimTap(tapWithin(5000));
    }

    void clearTap() {
        lastTap.set(-1);
    }

    @Override public boolean onKeyUp(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER)
            lastTap.set(event.getEventTime());
        return super.onKeyUp(code, event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            lastTap.set(-1);
            removeCallbacks(cancelPress);
            cancelPress.run();
            secondary = event.isButtonPressed(MotionEvent.BUTTON_SECONDARY);
            if (secondary) {
                long now = SystemClock.uptimeMillis();
                press = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, event.getX(), event.getY(), 0);
                press.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                super.onTouchEvent(press);
                postDelayed(cancelPress, ViewConfiguration.getLongPressTimeout() + 250L);
            }
        }
        if (!secondary) taps.onTouchEvent(event);
        return secondary || super.onTouchEvent(event);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(cancelPress);
        cancelPress.run();
        super.onDetachedFromWindow();
    }
}
