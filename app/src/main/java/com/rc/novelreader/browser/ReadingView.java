package com.rc.novelreader.browser;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.GlyphImages;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.reader.ArticleLinks;
import com.rc.novelreader.reader.ArticleReader;
import com.rc.novelreader.shelf.ShelfImport;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.util.Urls;

import org.json.JSONObject;

import java.io.IOException;

/** Owns the temporary reader for the active tab. The browser alone navigates and reads the DOM. */
final class ReadingView {
    private final BrowserActivity activity;
    private static String script;
    ArticleReader reader;
    private Runnable poll;
    private Tab source;
    private String address;
    private int document, generation;
    private boolean updating, refreshing;
    private final Runnable timeout = () -> failed(source);

    ReadingView(BrowserActivity activity) { this.activity = activity; }

    private static String js(String action) { return js(action, null, -1); }

    private static String js(String action, String selector, int token) {
        if (script == null) {
            try { script = RuleStore.readAsset(App.I, "reading-page.js"); }
            catch (IOException e) { script = "(function(){return null})"; }
        }
        return script + "('" + action + "'," + JSONObject.quote(selector == null ? "" : selector) + "," + token + ")";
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
                    if (!valid(tab, seq)) return;
                    App.toast(activity.getString(R.string.article_glyphs_missing));
                    ready.accept("", "", null);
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
        if (reader == null && tab != null && tab.web != null && tab == activity.current()) extract(tab);
    }

    /** The old dialog stays on screen while WebView loads and the new document is analysed. */
    void updated(Tab tab) {
        if (updating && tab == source && reader != null && reader.isShowing()) extract(tab);
    }

    private void extract(Tab tab) {
        int seq = tab.pageSeq, request = ++generation;
        PageResult result = tab.sniffed;
        if (tab.web != null && tab.web.getSettings().getJavaScriptEnabled()
                && (result == null || result.type != PageResult.Type.CHAPTER || result.chapter.text.isEmpty())) {
            // Capture generic article text and its controls together, including image-only directories.
            capture(tab, seq, request, tab.title, null, null);
            return;
        }
        readPage(tab, (title, text, glyphs) -> {
            if (request != generation || !valid(tab, seq)) return;
            if (text.isEmpty()) {
                failed(tab);
                return;
            }
            if (!tab.web.getSettings().getJavaScriptEnabled()) {
                JSONObject empty = new JSONObject();
                show(tab, seq, title, text, glyphs, empty, new ArticleLinks(text, empty));
                return;
            }
            capture(tab, seq, request, title, text, glyphs);
        });
    }

    private void capture(Tab tab, int seq, int request, String title, String chapter, GlyphImages.Snapshot glyphs) {
        String selector = chapter == null || tab.sniffed == null ? null : tab.sniffed.contentSelector;
        tab.web.evaluateJavascript(js(chapter == null ? "document" : "links", selector, -1), raw -> {
            if (request != generation || !valid(tab, seq)) return;
            // A contents page can have thousands of entries. Match their offsets off the UI thread.
            App.IO.execute(() -> {
                JSONObject links = ReadingLinks.parse(raw);
                String text = chapter != null ? chapter : links.optString("text", "");
                ArticleLinks article = new ArticleLinks(text, links);
                App.MAIN.post(() -> {
                    if (request != generation || !valid(tab, seq)) return;
                    if (text.isEmpty() && article.isEmpty()) {
                        App.toast(activity.getString("false".equals(raw) ? R.string.article_too_long : R.string.no_readable_text));
                        failed(tab);
                    } else show(tab, seq, title, text, glyphs, links, article);
                });
            });
        });
    }

    private void show(Tab tab, int seq, String name, String text, GlyphImages.Snapshot glyphs,
                      JSONObject links, ArticleLinks article) {
        if (!valid(tab, seq) || reader != null && !reader.isShowing()) return;
        String title = name == null || name.trim().isEmpty() ? Urls.host(tab.address()) : name;
        PageResult r = tab.sniffed;
        PageResult.ChapterContent chapter = r != null && r.type == PageResult.Type.CHAPTER ? r.chapter : null;
        ArticleReader old = reader;
        boolean expanded = old != null && !refreshing && document == seq && old.hasText(text) && !article.isEmpty();
        int offset = (refreshing || expanded) && old != null ? old.currentOffset() : article.anchor;
        stopWaiting();
        source = tab;
        document = seq;
        address = tab.address();
        activity.stopWebSpeech();
        ArticleReader dialog = new ArticleReader(activity, title, text,
                glyphs == null ? java.util.Collections.emptyMap() : glyphs.images(),
                navigation(tab, seq, false, chapter, links), navigation(tab, seq, true, chapter, links),
                article, item -> follow(tab, seq, item.tap, item.url),
                offset, () -> refresh(tab),
                () -> ShelfImport.text(activity, R.string.page_to_book, title, text, glyphs));
        reader = dialog;
        dialog.setOnDismissListener(d -> {
            if (reader == dialog) close();
        });
        dialog.show();
        if (old != null) old.dismiss();
        if (expanded) dialog.showLinks();
    }

