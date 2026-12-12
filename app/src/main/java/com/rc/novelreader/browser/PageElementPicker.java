package com.rc.novelreader.browser;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** Intercepts a tap on the displayed document. Drags still scroll the real WebView. */
abstract class PageElementPicker implements View.OnTouchListener {
    interface Finished { void close(boolean reopen); }

    final BrowserActivity activity;
    final Tab tab;
    final WebView web;
    final int document;
    private final int slop;

    final LinearLayout controls;
    private final LinearLayout chrome;
    private final Finished finished;
    private MotionEvent pendingDown;
    private boolean closed;

    PageElementPicker(BrowserActivity activity, Tab tab, FrameLayout holder, Finished finished) {
        this.activity = activity;
        this.tab = tab;
        this.web = tab.web;
        this.document = tab.pageSeq;

        chrome = (LinearLayout) holder.getParent();
        this.finished = finished;
        slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        controls = new LinearLayout(activity);
        chrome.addView(controls, chrome.indexOfChild(holder), new LinearLayout.LayoutParams(-1, -2));
        web.setOnTouchListener(this);
    }

    boolean valid() {
        return !closed && !activity.isDestroyed() && !activity.isFinishing()
                && activity.current() == tab && tab.web == web && document == tab.pageSeq;
    }

    void close(boolean reopen) {
        if (closed) return;
        closed = true;
        clearDown();
        web.setOnTouchListener(null);
        chrome.removeView(controls);
        finished.close(reopen);
    }

    @Override public boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                clearDown();
                pendingDown = MotionEvent.obtain(e);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pendingDown == null) return false;
                if (Math.abs(e.getX() - pendingDown.getX()) <= slop
                        && Math.abs(e.getY() - pendingDown.getY()) <= slop) return true;
                // Only a drag or pinch reaches the page. A tap must not trigger touchstart ads.
                web.onTouchEvent(pendingDown);
                clearDown();
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (pendingDown != null) web.onTouchEvent(pendingDown);
                clearDown();
                return false;
            case MotionEvent.ACTION_CANCEL:
                clearDown();
                return false;
            case MotionEvent.ACTION_UP:
                if (pendingDown == null) return false;
                clearDown();
                if (valid() && web.getWidth() > 0 && web.getHeight() > 0)
                    pick(e.getX() / web.getWidth(), e.getY() / web.getHeight());
                return true;
        }
        return false;
    }

    private void clearDown() {
        if (pendingDown != null) pendingDown.recycle();
        pendingDown = null;
    }

    abstract void pick(float x, float y);

    Button button(int label, Runnable action) {
        return button(controls, label, action);
    }

    Button button(LinearLayout parent, int label, Runnable action) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(v -> action.run());
        parent.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }
}
