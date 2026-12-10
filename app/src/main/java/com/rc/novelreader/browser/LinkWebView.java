package com.rc.novelreader.browser;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.webkit.WebView;
import com.rc.novelreader.R;

/** Routes a mouse right-click through WebView's link hit test and long-press menu, even with JS off. */
final class LinkWebView extends WebView {
    private final BrowserActivity browser;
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

    LinkWebView(BrowserActivity context) {
        super(context);
        browser = context;
        taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapUp(MotionEvent e) {
                lastTap.set(e.getEventTime());
                return true;
            }
        });
        taps.setOnDoubleTapListener(null);
    }

    @Override public ActionMode startActionMode(ActionMode.Callback callback, int type) {
        if (type != ActionMode.TYPE_FLOATING || !getSettings().getJavaScriptEnabled())
            return super.startActionMode(callback, type);
        // Chromium rebuilds the floating menu on prepare. Keep its selection rectangle and
        // native actions, and reinsert our item after each rebuild.
        return super.startActionMode(new ActionMode.Callback2() {
            private void addSpeech(Menu menu) {
                if (menu.findItem(R.string.speech_selection) == null)
                    menu.add(Menu.NONE, R.string.speech_selection, Menu.NONE, R.string.speech_selection)
                            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                if (!callback.onCreateActionMode(mode, menu)) return false;
                addSpeech(menu);
                return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                boolean changed = callback.onPrepareActionMode(mode, menu);
                if (menu.findItem(R.string.speech_selection) != null) return changed;
                addSpeech(menu);
                return true;
            }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() != R.string.speech_selection) return callback.onActionItemClicked(mode, item);
                browser.readSelection(LinkWebView.this, mode);
                return true;
            }
            @Override public void onDestroyActionMode(ActionMode mode) { callback.onDestroyActionMode(mode); }
            @Override public void onGetContentRect(ActionMode mode, View view, Rect rect) {
                if (callback instanceof ActionMode.Callback2)
                    ((ActionMode.Callback2) callback).onGetContentRect(mode, view, rect);
                else super.onGetContentRect(mode, view, rect);
            }
        }, type);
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