    private ArticleReader.Navigation navigation(Tab tab, int seq, boolean next, PageResult.ChapterContent chapter,
                                                 JSONObject links) {
        ReadingLinks pair = new ReadingLinks(tab.address(), chapter, links, next);
        String prefix = next ? "next" : "prev";
        JSONObject actions = links.optJSONObject("actions");
        return new ArticleReader.Navigation(link(tab, seq, actions, prefix + "Chapter", pair.chapter),
                link(tab, seq, actions, prefix + "Page", pair.page));
    }

    private Runnable link(Tab tab, int seq, JSONObject actions, String action, String target) {
        if (target == null) return null;
        int token = actions == null ? -1 : actions.optInt(action, -1);
        return () -> follow(tab, seq, token, target);
    }

    private void follow(Tab tab, int seq, int token, String target) {
        if (updating || source != tab || !valid(tab, document)) return;
        // A failed refresh leaves us with the original text and its links, but a different DOM.
        if (target.isEmpty() && (seq != document || token < 0)) {
            App.toast(activity.getString(R.string.article_unchanged));
            return;
        }
        if (!target.isEmpty() && !tab.allowReadingLink(address, target)) return;
        startWaiting(false);
        if (target.isEmpty()) click(tab, seq, token);
        else {
            String from = address;
            address = target;
            tab.loadReadingPage(from, target);
        }
    }

    private void refresh(Tab tab) {
        if (updating || tab != source || !valid(tab, document)) return;
        startWaiting(true);
        tab.awaitReadingClick(false);
        tab.reload();
    }

    private void startWaiting(boolean refresh) {
        updating = true;
        refreshing = refresh;
        reader.setLoading(true);
        App.MAIN.postDelayed(timeout, 30000);
    }

    private void stopWaiting() {
        generation++;
        if (source != null) source.cancelReadingClick();
        App.MAIN.removeCallbacks(timeout);
        if (poll != null) App.MAIN.removeCallbacks(poll);
        poll = null;
        updating = refreshing = false;
    }

    void failed(Tab tab) {
        if (!updating || tab != source) return;
        boolean reload = refreshing;
        stopWaiting();
        if (!reload && tab.pageSeq != document) {
            close();
            return;
        }
        document = tab.pageSeq;
        reader.setLoading(false);
        App.toast(reload ? activity.getString(R.string.reload_failed, "").trim()
                : activity.getString(R.string.article_unchanged));
    }

    void blocked(Tab tab) {
        if (!updating || tab != source) return;
        stopWaiting();
        document = tab.pageSeq;
        address = tab.address();
        reader.setLoading(false);
    }

    /** An in-place control can change the text without a URL change or a WebView load callback. */
    private void click(Tab tab, int seq, int token) {
        tab.awaitReadingClick(true);
        int request = generation;
        tab.web.evaluateJavascript(js("tap", null, token), before -> {
            if (request != generation || !valid(tab, seq)) return;
            if ("false".equals(before)) {
                failed(tab); // The button disappeared while the original reader was open.
                return;
            }
            String original = ReadingLinks.parse(before).optString("text");
            poll = new Runnable() {
                int attempts;
                String previous, previousPage;
                @Override public void run() {
                    if (this != poll || !valid(tab, seq)) return;
                    tab.web.evaluateJavascript(js("stamp"), after -> {
                        if (this != poll || !valid(tab, seq)) return;
                        // Many in-place readers clear the article or insert a loader before rendering.
                        String text = ReadingLinks.parse(after).optString("text");
                        boolean changed = !text.isEmpty() && !text.equals(original) && text.equals(previous);
                        boolean expanded = attempts >= 4 && text.equals(original) && !text.isEmpty()
                                && !after.equals(before) && after.equals(previousPage);
                        if (changed || expanded) {
                            poll = null;
                            tab.readChangedText();
                        } else if (++attempts < 17) {
                            previous = text;
                            previousPage = after;
                            App.MAIN.postDelayed(this, 250);
                        } else {
                            failed(tab);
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
        if (updating && source == activity.current() && source.web != null
                && (address.equals(source.address()) || Urls.sameSite(address, source.address()))) return;
        if (source != null && !valid(source, document)) close();
    }

    void close() {
        stopWaiting();
        if (reader != null && reader.isShowing()) reader.dismiss();
        reader = null;
        source = null;
    }
}
