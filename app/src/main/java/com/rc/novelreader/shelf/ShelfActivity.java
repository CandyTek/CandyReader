package com.rc.novelreader.shelf;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.BrowserActivity;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.reader.ReaderActivity;
import com.rc.novelreader.data.ReadingPlaces;
import com.rc.novelreader.reader.ReaderBookmarksActivity;
import com.rc.novelreader.reader.ReadingHistoryActivity;
import com.rc.novelreader.settings.SettingsActivity;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

/** Home screen: the bookshelf, with a search box that leads into the browser. */
public class ShelfActivity extends Activity implements Events.Listener {
    private static final int BROWSER_SLIDE_MS = 300;
    private static final int BROWSER_CURVE = android.R.interpolator.fast_out_slow_in;
    private static final int SHELF_DIM = 38;
    private FrameLayout browserExit;
    private static final int REQ_EXPORT = 11, REQ_IMPORT = 12, REQ_BACKUP = 13, REQ_RESTORE = 14;
    private boolean backupWithText;
    private static final long AUTO_CHECK_INTERVAL = 2 * 3600 * 1000L;
    private static final String[] ORDERS = {
            "pinned DESC, lastReadAt DESC", "pinned DESC, addedAt DESC",
            "pinned DESC, title COLLATE LOCALIZED", "pinned DESC, updatedAt DESC, lastReadAt DESC"};

