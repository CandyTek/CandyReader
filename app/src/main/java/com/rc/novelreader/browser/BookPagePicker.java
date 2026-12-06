package com.rc.novelreader.browser;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.util.Urls;

/** Intercepts a tap on the displayed document. Drags still scroll the real WebView. */
final class BookPagePicker implements View.OnTouchListener {
    interface Finished { void close(boolean reopen); }

    private final BrowserActivity activity;
    private final Tab tab;
    private final WebView web;
    private final int document, slop;
    private final long book;
    private final boolean cover;
    private final Button cancel;
    private final LinearLayout chrome;
    private final Finished finished;
    private float downX, downY;
    private boolean tap, closed;

    BookPagePicker(BrowserActivity activity, Tab tab, long book, boolean cover, FrameLayout holder, Finished finished) {
        this.activity = activity;
        this.tab = tab;
        this.web = tab.web;
        this.document = tab.pageSeq;
        this.book = book;
        this.cover = cover;
        chrome = (LinearLayout) holder.getParent();
        this.finished = finished;
        slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        cancel = new Button(activity);
        cancel.setText(cover ? R.string.pick_cover : R.string.pick_title);
        cancel.setOnClickListener(v -> close(true));
        // Keep the prompt outside the WebView so even the first line of a short page can be picked.
        chrome.addView(cancel, chrome.indexOfChild(holder), new LinearLayout.LayoutParams(-1, -2));
        web.setOnTouchListener(this);
    }

    boolean valid() {
        return !closed && !activity.isDestroyed() && !activity.isFinishing()
                && activity.current() == tab && tab.web == web && document == tab.pageSeq;
    }

    void close(boolean reopen) {
        if (closed) return;
        closed = true;
        web.setOnTouchListener(null);
        chrome.removeView(cancel);
        finished.close(reopen);
    }

    @Override public boolean onTouch(View v, MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                tap = true;
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(x - downX) > slop || Math.abs(y - downY) > slop) tap = false;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                tap = false;
                break;
            case MotionEvent.ACTION_UP:
                if (!tap || !valid()) break;
                MotionEvent stop = MotionEvent.obtain(e);
                stop.setAction(MotionEvent.ACTION_CANCEL);
                web.onTouchEvent(stop);
                stop.recycle();
                pick(x / web.getWidth(), y / web.getHeight());
                return true;
        }
        return false;
    }

    private void pick(float x, float y) {
        String script = "(function(){var v=window.visualViewport,e=document.elementFromPoint("
                + x + "*(v?v.width:innerWidth)," + y + "*(v?v.height:innerHeight));if(!e)return '';"
                + (cover ? "var i=e.closest('img')||e.querySelector('img');if(i){"
                        + "var s=[i.currentSrc,i.getAttribute('data-src'),i.getAttribute('data-original'),i.src]"
                        + ".find(function(u){return u&&!u.startsWith('data:')});if(s)return new URL(s,i.baseURI).href;}"
                        + "for(;e&&e!==document.body;e=e.parentElement){var bg=getComputedStyle(e).backgroundImage;"
                        + "if(bg.startsWith('url(')&&bg.endsWith(')'))return bg.slice(4,-1).replace(/^[\"']|[\"']$/g,'');}return '';"
                        : "return (e.innerText||e.textContent||'').trim().slice(0,300);") + "})()";
        web.evaluateJavascript(script, raw -> {
            if (!valid()) return;
            String value = WebFetcher.decodeJs(raw).trim();
            if (cover) value = Urls.resolve(tab.address(), value);
            if (value == null || value.isEmpty()) {
                App.toast(activity.getString(R.string.pick_again));
            } else if (cover) {
                save(value);
            } else {
                EditText title = new EditText(activity);
                title.setSingleLine(true);
                title.setText(value);
                new AlertDialog.Builder(activity).setTitle(R.string.confirm_book_title).setView(title)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.ok, (d, w) -> {
                            String name = title.getText().toString().trim();
                            if (!name.isEmpty() && valid()) save(name);
                        }).show();
            }
        });
    }

    private void save(String value) {
        if (cover) PageCover.capture(tab, value, book);
        ContentValues edit = new ContentValues();
        edit.put(cover ? "pickedCover" : "pickedTitle", value);
        edit.put(cover ? "cover" : "title", value);
        Db.updateBook(book, edit);
        Events.post(Events.BOOK, book);
        close(true);
    }
}
