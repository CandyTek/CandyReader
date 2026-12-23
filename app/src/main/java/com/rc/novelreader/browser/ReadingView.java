package com.rc.novelreader.browser;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.GlyphImages;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.reader.ArticleReader;
import com.rc.novelreader.shelf.ShelfImport;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.util.Urls;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;

/** Owns the temporary reader for the active tab. The browser alone navigates and reads the DOM. */
final class ReadingView {
    private final BrowserActivity activity;
    private static String script;
    ArticleReader reader;
    private Runnable poll;
    private Tab source;
    private int document;

    ReadingView(BrowserActivity activity) { this.activity = activity; }

    private static String js(String action) {
        if (script == null) {
            try { script = RuleStore.readAsset(App.I, "reading-page.js"); }
            catch (IOException e) { script = "(function(){return null})"; }
        }
        return script + "('" + action + "')";
    }

    interface TextReady { void accept(String title, String text); }

    static void readText(BrowserActivity activity, Tab tab, TextReady ready) {
        if (tab == null || tab.web == null) return;
        PageResult r = tab.sniffed;
        if (r != null && r.type == PageResult.Type.CHAPTER && !r.chapter.text.isEmpty()
                && r.chapter.glyphs.isEmpty()) {
            ready.accept(r.chapter.title.isEmpty() ? tab.title : r.chapter.title, r.chapter.text);
            return;
        }
        if (!tab.web.getSettings().getJavaScriptEnabled()) {
            App.toast(activity.getString(R.string.no_readable_text));
            ready.accept("", "");
            return;
        }
        int document = tab.pageSeq;
        tab.web.evaluateJavascript(js("text"), raw -> {
            if (activity.isDestroyed() || activity.isFinishing() || tab != activity.current()
                    || tab.web == null || tab.pageSeq != document) return;
            boolean tooLong = "false".equals(raw);
            String text = tooLong ? "" : WebFetcher.decodeJs(raw).trim();
            if (text.isEmpty()) App.toast(activity.getString(tooLong ? R.string.article_too_long : R.string.no_readable_text));
            ready.accept(tab.title, text);
        });
    }

    private interface PageReady { void accept(String title, String text, GlyphImages.Snapshot glyphs); }

    private void readPage(Tab tab, PageReady ready) {
        if (tab == null || tab.web == null) return;
        PageResult r = tab.sniffed;
        PageResult.ChapterContent chapter = r != null && r.type == PageResult.Type.CHAPTER ? r.chapter : null;
        if (chapter == null || chapter.glyphs.isEmpty()) {
            readText(activity, tab, (title, text) -> ready.accept(title, text, null));
            return;
        }
        int seq = tab.pageSeq;
        App.IO.execute(() -> {
            try {
                GlyphImages.Snapshot snapshot = GlyphImages.snapshot(chapter);
                App.MAIN.post(() -> {
                    if (valid(tab, seq)) ready.accept(chapter.title.isEmpty() ? tab.title : chapter.title,
                            chapter.text, snapshot);
                });
            } catch (IOException | OutOfMemoryError e) {
                App.MAIN.post(() -> {
                    if (valid(tab, seq)) App.toast(activity.getString(R.string.article_glyphs_missing));
                });
            }
        });
    }

    void save(Tab tab) {
        readPage(tab, (title, text, glyphs) -> {
            if (!text.isEmpty()) ShelfImport.text(activity, R.string.page_to_book, title, text, glyphs);
        });
    }

    void open(Tab tab) {
        if (reader != null || tab == null || tab.web == null || tab != activity.current()) return;
        int seq = tab.pageSeq;
        readPage(tab, (title, text, glyphs) -> {
            if (text.isEmpty() || !valid(tab, seq)) return;
            String heading = title == null || title.trim().isEmpty() ? Urls.host(tab.address()) : title;
            if (!tab.web.getSettings().getJavaScriptEnabled()) show(tab, seq, heading, text, glyphs, null);
            else tab.web.evaluateJavascript(js("links"), raw -> show(tab, seq, heading, text, glyphs, raw));
        });
    }

