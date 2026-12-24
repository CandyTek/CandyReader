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
    private float pressX, pressY;
    private int gesture;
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
            gesture++;
            pressX = event.getX();
            pressY = event.getY();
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

    // Chromium interprets a barrel-button drag as text selection, even over a live link.
    // Older WebViews only recognize the barrel button as BUTTON_SECONDARY.
    // Send it straight to WebView so this gesture never authorizes a link tap in the browser.
    private void selectText(float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties tip = new MotionEvent.PointerProperties();
        tip.toolType = MotionEvent.TOOL_TYPE_STYLUS;
        tip.id = 0;
        MotionEvent.PointerCoords at = new MotionEvent.PointerCoords();
        at.y = y;
        float delta = ViewConfiguration.get(getContext()).getScaledTouchSlop() * 1.5f;
        float start = Math.max(0, Math.min(x - delta, getWidth() - 2 * delta));
        int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
        for (int i = 0; i < actions.length; i++) {
            at.x = start + Math.min(2, i) * delta;
            at.pressure = actions[i] == MotionEvent.ACTION_UP ? 0 : 1;
            MotionEvent event = MotionEvent.obtain(now, now + i, actions[i], 1,
                    new MotionEvent.PointerProperties[]{tip}, new MotionEvent.PointerCoords[]{at}, 0,
                    MotionEvent.BUTTON_SECONDARY, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0);
            super.onTouchEvent(event);
            event.recycle();
        }
    }

    void selectAtPress() {
        if (getWidth() == 0 || getHeight() == 0 || !isAttachedToWindow()) return;
        removeCallbacks(cancelPress);
        cancelPress.run();
        requestFocus();
        if (!getSettings().getJavaScriptEnabled()) {
            selectText(pressX, pressY);
            return;
        }
        Tab tab = browser.current();
        int document = tab.pageSeq, token = gesture;
        float x = pressX / getWidth(), y = pressY / getHeight();
        // A block link may have been pressed in its padding. Locate the nearest line of text
        // without altering the DOM, its selection or any of the page's event handlers.
        evaluateJavascript("(function(){var v=window.visualViewport,w=v?v.width:innerWidth,h=v?v.height:innerHeight,"
                + "x=" + x + "*w,y=" + y + "*h,e=document.elementFromPoint(x,y);"
                + "var a=e&&e.closest('a');if(!a)return null;"
                + "var walker=document.createTreeWalker(a,4),r=document.createRange(),n,best=Infinity,p=null;"
                + "while(n=walker.nextNode()){if(!n.data.trim())continue;r.selectNodeContents(n);"
                + "for(var boxes=r.getClientRects(),i=0;i<boxes.length;i++){var b=boxes[i];"
                + "if(b.width<1||b.height<1||b.right<=0||b.left>=w||b.bottom<=0||b.top>=h)continue;"
                + "var dx=Math.min(10,b.width/2),cx=Math.min(b.right-dx,Math.max(b.left+dx,x)),cy=(b.top+b.bottom)/2,"
                + "d=(x-cx)*(x-cx)+(y-cy)*(y-cy);if(d<best){best=d;p=[cx/w,cy/h]}}}return p})()", value -> {
            if (token != gesture || browser.current() != tab || tab.pageSeq != document
                    || tab.web != this || !isAttachedToWindow()) return;
            try {
                org.json.JSONArray point = new org.json.JSONArray(value);
                selectText((float) point.getDouble(0) * getWidth(), (float) point.getDouble(1) * getHeight());
            } catch (org.json.JSONException ignored) {
                // Text in a child frame can still be selected by the original touch coordinates.
                selectText(pressX, pressY);
            }
        });
    }

    @Override protected void onDetachedFromWindow() {
        gesture++;
        removeCallbacks(cancelPress);
        cancelPress.run();
        super.onDetachedFromWindow();
    }
}
