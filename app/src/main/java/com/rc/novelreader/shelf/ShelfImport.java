package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.BrowserActivity;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.GlyphImages;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.data.PrivateFolder;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.reader.ReaderActivity;
import com.rc.novelreader.sniff.Challenge;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.util.Texts;
import com.rc.novelreader.util.Urls;

import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.Future;

/** One explicit request. Keep the task through rotation, never put page text in a saved-state bundle. */
public final class ShelfImport extends Fragment {
    private static final String TAG = "shelfImport";
    private String url, title, text, error;
    private GlyphImages.Snapshot glyphs;
    private int stage, percent;
    private long bookId;
    private boolean existing, closed;
    private Future<?> work;
    private AlertDialog dialog;
    private TextView status;
    private ProgressBar progress;

    static void clipboard(ShelfActivity shelf) {
        ClipboardManager clipboard = (ClipboardManager) shelf.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData data = clipboard == null ? null : clipboard.getPrimaryClip();
        ClipData.Item item = data == null || data.getItemCount() == 0 ? null : data.getItemAt(0);
        if (item != null && item.getUri() != null && "content".equals(item.getUri().getScheme())) {
            BookImport.start(shelf, Collections.singletonList(item.getUri()));
            return;
        }
        String value = item == null ? "" : item.getText() != null ? item.getText().toString()
                : item.getUri() == null ? "" : item.getUri().toString();
        if (Texts.trim(value).isEmpty()) App.toast(shelf.getString(R.string.sh_clipboard_empty));
        else if (Urls.bookAddress(value) != null) link(shelf, value.trim());
        else text(shelf, R.string.sh_import_clipboard, "", value, null);
    }

    static void link(Activity activity, String initial) {
        BookTitleDialog.show(activity, R.string.sh_import_link, initial, (host, address) -> {
            ShelfImport task = new ShelfImport();
            task.url = address;
            task.attach(host);
        });
    }

    public static void text(Activity activity, int heading, String title, String value, GlyphImages.Snapshot glyphs) {
        String name = Texts.trim(title);
        if (name.isEmpty()) {
            name = Texts.trim(value);
            int end = name.indexOf('\n');
            if (end >= 0) name = name.substring(0, end).trim();
            if (name.codePointCount(0, name.length()) > 40) name = name.substring(0, name.offsetByCodePoints(0, 40));
        }
        BookTitleDialog.show(activity, heading, name, (host, chosen) -> {
            ShelfImport task = new ShelfImport();
            task.title = chosen;
            task.text = value;
            task.glyphs = glyphs;
            task.attach(host);
        });
    }

    private void attach(Activity activity) {
        FragmentManager manager = activity.getFragmentManager();
        manager.executePendingTransactions();
        if (manager.findFragmentByTag(TAG) == null) manager.beginTransaction().add(this, TAG).commit();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setRetainInstance(true);
        if (state != null) {
            bookId = state.getLong("bookId");
            existing = state.getBoolean("existing");
            if (bookId == 0) error = getString(R.string.sh_import_interrupted);
        } else if (url != null) load();
        else if (text != null) save(null);
        else error = getString(R.string.sh_import_interrupted);
    }