    private void show(Tab tab, int seq, String title, String text, GlyphImages.Snapshot glyphs, String raw) {
        if (!valid(tab, seq) || reader != null) return;
        JSONArray links = null;
        if (raw != null) try { links = new JSONArray(raw); } catch (JSONException ignored) {}
        PageResult r = tab.sniffed;
        PageResult.ChapterContent chapter = r != null && r.type == PageResult.Type.CHAPTER ? r.chapter : null;
        source = tab;
        document = seq;
        activity.stopWebSpeech();
        ArticleReader dialog = new ArticleReader(activity, title, text,
                glyphs == null ? java.util.Collections.emptyMap() : glyphs.images(),
                link(tab, seq, false, chapter, links), link(tab, seq, true, chapter, links),
                () -> ShelfImport.text(activity, R.string.page_to_book, title, text, glyphs));
        reader = dialog;
        dialog.setOnDismissListener(d -> {
            if (reader == dialog) reader = null;
        });
        dialog.show();
    }

    private ArticleReader.Navigation link(Tab tab, int seq, boolean next, PageResult.ChapterContent chapter,
                                          JSONArray links) {
        JSONArray found = links == null ? null : links.optJSONArray(next ? 1 : 0);
        String url = chapter == null ? null : next ? chapter.nextUrl : chapter.prevUrl;
        boolean chapterLink = url != null && !(next && chapter.nextInChapter);
        if (url == null && found != null) {
            url = found.optString(0);
            chapterLink = found.optBoolean(1);
        }
        if (url == null) return null;
        String target = url.isEmpty() ? "" : Urls.resolve(tab.address(), url);
        if (target == null || !target.isEmpty() && !Urls.sameSite(tab.address(), target)) return null;
        // At a book boundary, many templates reuse the contents link for the missing neighbor.
        if (chapter != null && !target.isEmpty() && chapter.tocUrl != null
                && Urls.normalize(target).equals(Urls.normalize(chapter.tocUrl))) return null;
        int label = chapterLink ? (next ? R.string.next_chapter : R.string.prev_chapter)
                : (next ? R.string.article_next : R.string.article_previous);
        return new ArticleReader.Navigation(label, () -> {
            if (!valid(tab, seq)) return;
            if (target.isEmpty()) click(tab, seq, next);
            else tab.loadReadingPage(target);
        });
    }

    /** An in-place control can change the text without a URL change or a WebView load callback. */
    private void click(Tab tab, int seq, boolean next) {
        tab.awaitReadingClick();
        tab.web.evaluateJavascript(js(next ? "next" : "prev"), before -> {
            if (!valid(tab, seq)) return;
            poll = new Runnable() {
                int attempts;
                String previous;
                @Override public void run() {
                    if (this != poll || !valid(tab, seq)) return;
                    tab.web.evaluateJavascript(js("stamp"), after -> {
                        if (this != poll || !valid(tab, seq)) return;
                        // Many in-place readers clear the article or insert a loader before rendering.
                        if (after != null && !after.equals(before) && !after.equals("null") && after.equals(previous)) {
                            poll = null;
                            tab.readChangedText();
                        } else if (++attempts < 17) {
                            previous = after;
                            App.MAIN.postDelayed(this, 250);
                        } else {
                            poll = null;
                            tab.cancelReadingClick();
                            App.toast(activity.getString(R.string.article_unchanged));
                        }
                    });
                }
            };
            App.MAIN.postDelayed(poll, 150);
        });
    }

    private boolean valid(Tab tab, int seq) {
        return !activity.isDestroyed() && !activity.isFinishing() && activity.current() == tab
                && tab.web != null && tab.pageSeq == seq;
    }

    void checkDocument() {
        if (source != null && !valid(source, document)) close();
    }

    void close() {
        if (poll != null) App.MAIN.removeCallbacks(poll);
        poll = null;
        if (reader != null) reader.dismiss();
        reader = null;
        source = null;
    }
}
