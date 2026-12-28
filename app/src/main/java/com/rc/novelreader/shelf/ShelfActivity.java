package com.rc.novelreader.shelf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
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
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.updater.Updater;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.BrowserActivity;
import com.rc.novelreader.browser.ScanActivity;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.PrivateFolder;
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
public class ShelfActivity extends Activity implements Events.Listener, BookImport.Host {
    private final BrowserSlide browserExit = new BrowserSlide();
    private static final int REQ_EXPORT = 11, REQ_IMPORT = 12, REQ_BACKUP = 13, REQ_RESTORE = 14;
    private static final int REQ_QR = 15, REQ_SCAN = 16;
    private boolean backupWithText;
    private static final String[] ORDERS = {
            "pinned DESC, lastReadAt DESC", "pinned DESC, addedAt DESC",
            "pinned DESC, COALESCE(pickedTitle,title) COLLATE LOCALIZED", "pinned DESC, updatedAt DESC, lastReadAt DESC"};

    private final List<Book> books = new ArrayList<>();
    private BaseAdapter adapter;
    private GridView grid;
    private boolean scrolling, booksChanged;
    private final Runnable refreshChangedBooks = () -> {
        if (booksChanged && !scrolling) reload();
    };
    private ShelfCategories categories;
    private boolean hasShelfBooks;
    private TextView status;
    private EditText search;
    private boolean checking;
    private final Runnable autoCheck = this::scheduleUpdates;
    private long exportBookId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null && isTaskRoot()) PrivateFolder.lock();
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
        search = findViewById(R.id.search);
        grid = findViewById(R.id.grid);
        categories = new ShelfCategories(this, this::reload, savedInstanceState);
        fitShelf();
        findViewById(R.id.emptyAction).setOnClickListener(v -> {
            if (categories.active()) categories.clear();
            else if (search.requestFocus()) {
                InputMethodManager ime = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (ime != null) ime.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            }
        });
        findViewById(R.id.emptyImport).setOnClickListener(this::importBooks);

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
                ((BookCell) v).bind(b, categories.description(b));
                bindDownload(v, b.id);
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
            final int n = columns(r - l - grid.getPaddingLeft() - grid.getPaddingRight());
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

    private void fitShelf() {
        Configuration config = getResources().getConfiguration();
        LinearLayout heading = findViewById(R.id.shelfHeading);
        TextView title = findViewById(R.id.shelfTitle), count = findViewById(R.id.bookCount);
        heading.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float needed = title.getPaint().measureText(title.getText().toString()) + App.dp(10)
                    + count.getPaint().measureText(count.getText().toString());
            boolean stack = count.length() != 0 && needed > r - l;
            if (stack == (heading.getOrientation() == LinearLayout.VERTICAL)) return;
            heading.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            int inset = stack ? App.dp(5) : 0;
            heading.setPadding(0, inset, 0, inset);
            count.setPaddingRelative(stack ? 0 : App.dp(10), 0, 0, 0);
        });
        if (config.screenWidthDp < 300 * config.fontScale) {
            TextView[] filters = {findViewById(R.id.filterFolder), findViewById(R.id.filterStatus), findViewById(R.id.filterRating)};
            for (TextView filter : filters) {
                filter.setPadding(App.dp(4), 0, App.dp(4), 0);
                filter.setCompoundDrawablePadding(App.dp(3));
            }
            // Measure after the dropdown arrows have resolved. Selected folders can have long, scrollable names.
            findViewById(R.id.filterScroll).addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (categories.active() || r <= l) return;
                View strip = (View) filters[0].getParent();
                int space = r - l - strip.getPaddingLeft() - strip.getPaddingRight();
                float needed = 0;
                for (TextView filter : filters) {
                    ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) filter.getLayoutParams();
                    space -= margins.leftMargin + margins.rightMargin;
                    space -= filter.getCompoundPaddingLeft() + filter.getCompoundPaddingRight();
                    needed += filter.getPaint().measureText(filter.getText().toString());
                }
                if (needed > space && needed > 0) {
                    float size = Math.max(App.dp(13), (float) Math.floor(filters[0].getTextSize() * space / needed));
                    for (TextView filter : filters) filter.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
                }
            });
            TextView sort = findViewById(R.id.shelfSort);
            sort.setText(null);
            sort.setCompoundDrawablePadding(0);
            sort.setPadding(App.dp(15), 0, App.dp(15), 0);
        }
        if (config.screenWidthDp >= 520 && config.screenHeightDp < 540) {
            LinearLayout empty = findViewById(R.id.emptyContent);
            empty.setOrientation(LinearLayout.HORIZONTAL);
            empty.setPadding(App.dp(12), App.dp(8), App.dp(12), App.dp(8));
            LinearLayout.LayoutParams art = new LinearLayout.LayoutParams(App.dp(180), App.dp(120));
            art.setMarginEnd(App.dp(24));
            findViewById(R.id.emptyArt).setLayoutParams(art);
        }
    }

    /** Keep three columns on a typical phone, leaving room for progress at large font scales. */
    private int columns(int width) {
        Configuration config = getResources().getConfiguration();
        int dp = config.smallestScreenWidthDp;
        int cell = App.dp(dp >= 840 ? 150 : dp >= 600 ? 128 : 100), gap = App.dp(14);
        int normal = Math.max(3, (width + gap) / (cell + gap));
        int minWidth = App.dp(Math.round(72 * config.fontScale));
        return Math.min(normal, Math.max(2, (width + gap) / (minWidth + gap)));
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
        browserExit.finish();
        long duration = BrowserSlide.duration(this);
        if (duration == 0) {
            overridePendingTransition(0, 0);
            return;
        }
        if (browser == null || browser.isFinishing() || browser.isDestroyed()) {
            overridePendingTransition(R.anim.enter_right, R.anim.shelf_dim);
            return;
        }
        Drawable shelf = BookOpening.shelfBackground(browser, getWindow().getDecorView(), null);
        if (shelf == null || !browser.slideFromShelf(shelf, duration)) {
            overridePendingTransition(R.anim.enter_right, R.anim.exit_left);
            return;
        }
        overridePendingTransition(0, 0);
    }

    /** Reordering activities can put the incoming window above the exiting one. Keep both
     * layers in the shelf window so the browser is always on top, even on a cold shelf. */
    private void showBrowserExit() {
        Bitmap frame = BrowserActivity.takeShelfCard();
        if (frame == null) return;
        browserExit.finish();
        long duration = BrowserSlide.duration(this);
        if (duration == 0) return;
        FrameLayout layer = new FrameLayout(this);
        layer.setClickable(true);
        layer.setBackgroundColor(Color.BLACK);
        ImageView card = new ImageView(this);
        card.setScaleType(ImageView.ScaleType.FIT_XY);
        card.setImageBitmap(frame);
        card.setElevation(App.dp(8));
        layer.addView(card);
        addContentView(layer, new ViewGroup.LayoutParams(-1, -1));
        browserExit.start(card, layer.getBackground(), false, duration,
                () -> ((ViewGroup) layer.getParent()).removeView(layer));
    }

    @Override protected void onPause() {
        App.MAIN.removeCallbacks(autoCheck);
        BookOpening.cancelCapture(this);
        browserExit.finish();
        super.onPause();
    }

    /** A local book handed over by a file manager. */
    private void openFile(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null)
            BookImport.start(this, Collections.singletonList(intent.getData()));
    }

    @Override public void showImportProgress(String message) {
        status.setText(message);
        status.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }

    private void importBooks(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        if (Build.VERSION.SDK_INT >= 29) menu.setForceShowIcon(true);
        importItems(menu.getMenu());
        menu.show();
    }

    private void importItems(Menu menu) {
        menuItem(menu, R.string.sh_import_clipboard, R.drawable.ic_copy, () -> ShelfImport.clipboard(this));
        menuItem(menu, R.string.sh_import_file, R.drawable.ic_folder, this::pickBooks);
        menuItem(menu, R.string.sh_import_link, R.drawable.ic_globe, () -> ShelfImport.link(this, ""));
        menuItem(menu, R.string.sh_import_qr, R.drawable.ic_qr,
                () -> startActivityForResult(new Intent(this, ScanActivity.class), REQ_QR));
    }

    void pickBooks() {
        pick(REQ_IMPORT, "*/*");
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
            else if (w == 3) authorizeBackup(this::davUpload);
            else if (w == 4) confirmRestore(null);
            else davSettings();
        }).show();
    }

    // Both backup formats include the full database, even when chapter text is omitted.
    private void authorizeBackup(Runnable save) {
        if (!PrivateFolder.unlocked() && Db.count("SELECT EXISTS(SELECT 1 FROM books WHERE folderId="
                + PrivateFolder.ID + ")") != 0) PrivateFolderDialog.open(this, save);
        else save.run();
    }

    private void saveBackup(Uri uri, boolean withText) {
        busy(R.string.sh_backup_working);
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
        PrivateFolder.lock();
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
        scheduleUpdates();
    }

    private void scheduleUpdates() {
        if (!App.prefs().getBoolean("auto_check_updates", false)) return;
        long interval = updateIntervalMillis();
        long last = App.prefs().getLong("last_update_check", 0);
        long elapsed = System.currentTimeMillis() - last;
        boolean due = elapsed < 0 || elapsed >= interval;
        if (due && hasShelfBooks) checkUpdates();
        App.MAIN.postDelayed(autoCheck, due ? interval : interval - elapsed);
    }

    private static long updateIntervalMillis() {
        try {
            int minutes = Integer.parseInt(App.prefs().getString("auto_check_interval", "120"));
            if (minutes > 0) return minutes * 60_000L;
        } catch (NumberFormatException ignored) {}
        return 120 * 60_000L;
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
        boolean queued = job != null && job.queued;
        cell.findViewById(R.id.cacheQueued).setVisibility(queued ? View.VISIBLE : View.GONE);
        dl.setVisibility(job == null || queued ? View.GONE : View.VISIBLE);
        if (job != null && !queued) {
            dl.setIndeterminate(job.total == 0);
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
        // Count only this result. The unfiltered shelf must not reveal private books.
        int count = books.size();
        ((TextView) findViewById(R.id.bookCount)).setText(count == 0 ? ""
                : getResources().getQuantityString(R.plurals.shelf_book_count, count, count));
        findViewById(R.id.emptyShelf).setVisibility(count == 0 ? View.VISIBLE : View.GONE);
        if (count == 0) {
            boolean filtered = categories.active();
            ((TextView) findViewById(R.id.empty)).setText(filtered ? R.string.sh_filtered_empty : R.string.shelf_empty);
            ((TextView) findViewById(R.id.emptyAction)).setText(filtered ? R.string.sh_clear_filters : R.string.shelf_find_book);
            findViewById(R.id.emptyHint).setVisibility(filtered ? View.GONE : View.VISIBLE);
            findViewById(R.id.emptyImport).setVisibility(filtered ? View.GONE : View.VISIBLE);
        }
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
        Menu menu = m.getMenu();
        menuItem(menu, R.string.reading_history, R.drawable.ic_history, () -> startActivity(new Intent(this, ReadingHistoryActivity.class)));
        menuItem(menu, R.string.reader_bookmarks, R.drawable.ic_book, () -> startActivity(new Intent(this, ReaderBookmarksActivity.class)));
        menuItem(menu, R.string.cache_jobs, R.drawable.ic_download, () -> startActivity(new Intent(this, CacheJobsActivity.class)));
        android.view.SubMenu imports = menu.addSubMenu(R.string.sh_import);
        menuIcon(imports.getItem(), R.drawable.ic_add);
        importItems(imports);
        menuItem(menu, R.string.sh_import_folder, R.drawable.ic_folder,
                () -> startActivityForResult(new Intent(this, FolderActivity.class), REQ_SCAN));
        menuItem(menu, R.string.sh_scan_books, R.drawable.ic_search,
                () -> startActivityForResult(new Intent(this, BookScanActivity.class), REQ_SCAN));
        menuItem(menu, R.string.rt_stats, R.drawable.ic_chart, this::showStats);
        menuItem(menu, R.string.sh_backup, R.drawable.ic_save, this::backupMenu);
        menuItem(menu, R.string.settings, R.drawable.ic_settings, () -> startActivity(new Intent(this, SettingsActivity.class)));
        m.show();
    }

    private void menuItem(Menu menu, int label, int icon, Runnable action) {
        MenuItem item = menu.add(label);
        menuIcon(item, icon);
        item.setOnMenuItemClickListener(v -> {
            action.run();
            return true;
        });
    }

    private void menuIcon(MenuItem item, int icon) {
        Drawable image = getDrawable(icon).mutate();
        image.setTint(getColor(R.color.brand));
        if (Build.VERSION.SDK_INT >= 29) item.setIcon(image);
        else {
            // Earlier framework menus have no public switch to display the icon column.
            image.setBounds(0, 0, App.dp(24), App.dp(24));
            SpannableString title = new SpannableString("   " + item.getTitle());
            title.setSpan(new ImageSpan(image), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            item.setTitle(title);
        }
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
                .setPositiveButton(R.string.ok, (dd, w) -> {
                    DownloadService.cancel(b.id);
                    App.IO.execute(() -> {
                        Library.deleteBook(b.id);
                        App.toast(getString(R.string.removed));
                    });
                })
                .setNegativeButton(R.string.cancel, null).show());
    }

    private void moreBookActions(Book book) {
        BookActions sheet = new BookActions(this, book.title, book.local() ? 1 : 3);
        sheet.add(R.drawable.ic_search, R.string.sh_search_book, () -> BrowserActivity.search(this, book.title));
        if (!book.local()) {
            sheet.add(R.drawable.ic_tune, R.string.sh_book_interval, () -> editBookInterval(book));
            sheet.add(R.drawable.ic_delete, R.string.sh_clear_cache, () -> {
                DownloadService.cancel(book.id);
                App.IO.execute(() -> {
                    Library.clearCache(book.id);
                    App.toast(getString(R.string.cache_cleared));
                });
            });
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
        if (requestCode == REQ_SCAN) {
            if (resultCode == RESULT_OK) pickBooks();
            return;
        }
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_QR) {
            String value = data.getStringExtra(ScanActivity.EXTRA_TEXT);
            if (value != null) ShelfImport.link(this, value.trim());
            return;
        }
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
            authorizeBackup(() -> saveBackup(uri, backupWithText));
            return;
        }
        if (requestCode != REQ_EXPORT) return;
        final long id = exportBookId;
        App.IO.execute(() -> {
            try {
                Book b = Db.book(id);
                if (b == null || PrivateFolder.locked(b)) return;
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