    private final List<Book> books = new ArrayList<>();
    private BaseAdapter adapter;
    private GridView grid;
    private boolean scrolling, booksChanged;
    private final Runnable refreshChangedBooks = () -> {
        if (booksChanged && !scrolling) reload();
    };
    private ShelfCategories categories;
    private boolean hasShelfBooks;
    private TextView status, empty;
    private EditText search;
    private boolean checking;
    private long exportBookId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_shelf);
        if (savedInstanceState == null && isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction()))
            ReadingPlaces.newLaunch();
        // a start from the launcher: not a file handed over, not the browser's shelf button
        if (savedInstanceState == null && startsBrowser(getIntent())) openBrowser();
        else if (!Intent.ACTION_VIEW.equals(getIntent().getAction()))
            ReaderActivity.resumeOnStart(this, Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER), savedInstanceState != null);
        if (savedInstanceState == null) Updater.auto(this);
        status = findViewById(R.id.status);
        empty = findViewById(R.id.empty);
        search = findViewById(R.id.search);
        grid = findViewById(R.id.grid);
        categories = new ShelfCategories(this, this::reload, savedInstanceState);
        empty.setOnClickListener(v -> categories.clear());

        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return books.size();
            }

            @Override
            public Object getItem(int position) {
                return books.get(position);
            }

            @Override
            public long getItemId(int position) {
                return books.get(position).id;
            }

            @Override
            public boolean hasStableIds() {
                return true;
            }

            @Override
            public View getView(int position, View v, ViewGroup parent) {
                if (v == null) v = getLayoutInflater().inflate(R.layout.item_book, parent, false);
                Book b = books.get(position);
                v.setTag(b);
                ((TextView) v.findViewById(R.id.title)).setText((b.pinned ? "📌 " : "") + b.title);
                String sub;
                if (b.chapterCount == 0) sub = getString(R.string.chapters_loading);
                else if (b.curIdx == 0 && b.curOffset == 0) {
                    sub = getString(R.string.chapters_count, b.chapterCount);
                    if (!b.finished) sub = getString(R.string.unread) + " · " + sub;
                } else sub = getString(R.string.chapter_of, Math.min(b.curIdx + 1, b.chapterCount), b.chapterCount);
                ((TextView) v.findViewById(R.id.sub)).setText(sub);
                TextView category = v.findViewById(R.id.bookCategory);
                String description = categories.description(b);
                category.setText(description);
                category.setVisibility(description.isEmpty() ? View.INVISIBLE : View.VISIBLE);
                TextView badge = v.findViewById(R.id.badge);
                badge.setVisibility(b.newCount > 0 ? View.VISIBLE : View.GONE);
                badge.setText(getString(R.string.new_badge, b.newCount));
                bindDownload(v, b.id);
                Covers.load(v.findViewById(R.id.cover), b);
                return v;
            }
        };
        grid.setAdapter(adapter);
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                scrolling = state != SCROLL_STATE_IDLE;
                if (!scrolling && booksChanged) grid.postOnAnimation(refreshChangedBooks);
            }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        // as many columns as the width holds, counted again whenever the width changes (rotation, split screen)
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol) return;
            final int n = columns(r - l - grid.getPaddingLeft() - grid.getPaddingRight(),
                    getResources().getConfiguration().smallestScreenWidthDp);
            if (n != grid.getNumColumns()) grid.post(() -> grid.setNumColumns(n));
        });
        grid.setOnItemClickListener((p, v, pos, id) -> ReaderActivity.startFromShelf(this, id, v == null ? null : v.findViewById(R.id.cover)));
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            showBookMenu(books.get(pos));
            return true;
        });

        App.numpadEnter(search);
        search.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                String q = search.getText().toString().trim();
                if (!q.isEmpty()) {
                    BrowserActivity.open(this, q);
                    search.setText("");
                    search.clearFocus();
                }
                return true;
            }
            return false;
        });
        findViewById(R.id.shelfSort).setOnClickListener(this::sortMenu);
        findViewById(R.id.btnBrowser).setOnClickListener(v -> openBrowser());
        findViewById(R.id.btnMenu).setOnClickListener(this::showMenu);
        if (savedInstanceState == null) openFile(getIntent());
        else exportBookId = savedInstanceState.getLong("export_book");
        if (savedInstanceState == null) showBrowserExit();
    }

    /**
     * Columns of the shelf for a width in pixels. A cover is about as wide as on a phone (three across) and a
     * little wider on tablets, which are held further away; never fewer than three.
     */
    private static int columns(int width, int smallestDp) {
        int cell = App.dp(smallestDp >= 840 ? 150 : smallestDp >= 600 ? 128 : 100), gap = App.dp(14);
        return Math.max(3, (width + gap) / (cell + gap));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        categories.saveInstance(out);
        out.putLong("export_book", exportBookId);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // brought back for a file, not started by the user
        leftByBack = false;
        if (startsBrowser(intent)) openBrowser();
        else openFile(intent);
        showBrowserExit();
    }

    private boolean startsBrowser(Intent intent) {
        return Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                && App.prefs().getBoolean("launch_browser", false);
    }

    private void openBrowser() {
        BrowserActivity.open(this, null);
    }

    public void enterBrowser(BrowserActivity browser) {
        if (browser == null || browser.isFinishing() || browser.isDestroyed()) {
            overridePendingTransition(R.anim.enter_right, R.anim.shelf_dim);
            return;
        }
        Drawable shelf = BookOpening.shelfBackground(browser, getWindow().getDecorView(), null);
        ViewGroup content = browser.findViewById(android.R.id.content);
        if (shelf == null || content.getWidth() == 0) {
            overridePendingTransition(R.anim.enter_right, R.anim.exit_left);
            return;
        }
        overridePendingTransition(0, 0);
        View card = content.getChildAt(0);
        Drawable original = browser.getWindow().getDecorView().getBackground();
        browser.getWindow().setBackgroundDrawable(shelf);
        card.setTranslationX(content.getWidth());
        ValueAnimator slide = ValueAnimator.ofFloat(0f, 1f);
        slide.setDuration(BROWSER_SLIDE_MS);
        slide.setInterpolator(AnimationUtils.loadInterpolator(browser, BROWSER_CURVE));
        slide.addUpdateListener(animation -> {
            float progress = animation.getAnimatedFraction();
            card.setTranslationX(content.getWidth() * (1 - progress));
            shelf.setAlpha(255 - Math.round(SHELF_DIM * progress));
        });
        slide.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                card.setTranslationX(0);
                browser.getWindow().setBackgroundDrawable(original);
            }
        });
        slide.start();
    }

    /** Reordering activities can put the incoming window above the exiting one. Keep both
     * layers in the shelf window so the browser is always on top, even on a cold shelf. */
    private void showBrowserExit() {
        Bitmap frame = BrowserActivity.takeShelfCard();
        if (frame == null) return;
        clearBrowserExit();
        FrameLayout layer = new FrameLayout(this);
        browserExit = layer;
        layer.setClickable(true);
        View shade = new View(this);
        shade.setBackgroundColor(Color.BLACK);
        shade.setAlpha(SHELF_DIM / 255f);
        layer.addView(shade);
        ImageView card = new ImageView(this);
        card.setScaleType(ImageView.ScaleType.FIT_XY);
        card.setImageBitmap(frame);
        card.setElevation(App.dp(8));
        layer.addView(card);
        card.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (or != ol || r <= l) return;
            android.view.animation.Interpolator curve = AnimationUtils.loadInterpolator(this, BROWSER_CURVE);
            shade.animate().alpha(0).setDuration(BROWSER_SLIDE_MS).setInterpolator(curve);
            card.animate().translationX(r - l).setDuration(BROWSER_SLIDE_MS).setInterpolator(curve)
                    .withEndAction(this::clearBrowserExit);
        });
        addContentView(layer, new ViewGroup.LayoutParams(-1, -1));
    }

    private void clearBrowserExit() {
        if (browserExit == null) return;
        FrameLayout layer = browserExit;
        browserExit = null;
        for (int i = 0; i < layer.getChildCount(); i++) layer.getChildAt(i).animate().cancel();
        ((ViewGroup) layer.getParent()).removeView(layer);
    }

    @Override protected void onPause() {
        clearBrowserExit();
        super.onPause();
    }

    /** A local book handed over by a file manager. */
    private void openFile(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null)
            BookImport.start(this, Collections.singletonList(intent.getData()));
    }

    void showImportProgress(String message) {
        status.setText(message);
        status.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }

    private void pick(int request, String type) {
        try {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type);
            if (request == REQ_IMPORT) picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(picker, request);
        } catch (RuntimeException e) {
            App.toast(String.valueOf(e.getMessage()));
        }
    }

    // ------------------------------------------------------------------ backup

    private void backupMenu() {
        String[] items = {getString(R.string.sh_backup_save), getString(R.string.sh_backup_save_text),
                getString(R.string.sh_backup_restore), getString(R.string.sh_dav_upload), getString(R.string.sh_dav_download),
                getString(R.string.sh_dav_settings)};
        new AlertDialog.Builder(this).setTitle(R.string.sh_backup).setItems(items, (d, w) -> {
            if (w == 0 || w == 1) {
                backupWithText = w == 1;
                try {
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/zip").putExtra(Intent.EXTRA_TITLE, com.rc.novelreader.data.Backup.FILE_NAME), REQ_BACKUP);
                } catch (RuntimeException e) {
                    App.toast(String.valueOf(e.getMessage()));
                }
            } else if (w == 2) pick(REQ_RESTORE, "*/*");
            else if (w == 3) davUpload();
            else if (w == 4) confirmRestore(null);
            else davSettings();
        }).show();
    }

    private void busy(int text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    private void done(final String message) {
        App.MAIN.post(() -> {
            if (isDestroyed()) return;
            status.setVisibility(View.GONE);
            App.toast(message);
            reload();
        });
    }

    private void davSettings() {
        android.widget.LinearLayout col = new android.widget.LinearLayout(this);
        col.setOrientation(android.widget.LinearLayout.VERTICAL);
        col.setPadding(App.dp(22), App.dp(10), App.dp(22), 0);
        final EditText url = new EditText(this), user = new EditText(this), pass = new EditText(this);
        url.setHint(R.string.sh_dav_url);
        url.setSingleLine(true);
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(App.prefs().getString("webdav_url", ""));
        user.setHint(R.string.sh_dav_user);
        user.setSingleLine(true);
        user.setText(App.prefs().getString("webdav_user", ""));
        pass.setHint(R.string.sh_dav_pass);
        pass.setSingleLine(true);
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.setText(App.prefs().getString("webdav_pass", ""));
        col.addView(url);
        col.addView(user);
        col.addView(pass);
        TextView note = new TextView(this);
        note.setText(R.string.sh_dav_note);
        note.setTextSize(12.5f);
        note.setPadding(0, App.dp(8), 0, 0);
        col.addView(note);
        new AlertDialog.Builder(this).setTitle(R.string.sh_dav_settings).setView(col).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> App.prefs().edit()
                        .putString("webdav_url", url.getText().toString().trim())
                        .putString("webdav_user", user.getText().toString().trim())
                        .putString("webdav_pass", pass.getText().toString()).apply()).show();
    }

    private boolean davReady() {
        if (!App.prefs().getString("webdav_url", "").isEmpty()) return true;
        davSettings();
        return false;
    }

    private void davUpload() {
        if (!davReady()) return;
        busy(R.string.sh_backup_working);
        App.IO.execute(() -> {
            java.io.File tmp = new java.io.File(getCacheDir(), "backup-upload.zip");
            try {
                try (OutputStream out = new java.io.FileOutputStream(tmp)) {
                    com.rc.novelreader.data.Backup.write(this, out, false);
                }
                com.rc.novelreader.data.Backup.upload(App.prefs().getString("webdav_url", ""), App.prefs().getString("webdav_user", ""),
                        App.prefs().getString("webdav_pass", ""), tmp);
                done(getString(R.string.sh_backup_done));
            } catch (Throwable t) {
                done(getString(R.string.sh_backup_failed, String.valueOf(t.getMessage())));
            } finally {
                tmp.delete();
            }
        });
    }

    /** @param file the backup to read, or null to fetch it from the WebDAV folder */
    private void confirmRestore(final Uri file) {
        if (file == null && !davReady()) return;
        new AlertDialog.Builder(this).setTitle(R.string.sh_backup_restore).setMessage(R.string.sh_restore_warning)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    busy(R.string.sh_backup_working);
                    App.IO.execute(() -> {
                        java.io.File tmp = new java.io.File(getCacheDir(), "backup-download.zip");
                        try {
                            if (file == null) {
                                com.rc.novelreader.data.Backup.download(App.prefs().getString("webdav_url", ""),
                                        App.prefs().getString("webdav_user", ""), App.prefs().getString("webdav_pass", ""), tmp);
                                try (java.io.InputStream in = new java.io.FileInputStream(tmp)) {
                                    com.rc.novelreader.data.Backup.restore(this, in);
                                }
                            } else {
                                try (java.io.InputStream in = getContentResolver().openInputStream(file)) {
                                    if (in == null) throw new java.io.IOException("cannot open file");
                                    com.rc.novelreader.data.Backup.restore(this, in);
                                }
                            }
                            App.MAIN.post(this::restored);
                        } catch (Throwable t) {
                            done(getString(R.string.sh_backup_failed, String.valueOf(t.getMessage())));
                        } finally {
                            tmp.delete();
                        }
                    });
                }).show();
    }

    /** Everything in memory is stale now: the app has to start again. */
    private void restored() {
        new AlertDialog.Builder(this).setMessage(R.string.sh_restore_done).setCancelable(false)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    finishAffinity();
                    Runtime.getRuntime().exit(0);
                }).show();
    }

    private void showStats() {
        long[] days = com.rc.novelreader.reader.Stats.lastDays(7);
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.rt_stat_today)).append("  ").append(getString(R.string.rd_minutes, (int) (days[6] / 60000))).append('\n');
        long week = 0;
        for (long v : days) week += v;
        sb.append(getString(R.string.sh_stat_week)).append("  ").append(getString(R.string.rd_minutes, (int) (week / 60000))).append('\n');
        sb.append(getString(R.string.rt_stat_streak)).append("  ").append(getString(R.string.rt_days, com.rc.novelreader.reader.Stats.streak())).append('\n');
        long total = com.rc.novelreader.reader.Stats.totalMs() / 60000;
        sb.append(getString(R.string.rt_stat_total)).append("  ").append(getString(R.string.rt_hours_minutes, (int) (total / 60), (int) (total % 60)));
        int speed = com.rc.novelreader.reader.Stats.speed();
        if (speed > 0) sb.append('\n').append(getString(R.string.rt_stat_speed)).append("  ").append(getString(R.string.rt_per_minute, speed));
        new AlertDialog.Builder(this).setTitle(R.string.rt_stats).setMessage(sb.toString()).setPositiveButton(R.string.ok, null).show();
    }

    /**
     * While a browser with open tabs sits underneath, Back leaves the app without closing anything; finishing
     * the shelf would show that browser again instead.
     */
    @Override
    public void onBackPressed() {
        leftByBack = true;
        ReadingPlaces.newLaunch();
        if (BrowserActivity.alive()) moveTaskToBack(true);
        else super.onBackPressed();
    }

    /**
     * Back on the shelf leaves the app, but the shelf often lives on: we hide the task while the browser is
     * alive, and Android 12+ hides a launcher task instead of ending it. Coming back is then a start of the app
     * to the user (and gets "continue reading on start"), unlike a return after Home or from another app.
     */
    private boolean leftByBack;

    @Override
    protected void onRestart() {
        super.onRestart();
        if (!leftByBack) return;
        leftByBack = false;
        if (App.prefs().getBoolean("launch_browser", false)) openBrowser();
        else ReaderActivity.resumeOnStart(this, true, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
        long last = App.prefs().getLong("last_update_check", 0);
        if (App.prefs().getBoolean("auto_check_updates", false) && hasShelfBooks && System.currentTimeMillis() - last > AUTO_CHECK_INTERVAL) checkUpdates();
    }

    @Override
    protected void onStart() {
        super.onStart();
        Events.add(this);
    }

    @Override
    protected void onStop() {
        Events.remove(this);
        grid.removeCallbacks(refreshChangedBooks);
        scrolling = false;
        super.onStop();
    }

    @Override
    public void onEvent(int type, long bookId) {
        if (type == Events.CACHE) {
            for (int i = 0; i < grid.getChildCount(); i++) {
                View cell = grid.getChildAt(i);
                long id = ((Book) cell.getTag()).id;
                if (bookId == id || bookId == 0) bindDownload(cell, id);
            }
        } else if (!booksChanged) {
            booksChanged = true;
            if (!scrolling) grid.postOnAnimation(refreshChangedBooks);
        }
    }

    private static void bindDownload(View cell, long bookId) {
        ProgressBar dl = cell.findViewById(R.id.dl);
        DownloadService.Job job = DownloadService.job(bookId);
        dl.setVisibility(job == null ? View.GONE : View.VISIBLE);
        if (job != null) {
            dl.setMax(Math.max(1, job.total));
            dl.setProgress(job.done.get());
        }
    }

    private void reload() {
        booksChanged = false;
        int sort = Math.max(0, Math.min(ORDERS.length - 1, App.prefs().getInt("shelf_sort", 0)));
        categories.refresh();
        books.clear();
        books.addAll(categories.books(ORDERS[sort]));
        hasShelfBooks = !books.isEmpty() || (categories.active() && Db.count("SELECT EXISTS(SELECT 1 FROM books WHERE inShelf=1)") != 0);
        adapter.notifyDataSetChanged();
        empty.setText(categories.active() ? R.string.sh_filtered_empty : R.string.shelf_empty);
        empty.setClickable(categories.active());
        empty.setVisibility(books.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void checkUpdates() {
        if (checking) return;
        checking = true;
        status.setText(R.string.checking_updates);
        status.setVisibility(View.VISIBLE);
        App.prefs().edit().putLong("last_update_check", System.currentTimeMillis()).apply();
        App.IO.execute(() -> {
            final int n = Library.checkUpdates();
            App.MAIN.post(() -> {
                checking = false;
                if (isDestroyed()) return;
                reload();
                if (n > 0) {
                    status.setText(getString(R.string.updates_found, n));
                    status.postDelayed(() -> status.setVisibility(View.GONE), 3000);
                } else status.setVisibility(View.GONE);
            });
        });
    }

    private void sortMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        final int sort = App.prefs().getInt("shelf_sort", 0);
        int[] labels = {R.string.sort_recent, R.string.sort_added, R.string.sort_title, R.string.sort_update};
        android.view.Menu sm = m.getMenu();
        for (int i = 0; i < labels.length; i++) sm.add(1, 100 + i, i, labels[i]).setCheckable(true).setChecked(i == sort);
        sm.setGroupCheckable(1, true, true);
        m.setOnMenuItemClickListener(item -> {
            App.prefs().edit().putInt("shelf_sort", item.getItemId() - 100).apply();
            reload();
            return true;
        });
        m.show();
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        if (Build.VERSION.SDK_INT >= 29) m.setForceShowIcon(true);
        menuItem(m, R.string.reading_history, R.drawable.ic_history, () -> startActivity(new Intent(this, ReadingHistoryActivity.class)));
        menuItem(m, R.string.reader_bookmarks, R.drawable.ic_book, () -> startActivity(new Intent(this, ReaderBookmarksActivity.class)));
        menuItem(m, R.string.cache_jobs, R.drawable.ic_download, () -> startActivity(new Intent(this, CacheJobsActivity.class)));
        menuItem(m, R.string.sh_import, R.drawable.ic_add, () -> pick(REQ_IMPORT, "*/*"));
        menuItem(m, R.string.rt_stats, R.drawable.ic_chart, this::showStats);
        menuItem(m, R.string.sh_backup, R.drawable.ic_save, this::backupMenu);
        menuItem(m, R.string.settings, R.drawable.ic_settings, () -> startActivity(new Intent(this, SettingsActivity.class)));
        m.show();
    }

    private void menuItem(PopupMenu menu, int label, int icon, Runnable action) {
        Drawable image = getDrawable(icon).mutate();
        image.setTint(getColor(R.color.brand));
        android.view.MenuItem item = menu.getMenu().add(label);
        if (Build.VERSION.SDK_INT >= 29) item.setIcon(image);
        else {
            // Earlier framework menus have no public switch to display the icon column.
            image.setBounds(0, 0, App.dp(24), App.dp(24));
            SpannableString title = new SpannableString("   " + getString(label));
            title.setSpan(new ImageSpan(image), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            item.setTitle(title);
        }
        item.setOnMenuItemClickListener(v -> {
            action.run();
            return true;
        });
    }

    private void showBookMenu(final Book b) {
        BookActions sheet = new BookActions(this, b, stars -> categories.rate(b, stars));
        sheet.add(R.drawable.ic_info, R.string.sh_details, () -> BookSheet.show(this, b.id));
        sheet.add(b.finished ? R.drawable.ic_book : R.drawable.ic_book_checked,
                b.finished ? R.string.sh_mark_unfinished : R.string.sh_mark_finished, () -> categories.toggleFinished(b));
        sheet.add(R.drawable.ic_folder, R.string.sh_folder, () -> categories.chooseFolder(b));
        sheet.add(R.drawable.ic_pin, b.pinned ? R.string.unpin : R.string.pin, () -> {
            b.pinned = !b.pinned;
            android.content.ContentValues v = new android.content.ContentValues();
            v.put("pinned", b.pinned ? 1 : 0);
            Db.updateBook(b.id, v);
            reload();
        });
        // an imported book is its own cache and has no page on the web
        if (!b.local()) {
            sheet.add(R.drawable.ic_download, R.string.cache_all, () -> {
                askNotifications();
                DownloadService.choose(this, b, 0, -1);
            });
        }
        sheet.add(R.drawable.ic_save, b.pdf() ? R.string.sh_export_pdf : R.string.sh_export_txt, () -> {
            exportBookId = b.id;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(b.pdf() ? "application/pdf" : "text/plain").putExtra(Intent.EXTRA_TITLE, b.title + (b.pdf() ? ".pdf" : ".txt"));
            try {
                startActivityForResult(i, REQ_EXPORT);
            } catch (Exception e) {
                App.toast(getString(R.string.export_failed, String.valueOf(e.getMessage())));
            }
        });
        if (!b.local()) {
            sheet.add(R.drawable.ic_globe, R.string.sh_source, () -> BrowserActivity.open(this, Library.originalPage(b.id)));
        }
        sheet.add(R.drawable.ic_more, R.string.more, () -> moreBookActions(b));
        sheet.show(() -> new AlertDialog.Builder(this).setMessage(getString(R.string.remove_confirm, b.title))
                .setPositiveButton(R.string.ok, (dd, w) -> App.IO.execute(() -> {
                    Library.deleteBook(b.id);
                    App.toast(getString(R.string.removed));
                }))
                .setNegativeButton(R.string.cancel, null).show());
    }

    private void moreBookActions(Book book) {
        BookActions sheet = new BookActions(this, book.title, book.local() ? 1 : 3);
        sheet.add(R.drawable.ic_search, R.string.sh_search_book, () -> BrowserActivity.search(this, book.title));
        if (!book.local()) {
            sheet.add(R.drawable.ic_tune, R.string.sh_book_interval, () -> editBookInterval(book));
            sheet.add(R.drawable.ic_delete, R.string.sh_clear_cache, () -> App.IO.execute(() -> {
                Library.clearCache(book.id);
                App.toast(getString(R.string.cache_cleared));
            }));
        }
        sheet.show();
    }

    private void editBookInterval(Book book) {
        EditText seconds = new EditText(this);
        seconds.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        seconds.setText(String.valueOf(Library.readerInterval(book.id)));
        seconds.selectAll();
        android.widget.FrameLayout input = new android.widget.FrameLayout(this);
        input.setPadding(App.dp(24), 0, App.dp(24), 0);
        input.addView(seconds);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.reader_interval)
                .setMessage(getString(R.string.sh_book_interval_help, book.title))
                .setView(input)
                .setPositiveButton(R.string.save, null)
                .setNeutralButton(R.string.sh_use_global, (d, w) -> Library.setReaderInterval(book.id, 0))
                .setNegativeButton(R.string.cancel, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                int value = Integer.parseInt(seconds.getText().toString());
                if (value > 0) {
                    Library.setReaderInterval(book.id, value);
                    dialog.dismiss();
                    return;
                }
            } catch (NumberFormatException ignored) {}
            seconds.setError(getString(R.string.reader_distance_invalid));
        });
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_IMPORT) {
            LinkedHashSet<Uri> files = new LinkedHashSet<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) files.add(uri);
            }
            if (data.getData() != null) files.add(data.getData());
            if (!files.isEmpty()) BookImport.start(this, new ArrayList<>(files));
            return;
        }
        final Uri uri = data.getData();
        if (uri == null) return;
        if (requestCode == REQ_RESTORE) {
            confirmRestore(uri);
            return;
        }
        if (requestCode == REQ_BACKUP) {
            busy(R.string.sh_backup_working);
            final boolean withText = backupWithText;
            App.IO.execute(() -> {
                try {
                    OutputStream out = getContentResolver().openOutputStream(uri);
                    if (out == null) throw new java.io.IOException("cannot open file");
                    com.rc.novelreader.data.Backup.write(this, out, withText);
                    done(getString(R.string.sh_backup_done));
                } catch (Throwable t) {
                    done(getString(R.string.sh_backup_failed, String.valueOf(t.getMessage())));
                }
            });
            return;
        }
        if (requestCode != REQ_EXPORT) return;
        final long id = exportBookId;
        App.IO.execute(() -> {
            try {
                Book b = Db.book(id);
                if (b == null) return;
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new java.io.IOException("cannot open file");
                if (b.pdf()) {
                    try (OutputStream dest = out; java.io.InputStream src = new java.io.FileInputStream(
                            com.rc.novelreader.data.LocalBooks.pdfFile(id))) {
                        byte[] bytes = new byte[65536];
                        for (int n; (n = src.read(bytes)) != -1; ) dest.write(bytes, 0, n);
                    }
                    App.toast(getString(R.string.export_done, b.chapterCount));
                    return;
                }
                int n = Library.exportTxt(b, out);
                App.toast(n > 0 ? getString(R.string.export_done, n) : getString(R.string.export_none));
            } catch (Exception e) {
                App.toast(getString(R.string.export_failed, String.valueOf(e.getMessage())));
            }
        });
    }
}
