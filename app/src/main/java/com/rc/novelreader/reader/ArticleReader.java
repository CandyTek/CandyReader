package com.rc.novelreader.reader;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;

import java.util.Map;

/** The displayed web document, with no book identity, database, chapter loader or reading history. */
public final class ArticleReader extends Dialog implements PageView.Host, Speaker.Host {
    public static final class Navigation {
        final Runnable chapter, page;

        public Navigation(Runnable chapter, Runnable page) {
            this.chapter = chapter;
            this.page = page;
        }

        Runnable primary() { return chapter != null ? chapter : page; }
    }

    private final Activity activity;
    private final String title, text;
    private final Map<Character, Bitmap> images;
    private final Navigation previous, next;
    private final ArticleLinks links;
    private final ArticleLinks.Listener linkListener;
    private ArticleLinkSheet linkSheet;
    private final PageView page;
    private final ReaderDisplayPanel display;
    private final SeekBar seek;
    private final TextView number, speak;
    private final Speaker speaker;
    private ActionMode selection;
    private boolean seeking, loading;
    private float brightnessDelta;

    public ArticleReader(Activity activity, String title, String text, Map<Character, Bitmap> images,
                         Navigation previous, Navigation next, ArticleLinks links, ArticleLinks.Listener linkListener,
                         int offset, Runnable refresh, Runnable save) {
        super(activity, R.style.ReaderTheme);
        this.activity = activity;
        this.title = title;
        this.text = text;
        this.images = images;
        this.previous = previous;
        this.next = next;
        this.links = links;
        this.linkListener = linkListener;
        ReaderPrefs.load();
        setContentView(R.layout.dialog_article_reader);
        page = findViewById(R.id.page);
        page.setHost(this);
        page.setArticleLinks(links, this::followLink);
        display = findViewById(R.id.displayPanel);
        display.setup(this::changed, this::brightness);
        brightness();
        ((TextView) findViewById(R.id.bookTitle)).setText(title);
        findViewById(R.id.btnBack).setOnClickListener(v -> dismiss());
        findViewById(R.id.btnReload).setOnClickListener(v -> follow(refresh));
        findViewById(R.id.btnShelf).setOnClickListener(v -> save.run());
        View linkButton = findViewById(R.id.btnArticleLinks);
        linkButton.setVisibility(links.all.isEmpty() ? View.GONE : View.VISIBLE);
        linkButton.setOnClickListener(v -> showLinks());
        findViewById(R.id.btnNight).setOnClickListener(v -> night());
        findViewById(R.id.btnDisplay).setOnClickListener(v -> {
            menu(false);
            page.setMenuOpen(true);
            display.bindValues();
            display.setVisibility(View.VISIBLE);
        });
        speaker = new Speaker(activity, this, false);
        speak = findViewById(R.id.btnSpeak);
        speak.setOnClickListener(v -> toggleSpeech());
        if (text.isEmpty()) {
            speak.setVisibility(View.GONE);
            findViewById(R.id.btnShelf).setVisibility(View.GONE);
        }
        boolean chapters = previous.chapter != null || next.chapter != null;
        boolean pages = previous.page != null || next.page != null;
        bindLink(R.id.btnPrev, chapters ? R.string.rt_act_prev_chapter : R.string.article_previous,
                chapters ? previous.chapter : previous.page);
        bindLink(R.id.btnNext, chapters ? R.string.rt_act_next_chapter : R.string.article_next,
                chapters ? next.chapter : next.page);
        findViewById(R.id.articlePages).setVisibility(chapters && pages ? View.VISIBLE : View.GONE);
        bindLink(R.id.btnPrevPage, R.string.article_previous, previous.page);
        bindLink(R.id.btnNextPage, R.string.article_next, next.page);
        number = findViewById(R.id.chapterPageNumber);
        seek = findViewById(R.id.chapterPageSeek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onProgressChanged(SeekBar s, int value, boolean user) {
                number.setText(activity.getString(R.string.chapter_of, value + 1, s.getMax() + 1));
                if (user && !seeking) page.jumpToChapterPage(value);
            }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                page.jumpToChapterPage(s.getProgress());
            }
        });
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateSeek());
        menu(text.isEmpty());
        page.open(0, Math.min(offset, text.length()));
    }

    @Override protected void onStart() {
        super.onStart();
        if (text.isEmpty()) page.post(() -> { if (isShowing()) showLinks(); });
    }

    public int currentOffset() { return page.currentOffset(); }
    public boolean hasText(String value) { return text.equals(value); }

    public void setLoading(boolean busy) {
        loading = busy;
        if (busy) {
            pauseSpeech();
            menu(true);
        }
        findViewById(R.id.articleLoading).setVisibility(busy ? View.VISIBLE : View.GONE);
        findViewById(R.id.btnReload).setVisibility(busy ? View.INVISIBLE : View.VISIBLE);
        findViewById(R.id.btnShelf).setEnabled(!busy);
        for (int id : new int[]{R.id.btnPrev, R.id.btnNext, R.id.btnPrevPage, R.id.btnNextPage, R.id.btnArticleLinks}) {
            View button = findViewById(id);
            button.setEnabled(!busy);
            button.setAlpha(busy ? .45f : 1);
        }
    }

    private void bindLink(int id, int label, Runnable link) {
        TextView button = findViewById(id);
        if (link == null) button.setVisibility(View.GONE);
        else {
            button.setText(label);
            button.setOnClickListener(v -> follow(link));
        }
    }

    private void follow(Runnable link) {
        if (link != null && !loading) link.run();
    }

    public void showLinks() {
        if (loading || links.all.isEmpty() || !isShowing()) return;
        if (linkSheet == null) linkSheet = new ArticleLinkSheet(activity, links, this::followLink);
        linkSheet.dialog.show();
    }

    private void followLink(ArticleLinks.Link link) {
        if (loading || !isShowing()) return;
        if (link.jump < 0) linkListener.follow(link);
        else {
            pauseSpeech();
            menu(false);
            page.reveal(0, link.jump);
        }
    }

    private void brightness() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = ReaderPrefs.brightness < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                : Math.max(.01f, ReaderPrefs.brightness / 100f);
        getWindow().setAttributes(lp);
    }

    private void changed() {
        ReaderPrefs.save();
        page.applyPrefs();
        brightness();
        bars();
        if (display.isShown()) display.bindValues();
        if (findViewById(R.id.topBar).isShown()) menu(true);
    }

    private void night() {
        ReaderPrefs.toggleNight();
        changed();
    }

    private boolean hasMenu() {
        return display.isShown() || findViewById(R.id.topBar).isShown();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) bars();
    }

    private void bars() {
        boolean toolbar = findViewById(R.id.topBar).getVisibility() == View.VISIBLE;
        ReaderPrefs.Theme paper = ReaderPrefs.theme();
        App.matchSystemBars(getWindow(), toolbar ? activity.getColor(R.color.reader_panel) : paper.bg,
                toolbar || paper.dark());
    }

    private void menu(boolean show) {
        display.setVisibility(View.GONE);
        int visibility = show ? View.VISIBLE : View.GONE;
        findViewById(R.id.menuShade).setVisibility(visibility);
        findViewById(R.id.topBar).setVisibility(visibility);
        findViewById(R.id.bottomBar).setVisibility(visibility);
        page.setMenuOpen(show);
        bars();
        if (!show) return;
        boolean night = ReaderPrefs.isNight();
        TextView toggle = findViewById(R.id.btnNight);
        toggle.setText(night ? R.string.day : R.string.night);
        toggle.setCompoundDrawablesWithIntrinsicBounds(0, night ? R.drawable.ic_day : R.drawable.ic_night, 0, 0);
        updateSeek();
    }

    private void updateSeek() {
        if (seeking || !findViewById(R.id.bottomBar).isShown()) return;
        int count = page.chapterPageCount();
        findViewById(R.id.chapterPageRow).setVisibility(count > 1 ? View.VISIBLE : View.GONE);
        if (count <= 1) return;
        seek.setMax(count - 1);
        seek.setProgress(page.chapterPage());
        number.setText(activity.getString(R.string.chapter_of, seek.getProgress() + 1, count));
    }

    @Override public void onBackPressed() {
        if (loading) dismiss();
        else if (page.hasSelection()) page.clearSelection();
        else if (hasMenu()) menu(false);
        else dismiss();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        boolean volume = ReaderPrefs.volumeKeys && (key == KeyEvent.KEYCODE_VOLUME_DOWN || key == KeyEvent.KEYCODE_VOLUME_UP);
        if (!hasMenu() && ((volume && !speaker.active()) || key == KeyEvent.KEYCODE_PAGE_DOWN
                || key == KeyEvent.KEYCODE_PAGE_UP || key == KeyEvent.KEYCODE_DPAD_RIGHT
                || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_SPACE)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN)
                page.turn(key != KeyEvent.KEYCODE_PAGE_UP && key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_VOLUME_UP);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onCenterTap() { menu(!hasMenu()); }
    @Override public void onPosition(int idx, int pg, int pages, int offset) { updateSeek(); }
    @Override public void onEdge(boolean end) {
        // Scrolling to the boundary must never request the adjacent web page by itself.
        if ((end ? next : previous).primary() != null || !links.all.isEmpty()) menu(true);
        else App.toast(activity.getString(end ? R.string.article_end : R.string.article_start));
    }
    @Override public void onAction(int action) {
        switch (action) {
            case ReaderPrefs.A_NIGHT: night(); break;
            case ReaderPrefs.A_BACK: onBackPressed(); break;
            case ReaderPrefs.A_SPEAK: toggleSpeech(); break;
            case ReaderPrefs.A_PREV_CHAPTER: follow(previous.primary()); break;
            case ReaderPrefs.A_NEXT_CHAPTER: follow(next.primary()); break;
            default: onCenterTap();
        }
    }
    @Override public void onBrightnessDrag(float delta) {
        brightnessDelta += delta * 100;
        int step = (int) brightnessDelta;
        if (step == 0) return;
        brightnessDelta -= step;
        int value = ReaderPrefs.brightness;
        if (value < 0) value = android.provider.Settings.System.getInt(activity.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255;
        ReaderPrefs.brightness = Math.max(1, Math.min(100, value + step));
        brightness();
    }

    private void toggleSpeech() {
        if (text.isEmpty()) return;
        if (!speaker.active()) speaker.speak(0, title, text, page.currentOffset());
        else if (speaker.paused()) speaker.resume();
        else speaker.pause();
        menu(false);
    }

    public void pauseSpeech() {
        if (speaker.active() && !speaker.paused()) speaker.pause();
    }

    @Override public void onSpeakPassage(int idx, int a, int b) {
        page.setHighlight(idx, a, b);
        if (b > a) page.reveal(idx, a);
    }
    @Override public void onSpeakProgress(int idx, int offset) { page.reveal(idx, offset); }
    @Override public void onSpeakChapterEnd(int idx) { speaker.stop(); }
    @Override public void onSpeakState() {
        if (!speaker.active()) page.setHighlight(-1, 0, 0);
        speak.setText(!speaker.active() ? R.string.reader_listen : speaker.paused() ? R.string.rd_resume : R.string.rd_pause);
    }
    @Override public void onSpeakError(int reason) {
        App.toast(activity.getString(reason == Speaker.NO_ENGINE ? R.string.rd_tts_no_engine
                : reason == Speaker.STALLED ? R.string.rd_tts_stalled
                : reason == Speaker.ONLINE_FAILED ? R.string.rt_voice_stopped : R.string.rd_tts_no_voice));
    }

    @Override public void onSelection(boolean active) {
        if (!active) {
            if (selection != null) selection.finish();
        } else if (selection == null) {
            selection = page.startActionMode(new ActionMode.Callback2() {
                @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                    menu.add(0, 1, 0, R.string.rd_copy);
                    menu.add(0, 2, 1, R.string.rd_paragraph);
                    menu.add(0, 3, 2, R.string.share);
                    return true;
                }
                @Override public void onGetContentRect(ActionMode mode, View view, Rect rect) {
                    page.selectionBounds().roundOut(rect);
                }
                @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
                @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                    String part = page.selectedText();
                    if (item.getItemId() == 2) { page.growSelection(); return true; }
                    if (item.getItemId() == 1) {
                        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(ClipData.newPlainText(title, part));
                        App.toast(activity.getString(R.string.rd_copied));
                    } else {
                        activity.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, part), activity.getString(R.string.share)));
                    }
                    page.clearSelection();
                    return true;
                }
                @Override public void onDestroyActionMode(ActionMode mode) { selection = null; }
            }, ActionMode.TYPE_FLOATING);
        } else selection.invalidateContentRect();
    }
    @Override public void onSelectionLongPress() { page.growSelection(); }
    @Override protected void onStop() {
        if (linkSheet != null) linkSheet.dialog.dismiss();
        page.clearSelection();
        speaker.release();
        ReaderPrefs.save();
        super.onStop();
    }

    @Override public String bookTitle() { return title; }
    @Override public String chapterTitle(int idx) { return title; }
    @Override public int chapterCount() { return 1; }
    @Override public void requestChapter(int idx) { page.setChapter(0, title, text, images); }
    @Override public boolean mayPreload(int idx) { return false; }
    @Override public boolean mayAutoRetry() { return false; }
    @Override public int[] notes(int idx) { return null; }
    @Override public void onNoteTap(int idx, int start) {}
    @Override public void onOpenWeb(int idx) {}
    @Override public void onVerify(int idx) {}
    @Override public void onRead(int chars) {}
}