    @Override public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("bookId", bookId);
        out.putBoolean("existing", existing);
    }

    private void load() {
        stage = R.string.stage_render;
        work = App.IO.submit(() -> {
            try {
                String[] snapshot = WebFetcher.renderBook(url, value -> {
                    if (!closed && stage == R.string.stage_render) {
                        percent = Math.max(percent, value);
                        updateProgress();
                    }
                });
                if (Thread.currentThread().isInterrupted()) return;
                if (snapshot == null) throw failure(R.string.err_timeout);
                if (snapshot[1] == null) throw failure(R.string.err_network);
                if (!Urls.sameSite(url, snapshot[0])) throw failure(R.string.err_ad);
                App.MAIN.post(() -> {
                    if (closed) return;
                    stage = R.string.sniffing;
                    updateProgress();
                });
                PageResult result = recognize(snapshot[0], snapshot[1], snapshot[3]);
                App.MAIN.post(() -> { if (!closed) save(result); });
            } catch (Exception | OutOfMemoryError e) { failed(e); }
        });
    }

    /** Profiles with a Start button and plain chapter lists use different sniffer modes on the same DOM. */
    static PageResult recognize(String url, String html, String status) throws IOException {
        if (status != null) {
            if (Challenge.looksLike(html)) throw failure(R.string.err_captcha);
            if ("404".equals(status)) throw failure(R.string.err_not_found);
            if ("403".equals(status) || "429".equals(status)) throw failure(R.string.err_refused);
            throw failure(R.string.err_server);
        }
        PageResult result = App.SNIFFER.analyzeReadingPage(url, html);
        if (!result.isNovel()) result = App.SNIFFER.analyze(url, html);
        if (result.type == PageResult.Type.CHAPTER && result.chapter != null && !result.chapter.errorPage) return result;
        if (result.type == PageResult.Type.DETAIL && (!result.bookEntryUrls.isEmpty()
                || !result.toc.isEmpty() && !result.tocPreview)) return result;
        throw failure(Challenge.looksLike(html) ? R.string.err_captcha : R.string.sh_not_novel);
    }

    private static IOException failure(int message) { return new IOException(App.I.getString(message)); }

    private void save(PageResult page) {
        stage = R.string.sh_saving_book;
        updateProgress();
        // Only this step mutates the library. Disable cancellation once a write has started.
        if (dialog != null) {
            dialog.setCancelable(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
        }
        work = App.IO.submit(() -> {
            try {
                Book book = page == null ? null : Library.importRenderedBook(page);
                long id = book == null ? LocalBooks.importText(title, text, glyphs) : book.id;
                App.MAIN.post(() -> {
                    existing = book != null && book.inShelf;
                    bookId = id;
                    text = null;
                    glyphs = null;
                    render();
                });
            } catch (Exception | OutOfMemoryError e) { failed(e); }
        });
    }

    private void failed(Throwable problem) {
        App.MAIN.post(() -> {
            error = Texts.or(problem.getMessage(), App.I.getString(R.string.err_other));
            text = null;
            glyphs = null;
            render();
        });
    }

    @Override public void onResume() {
        super.onResume();
        render();
    }

    @Override public void onPause() {
        dismissDialog();
        super.onPause();
    }

    @Override public void onDestroy() {
        closed = true;
        if (work != null && stage != R.string.sh_saving_book) work.cancel(true);
        super.onDestroy();
    }

    private void dismissDialog() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
        progress = null;
        status = null;
    }

    private void updateProgress() {
        if (progress == null) return;
        status.setText(stage == R.string.stage_render && percent >= 100 ? R.string.sh_wait_for_text : stage);
        progress.setIndeterminate(stage != R.string.stage_render || percent >= 100);
        progress.setProgress(percent);
    }

    private void render() {
        if (!isResumed() || closed) return;
        dismissDialog();
        Activity host = getActivity();
        AlertDialog.Builder b = new AlertDialog.Builder(host);
        Book book = bookId > 0 ? Db.book(bookId) : null;
        if (bookId > 0 && (book == null || PrivateFolder.locked(book))) error = getString(R.string.sh_import_interrupted);
        if (error != null) {
            b.setTitle(R.string.sh_import_error).setMessage(error).setPositiveButton(R.string.ok, (d,w) -> finish());
            if (url != null) {
                b.setNeutralButton(R.string.err_open_web, (d,w) -> { finish(); BrowserActivity.open(host, url); });
                b.setNegativeButton(R.string.retry, (d,w) -> { finish(); link(host, url); });
            }
        } else if (book != null) {
            String count = getResources().getQuantityString(book.linked ? R.plurals.sh_chapters_found
                    : R.plurals.chapters_count, book.chapterCount, book.chapterCount);
            b.setTitle(existing ? R.string.sh_already_imported : R.string.sh_import_success)
                    .setMessage(book.title + "\n" + count)
                    .setNegativeButton(R.string.ok, (d,w) -> finish())
                    .setPositiveButton(R.string.start_reading, (d,w) -> { finish(); ReaderActivity.start(host, book.id, -1); });
        } else {
            LinearLayout panel = new LinearLayout(host);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(App.dp(24), App.dp(18), App.dp(24), App.dp(12));
            status = new TextView(host);
            status.setTextSize(15);
            panel.addView(status);
            progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
            panel.addView(progress, -1, App.dp(32));
            if (url != null) {
                TextView source = new TextView(host);
                source.setText(Urls.host(url));
                source.setSingleLine();
                panel.addView(source);
            }
            updateProgress();
            b.setTitle(R.string.sh_importing).setView(panel);
            if (stage != R.string.sh_saving_book) b.setNegativeButton(R.string.cancel, (d,w) -> finish());
            else b.setCancelable(false);
        }
        dialog = b.setOnCancelListener(d -> finish()).show();
        dialog.setCanceledOnTouchOutside(false);
    }

    private void finish() {
        if (closed) return;
        closed = true;
        if (work != null && stage != R.string.sh_saving_book) work.cancel(true);
        getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
    }
}
