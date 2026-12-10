package com.rc.novelreader.browser;

import android.content.Context;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.webkit.WebView;

/** Routes a mouse right-click through WebView's link hit test and long-press menu, even with JS off. */
final class LinkWebView extends WebView {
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
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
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
        return secondary || super.onTouchEvent(event);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(cancelPress);
        cancelPress.run();
        super.onDetachedFromWindow();
    }
}
