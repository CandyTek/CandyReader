package com.rc.novelreader.browser;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.util.Urls;

final class BookPagePicker extends PageElementPicker {
    private final long book;
    private final boolean cover;

    BookPagePicker(BrowserActivity activity, Tab tab, long book, boolean cover, FrameLayout holder, Finished finished) {
        super(activity, tab, holder, finished);
        this.book = book;
        this.cover = cover;
        button(cover ? R.string.pick_cover : R.string.pick_title, () -> close(true));
    }

    @Override void pick(float x, float y) {
        String script = "(function(){var v=window.visualViewport,e=document.elementFromPoint("
                + x + "*(v?v.width:innerWidth)," + y + "*(v?v.height:innerHeight));if(!e)return '';"
                + (cover ? "var i=e.closest('img')||e.querySelector('img');if(i){"
                        + "var sources=[i.currentSrc,i.getAttribute('data-src'),i.getAttribute('data-original'),i.src];"
                        + "for(var n=0;n<sources.length;n++){var s=sources[n];"
                        + "if(s&&s.indexOf('data:')!==0)return new URL(s,i.baseURI).href;}}"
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
