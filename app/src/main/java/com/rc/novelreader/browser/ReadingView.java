package com.rc.novelreader.browser;

import android.app.Dialog;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.sniff.PageResult;

/** A temporary reading surface for the displayed document, including articles outside the shelf. */
final class ReadingView {
    private ReadingView() {}

    static void open(BrowserActivity activity, Tab tab) {
        readText(activity, tab, (title, text) -> {
            if (!text.isEmpty()) show(activity, tab, title, text);
        });
    }

    interface TextReady { void accept(String title, String text); }

    static void readText(BrowserActivity activity, Tab tab, TextReady ready) {
        if (tab.web == null) return;
        PageResult r = tab.sniffed;
        if (r != null && r.type == PageResult.Type.CHAPTER && !r.chapter.text.isEmpty()
                && r.chapter.glyphs.isEmpty()) {
            ready.accept(r.chapter.title, r.chapter.text);
            return;
        }
        if (!tab.web.getSettings().getJavaScriptEnabled()) {
            App.toast(activity.getString(R.string.no_readable_text));
            ready.accept("", "");
            return;
        }
        int document = tab.pageSeq;
        tab.web.evaluateJavascript("(function(){var elements=document.querySelectorAll('article,main,[role=main]'),"
                + "best='';for(var i=0;i<elements.length;i++){var s=elements[i].innerText||'';"
                + "if(s.length>best.length)best=s}return (best||(document.body&&document.body.innerText)||'').trim().slice(0,1000000)})()", raw -> {
            if (activity.isDestroyed() || activity.isFinishing() || tab != activity.current() || tab.pageSeq != document) return;
            String text = WebFetcher.decodeJs(raw);
            if (text.trim().isEmpty()) App.toast(activity.getString(R.string.no_readable_text));
            ready.accept(tab.title, text.trim().isEmpty() ? "" : text);
        });
    }

    private static void show(BrowserActivity a, Tab tab, String title, String text) {
        Dialog dialog = new Dialog(a, android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        Button back = new Button(a, null, android.R.attr.borderlessButtonStyle);
        back.setText(R.string.verify_close);
        back.setOnClickListener(v -> dialog.dismiss());
        bar.addView(back);
        TextView heading = new TextView(a);
        heading.setText(title);
        heading.setTextSize(18);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar);
        ScrollView scroll = new ScrollView(a);
        TextView body = new TextView(a);
        int margin = App.dp(20);
        body.setPadding(margin, margin, margin, margin);
        body.setTextSize(App.prefs().getInt("simple_read_size", 20));
        body.setLineSpacing(App.dp(4), 1.15f);
        body.setTextIsSelectable(true);
        body.setText(text);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout controls = new LinearLayout(a);
        controls.setGravity(Gravity.CENTER);
        Button size = new Button(a, null, android.R.attr.borderlessButtonStyle);
        size.setText(R.string.font_size);
        size.setOnClickListener(v -> {
            int[] sizes = {16, 18, 20, 22, 24, 28, 32};
            String[] labels = new String[sizes.length];
            int checked = -1;
            for (int i = 0; i < sizes.length; i++) {
                labels[i] = String.valueOf(sizes[i]);
                if (sizes[i] == App.prefs().getInt("simple_read_size", 20)) checked = i;
            }
            new android.app.AlertDialog.Builder(a).setTitle(R.string.font_size)
                    .setSingleChoiceItems(labels, checked, (d, i) -> {
                        body.setTextSize(sizes[i]);
                        App.prefs().edit().putInt("simple_read_size", sizes[i]).apply();
                        d.dismiss();
                    }).show();
        });
        PageResult r = tab.sniffed;
        PageResult.ChapterContent chapter = r != null && r.type == PageResult.Type.CHAPTER ? r.chapter : null;
        if (chapter != null) addNavigation(controls, dialog, tab, chapter.prevUrl, R.string.prev_chapter);
        controls.addView(size);
        if (chapter != null) addNavigation(controls, dialog, tab, chapter.nextUrl, R.string.next_chapter);
        root.addView(controls);
        dialog.setContentView(root);
        dialog.show();
    }

    private static void addNavigation(LinearLayout bar, Dialog dialog, Tab tab, String url, int label) {
        if (url == null || !com.rc.novelreader.util.Urls.sameSite(tab.address(), url)) return;
        Button button = new Button(bar.getContext(), null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setOnClickListener(v -> {
            dialog.dismiss();
            tab.loadReadingPage(url);
        });
        bar.addView(button);
    }
}
