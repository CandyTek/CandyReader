package com.rc.novelreader.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.SearchManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.PageSwipeIndicator.Action;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.net.Http;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.reader.ReaderActivity;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.shelf.BookSheet;
import com.rc.novelreader.shelf.BrowserSlide;
import com.rc.novelreader.shelf.ShelfActivity;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.util.Urls;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The browser: tabs, start page, address bar with suggestions, page tools and site permissions around WebViews
 * that are ad-filtered and watched by the novel sniffer.
 */
public class BrowserActivity extends Activity {
    public static final String EXTRA_QUERY = "q";
    static final String EXTRA_LIBRARY_LINK = "library_link";
    private static final int REQ_FILE = 11, REQ_PERM = 12, REQ_SCAN = 13;
    static final int REQ_LIBRARY = 14;
    /** WebViews kept alive at once; older tabs are put to sleep and reload when shown. */
    private static final int MAX_LIVE = 6;

    final List<Tab> tabs = new ArrayList<>();
    private final ArrayDeque<String> closed = new ArrayDeque<>();
    private Tab cur;

    private FrameLayout webHolder, customBox;
    private WebPaging webPaging;
    private final WebSpeech webSpeech = new WebSpeech(this);
    private Tab previewTab;
    private PageElementPicker picker;
    private final com.rc.novelreader.data.Events.Listener shelfChanges = (type, id) -> {
        if (type == com.rc.novelreader.data.Events.SHELF) refreshShelfMark();
    };

    private void refreshShelfMark() {
        Tab tab = cur;
        PageResult detail = tab == null ? null : tab.sniffed;
        if (detail != null && detail.type == PageResult.Type.DETAIL) App.IO.execute(() -> tab.updateShelfMark(detail));
    }
    private View home, topBar, findBar, bottomBar, bottomLine, exitFull;
    private LinearLayout homeBox;
    private AddressField urlBox;
    private EditText findText;
    private ProgressBar progress;
    private TextView fab, blockedBadge, tabCount, findCount;
    private ImageButton btnReload, btnBack, btnForward, btnStar, btnRead, btnClear, siteIcon;
    private ListView suggestList;
    private TabSwitcher switcher;
    private PageSwipeIndicator pageSwipeIndicator;
    /** What the icon in front of the address shows now ("e:" + engine while it is the search engine's). */
    private String siteIconKey;
    private View localIncognito;

    private boolean homeDirty = true, fullscreen;
    private String starUrl;
    private boolean starOn;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private ValueCallback<Uri[]> fileCallback;
    private Runnable permGranted, permDenied;

    /** A browser with its tabs exists in this app run (the shelf then steps aside instead of closing the app). */
    private static java.lang.ref.WeakReference<BrowserActivity> live = new java.lang.ref.WeakReference<>(null);

    public static boolean alive() {
        return live.get() != null;
    }

    public static void open(Context c, String queryOrUrl) {
        Intent i = new Intent(c, BrowserActivity.class);
        if (queryOrUrl == null) i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        else i.putExtra(EXTRA_QUERY, queryOrUrl);
        c.startActivity(i);
        if (c instanceof ShelfActivity) ((ShelfActivity) c).enterBrowser(live.get());
    }

    public static void search(Context c, String words) {
        open(c, SearchEngines.queryUrl(SearchEngines.current().url, words));
    }

    // ------------------------------------------------------------------ per-site JavaScript switch

    private static Set<String> jsOffHosts;

    private static synchronized Set<String> jsOffSet() {
        if (jsOffHosts == null) {
            jsOffHosts = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
            jsOffHosts.addAll(App.prefs().getStringSet("js_off_hosts", new HashSet<String>()));
        }
        return jsOffHosts;
    }

    static boolean jsOff(String host) {
        return !host.isEmpty() && jsOffSet().contains(host);
    }

    private static void setJsOff(String host, boolean off) {
        if (off) jsOffSet().add(host);
        else jsOffSet().remove(host);
        App.prefs().edit().putStringSet("js_off_hosts", new HashSet<>(jsOffSet())).apply();
    }

    void toggleSiteJs(Tab t, String url) {
        if (t != cur || !url.equals(t.address())) return;
        String host = Urls.host(url);
        setJsOff(host, !jsOff(host));
        for (Tab other : tabs) if (Urls.host(other.address()).equals(host)) other.applySettings();
        App.toast(getString(jsOff(host) ? R.string.js_site_off : R.string.js_site_on));
        t.reload();
    }

    boolean offerScript(String address) {
        if (!UserScripts.matches("*", address) || !Urls.path(address).toLowerCase(java.util.Locale.ROOT).endsWith(".user.js"))
            return false;
        new AlertDialog.Builder(this).setTitle(R.string.js_install).setMessage(address)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.err_open_web, (d,w) -> { cur.load(address); refreshUi(); })
                .setPositiveButton(R.string.js_review, (d,w) -> startActivity(new Intent(this,
                        com.rc.novelreader.settings.ScriptsActivity.class).putExtra("install", address))).show();
        return true;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browser);
        webHolder = findViewById(R.id.webHolder);
        webPaging = new WebPaging(this, (FrameLayout) webHolder.getParent());
        customBox = findViewById(R.id.customBox);
        home = findViewById(R.id.home);
        homeBox = findViewById(R.id.homeBox);
        topBar = findViewById(R.id.topBar);
        findBar = findViewById(R.id.findBar);
        bottomBar = findViewById(R.id.bottomBar);
        bottomLine = findViewById(R.id.bottomLine);
        exitFull = findViewById(R.id.exitFull);
        urlBox = findViewById(R.id.url);
        urlBox.dismiss = this::blurUrl;
        findText = findViewById(R.id.findText);
        findCount = findViewById(R.id.findCount);
        progress = findViewById(R.id.progress);
        fab = findViewById(R.id.fab);
        blockedBadge = findViewById(R.id.blocked);
        tabCount = findViewById(R.id.tabCount);
        btnReload = findViewById(R.id.btnReload);
        btnBack = findViewById(R.id.btnBack);
        btnForward = findViewById(R.id.btnForward);
        btnStar = findViewById(R.id.btnStar);
        btnRead = findViewById(R.id.btnRead);
        btnClear = findViewById(R.id.btnClear);
        switcher = new TabSwitcher(this, (ViewGroup) customBox.getParent(), (View) topBar.getParent(), (View) webHolder.getParent());
        pageSwipeIndicator = findViewById(R.id.pageSwipeIndicator);
        siteIcon = findViewById(R.id.siteIcon);
        localIncognito = findViewById(R.id.localIncognito);
        suggestList = findViewById(R.id.suggest);
        View searchPanel = findViewById(R.id.searchPanel);
        searchPanel.setOnClickListener(v -> dismissSearch());
        suggestList.setAdapter(suggestAdapter);
        suggestList.setOnItemClickListener((p, v, pos, id) -> pickSuggestion(suggestions.get(pos)));
        suggestList.setOnItemLongClickListener((p, v, pos, id) -> {
            String[] result = suggestions.get(pos);
            boolean page = result[0].equals("b") || result[0].equals("h");
            String name = page && !TextUtils.isEmpty(result[1]) ? result[1] : result[2];
            String url = page ? result[2] : resolve(result[2]);
            if (url != null) {
                LinkMenu menu = linkActions(cur, url, name, () -> {
                    focusUrl();
                    urlBox.setText(name);
                    urlBox.setSelection(urlBox.length());
                });
                menu.show(name);
            }
            return true;
        });

        App.numpadEnter(urlBox);
        App.numpadEnter(findText);
        urlBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                go(urlBox.getText().toString());
                return true;
            }
            return false;
        });
        urlBox.setOnFocusChangeListener((v, has) -> {
            btnClear.setVisibility(has ? View.VISIBLE : View.GONE);
            if (has) {
                String u = cur.address();
                urlBox.setText(u);
                urlBox.selectAll();
                searchPanel.setVisibility(View.VISIBLE);
                updateSuggestions();
            } else {
                suggestSeq++;
                searchPanel.setVisibility(View.GONE);
            }
            refreshUi();
        });
        urlBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (urlBox.hasFocus()) updateSuggestions();
            }
        });
        btnClear.setOnClickListener(v -> urlBox.setText(""));
        btnStar.setOnClickListener(v -> toggleBookmark());
        siteIcon.setOnClickListener(v -> {
            // while it is the search engine's icon, it opens the list of engines
            if (urlBox.hasFocus() || (cur.isHome() && !cur.incognito)) {
                SearchEngines.pick(this, siteIcon, () -> {
                    siteIconKey = null;
                    homeDirty = true;
                    refreshUi();
                    if (urlBox.hasFocus()) updateSuggestions();
                });
            } else if (cur.isHome()) focusUrl();
            else showPageInfo();
        });
        // always there on a page: a novel that was found opens, anything else is looked at now
        btnRead.setOnClickListener(v -> {
            if (cur.sniffed != null) readDetected();
            else if (cur.web != null) {
                App.toast(getString(R.string.sniffing));
                cur.sniffThenRead();
            }
        });
        btnReload.setOnClickListener(v -> {
            if (urlBox.hasFocus()) {
                go(urlBox.getText().toString());
                return;
            }
            if (cur.isHome() && !cur.busy()) {
                scan();
                return;
            }
            if (cur.web == null && !cur.deferred) return;
            if (cur.busy()) cur.stop();
            else cur.reload();
        });
        btnRead.setOnLongClickListener(v -> {
            cur.hideReadButton = true;
            refreshUi();
            return true;
        });
        btnBack.setOnClickListener(v -> goBack());
        btnForward.setOnClickListener(v -> goForward());
        findViewById(R.id.btnShelf).setOnClickListener(v -> toShelf());
        findViewById(R.id.btnHome).setOnClickListener(v -> { if (!dismissSearch()) goHome(); });
        findViewById(R.id.btnTabs).setOnClickListener(v -> showTabs());
        findViewById(R.id.btnMenu).setOnClickListener(v -> showMenu());
        // what a long press does is the user's choice per button (settings); "none" leaves it a plain tap
        View[] held = {btnBack, btnForward, findViewById(R.id.btnHome), findViewById(R.id.btnTabs), findViewById(R.id.btnMenu), btnReload};
        final String[] names = {"back", "forward", "home", "tabs", "menu", "reload"};
        for (int i = 0; i < held.length; i++) {
            final String name = names[i];
            held[i].setOnLongClickListener(v -> runAction(BarActions.of(name)));
        }
        fab.setOnClickListener(v -> readDetected());
        fab.setOnLongClickListener(v -> {
            cur.hideDiscovery = true;
            refreshUi();
            return true;
        });
        exitFull.setOnClickListener(v -> setFullscreen(false));
        setupFind();

        // "browser_front" still set: the last process died with the browser on screen (see saveTabsSoon), which
        // is the same loss as the system recreating it, so the tabs come back the same way
        Intent incoming = getIntent();
        boolean hasDestination = incoming.getData() != null || incoming.hasExtra(EXTRA_QUERY)
                || Intent.ACTION_SEND.equals(incoming.getAction()) || Intent.ACTION_WEB_SEARCH.equals(incoming.getAction());
        restoreTabs(!hasDestination && (savedInstanceState != null || App.prefs().getBoolean("restore_tabs", false)
                || App.prefs().getBoolean("browser_front", false)));
        live = new java.lang.ref.WeakReference<>(this);
        handleIntent(getIntent());
        com.rc.novelreader.reader.ReaderActivity.resumeAfterKill(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        Uri document = i.getData();
        boolean local = Intent.ACTION_VIEW.equals(i.getAction()) && document != null && "content".equals(document.getScheme());
        String documentType = i.getType();
        boolean libraryLink = i.getBooleanExtra(EXTRA_LIBRARY_LINK, false);
        i.removeExtra(EXTRA_LIBRARY_LINK);
        String q = i.getStringExtra(EXTRA_QUERY);
        if (q == null && i.getData() != null) q = i.getData().toString();
        if (q == null && Intent.ACTION_SEND.equals(i.getAction())) q = firstUrlOrText(i.getStringExtra(Intent.EXTRA_TEXT));
        if (q == null && Intent.ACTION_WEB_SEARCH.equals(i.getAction())) q = i.getStringExtra(SearchManager.QUERY);
        // an intent is delivered again when the activity is recreated: act on it once
        i.removeExtra(EXTRA_QUERY);
        i.setData(null);
        i.setAction(null);
        if (local) {
            boolean readable = (i.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0 && canReadDocument(document);
            if (readable && documentType == null) {
                try {
                    documentType = getContentResolver().getType(document);
                } catch (SecurityException ignored) {
                }
            }
            if (readable && ("text/javascript".equalsIgnoreCase(documentType)
                    || "application/javascript".equalsIgnoreCase(documentType))) {
                if (cur == null) openTab(null, null, false, false);
                startActivity(new Intent(this, com.rc.novelreader.settings.ScriptsActivity.class)
                        .setData(document).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } else if (readable && "text/html".equalsIgnoreCase(documentType)) {
                Tab t = cur != null && cur.isHome() ? cur : openTab(null, cur, cur != null && cur.incognito, false);
                t.allowDocument(document);
                t.load(document.toString());
                refreshUi();
            } else {
                if (cur == null) openTab(null, null, false, false);
                App.toast(getString(R.string.local_page_denied));
            }
            return;
        }
        String u = q == null ? null : resolve(q);
        if (u != null) {
            if (u.startsWith("http") && Urls.path(u).toLowerCase(java.util.Locale.ROOT).endsWith(".user.js")) {
                if (cur == null) openTab(null, null, false, false);
                if (offerScript(u)) return;
            }
            if (libraryLink && openLinkInNewTab(cur, u) != null) return;
            // coming back from the reader to the page it was opened from: no second tab for the same address
            String key = Urls.tabKey(u);
            for (Tab t : tabs) {
                if (!t.incognito && !t.address().isEmpty() && Urls.tabKey(t.address()).equals(key)) {
                    if (t != cur) switchTo(t);
                    return;
                }
            }
            if (cur != null && cur.isHome()) {
                cur.load(u);
                refreshUi();
            } else openTab(u, null, false, false);
        } else if (cur == null) {
            // the tabs of last time wait in the tab list; none of them is loaded for having been open
            openTab(null, null, false, false);
        }
    }

    private static String firstUrlOrText(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("https?://\\S+").matcher(text);
        return m.find() ? m.group() : text;
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(networkChanged, new android.content.IntentFilter(android.net.ConnectivityManager.CONNECTIVITY_ACTION));
        browserResumed = true;
        schedulePageColor();
        com.rc.novelreader.data.Events.add(shelfChanges);
        refreshShelfMark();
        App.prefs().edit().putBoolean("browser_front", true).apply();
        AdBlocker.reload();
        if (App.prefs().getBoolean("adblock", true)) AdFilterLists.start();
        if (tabsCleared) closeAllTabs();
        for (Tab t : tabs) {
            t.applySettings();
            t.injectFilters();
        }
        if (cur != null && cur.web != null) {
            cur.web.onResume();
            cur.web.resumeTimers();
        }
        homeDirty = true;
        starUrl = null;
        siteIconKey = null;
        if (cur != null) refreshUi();
        if (cur != null && urlBox.hasFocus()) updateSuggestions();
    }

    @Override
    protected void onPause() {
        browserResumed = false;
        browserEntry.finish();
        copyingShelfCard = null;
        webSpeech.stop();
        App.MAIN.removeCallbacks(pageColorCheck);
        unregisterReceiver(networkChanged);
        com.rc.novelreader.data.Events.remove(shelfChanges);
        cancelSwipes();
        snapshot();
        if (cur != null && cur.web != null) cur.web.onPause();
        if (customView != null) hideCustomView();
        saveTabs();
        App.prefs().edit().remove("browser_front").apply();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override protected void onStop() {
        // The shelf normally takes the frame before its first draw. Drop it if the launch was interrupted.
        shelfCard = null;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (live.get() == this) live.clear();
        for (Tab t : tabs) t.destroyWeb();
        if (isFinishing() && App.prefs().getBoolean("clear_on_exit", false)) {
            clearData(this, new boolean[]{true, true, true, true, true});
        }
        super.onDestroy();
    }

    Tab current() {
        return cur;
    }

    // ------------------------------------------------------------------ tabs

    private boolean canReadDocument(Uri document) {
        return checkUriPermission(document, android.os.Process.myPid(), android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    Tab openTab(String url, Tab parent, boolean incognito, boolean background) {
        Tab t = new Tab(this, incognito);
        if (parent != null) t.desktopOverride = parent.desktopOverride;
        if (url != null && url.startsWith("content:")) {
            Uri doc = Uri.parse(Urls.stripFragment(url));
            if (canReadDocument(doc)) t.allowDocument(doc);
            else {
                App.toast(getString(R.string.local_page_denied));
                url = null;
            }
        }
        t.parent = parent;
        t.pendingUrl = url;
        int at = parent == null ? -1 : tabs.indexOf(parent);
        if (at >= 0) tabs.add(at + 1, t);
        else tabs.add(t);
        if (background && cur != null) {
            tabCount.setText(String.valueOf(tabs.size()));
            App.toast(getString(R.string.opened_in_background));
        } else switchTo(t);
        return t;
    }

    /** Keeps a small picture of what the tab in front shows, for the tab views. */
    void snapshot() {
        if (cur == null || customView != null) return;
        TabThumbs.capture(cur, cur.isHome() ? home : cur.web);
    }

    private long visitOrder;

    void switchTo(Tab t) {
        if (cur != t) cancelPageSwipe();
        if (cur != null && cur != t) snapshot();
        if (cur != null && cur != t && cur.web != null) cur.web.onPause();
        closeFind();
        cur = t;
        if (!t.isHome()) t.activate();
        t.lastActive = ++visitOrder;
        schedulePageColor();
        if (t.web != null) t.web.onResume();
        if (urlBox.hasFocus()) blurUrl();
        starUrl = null;
        refreshUi();
        // which tab is in front is part of what is restored
        saveTabsSoon();
    }

    // A deferred tab first creates its WebView on refresh, after switchTo has finished.
    void trimWebViews() {
        while (true) {
            Tab oldest = null;
            int live = 0;
            for (Tab x : tabs) {
                if (x.web == null) continue;
                live++;
                if (x != cur && (oldest == null || x.lastActive < oldest.lastActive)) oldest = x;
            }
            if (live <= MAX_LIVE || oldest == null) break;
            oldest.sleep();
        }
    }

    // ------------------------------------------------------------------ swiping between tabs
    //
    // Along the address bar: the page becomes a card in a row of tab pictures that follows the finger (see
    // TabSwitcher, after the recent-apps view of Android); down opens the tab grid. On the tab button the same
    // row moves faster, so a short swipe crosses many tabs. The tab is only switched to when the finger lifts:
    // a sleeping tab reloads when it is shown, and the tabs passed on the way were not asked for.

    private static final int SWIPE_BAR = 1, SWIPE_BUTTON = 2, SWIPE_PAGE = 3, SWIPE_EAT = -1;
    private int swipeZone;
    private boolean swiping;
    private float swipeX, swipeY;
    private Tab swipeTab;
    private int swipeDocument;
    private float pageSwipeY;
    private Action edgeAction, pageAction;
    private boolean refreshCandidate;

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        float x = e.getRawX(), y = e.getRawY();
        if (action == MotionEvent.ACTION_DOWN) {
            swiping = false;
            clearPageSwipe();
            pageSwipeIndicator.reset();
            swipeX = x;
            swipeY = y;
            swipeZone = cur == null || customView != null || urlBox.hasFocus() || switcher.gridShown() || switcher.swiping() ? 0
                    : inside(topBar, x, y) ? SWIPE_BAR : inside(findViewById(R.id.btnTabs), x, y) ? SWIPE_BUTTON : 0;
            if (swipeZone == 0) watchPageSwipe(x, y);
            return super.dispatchTouchEvent(e);
        }
        if (swipeZone == 0) return super.dispatchTouchEvent(e);
        boolean end = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (swipeZone == SWIPE_EAT) {
            if (end) swipeZone = 0;
            return true;
        }
        float dx = x - swipeX, dy = y - swipeY;
        if (swipeZone == SWIPE_PAGE) return dispatchPageSwipe(e, dx, dy);
        if (!swiping) {
            if (end) swipeZone = 0;
            if (action != MotionEvent.ACTION_MOVE) return super.dispatchTouchEvent(e);
            int slop = ViewConfiguration.get(this).getScaledTouchSlop();
            boolean across = Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f;
            boolean down = swipeZone == SWIPE_BAR && dy > slop * 2 && dy > Math.abs(dx) * 1.5f;
            if (!across && !down) return super.dispatchTouchEvent(e);
            // from here the gesture is ours: the button or the field under the finger must not act on it
            cancelTouchTarget(e);
            if (down) {
                swipeZone = SWIPE_EAT;
                showTabs();
                return true;
            }
            swiping = true;
            switcher.swipeBegin(tabs.indexOf(cur));
        }
        if (!end) {
            switcher.swipeMove(dx, swipeZone == SWIPE_BUTTON, x);
            return true;
        }
        swipeZone = 0;
        swiping = false;
        switcher.swipeEnd(action == MotionEvent.ACTION_CANCEL);
        return true;
    }

    private void cancelSwipes() {
        if (swiping) switcher.swipeEnd(true);
        cancelPageSwipe();
        pageSwipeIndicator.reset();
        swiping = false;
        swipeZone = 0;
    }

    private void cancelTouchTarget(MotionEvent e) {
        MotionEvent cancel = MotionEvent.obtain(e);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    // ------------------------------------------------------------------ swiping on a web page

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_U && event.isCtrlPressed() && event.isShiftPressed() && canSwipePage()) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) webSpeech.toggle(cur);
            return true;
        }
        if ((key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN)
                && !webSpeech.active() && canSwipePage() && findBar.getVisibility() != View.VISIBLE
                && App.prefs().getBoolean("web_volume_turn", false)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN)
                WebPaging.turn(cur, key == KeyEvent.KEYCODE_VOLUME_UP ? -1 : 1);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean canSwipePage() {
        return cur != null && cur.web != null && !cur.isHome() && picker == null && customView == null
                && !urlBox.hasFocus() && !switcher.gridShown() && !switcher.swiping();
    }

    private void watchPageSwipe(float x, float y) {
        if (!canSwipePage() || !inside(cur.web, x, y) || inside(fab, x, y) || inside(exitFull, x, y)
                || inside(webPaging.controls, x, y)) return;
        android.content.SharedPreferences prefs = App.prefs();
        refreshCandidate = prefs.getBoolean("pull_refresh", false) && !cur.web.canScrollVertically(-1);
        boolean edges = prefs.getBoolean("edge_back", false);
        if (!edges && !refreshCandidate) return;

        int[] at = new int[2];
        webHolder.getLocationOnScreen(at);
        float localX = x - at[0];
        pageSwipeY = y - at[1];
        if (edges) edgeAction = pageEdgeAt(localX, at);
        if (edgeAction == null && !refreshCandidate) return;

        swipeTab = cur;
        swipeDocument = cur.pageSeq;
        swipeZone = SWIPE_PAGE;
    }

    private Action pageEdgeAt(float x, int[] at) {
        int left = App.dp(28), right = left;
        int width = webHolder.getWidth();
        if (Build.VERSION.SDK_INT >= 29) {
            WindowInsets insets = webHolder.getRootWindowInsets();
            if (insets != null) {
                // Keep a full-width start band just inside the area used by Android's back gesture.
                Insets system = Build.VERSION.SDK_INT >= 30 ? insets.getInsets(WindowInsets.Type.systemGestures())
                        : insets.getSystemGestureInsets();
                webHolder.getLocationInWindow(at);
                left += Math.max(0, system.left - at[0]);
                right += Math.max(0, system.right - (getWindow().getDecorView().getWidth() - at[0] - width));
            }
        }
        if (x < left) return Action.BACK;
        if (x >= width - right && cur.web.canGoForward()) return Action.FORWARD;
        return null;
    }

    private boolean dispatchPageSwipe(MotionEvent e, float dx, float dy) {
        int event = e.getActionMasked();
        boolean up = event == MotionEvent.ACTION_UP;
        boolean cancelled = event == MotionEvent.ACTION_CANCEL;
        if (cancelled || e.getPointerCount() > 1 || !canSwipePage() || cur != swipeTab || cur.pageSeq != swipeDocument) {
            boolean captured = pageAction != null;
            cancelPageSwipe();
            if (up || cancelled) swipeZone = 0;
            return captured || super.dispatchTouchEvent(e);
        }

        if (pageAction == null) {
            if (event == MotionEvent.ACTION_MOVE) {
                pageAction = findPageSwipe(dx, dy);
                if (pageAction != null) cancelTouchTarget(e);
            } else if (up) {
                clearPageSwipe();
                swipeZone = 0;
            }
            if (pageAction == null) return super.dispatchTouchEvent(e);
        }

        if (event == MotionEvent.ACTION_MOVE || up) {
            float progress = pageAction.distance(dx, dy) / App.dp(pageAction.thresholdDp);
            pageSwipeIndicator.track(pageAction, pageSwipeY, progress);
            if (up) {
                Action action = pageAction;
                boolean commit = progress >= 1f && (action != Action.FORWARD || cur.web.canGoForward());
                clearPageSwipe();
                swipeZone = 0;
                pageSwipeIndicator.settle(commit);
                if (commit) {
                    switch (action) {
                        case BACK: goBack(); break;
                        case FORWARD: goForward(); break;
                        case REFRESH: cur.reload(); break;
                    }
                }
            }
        }
        return true;
    }

    private Action findPageSwipe(float dx, float dy) {
        float horizontal = Math.abs(dx), vertical = Math.abs(dy);
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        if (horizontal > slop && horizontal > vertical * 1.5f) {
            if (edgeAction != null && edgeAction.distance(dx, dy) > 0) return edgeAction;
        } else if (vertical > slop && vertical > horizontal * 1.5f) {
            if (dy > 0 && refreshCandidate && !cur.web.canScrollVertically(-1)) return Action.REFRESH;
        } else if (Math.max(horizontal, vertical) <= slop * 3) {
            return null;
        }
        // Once the page has kept a scroll, a later change of direction must not take it over.
        clearPageSwipe();
        swipeZone = 0;
        return null;
    }

    private void clearPageSwipe() {
        swipeTab = null;
        pageAction = edgeAction = null;
        refreshCandidate = false;
    }

    private void cancelPageSwipe() {
        if (swipeZone != SWIPE_PAGE) return;
        swipeZone = pageAction == null ? 0 : SWIPE_EAT;
        clearPageSwipe();
        pageSwipeIndicator.settle(false);
    }

    private static boolean inside(View v, float rawX, float rawY) {
        if (v == null || !v.isShown()) return false;
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return rawX >= at[0] && rawX < at[0] + v.getWidth() && rawY >= at[1] && rawY < at[1] + v.getHeight();
    }

    void closeTab(Tab t) {
        closeTab(t, t.parent);
    }

    private void closeTab(Tab t, Tab next) {
        int idx = tabs.indexOf(t);
        if (idx < 0) return;
        if (!t.incognito && !t.address().isEmpty() && !t.address().startsWith("view-source:")) {
            closed.push(t.address());
            if (closed.size() > 20) closed.removeLast();
        }
        t.destroyWeb();
        t.thumb = null;
        TabThumbs.delete(t.id);
        tabs.remove(idx);
        for (Tab x : tabs) {
            if (x.parent == t) x.parent = null;
        }
        saveTabsSoon();
        if (t != cur) {
            tabCount.setText(String.valueOf(tabs.size()));
            return;
        }
        cur = null;
        if (tabs.isEmpty()) openTab(null, null, false, false);
        else switchTo(next != null && tabs.contains(next) ? next : tabs.get(Math.min(idx, tabs.size() - 1)));
    }

    void onIconChanged() {
        homeDirty = true;
        siteIconKey = null;
        if (!isDestroyed() && cur != null && (cur.isHome() || urlBox.hasFocus())) refreshUi();
    }

    void onTabChanged(Tab t) {
        if (t == cur && !isDestroyed()) {
            if (swipeTab == t && t.pageSeq != swipeDocument) cancelPageSwipe();
            refreshUi();
        }
        saveTabsSoon();
    }

    private boolean savePending;

    /**
     * A process killed in the foreground never reaches onPause (the system does that to every app using
     * WebView when it updates WebView), so the tab list is also written a moment after it changes.
     */
    private void saveTabsSoon() {
        if (savePending) return;
        savePending = true;
        App.MAIN.postDelayed(() -> {
            savePending = false;
            // A finishing window can outlive the next launch. Its final save already ran in onPause.
            if (!isFinishing() && !isDestroyed() && live.get() == this && !tabsCleared) saveTabs();
        }, 3000);
    }

    void onTabCrashed(Tab t) {
        if (isDestroyed() || !tabs.contains(t)) return;
        t.sleep();
        if (t == cur) {
            App.toast(getString(R.string.tab_crashed));
            switchTo(t);
        }
    }

    private void saveTabs() {
        try {
            JSONArray arr = new JSONArray();
            int current = -1;
            for (Tab t : tabs) {
                String u = t.address();
                if (t.incognito || u.isEmpty() || !u.startsWith("http")) continue;
                if (t == cur) current = arr.length();
                arr.put(new JSONObject().put("u", u).put("t", t.title).put("id", t.id).put("visit", t.lastActive).put("desktop", t.desktopOverride));
            }
            App.prefs().edit().putString("tabs_json", arr.toString()).putInt("tabs_current", current).apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * The tabs of last time always come back, but only as entries of the tab views (with the picture kept of
     * each): a tab is loaded when it is picked, as in Chrome, so starting the browser asks no site for
     * anything.
     * @param load also show the tab that was in front, which loads it (the switch "restore_tabs", or the
     *             browser was taken away while in use)
     */
    private void restoreTabs(boolean load) {
        Set<Long> ids = new HashSet<>();
        try {
            JSONArray arr = new JSONArray(App.prefs().getString("tabs_json", "[]"));
            int current = App.prefs().getInt("tabs_current", -1);
            Tab show = null;
            boolean restore = App.prefs().getBoolean("restore_tabs", false);
            boolean defer = restore && App.prefs().getBoolean("restore_deferred", false);
            boolean cache = restore && App.prefs().getBoolean("restore_cache", false);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Tab t = new Tab(this, false);
                t.pendingUrl = o.getString("u");
                t.deferred = defer;
                t.restoreFromCache = cache;
                t.title = o.optString("t");
                if (o.has("desktop")) t.desktopOverride = o.getBoolean("desktop");
                t.id = o.optLong("id", t.id);
                t.lastActive = o.optLong("visit", i == current ? 1 : 0);
                visitOrder = Math.max(visitOrder, t.lastActive);
                ids.add(t.id);
                tabs.add(t);
                if (i == current) show = t;
            }
            if (load && show != null) switchTo(show);
        } catch (Exception ignored) {
        }
        TabThumbs.prune(ids);
    }

    // ------------------------------------------------------------------ navigation

    /** Turns what the user typed into an address: a URL, a saved page, or a search. */
    private String resolve(String input) {
        input = input.trim();
        if (input.startsWith("view-source:")) input = input.substring(12);
        if (input.isEmpty()) return null;
        if (Tab.isOfflinePage(input)) return input;
        String url = Urls.fromInput(input);
        if (url != null) return url;
        return SearchEngines.queryUrl(SearchEngines.current().url, input);
    }

    private void go(String input) {
        String url = resolve(input);
        if (url == null) return;
        blurUrl();
        if (offerScript(url)) return;
        cur.load(url);
        refreshUi();
        cur.web.requestFocus();
    }

    Tab openLinkInNewTab(Tab parent, String url) {
        if (parent == null || parent != cur || !Tab.linksInNewTabs()
                || !(url.startsWith("https://") || url.startsWith("http://"))) return null;
        return openTab(url, parent, parent.incognito, false);
    }

    private void followLink(String url) {
        if (openLinkInNewTab(cur, url) == null) go(url);
    }

    private void goBack() {
        if (dismissSearch()) return;
        if (cur.web != null && cur.web.canGoBack()) {
            cur.web.goBack();
        } else if (!cur.isHome()) {
            cur.rememberForward();
            goHome();
        } else if (tabs.size() > 1) {
            Tab previous = null;
            for (Tab t : tabs) {
                if (t != cur && (previous == null || t.lastActive > previous.lastActive)) previous = t;
            }
            closeTab(cur, previous);
        } else if (App.prefs().getBoolean("last_tab_to_shelf", false)) {
            toShelf();
        }
    }

    private void goForward() {
        if (cur.isHome() && cur.canGoForward()) {
            cur.forwardFromHome();
            refreshUi();
        } else if (cur.web != null && cur.web.canGoForward()) cur.web.goForward();
    }

    private void goHome() {
        cancelPageSwipe();
        closeFind();
        cur.destroyWeb();
        cur.url = "";
        cur.title = "";
        cur.pendingUrl = null;
        cur.restoreFromCache = cur.deferred = false;
        cur.pageHost = "";
        cur.blocked = 0;
        homeDirty = true;
        refreshUi();
    }

    private final BrowserSlide browserEntry = new BrowserSlide();
    private Bitmap copyingShelfCard, shelfCard;

    public boolean slideFromShelf(Drawable shelf, long duration) {
        ViewGroup content = findViewById(android.R.id.content);
        View card = content.getChildAt(0);
        if (card == null || card.getWidth() == 0) return false;
        browserEntry.finish();
        Drawable original = getWindow().getDecorView().getBackground();
        getWindow().setBackgroundDrawable(shelf);
        browserEntry.start(card, shelf, true, duration,
                () -> getWindow().setBackgroundDrawable(original));
        return true;
    }

    private void toShelf() {
        if (copyingShelfCard != null || shelfCard != null) return;
        browserEntry.finish();
        if (BrowserSlide.duration(this) == 0) {
            openShelf(null, false);
            return;
        }
        View content = findViewById(android.R.id.content);
        int width = content.getWidth(), height = content.getHeight();
        if (Build.VERSION.SDK_INT >= 26 && width > 0 && height > 0 && content.isAttachedToWindow()) {
            // Capture the composited WebView and chrome together. Never put the frame in an Intent or on disk.
            int[] xy = new int[2];
            content.getLocationInWindow(xy);
            Rect bounds = new Rect(xy[0], xy[1], xy[0] + width, xy[1] + height);
            float scale = Math.min(1f, 2560f / Math.max(width, height));
            try {
                Bitmap frame = Bitmap.createBitmap(Math.round(width * scale), Math.round(height * scale), Bitmap.Config.ARGB_8888);
                copyingShelfCard = frame;
                PixelCopy.request(getWindow(), bounds, frame, result -> {
                    if (copyingShelfCard != frame) return;
                    copyingShelfCard = null;
                    if (!isFinishing() && !isDestroyed() && browserResumed) {
                        openShelf(result == PixelCopy.SUCCESS && content.getWidth() == width
                                && content.getHeight() == height ? frame : null, true);
                    }
                }, App.MAIN);
                return;
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                copyingShelfCard = null;
            }
        }
        openShelf(null, true);
    }

    private void openShelf(Bitmap frame, boolean animate) {
        // Reorder instead of clearing the stack so that the browser and all tab histories survive.
        shelfCard = frame;
        Intent shelf = new Intent(this, ShelfActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        boolean windowAnimation = animate && frame == null;
        if (!windowAnimation) shelf.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(shelf);
        if (windowAnimation) overridePendingTransition(R.anim.shelf_reveal, R.anim.exit_right);
        else overridePendingTransition(0, 0);
    }

    public static Bitmap takeShelfCard() {
        BrowserActivity browser = live.get();
        if (browser == null) return null;
        Bitmap frame = browser.shelfCard;
        browser.shelfCard = null;
        return frame;
    }

    /** Carries out one of the {@link BarActions}. @return false for "none", so the press ends as a tap */
    private boolean runAction(String id) {
        if (cur == null || BarActions.NONE.equals(id)) return false;
        if (urlBox.hasFocus()) blurUrl();
        final boolean page = cur.url.startsWith("http");
        final android.content.SharedPreferences p = App.prefs();
        if (id.startsWith("script:")) {
            UserScripts.Script script = UserScripts.find(id.substring(7));
            if (script != null) ScriptPanel.quick(this, cur, script, cur.address(), cur.pageSeq, -1);
            return true;
        }
        switch (id) {
            case "scripts":
                ScriptPanel.show(this, cur);
                break;
            case "close_tab":
                closeTab(cur);
                break;
            case "new_tab":
                openTab(null, null, false, false);
                break;
            case "incognito_tab":
                openTab(null, null, true, false);
                break;
            case "reopen_closed":
                if (!closed.isEmpty()) openTab(closed.pop(), null, false, false);
                else App.toast(getString(R.string.none));
                break;
            case "tab_list":
                showTabs();
                break;
            case "back":
                goBack();
                break;
            case "forward":
                goForward();
                break;
            case "back_list":
                showBackForwardList();
                break;
            case "home":
                goHome();
                break;
            case "reload":
                if (cur.web != null) cur.reload();
                break;
            case "page_top":
                if (cur.web != null) cur.web.pageUp(true);
                break;
            case "page_bottom":
                if (cur.web != null) cur.web.pageDown(true);
                break;
            case "history":
                LibraryActivity.open(this, 1);
                break;
            case "bookmarks":
                LibraryActivity.open(this, 0);
                break;
            case "downloads":
                LibraryActivity.open(this, 2);
                break;
            case "offline_pages":
                LibraryActivity.open(this, 3);
                break;
            case "bookmark":
                toggleBookmark();
                break;
            case "find":
                if (!cur.isHome() && cur.web != null) openFind();
                break;
            case "share":
                if (page) share(cur.url, cur.title);
                break;
            case "copy_link":
                if (page) copy(cur.url);
                break;
            case "fullscreen":
                setFullscreen(!fullscreen);
                break;
            case "desktop":
                cur.toggleUserAgent();
                break;
            case "night":
                p.edit().putBoolean("web_night", !p.getBoolean("web_night", false)).apply();
                for (Tab t : tabs) t.applyNight();
                break;
            case "no_images":
                pickImageMode();
                break;
            case "settings":
                startActivity(new Intent(this, SettingsActivity.class));
                break;
            case "clear_data":
                clearDataDialog(this, this::closeAllTabs);
                break;
            case "exit":
                finish();
                break;
            case "shelf":
                toShelf();
                break;
            case "reading_mode":
                if (cur.sniffed != null) readDetected();
                else App.toast(getString(R.string.act_no_novel));
                break;
            case "detect_novel":
                if (page) {
                    App.toast(getString(R.string.sniffing));
                    cur.sniffThenRead();
                }
                break;
            case "continue_reading":
                if (!ReaderActivity.continueLast(this)) App.toast(getString(R.string.act_nothing_to_read));
                break;
            case "scan_qr":
                scan();
                break;
            default:
                return false;
        }
        if (cur != null) refreshUi();
        return true;
    }

    private boolean showBackForwardList() {
        if (cur.web == null) return true;
        final WebBackForwardList list = cur.web.copyBackForwardList();
        if (list.getSize() < 2) return true;
        final int now = list.getCurrentIndex();
        CharSequence[] items = new CharSequence[list.getSize()];
        for (int i = 0; i < items.length; i++) {
            android.webkit.WebHistoryItem it = list.getItemAtIndex(items.length - 1 - i);
            String t = it.getTitle();
            items[i] = (items.length - 1 - i == now ? "● " : "    ") + (t == null || t.isEmpty() ? it.getUrl() : t);
        }
        new AlertDialog.Builder(this).setItems(items, (d, w) -> {
            int steps = (items.length - 1 - w) - now;
            if (steps != 0 && cur.web != null) cur.web.goBackOrForward(steps);
        }).show();
        return true;
    }

    // ------------------------------------------------------------------ chrome state

    private void attach() {
        if (cur.deferred) {
            if (previewTab != cur) {
                Tab tab = cur;
                previewTab = tab;
                webHolder.removeAllViews();
                View preview = getLayoutInflater().inflate(R.layout.restored_tab, webHolder, false);
                webHolder.addView(preview);
                ImageView picture = preview.findViewById(R.id.restoredPreview);
                preview.findViewById(R.id.loadRestored).setOnClickListener(v -> tab.reload());
                if (tab.thumb != null) picture.setImageBitmap(tab.thumb);
                else if (!tab.incognito) App.IO.execute(() -> {
                    android.graphics.Bitmap saved = TabThumbs.load(tab.id);
                    App.MAIN.post(() -> {
                        if (!isDestroyed() && preview.getParent() == webHolder)
                            picture.setImageBitmap(saved);
                    });
                });
            }
            return;
        }
        previewTab = null;
        if (cur.web == null) {
            if (webHolder.getChildCount() > 0) webHolder.removeAllViews();
        } else if (cur.web.getParent() != webHolder) {
            webHolder.removeAllViews();
            if (cur.web.getParent() != null) ((ViewGroup) cur.web.getParent()).removeView(cur.web);
            webHolder.addView(cur.web);
        }
    }

    private void updatePageButtons() {
        webPaging.show(cur != null && cur.web != null && !cur.isHome() && !urlBox.hasFocus() && picker == null);
    }

    private void refreshUi() {
        if (cur == null) return;
        webSpeech.checkDocument(cur);
        if (picker != null && !picker.valid()) picker.close(false);
        updatePageButtons();
        attach();
        updateChromeColor();
        boolean isHome = cur.isHome();
        home.setVisibility(isHome ? View.VISIBLE : View.GONE);
        webHolder.setVisibility(isHome ? View.INVISIBLE : View.VISIBLE);
        if (isHome && homeDirty) buildHome();
        if (BuildConfig.DEBUG) refreshTestBadge();

        boolean editing = urlBox.hasFocus();
        if (!editing) {
            String shown = displayUrl();
            if (!shown.contentEquals(urlBox.getText())) urlBox.setText(shown);
        }
        progress.setVisibility(cur.busy() && !fullscreen ? View.VISIBLE : View.INVISIBLE);
        progress.setProgress(cur.progress);
        btnReload.setImageResource(editing ? R.drawable.ic_search : cur.busy() ? R.drawable.ic_close
                : isHome ? R.drawable.ic_qr : R.drawable.ic_refresh);
        btnReload.setContentDescription(getString(editing ? R.string.search : cur.busy() ? R.string.stop
                : isHome ? R.string.scan_qr : R.string.refresh));
        btnForward.setAlpha(cur.canGoForward() ? 1f : 0.3f);
        tabCount.setText(String.valueOf(tabs.size()));

        int n = cur.blocked;
        blockedBadge.setVisibility(n > 0 && !editing ? View.VISIBLE : View.GONE);
        blockedBadge.setText(String.valueOf(Math.min(n, 999)));

        int source = cur.pageSourceLabel();
        localIncognito.setVisibility(!editing && source != 0 && cur.incognito ? View.VISIBLE : View.GONE);
        if (editing || (isHome && !cur.incognito)) {
            // where a search is typed, the icon is the engine it goes to; a tap on it switches engines
            SearchEngines.Engine engine = SearchEngines.current();
            String key = "e:" + engine.id;
            if (!key.equals(siteIconKey)) {
                siteIconKey = key;
                siteIcon.setImageTintList(null);
                siteIcon.setImageBitmap(SearchEngines.icon(this, engine, App.dp(40)));
                siteIcon.setContentDescription(getString(R.string.pref_search_engine) + ": " + engine.label(this));
            }
        } else {
            int icon, tint = getColor(R.color.text_secondary);
            if (source != 0) icon = source == R.string.offline_page ? R.drawable.ic_save : R.drawable.ic_local_page;
            else if (cur.incognito) icon = R.drawable.ic_incognito;
            else if (cur.secure()) {
                icon = R.drawable.ic_lock;
                tint = getColor(R.color.brand);
            } else icon = R.drawable.ic_info;
            siteIcon.setContentDescription(getString(source != 0 ? source : R.string.page_info));
            siteIconKey = null;
            siteIcon.setImageResource(icon);
            siteIcon.setImageTintList(ColorStateList.valueOf(tint));
        }

        String u = cur.url;
        btnStar.setVisibility(!editing && (u.startsWith("http") || Tab.isOfflinePage(u)) ? View.VISIBLE : View.GONE);
        boolean hideSniff = App.prefs().getBoolean("hide_sniff_buttons", false);
        btnRead.setVisibility(!hideSniff && !editing && !cur.hideReadButton && u.startsWith("http") ? View.VISIBLE : View.GONE);
        btnRead.setImageResource(cur.onShelf ? R.drawable.ic_book_checked : R.drawable.ic_book);
        btnRead.setContentDescription(getString(cur.onShelf ? R.string.checked_discovery : R.string.reading_mode));
        btnRead.setImageTintList(ColorStateList.valueOf(getColor(cur.sniffed != null ? R.color.brand : R.color.text_secondary)));
        if (!u.equals(starUrl)) {
            starUrl = u;
            starOn = (u.startsWith("http") || Tab.isOfflinePage(u)) && Db.isBookmarked(u);
        }
        btnStar.setImageResource(starOn ? R.drawable.ic_star : R.drawable.ic_star_border);
        btnStar.setImageTintList(ColorStateList.valueOf(getColor(starOn ? R.color.brand : R.color.text_secondary)));

        PageResult r = cur.sniffed;
        if (hideSniff || r == null || cur.hideDiscovery || picker instanceof AdElementPicker) fab.setVisibility(View.GONE);
        else {
            fab.setText(r.type == PageResult.Type.CHAPTER ? R.string.reading_mode : cur.onShelf ? R.string.checked_discovery : R.string.book_detected);
            if (fab.getVisibility() != View.VISIBLE) {
                fab.setVisibility(View.VISIBLE);
                fab.setScaleX(0.6f);
                fab.setScaleY(0.6f);
                fab.setAlpha(0f);
                fab.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180).start();
            }
        }
    }

    private String displayUrl() {
        String u = cur.address();
        if (u.isEmpty()) return "";
        if (u.startsWith("file:") || u.startsWith("content:")) return cur.title.isEmpty() ? getString(cur.pageSourceLabel()) : cur.title;
        String s = u.replaceFirst("^https?://", "");
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private void focusUrl() {
        urlBox.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(urlBox, InputMethodManager.SHOW_IMPLICIT);
    }

    boolean dismissSearch() {
        if (!urlBox.hasFocus()) return false;
        blurUrl();
        return true;
    }

    private void blurUrl() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(urlBox.getWindowToken(), 0);
        urlBox.clearFocus();
    }

    private void toggleBookmark() {
        String u = cur.url;
        if (!u.startsWith("http") && !Tab.isOfflinePage(u)) return;
        if (Db.isBookmarked(u)) {
            Db.removeBookmark(u);
            App.toast(getString(R.string.bookmark_removed));
        } else {
            String title = cur.title;
            if (Tab.isOfflinePage(u) && (title.isEmpty() || title.startsWith("file:")))
                title = Uri.parse(u).getLastPathSegment();
            Db.addBookmark(u, TextUtils.isEmpty(title) ? Urls.host(u) : title);
            App.toast(getString(R.string.bookmark_added));
        }
        savedLinksChanged();
    }

    private void savedLinksChanged() {
        starUrl = null;
        homeDirty = true;
        refreshUi();
        if (urlBox.hasFocus()) updateSuggestions();
    }

    private LinkMenu linkActions(Tab tab, String url, String name, Runnable fillName) {
        LinkMenu menu = new LinkMenu(this);
        menu.link(url, name, mode -> openLinkTab(tab, url, mode), fillName, this::savedLinksChanged);
        return menu;
    }

    private void openLinkTab(Tab tab, String url, LinkMenu.Open mode) {
        openTab(url, tab, mode == LinkMenu.Open.INCOGNITO || tab != null && tab.incognito,
                mode == LinkMenu.Open.BACKGROUND);
    }

    /** Keep the library in front and persist the dormant tab while this activity is paused. */
    static boolean openBehindLibrary(String url) {
        BrowserActivity a = live.get();
        if (a == null || a.cur == null) return false;
        a.openLinkTab(a.cur, url, LinkMenu.Open.BACKGROUND);
        a.saveTabs();
        return true;
    }

    // ------------------------------------------------------------------ start page

    private static final int[] TILE_COLORS = {0xFF2F6F62, 0xFF5B6ABF, 0xFFB5651D, 0xFF8E4585, 0xFF2E7DA6, 0xFFB23A48, 0xFF5E7D3A, 0xFF6B5B95};

    private int homeSeq;

    private void buildHome() {
        homeDirty = false;
        final int seq = ++homeSeq;
        App.IO.execute(() -> {
            final List<String[]> favorites = Db.homeFavorites();
            final List<String[]> marks = Db.bookmarks();
            final List<String[]> top = Db.topSites(8);
            App.MAIN.post(() -> {
                if (!isDestroyed() && seq == homeSeq) fillHome(favorites, marks, top);
            });
        });
    }

    private void fillHome(List<String[]> favorites, List<String[]> marks, List<String[]> top) {
        homeBox.removeAllViews();
        // keep the column readable on tablets and in landscape
        int side = Math.max(App.dp(16), (getResources().getDisplayMetrics().widthPixels - App.dp(560)) / 2);
        homeBox.setPadding(side, homeBox.getPaddingTop(), side, homeBox.getPaddingBottom());
        TextView name = new TextView(this);
        name.setText(R.string.app_name);
        name.setTextSize(26);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(getColor(R.color.brand));
        name.setGravity(Gravity.CENTER);
        homeBox.addView(name, new LinearLayout.LayoutParams(-1, -2));

        TextView search = new TextView(this);
        search.setText(R.string.url_hint);
        search.setTextSize(15);
        search.setTextColor(getColor(R.color.text_secondary));
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setBackgroundResource(R.drawable.field_bg);
        search.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.surface)));
        search.setPadding(App.dp(14), 0, App.dp(20), 0);
        android.graphics.drawable.BitmapDrawable engine = new android.graphics.drawable.BitmapDrawable(getResources(),
                SearchEngines.icon(this, SearchEngines.current(), App.dp(44)));
        engine.setBounds(0, 0, App.dp(22), App.dp(22));
        search.setCompoundDrawablesRelative(engine, null, null, null);
        search.setCompoundDrawablePadding(App.dp(10));
        search.setElevation(App.dp(1));
        search.setOnClickListener(v -> focusUrl());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, App.dp(46));
        lp.topMargin = App.dp(22);
        lp.bottomMargin = App.dp(10);
        lp.leftMargin = lp.rightMargin = App.dp(4);
        homeBox.addView(search, lp);

        LinearLayout quick = new LinearLayout(this);
        quick.addView(quickLink(R.drawable.ic_star, R.string.bookmarks, () -> LibraryActivity.open(this, 0)));
        quick.addView(quickLink(R.drawable.ic_history, R.string.history, () -> LibraryActivity.open(this, 1)));
        quick.addView(quickLink(R.drawable.ic_download, R.string.downloads, () -> LibraryActivity.open(this, 2)));
        homeBox.addView(quick, new LinearLayout.LayoutParams(-1, -2));

        addTiles(R.string.home_favorites, favorites);
        Set<String> seen = new HashSet<>();
        List<String[]> shown = new ArrayList<>();
        for (String[] r : marks) {
            if (shown.size() < 12 && seen.add(r[0])) shown.add(r);
        }
        addTiles(R.string.bookmarks, shown);
        shown = new ArrayList<>();
        for (String[] r : top) {
            if (seen.add(r[0])) shown.add(r);
        }
        addTiles(R.string.most_visited, shown);
    }

    private View quickLink(int icon, int label, final Runnable action) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        t.setTextColor(getColor(R.color.text_primary));
        t.setGravity(Gravity.CENTER);
        t.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        t.setCompoundDrawableTintList(ColorStateList.valueOf(getColor(R.color.brand)));
        t.setCompoundDrawablePadding(App.dp(5));
        t.setPadding(0, App.dp(12), 0, App.dp(10));
        t.setBackgroundResource(selectable());
        t.setOnClickListener(v -> action.run());
        t.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        return t;
    }

    int selectable() {
        android.util.TypedValue v = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, v, true);
        return v.resourceId;
    }

    private void addTiles(int heading, List<String[]> rows) {
        if (rows.isEmpty() && heading != R.string.home_favorites) return;
        TextView h = new TextView(this);
        h.setText(heading);
        h.setTextSize(12.5f);
        h.setTextColor(getColor(R.color.text_secondary));
        h.setPadding(App.dp(6), App.dp(16), 0, App.dp(4));
        homeBox.addView(h);
        if (rows.isEmpty()) {
            TextView hint = new TextView(this);
            hint.setText(R.string.home_favorites_empty);
            hint.setTextSize(13);
            hint.setTextColor(getColor(R.color.text_secondary));
            hint.setPadding(App.dp(6), App.dp(4), 0, App.dp(8));
            homeBox.addView(hint);
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < rows.size(); i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                homeBox.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            row.addView(tile(rows.get(i), heading));
        }
        for (int i = rows.size(); i % 4 != 0; i++) {
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        }
    }

    private View tile(final String[] r, int heading) {
        final String url = r[0], host = Urls.host(url);
        String title = r[1] == null || r[1].isEmpty() ? host : r[1];
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(App.dp(4), App.dp(10), App.dp(4), App.dp(8));
        box.setBackgroundResource(selectable());

        TextView letter = new TextView(this);
        String bare = host.startsWith("www.") ? host.substring(4) : host;
        String first = heading != R.string.most_visited && !title.equals(host) ? title : bare;
        letter.setText(first.isEmpty() ? "?" : first.substring(0, first.offsetByCodePoints(0, 1)).toUpperCase());
        letter.setTextSize(19);
        letter.setTextColor(Color.WHITE);
        letter.setTypeface(Typeface.DEFAULT_BOLD);
        letter.setGravity(Gravity.CENTER);
        letter.setBackgroundResource(R.drawable.tile_bg);
        letter.setBackgroundTintList(ColorStateList.valueOf(TILE_COLORS[(host.hashCode() & 0x7fffffff) % TILE_COLORS.length]));
        android.graphics.Bitmap fav = Favicons.get(url);
        if (fav == null) box.addView(letter, new LinearLayout.LayoutParams(App.dp(46), App.dp(46)));
        else {
            ImageView pic = new ImageView(this);
            pic.setImageBitmap(fav);
            pic.setBackgroundResource(R.drawable.tile_bg);
            pic.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.field_bg)));
            pic.setPadding(App.dp(10), App.dp(10), App.dp(10), App.dp(10));
            box.addView(pic, new LinearLayout.LayoutParams(App.dp(46), App.dp(46)));
        }

        TextView label = new TextView(this);
        label.setText(heading == R.string.most_visited ? bare : title);
        label.setTextSize(11.5f);
        label.setTextColor(getColor(R.color.text_primary));
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, App.dp(6), 0, 0);
        box.addView(label, new LinearLayout.LayoutParams(-1, -2));

        box.setOnClickListener(v -> followLink(url));
        box.setOnLongClickListener(v -> {
            LinkMenu menu = linkActions(cur, url, title, null);
            menu.add(R.string.remove, () -> {
                if (heading == R.string.home_favorites) Db.removeHomeFavorite(url);
                else if (heading == R.string.bookmarks) Db.removeBookmark(url);
                else Db.deleteHistory(url);
                savedLinksChanged();
            });
            menu.show(title);
            return true;
        });
        box.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        return box;
    }

    // ------------------------------------------------------------------ address bar suggestions

    /** Rows of {kind, title, value}: c = clipboard, q = search for the text, s = search suggestion, b / h = page. */
    private final List<String[]> suggestions = new ArrayList<>();
    private int suggestSeq;

    private final BaseAdapter suggestAdapter = new BaseAdapter() {
        @Override
        public int getCount() {
            return suggestions.size();
        }

        @Override
        public Object getItem(int position) {
            return suggestions.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View v, ViewGroup parent) {
            if (v == null) {
                LinearLayout row = new LinearLayout(BrowserActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(App.dp(52));
                row.setPadding(App.dp(16), 0, App.dp(4), 0);
                ImageView icon = new ImageView(BrowserActivity.this);
                icon.setId(android.R.id.icon);
                icon.setImageTintList(ColorStateList.valueOf(getColor(R.color.text_secondary)));
                row.addView(icon, new LinearLayout.LayoutParams(App.dp(20), App.dp(20)));
                LinearLayout texts = new LinearLayout(BrowserActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(App.dp(16), App.dp(6), App.dp(8), App.dp(6));
                TextView t1 = new TextView(BrowserActivity.this), t2 = new TextView(BrowserActivity.this);
                t1.setId(android.R.id.text1);
                t2.setId(android.R.id.text2);
                t1.setTextSize(14.5f);
                t1.setTextColor(getColor(R.color.text_primary));
                t1.setSingleLine(true);
                t1.setEllipsize(TextUtils.TruncateAt.END);
                t2.setTextSize(12);
                t2.setTextColor(getColor(R.color.text_secondary));
                t2.setSingleLine(true);
                t2.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                texts.addView(t1);
                texts.addView(t2);
                row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
                ImageButton fill = new ImageButton(BrowserActivity.this);
                fill.setId(android.R.id.button1);
                fill.setImageResource(R.drawable.ic_back);
                fill.setRotation(45);
                fill.setFocusable(false);
                fill.setBackgroundResource(selectable());
                fill.setImageTintList(ColorStateList.valueOf(getColor(R.color.text_secondary)));
                row.addView(fill, new LinearLayout.LayoutParams(App.dp(44), App.dp(44)));
                v = row;
            }
            final String[] s = suggestions.get(position);
            ImageView icon = v.findViewById(android.R.id.icon);
            TextView t1 = v.findViewById(android.R.id.text1), t2 = v.findViewById(android.R.id.text2);
            View fill = v.findViewById(android.R.id.button1);
            boolean page = s[0].equals("b") || s[0].equals("h");
            Favicons.show(icon, page ? s[2] : null, s[0].equals("b") ? R.drawable.ic_star : s[0].equals("h") ? R.drawable.ic_history
                    : s[0].equals("c") ? R.drawable.ic_copy : R.drawable.ic_search, getColor(R.color.text_secondary));
            t1.setText(s[0].equals("c") ? getString(R.string.paste_and_go) + "   " + s[2] : TextUtils.isEmpty(s[1]) ? s[2] : s[1]);
            t2.setVisibility(page ? View.VISIBLE : View.GONE);
            t2.setText(s[2]);
            fill.setVisibility(s[0].equals("c") ? View.INVISIBLE : View.VISIBLE);
            fill.setOnClickListener(x -> {
                urlBox.setText(s[2]);
                urlBox.setSelection(urlBox.length());
            });
            return v;
        }
    };

    private void pickSuggestion(String[] s) {
        if (s[0].equals("c")) {
            go(s[2]);
        } else if (s[0].equals("b") || s[0].equals("h")) followLink(s[2]);
        else go(s[2]);
    }

    private void updateSuggestions() {
        final String text = urlBox.getText().toString().trim();
        final int seq = ++suggestSeq;
        final String engine = SearchEngines.current().id;
        final boolean blank = text.isEmpty() || text.equals(cur.address());
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        final boolean hasClip = blank && cm.hasPrimaryClip() && cm.getPrimaryClipDescription() != null
                && (cm.getPrimaryClipDescription().hasMimeType("text/plain") || cm.getPrimaryClipDescription().hasMimeType("text/html"));
        ClipData clip = hasClip ? cm.getPrimaryClip() : null;
        CharSequence item = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        final String clipboard = item == null ? "" : item.toString();
        final boolean online = !blank && !cur.incognito && Urls.fromInput(text) == null
                && App.prefs().getBoolean("search_suggest", false);
        App.IO.execute(() -> {
            final List<String[]> out = new ArrayList<>();
            if (blank) {
                if (!clipboard.isEmpty()) out.add(new String[]{"c", "", clipboard});
                List<String[]> recent = App.prefs().getBoolean("suggest_history", true) ? Db.history() : Collections.emptyList();
                for (int i = 0; i < recent.size() && i < 8; i++) out.add(new String[]{"h", recent.get(i)[1], recent.get(i)[0]});
            } else {
                if (Urls.fromInput(text) == null) out.add(new String[]{"q", getString(R.string.search_for, text), text});
                for (String[] r : Db.suggest(text, 8, App.prefs().getBoolean("suggest_bookmarks", true),
                        App.prefs().getBoolean("suggest_history", true))) out.add(new String[]{r[2], r[1] == null ? "" : r[1], r[0]});
            }
            postSuggestions(seq, out);
            if (!online) return;
            List<String> words = searchSuggestions(engine, text);
            if (words.isEmpty()) return;
            final List<String[]> merged = new ArrayList<>(out);
            int at = Math.min(1, merged.size()), n = 0;
            for (String w : words) {
                if (n >= 5 || w.equalsIgnoreCase(text)) continue;
                merged.add(at + n++, new String[]{"s", w, w});
            }
            postSuggestions(seq, merged);
        });
    }

    private void postSuggestions(final int seq, final List<String[]> rows) {
        App.MAIN.post(() -> {
            if (seq != suggestSeq || isDestroyed()) return;
            suggestions.clear();
            suggestions.addAll(rows);
            suggestAdapter.notifyDataSetChanged();
        });
    }

    /** Completions from the selected search engine (OpenSearch suggestion format). */
    private static List<String> searchSuggestions(String engine, String text) {
        List<String> out = new ArrayList<>();
        String api;
        switch (engine) {
            case "baidu": api = "https://suggestion.baidu.com/su?action=opensearch&ie=utf-8&wd=%s"; break;
            case "google": api = "https://suggestqueries.google.com/complete/search?client=firefox&q=%s"; break;
            case "ddg": api = "https://duckduckgo.com/ac/?type=list&q=%s"; break;
            case "bing": api = "https://api.bing.com/osjson.aspx?query=%s"; break;
            default: return out;
        }
        try {
            String body = Http.get(api.replace("%s", URLEncoder.encode(text, "UTF-8")), null).html;
            JSONArray arr = new JSONArray(body.substring(body.indexOf('['))).getJSONArray(1);
            for (int i = 0; i < arr.length() && i < 8; i++) out.add(arr.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    // ------------------------------------------------------------------ find in page

    private void setupFind() {
        findText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (cur.web == null || findBar.getVisibility() != View.VISIBLE) return;
                if (s.length() == 0) {
                    cur.web.clearMatches();
                    findCount.setText("");
                } else cur.web.findAllAsync(s.toString());
            }
        });
        findText.setOnEditorActionListener((v, id, e) -> {
            if (cur.web != null) cur.web.findNext(true);
            return true;
        });
        findViewById(R.id.findNext).setOnClickListener(v -> {
            if (cur.web != null) cur.web.findNext(true);
        });
        findViewById(R.id.findPrev).setOnClickListener(v -> {
            if (cur.web != null) cur.web.findNext(false);
        });
        findViewById(R.id.findClose).setOnClickListener(v -> closeFind());
    }

    private void openFind() {
        if (cur.web == null) return;
        if (fullscreen) setFullscreen(false);
        topBar.setVisibility(View.GONE);
        findBar.setVisibility(View.VISIBLE);
        cur.web.setFindListener((active, count, done) -> {
            if (done) findCount.setText(count == 0 ? "0/0" : (active + 1) + "/" + count);
        });
        findText.requestFocus();
        findText.selectAll();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(findText, InputMethodManager.SHOW_IMPLICIT);
        if (findText.length() > 0) cur.web.findAllAsync(findText.getText().toString());
    }

    private void closeFind() {
        if (findBar.getVisibility() != View.VISIBLE) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(findText.getWindowToken(), 0);
        findBar.setVisibility(View.GONE);
        topBar.setVisibility(View.VISIBLE);
        findCount.setText("");
        if (cur != null && cur.web != null) {
            cur.web.clearMatches();
            cur.web.setFindListener(null);
        }
    }

    // ------------------------------------------------------------------ sheets

    Dialog sheet(View content) {
        return com.rc.novelreader.BottomSheet.create(this, content);
    }

    static final class Item {
        final int icon, label;
        final int orderKey;
        String customKey, title;
        int count;
        final boolean on, enabled;
        final Runnable action;

        Item(int icon, int label, boolean on, boolean enabled, Runnable action) {
            this(icon, label, on, enabled, action, label);
        }

        Item(int icon, int label, boolean on, boolean enabled, Runnable action, int orderKey) {
            this.orderKey = orderKey;
            this.icon = icon;
            this.label = label;
            this.on = on;
            this.enabled = enabled;
            this.action = action;
        }
    }

    // ---- site test record (debug builds only)

    private TextView testBadge;
    private String testBadgeHost;

    private enum SiteMark {
        VERIFIED(SiteTests.PASS, R.drawable.ic_shield, R.string.site_test_pass, R.string.site_test_badge_pass,
                R.string.site_test_marked_pass, 0xFF2E7D5B),
        FAILED(SiteTests.FAIL, R.drawable.ic_close, R.string.site_test_fail, R.string.site_test_badge_fail,
                R.string.site_test_marked_fail, 0xFFC0392B),
        NON_NOVEL(SiteTests.NON_NOVEL, R.drawable.ic_globe, R.string.site_test_non_novel,
                R.string.site_test_badge_non_novel, R.string.site_test_marked_non_novel, 0xFF546E7A);

        final int state, icon, action, label, message, color;

        SiteMark(int state, int icon, int action, int label, int message, int color) {
            this.state = state;
            this.icon = icon;
            this.action = action;
            this.label = label;
            this.message = message;
            this.color = color;
        }
    }

    private void toggleSiteMark(SiteMark mark) {
        boolean remove = SiteTests.state(cur.url) == mark.state;
        SiteTests.mark(cur.url, remove ? SiteTests.NONE : mark.state);
        testBadgeHost = null;
        App.toast(getString(remove ? R.string.site_test_unmarked : mark.message));
    }

    /** The floating mark in the top right corner of a page whose site has a verdict. Called from refreshUi. */
    private void refreshTestBadge() {
        String host = cur.isHome() || !cur.url.startsWith("http") ? "" : cur.pageHost;
        if (testBadge != null && host.equals(testBadgeHost)) return;
        testBadgeHost = host;
        int st = host.isEmpty() ? SiteTests.NONE : SiteTests.state(host);
        SiteMark mark = null;
        for (SiteMark candidate : SiteMark.values()) {
            if (candidate.state == st) mark = candidate;
        }
        if (mark == null) {
            if (testBadge != null) testBadge.setVisibility(View.GONE);
            return;
        }
        if (testBadge == null) {
            testBadge = new TextView(this);
            testBadge.setTextSize(12);
            testBadge.setTextColor(Color.WHITE);
            testBadge.setTypeface(Typeface.DEFAULT_BOLD);
            testBadge.setPadding(App.dp(10), App.dp(5), App.dp(10), App.dp(5));
            testBadge.setBackgroundResource(R.drawable.tip_bg);
            testBadge.setElevation(App.dp(4));
            testBadge.setOnClickListener(v -> showSiteTests());
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            lp.setMargins(0, App.dp(8), App.dp(8), 0);
            ((FrameLayout) webHolder.getParent()).addView(testBadge, lp);
        }
        testBadge.setText(mark.label);
        testBadge.setBackgroundTintList(ColorStateList.valueOf((mark.color & 0x00FFFFFF) | 0xE6000000));
        testBadge.setVisibility(View.VISIBLE);
    }

    private void editTestProfile(SiteTests.Entry entry, String page, Runnable changed) {
        boolean editing = page.equals(entry.profile);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(App.dp(22), App.dp(12), App.dp(22), App.dp(6));
        TextView addresses = new TextView(this);
        addresses.setText(getString(R.string.site_test_addresses, entry.url, page));
        if (entry.profile != null && !editing) addresses.append(getString(R.string.site_test_replace, entry.profile));
        addresses.setTextIsSelectable(true);
        addresses.setPadding(0, 0, 0, App.dp(8));
        box.addView(addresses);
        Set<SiteTests.Check> checks = java.util.EnumSet.noneOf(SiteTests.Check.class);
        if (editing) checks.addAll(entry.checks);
        for (SiteTests.Check check : SiteTests.Check.values()) {
            CheckBox option = new CheckBox(this);
            option.setText(check.label);
            option.setMinHeight(App.dp(46));
            option.setChecked(checks.contains(check));
            option.setOnCheckedChangeListener((button, correct) -> {
                if (correct) checks.add(check);
                else checks.remove(check);
            });
            box.addView(option);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(editing ? R.string.site_test_edit_profile : R.string.site_test_bind_profile)
                .setView(scroll).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> {
                    if (SiteTests.bind(entry.url, page, checks)) {
                        App.toast(getString(R.string.site_test_profile_saved));
                        changed.run();
                    }
                });
        if (editing) dialog.setNeutralButton(R.string.site_test_unbind, (d, w) -> {
            SiteTests.unbind(entry.url);
            changed.run();
        });
        dialog.show();
    }

    private void showSiteTests() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(App.dp(8), App.dp(8), App.dp(8), App.dp(8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        final Dialog d = new android.app.AlertDialog.Builder(this).setTitle(R.string.site_test_lists).setView(scroll)
                .setPositiveButton(android.R.string.ok, null).create();
        final Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            box.removeAllViews();
            for (SiteMark mark : SiteMark.values()) {
                List<SiteTests.Entry> list = SiteTests.list(mark.state);
                TextView head = new TextView(this);
                head.setText(getString(mark.label) + " (" + list.size() + ")");
                head.setTextSize(13);
                head.setTypeface(Typeface.DEFAULT_BOLD);
                head.setTextColor(mark.color);
                head.setPadding(App.dp(12), App.dp(12), App.dp(12), App.dp(4));
                box.addView(head);
                for (final SiteTests.Entry e : list) {
                    LinearLayout row = new LinearLayout(this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(App.dp(12), 0, 0, 0);
                    row.setMinimumHeight(App.dp(52));
                    row.setBackgroundResource(selectable());
                    ImageView icon = new ImageView(this);
                    Favicons.show(icon, e.url, R.drawable.ic_globe, getColor(R.color.text_secondary));
                    row.addView(icon, new LinearLayout.LayoutParams(App.dp(22), App.dp(22)));
                    LinearLayout texts = new LinearLayout(this);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    texts.setPadding(App.dp(14), App.dp(6), App.dp(4), App.dp(6));
                    TextView t1 = new TextView(this), t2 = new TextView(this);
                    t1.setText(e.host);
                    t1.setTextSize(15);
                    t1.setTextColor(getColor(R.color.text_primary));
                    t1.setSingleLine(true);
                    t1.setEllipsize(TextUtils.TruncateAt.END);
                    t2.setText(android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", e.time) + "  " + e.url);
                    t2.setTextSize(11.5f);
                    t2.setTextColor(getColor(R.color.text_secondary));
                    t2.setSingleLine(true);
                    t2.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                    texts.addView(t1);
                    texts.addView(t2);
                    if (e.profile != null) {
                        TextView profile = new TextView(this);
                        profile.setText(getString(R.string.site_test_profile_link, e.profile));
                        profile.setSingleLine(true);
                        profile.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                        profile.setTextColor(getColor(R.color.brand));
                        profile.setGravity(Gravity.CENTER_VERTICAL);
                        profile.setMinHeight(App.dp(44));
                        profile.setOnClickListener(v -> {
                            d.dismiss();
                            followLink(e.profile);
                        });
                        texts.addView(profile);
                        TextView results = new TextView(this);
                        results.setText(getString(R.string.site_test_results, e.checks.size(), SiteTests.Check.values().length));
                        results.setTextColor(getColor(R.color.brand));
                        results.setGravity(Gravity.CENTER_VERTICAL);
                        results.setMinHeight(App.dp(44));
                        results.setOnClickListener(v -> editTestProfile(e, e.profile, fill[0]));
                        texts.addView(results);
                    }
                    row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
                    ImageButton del = new ImageButton(this);
                    del.setImageResource(R.drawable.ic_close);
                    del.setImageTintList(ColorStateList.valueOf(getColor(R.color.text_secondary)));
                    del.setBackgroundResource(selectable());
                    del.setOnClickListener(v -> {
                        SiteTests.mark(e.url, SiteTests.NONE);
                        testBadgeHost = null;
                        fill[0].run();
                        refreshUi();
                    });
                    row.addView(del, new LinearLayout.LayoutParams(App.dp(44), App.dp(44)));
                    row.setOnClickListener(v -> {
                        d.dismiss();
                        followLink(e.url);
                    });
                    box.addView(row);
                }
                if (list.isEmpty()) {
                    TextView none = new TextView(this);
                    none.setText(R.string.site_test_empty);
                    none.setTextColor(getColor(R.color.text_secondary));
                    none.setPadding(App.dp(12), App.dp(8), App.dp(12), App.dp(8));
                    box.addView(none);
                }
            }
        };
        fill[0].run();
        d.show();
    }

    private void pickImageMode() {
        String[] modes = getResources().getStringArray(R.array.image_mode_values);
        new AlertDialog.Builder(this).setTitle(R.string.image_mode).setSingleChoiceItems(R.array.image_mode_names,
                java.util.Arrays.asList(modes).indexOf(Tab.imageMode()), (dialog, index) -> {
                    dialog.dismiss();
                    if (modes[index].equals(Tab.imageMode())) return;
                    App.prefs().edit().putString("image_mode", modes[index]).apply();
                    for (Tab tab : tabs) tab.applyImages();
                    if (!cur.isHome() && cur.web != null) cur.reload();
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private final android.content.BroadcastReceiver networkChanged = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            for (Tab tab : tabs) tab.applyImages();
        }
    };

    private boolean browserResumed;
    private final Runnable pageColorCheck = this::schedulePageColor;

    void schedulePageColor() {
        App.MAIN.removeCallbacks(pageColorCheck);
        if (!browserResumed || cur == null || cur.web == null || cur.isHome()
                || !App.prefs().getBoolean("page_colors", false)) return;
        cur.readPageColor();
        App.MAIN.postDelayed(pageColorCheck, App.prefs().getBoolean("frequent_page_colors", false) ? 180 : 650);
    }

    void updateChromeColor() {
        int color = getColor(R.color.surface);
        if (cur != null && !cur.isHome() && cur.pageColor != 0 && App.prefs().getBoolean("page_colors", false)) {
            color = cur.pageColor;
        }
        if (chromeColor == color) return;
        chromeColor = color;
        topBar.setBackgroundColor(color);
        bottomBar.setBackgroundColor(color);
        boolean dark = android.graphics.Color.red(color) * 299 + android.graphics.Color.green(color) * 587
                + android.graphics.Color.blue(color) * 114 < 145000;
        int ink = dark ? android.graphics.Color.WHITE : getColor(R.color.text_primary);
        ColorStateList tint = ColorStateList.valueOf(ink);
        for (int id : new int[]{R.id.btnShelf, R.id.btnReload, R.id.btnBack, R.id.btnForward, R.id.btnHome, R.id.btnMenu}) {
            ((ImageButton) findViewById(id)).setImageTintList(tint);
        }
        tabCount.setTextColor(ink);
        GradientDrawable outline = (GradientDrawable) tabCount.getBackground().mutate();
        outline.setStroke(Math.round(1.6f * getResources().getDisplayMetrics().density), ink);
    }

    private int chromeColor;

    private void showMenu() {
        closeFind();
        if (urlBox.hasFocus()) blurUrl();
        final boolean page = cur.url.startsWith("http"), any = !cur.isHome() && cur.web != null;
        final String host = cur.pageHost;
        final android.content.SharedPreferences p = App.prefs();
        List<Item> items = new ArrayList<>();
        items.add(new Item(R.drawable.ic_star, R.string.bookmarks, false, true, () -> LibraryActivity.open(this, 0)));
        items.add(new Item(R.drawable.ic_history, R.string.history, false, true, () -> LibraryActivity.open(this, 1)));
        items.add(new Item(R.drawable.ic_download, R.string.downloads, false, true, () -> LibraryActivity.open(this, 2)));
        items.add(new Item(R.drawable.ic_save, R.string.offline_pages, false, true, () -> LibraryActivity.open(this, 3)));

        items.add(new Item(starOn ? R.drawable.ic_star : R.drawable.ic_star_border, starOn ? R.string.remove_bookmark : R.string.add_bookmark,
                starOn, page || Tab.isOfflinePage(cur.url), this::toggleBookmark, R.string.add_bookmark));
        items.add(new Item(R.drawable.ic_home, R.string.add_home_favorite, false, page || Tab.isOfflinePage(cur.url), () -> {
            LinkMenu.saveHomeFavorite(this, cur.url, cur.title);
            savedLinksChanged();
        }));
        items.add(new Item(R.drawable.ic_share, R.string.share, false, page, () -> share(cur.url, cur.title)));
        items.add(new Item(R.drawable.ic_search, R.string.find_in_page, false, any, this::openFind));
        items.add(new Item(R.drawable.ic_book, R.string.detect_novel, false, page, () -> {
            App.toast(getString(R.string.sniffing));
            cur.sniffThenRead();
        }));

        boolean speaking = webSpeech.active();
        items.add(new Item(R.drawable.ic_read_aloud, speaking ? R.string.web_speak_stop : R.string.web_speak,
                speaking, speaking || (any && cur.web != null), () -> webSpeech.toggle(cur), R.string.web_speak));
        items.add(new Item(R.drawable.ic_qr, R.string.scan_qr, false, true, this::scan));
        items.add(new Item(R.drawable.ic_book, R.string.reading_view, false, any, () -> ReadingView.open(this, cur)));
        items.add(new Item(R.drawable.ic_incognito, R.string.incognito_tab, false, true, () -> openTab(null, null, true, false)));
        items.add(new Item(R.drawable.ic_undo, R.string.reopen_closed, false, !closed.isEmpty(), () -> {
            if (!closed.isEmpty()) openTab(closed.pop(), null, false, false);
        }));
        items.add(new Item(R.drawable.ic_fullscreen, R.string.fullscreen, fullscreen, true, () -> setFullscreen(!fullscreen)));

        boolean desktop = cur.desktopMode();
        items.add(new Item(desktop ? R.drawable.ic_desktop : R.drawable.ic_phone,
                desktop ? R.string.desktop_mode : R.string.mobile_mode, desktop, true, cur::toggleUserAgent, R.string.desktop_mode));
        items.add(new Item(R.drawable.ic_night, R.string.night_mode, p.getBoolean("web_night", false), true, () -> {
            p.edit().putBoolean("web_night", !p.getBoolean("web_night", false)).apply();
            for (Tab t : tabs) t.applyNight();
        }));
        String imageMode = Tab.imageMode();
        items.add(new Item(R.drawable.ic_image, "cell".equals(imageMode) ? R.string.images_cell
                : "none".equals(imageMode) ? R.string.no_images : R.string.images_all,
                !"all".equals(imageMode), true, this::pickImageMode, R.string.image_mode));
        items.add(new Item(R.drawable.ic_text_size, R.string.text_size, p.getInt("text_zoom", 100) != 100, true, this::showTextSize));

        items.add(new Item(R.drawable.ic_shield, R.string.adblock_site, page && AdBlocker.isOn(host), page, () -> {
            AdBlocker.setSiteOff(host, !AdBlocker.isSiteOff(host));
            App.toast(getString(AdBlocker.isSiteOff(host) ? R.string.adblock_site_off : R.string.adblock_site_on));
            cur.reload();
        }));
        final String pageUrl = cur.url;
        items.add(new Item(R.drawable.ic_shield, R.string.pick_ad_element, false,
                page && cur.web != null, this::pickAdElement));
        boolean marked = AdBlocker.isMarked(pageUrl);
        items.add(new Item(R.drawable.ic_shield, marked ? R.string.unmark_ad_page : R.string.mark_ad_page,
                marked, page, () -> AdPageDialog.show(this, pageUrl), R.string.mark_ad_page));
        String site = page ? Urls.host(pageUrl) : "";
        boolean allClicks = StrictSites.CLICK.allSites(), allNavigation = StrictSites.NAVIGATION.allSites();
        if (!allClicks || !allNavigation) items.add(strictTool(StrictSites.BLACKLIST, site, R.drawable.ic_strict_click,
                R.string.strict_blacklist_add, R.string.strict_blacklist_remove));
        if (allClicks) items.add(strictTool(StrictSites.CLICK.exceptions, site, R.drawable.ic_strict_click,
                R.string.strict_click_except, R.string.strict_click_restore));
        if (allNavigation) items.add(strictTool(StrictSites.NAVIGATION.exceptions, site, R.drawable.ic_strict_navigation,
                R.string.strict_navigation_except, R.string.strict_navigation_restore));
        items.add(new Item(R.drawable.ic_info, R.string.page_info, false, any, this::showPageInfo));
        Tab target = cur;
        int document = target.pageSeq;
        Item scripts = new Item(R.drawable.ic_code, R.string.run_script, false, page, () -> PageInfoSheet.scripts(this, cur));
        scripts.count = cur.scripts.count();
        items.add(scripts);
        for (UserScripts.Script s : UserScripts.all()) if (s.tool) {
            Item shortcut = new Item(R.drawable.ic_code, R.string.run_script, s.favorite,
                    page && s.allowed(pageUrl, target.incognito) && !UserScripts.paused(pageUrl),
                    () -> ScriptPanel.quick(this, target, s, pageUrl, document, -1));
            shortcut.title = ScriptEditor.display(this, s);
            shortcut.customKey = "script:" + s.id;
            items.add(shortcut);
        }
        items.add(new Item(R.drawable.ic_code, R.string.javascript, page && p.getBoolean("javascript", true)
                && !jsOff(site), page, () -> {
            if (!p.getBoolean("javascript", true)) {
                App.toast(getString(R.string.js_global_off));
                startActivity(new Intent(this, SettingsActivity.class));
            } else toggleSiteJs(target, pageUrl);
        }));
        items.add(new Item(R.drawable.ic_code, R.string.view_source, false, page, this::viewSource));

        items.add(new Item(R.drawable.ic_print, R.string.print_or_pdf, false, any, this::printPage));
        items.add(new Item(R.drawable.ic_save, R.string.save_offline, false, page, this::saveOffline));
        items.add(new Item(R.drawable.ic_home, R.string.add_to_home, false, page, this::addToHomeScreen));
        items.add(new Item(R.drawable.ic_copy, R.string.copy_link, false, page, () -> copy(cur.url)));

        items.add(new Item(R.drawable.ic_globe, R.string.open_external, false, page, () -> openExternally(cur.url)));
        items.add(new Item(R.drawable.ic_delete, R.string.clear_data, false, true, () -> clearDataDialog(this, this::closeAllTabs)));
        items.add(new Item(R.drawable.ic_settings, R.string.settings, false, true,
                () -> startActivity(new Intent(this, SettingsActivity.class))));
        if (BuildConfig.DEBUG) {
            SiteTests.Entry entry = page ? SiteTests.entry(pageUrl) : null;
            final int st = entry == null ? SiteTests.NONE : entry.state;
            for (SiteMark mark : SiteMark.values()) {
                items.add(new Item(mark.icon, mark.action, st == mark.state, page, () -> toggleSiteMark(mark)));
            }
            boolean bound = entry != null && pageUrl.equals(entry.profile);
            items.add(new Item(R.drawable.ic_book_checked, bound ? R.string.site_test_edit_profile : R.string.site_test_bind_profile,
                    bound, entry != null && entry.canBind(pageUrl), () -> editTestProfile(entry, pageUrl, this::refreshUi),
                    R.string.site_test_bind_profile));
            items.add(new Item(R.drawable.ic_copy, R.string.site_test_lists, false, true, this::showSiteTests));
        }

        new ToolsPanel(this, items, this::refreshUi).show();
    }

    private Item strictTool(StrictSites.SiteList list, String host, int icon, int add, int remove) {
        boolean listed = list.hosts().contains(host);
        return new Item(icon, listed ? remove : add, listed, !host.isEmpty(), () -> {
            Set<String> sites = new HashSet<>(list.hosts());
            if (listed) sites.remove(host);
            else sites.add(host);
            list.save(sites);
            App.toast(getString(listed ? R.string.strict_site_removed : R.string.strict_site_added,
                    host, getString(list.title)));
        }, add);
    }

    private void showTabs() {
        cancelPageSwipe();
        closeFind();
        if (urlBox.hasFocus()) blurUrl();
        switcher.showGrid();
    }

    View sheetButton(int icon, int label, final Runnable action) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(getColor(R.color.text_primary));
        t.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        t.setCompoundDrawableTintList(ColorStateList.valueOf(getColor(R.color.brand)));
        t.setCompoundDrawablePadding(App.dp(4));
        t.setPadding(0, App.dp(10), 0, App.dp(8));
        t.setBackgroundResource(selectable());
        t.setOnClickListener(v -> action.run());
        t.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        return t;
    }

    void closeAllTabs() {
        for (Tab t : new ArrayList<>(tabs)) t.destroyWeb();
        tabs.clear();
        TabThumbs.prune(new HashSet<Long>());
        closed.clear();
        tabsCleared = false;
        cur = null;
        openTab(null, null, false, false);
    }

    // ------------------------------------------------------------------ page tools

    private void copy(String text) {
        LinkMenu.copy(this, text, R.string.link_copied);
    }

    private void share(String url, String title) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url);
        if (title != null && !title.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, title);
        startActivity(Intent.createChooser(i, null));
    }

    private void openExternally(String url) {
        try {
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_VIEW, Uri.parse(url)), null));
        } catch (Exception e) {
            App.toast(getString(R.string.no_app_found));
        }
    }

    void askOpenApp(final String url) {
        if (isFinishing() || !App.prefs().getBoolean("open_apps", true)) return;
        new AlertDialog.Builder(this).setMessage(R.string.open_app_prompt)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    try {
                        Intent i = url.startsWith("intent:") ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                                : new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        i.addCategory(Intent.CATEGORY_BROWSABLE);
                        i.setComponent(null);
                        i.setSelector(null);
                        startActivity(i);
                    } catch (Exception e) {
                        App.toast(getString(R.string.no_app_found));
                    }
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void showTextSize() {
        final android.content.SharedPreferences p = App.prefs();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(App.dp(20), App.dp(18), App.dp(20), App.dp(8));
        final TextView value = new TextView(this);
        value.setGravity(Gravity.CENTER);
        value.setTextSize(16);
        final SeekBar bar = new SeekBar(this);
        bar.setMax(30); // 50%..200% in steps of 5
        bar.setProgress((p.getInt("text_zoom", 100) - 50) / 5);
        value.setText(p.getInt("text_zoom", 100) + "%");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int zoom = 50 + progress * 5;
                value.setText(zoom + "%");
                p.edit().putInt("text_zoom", zoom).apply();
                for (Tab t : tabs) t.applySettings();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        box.addView(value);
        box.addView(bar, new LinearLayout.LayoutParams(-1, App.dp(48)));
        new AlertDialog.Builder(this).setTitle(R.string.text_size).setView(box)
                .setPositiveButton(R.string.ok, null)
                .setNeutralButton("100%", (d, w) -> {
                    p.edit().putInt("text_zoom", 100).apply();
                    for (Tab t : tabs) t.applySettings();
                }).show();
    }

    private void showPageInfo() {
        if (!cur.isHome()) PageInfoSheet.show(this, cur);
    }

    private void viewSource() {
        if (cur.web == null) return;
        final Tab from = cur;
        final String u = cur.url;
        cur.web.evaluateJavascript("(function(){var h=document.documentElement.outerHTML;return h.length>3000000?h.substring(0,3000000):h})()", v -> {
            String html = WebFetcher.decodeJs(v);
            if (html.isEmpty() || isDestroyed()) return;
            Tab t = openTab(null, from, from.incognito, false);
            t.view();
            t.url = "view-source:" + u;
            t.title = "view-source:" + Urls.host(u);
            t.web.getSettings().setJavaScriptEnabled(false);
            t.web.loadDataWithBaseURL("about:blank", "<meta name=viewport content='width=device-width'>"
                    + "<pre style='white-space:pre-wrap;word-break:break-all;font:12px/1.45 monospace;margin:8px'>"
                    + TextUtils.htmlEncode(html) + "</pre>", "text/html", "UTF-8", null);
            refreshUi();
        });
    }

    private void printPage() {
        if (cur.web == null) return;
        try {
            String name = cur.title.isEmpty() ? Urls.host(cur.url) : cur.title;
            ((PrintManager) getSystemService(PRINT_SERVICE)).print(name, cur.web.createPrintDocumentAdapter(name),
                    new PrintAttributes.Builder().build());
        } catch (Exception e) {
            App.toast(getString(R.string.save_failed));
        }
    }

    private void saveOffline() {
        if (cur.web == null) return;
        String name = (cur.title.isEmpty() ? Urls.host(cur.url) : cur.title).replaceAll("[\\\\/:*?\"<>|\\s]+", " ").trim();
        if (name.length() > 60) name = name.substring(0, 60);
        final File f = new File(Tab.offlineDir(), name + " " + (System.currentTimeMillis() / 1000 % 100000) + ".mht");
        final String shown = name;
        cur.web.saveWebArchive(f.getAbsolutePath(), false, path ->
                App.toast(path == null ? getString(R.string.save_failed) : getString(R.string.saved_offline, shown)));
    }

    private void addToHomeScreen() {
        if (Build.VERSION.SDK_INT < 26) {
            App.toast(getString(R.string.shortcut_unsupported));
            return;
        }
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            App.toast(getString(R.string.shortcut_unsupported));
            return;
        }
        String label = cur.title.isEmpty() ? Urls.host(cur.url) : cur.title;
        android.graphics.Bitmap icon = cur.pageIcon();
        ShortcutInfo info = new ShortcutInfo.Builder(this, "page" + cur.url.hashCode())
                .setShortLabel(label.length() > 24 ? label.substring(0, 24) : label)
                .setIcon(icon != null ? Icon.createWithBitmap(icon) : Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(cur.url), this, BrowserActivity.class))
                .build();
        sm.requestPinShortcut(info, null);
    }

    // ------------------------------------------------------------------ long-press menu

    void readSelection(WebView web, ActionMode mode) {
        if (cur != null && cur.web == web) webSpeech.selection(cur, mode);
    }

    boolean onLongPress(final Tab t) {
        if (picker != null && picker.valid()) return true;
        final WebView web = t.web;
        if (web == null) return false;
        WebView.HitTestResult hit = web.getHitTestResult();
        if (hit == null) return false;
        final String extra = hit.getExtra();
        switch (hit.getType()) {
            case WebView.HitTestResult.IMAGE_TYPE:
                if (extra == null) return false;
                showLinkMenu(t, null, extra, null);
                return true;
            case WebView.HitTestResult.SRC_ANCHOR_TYPE:
            case WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE: {
                final boolean linkedImage = hit.getType() == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE;
                final String page = web.getUrl();
                Message msg = new Handler(getMainLooper(), m -> {
                    if (isFinishing() || isDestroyed() || cur != t || t.web != web || !TextUtils.equals(page, web.getUrl())) return true;
                    String link = m.getData().getString("url");
                    String src = m.getData().getString("src");
                    // WebView calls the text of the pressed anchor "title", even with JavaScript off.
                    String text = m.getData().getString("title");
                    if (TextUtils.isEmpty(link)) link = linkedImage ? null : extra;
                    if (TextUtils.isEmpty(src)) src = extra;
                    showLinkMenu(t, link, linkedImage ? src : null, text);
                    return true;
                }).obtainMessage();
                web.requestFocusNodeHref(msg);
                return true;
            }
            default:
                return false;
        }
    }

    private void showLinkMenu(final Tab t, final String link, final String image, final String linkText) {
        LinkMenu menu = new LinkMenu(this);
        if (LinkMenu.canOpen(link) && Tab.offSiteClick(t.address(), link)) {
            menu.add(R.string.open_current_tab, () -> t.load(link));
        }
        menu.link(link, linkText, mode -> openLinkTab(t, link, mode), null, this::savedLinksChanged);
        if (linkText != null && !linkText.trim().isEmpty()) {
            int document = t.pageSeq;
            menu.add(R.string.select_text_manually, () -> {
                if (cur == t && t.pageSeq == document && t.web instanceof LinkWebView)
                    ((LinkWebView) t.web).selectAtPress();
            });
        }
        if (LinkMenu.canOpen(link)) {
            menu.add(R.string.share_link, () -> share(link, null));
            menu.add(R.string.download_link, () -> Downloads.ask(this, link, t.web == null ? null : t.web.getSettings().getUserAgentString(), null, null, -1, t.url));
        }
        if (image != null) {
            if (image.startsWith("http")) {
                menu.add(R.string.view_image, () -> openTab(image, t, t.incognito, false));
            }
            menu.add(R.string.save_image, () -> {
                String name = image.startsWith("data:") ? "image" : Downloads.fileName(image, null, null);
                if (name.endsWith(".bin")) name = name.substring(0, name.length() - 4) + ".jpg";
                Downloads.start(this, image, name, t.web == null ? null : t.web.getSettings().getUserAgentString(), null, t.url);
            });
            if (image.startsWith("http")) {
                menu.add(R.string.copy_image_link, () -> copy(image));
            }
            menu.add(R.string.scan_image, () -> scanImage(image, t.url));
        }
        String title = link != null ? link : image;
        if (title == null) title = linkText;
        if (title != null) menu.show(title.startsWith("data:") ? getString(R.string.save_image) : title);
    }

    void onDownload(Tab t, String url, String ua, String disposition, String mime, long length) {
        Downloads.ask(this, url, ua, disposition, mime, length, t.url);
        // a tab that was opened only to start the download has nothing to show
        if (t.web != null && t.parent != null && t.web.copyBackForwardList().getSize() == 0) closeTab(t);
    }

    // ------------------------------------------------------------------ fullscreen

    private void hideSystemBars(boolean on) {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = w.getInsetsController();
            if (c == null) return;
            if (on) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsets.Type.systemBars());
            } else c.show(WindowInsets.Type.systemBars());
        } else {
            w.getDecorView().setSystemUiVisibility(on ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    /** Hides the bars and system UI for reading web pages edge to edge; a small button brings them back. */
    private void setFullscreen(boolean on) {
        fullscreen = on;
        int v = on ? View.GONE : View.VISIBLE;
        topBar.setVisibility(v);
        bottomBar.setVisibility(v);
        bottomLine.setVisibility(v);
        progress.setVisibility(on ? View.GONE : View.INVISIBLE);
        exitFull.setVisibility(on ? View.VISIBLE : View.GONE);
        hideSystemBars(on);
        refreshUi();
    }

    void showCustomView(View view, WebChromeClient.CustomViewCallback callback) {
        if (customView != null) {
            callback.onCustomViewHidden();
            return;
        }
        cancelPageSwipe();
        customView = view;
        customCallback = callback;
        customBox.addView(view, new FrameLayout.LayoutParams(-1, -1));
        customBox.setVisibility(View.VISIBLE);
        hideSystemBars(true);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void hideCustomView() {
        if (customView == null) return;
        customBox.removeAllViews();
        customBox.setVisibility(View.GONE);
        customView = null;
        if (customCallback != null) customCallback.onCustomViewHidden();
        customCallback = null;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemBars(fullscreen);
    }

    // ------------------------------------------------------------------ uploads and site permissions

    boolean chooseFile(ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        if (fileCallback != null) fileCallback.onReceiveValue(null);
        fileCallback = callback;
        try {
            Intent i = params.createIntent();
            if (params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_FILE);
            return true;
        } catch (Exception e) {
            fileCallback = null;
            App.toast(getString(R.string.no_app_found));
            return false;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LIBRARY) {
            if (resultCode == RESULT_OK && data != null && LinkMenu.canOpen(data.getStringExtra(EXTRA_QUERY))) {
                openLinkTab(cur, data.getStringExtra(EXTRA_QUERY), (LinkMenu.Open) data.getSerializableExtra("open_mode"));
            }
            return;
        }
        if (requestCode == REQ_SCAN) {
            if (resultCode == RESULT_OK && data != null) onScanned(data.getStringExtra(ScanActivity.EXTRA_TEXT));
            return;
        }
        if (requestCode != REQ_FILE || fileCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                result = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < result.length; i++) result[i] = data.getClipData().getItemAt(i).getUri();
            } else result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    private void withPermissions(String[] perms, Runnable granted, Runnable denied) {
        List<String> missing = new ArrayList<>();
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (missing.isEmpty()) {
            granted.run();
            return;
        }
        if (permDenied != null) permDenied.run();
        permGranted = granted;
        permDenied = denied;
        requestPermissions(missing.toArray(new String[0]), REQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode != REQ_PERM) return;
        boolean ok = results.length > 0;
        for (int r : results) ok &= r == PackageManager.PERMISSION_GRANTED;
        Runnable run = ok ? permGranted : permDenied;
        permGranted = permDenied = null;
        if (run != null) run.run();
    }

    void askLocation(Tab t, final String origin, final GeolocationPermissions.Callback callback) {
        if (t != cur || isFinishing() || !App.prefs().getBoolean("allow_location", true)) {
            callback.invoke(origin, false, false);
            return;
        }
        new AlertDialog.Builder(this).setMessage(getString(R.string.wants_location, Urls.host(origin)))
                .setPositiveButton(R.string.allow, (d, w) -> withPermissions(
                        new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION},
                        () -> callback.invoke(origin, true, false), () -> callback.invoke(origin, false, false)))
                .setNegativeButton(R.string.deny, (d, w) -> callback.invoke(origin, false, false))
                .setOnCancelListener(d -> callback.invoke(origin, false, false))
                .show();
    }

    void askMedia(Tab t, final PermissionRequest request) {
        final List<String> resources = new ArrayList<>(), perms = new ArrayList<>(), names = new ArrayList<>();
        for (String r : request.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) {
                resources.add(r);
                perms.add(Manifest.permission.CAMERA);
                names.add(getString(R.string.camera));
            } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) {
                resources.add(r);
                perms.add(Manifest.permission.RECORD_AUDIO);
                names.add(getString(R.string.microphone));
            }
        }
        if (resources.isEmpty() || t != cur || isFinishing() || !App.prefs().getBoolean("allow_media", true)) {
            request.deny();
            return;
        }
        String host = Urls.host(String.valueOf(request.getOrigin()));
        new AlertDialog.Builder(this).setMessage(getString(R.string.wants_media, host, TextUtils.join(", ", names)))
                .setPositiveButton(R.string.allow, (d, w) -> withPermissions(perms.toArray(new String[0]),
                        () -> request.grant(resources.toArray(new String[0])), request::deny))
                .setNegativeButton(R.string.deny, (d, w) -> request.deny())
                .setOnCancelListener(d -> request.deny())
                .show();
    }

    // ------------------------------------------------------------------ clearing data

    /** Set when open tabs were cleared from another screen; honoured when the browser comes back. */
    private static volatile boolean tabsCleared;

    /** Order of the choices: history, cookies, cache, site storage, open tabs. */
    public static void clearDataDialog(final Activity a, final Runnable closeTabs) {
        final boolean[] checked = {true, true, true, false, false};
        CharSequence[] names = {a.getString(R.string.history), a.getString(R.string.clear_cookies), a.getString(R.string.clear_web_cache),
                a.getString(R.string.clear_storage), a.getString(R.string.clear_tabs)};
        new AlertDialog.Builder(a).setTitle(R.string.clear_data)
                .setMultiChoiceItems(names, checked, (d, which, on) -> checked[which] = on)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    clearData(a, checked);
                    if (checked[4] && closeTabs != null) closeTabs.run();
                    App.toast(a.getString(R.string.cleared));
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    static void clearData(Context c, boolean[] what) {
        if (what[0]) {
            Db.clearHistory();
            Favicons.clearUnbookmarked();
        }
        if (what[1]) {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
        }
        if (what[2]) {
            try {
                WebView w = new WebView(c);
                w.clearCache(true);
                w.clearFormData();
                w.destroy();
            } catch (Throwable ignored) {
            }
        }
        if (what[3]) {
            WebStorage.getInstance().deleteAllData();
            GeolocationPermissions.getInstance().clearAll();
        }
        if (what[4]) {
            App.prefs().edit().remove("tabs_json").remove("tabs_current").apply();
            tabsCleared = true;
        }
    }

    // ------------------------------------------------------------------ reading mode

    /** The reading-mode button had the page looked at, and it is a novel. */
    void readFrom(Tab t) {
        if (t == cur && !isDestroyed()) enterReadingMode();
    }

    // ------------------------------------------------------------------ QR codes

    private void scan() {
        startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN);
    }

    /** A code was read. What it says is shown first: opening or searching it is the user's tap, not the code's. */
    private void onScanned(String text) {
        if (text == null || text.trim().isEmpty() || isFinishing()) return;
        final String t = text.trim();
        final boolean address = Urls.fromInput(t) != null;
        new AlertDialog.Builder(this).setTitle(R.string.scan_result)
                .setMessage(t.length() > 800 ? t.substring(0, 800) + "\u2026" : t)
                .setPositiveButton(address ? R.string.scan_open : R.string.scan_search, (d, w) -> {
                    String u = resolve(t);
                    if (u == null) return;
                    if (cur != null && cur.isHome()) {
                        cur.load(u);
                        refreshUi();
                    } else openTab(u, null, false, false);
                })
                .setNeutralButton(R.string.rd_copy, (d, w) -> {
                    ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("text", t));
                    App.toast(getString(R.string.rd_copied));
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** "Read the code in this picture" from the long-press menu: the picture is fetched once more for it. */
    private void scanImage(final String image, final String referer) {
        App.toast(getString(R.string.sniffing));
        App.IO.execute(() -> {
            String text = null;
            try {
                byte[] bytes;
                if (image.startsWith("data:")) {
                    int comma = image.indexOf(',');
                    String body = image.substring(comma + 1);
                    bytes = image.substring(0, Math.max(0, comma)).contains(";base64")
                            ? android.util.Base64.decode(body, android.util.Base64.DEFAULT) : Uri.decode(body).getBytes("ISO-8859-1");
                } else bytes = Http.getBytes(image, referer);
                text = ScanActivity.decode(bytes);
            } catch (Throwable e) {
                android.util.Log.w("Browser", "scan image", e);
            }
            final String found = text;
            App.MAIN.post(() -> {
                if (isDestroyed()) return;
                if (found == null) App.toast(getString(R.string.scan_none));
                else onScanned(found);
            });
        });
    }

    // ------------------------------------------------------------------ reading mode (opening the book)

    private void enterReadingMode() {
        final Tab tab = cur;
        final int document = tab.pageSeq;
        final PageResult r = cur.sniffed;
        if (r == null) return;
        fab.setEnabled(false);
        App.IO.execute(() -> {
            long bookId = -1;
            int idx = -1;
            String error = null;
            try {
                if (r.type == PageResult.Type.CHAPTER) {
                    long[] res = Library.openFromChapter(r);
                    bookId = res[0];
                    idx = (int) res[1];
                } else {
                    bookId = Library.openFromReadingEntry(r);
                }
            } catch (Throwable t) {
                android.util.Log.e("Browser", "open", t);
                error = String.valueOf(t.getMessage());
            }
            final long id = bookId;
            final int chapter = idx;
            final String err = error;
            App.MAIN.post(() -> {
                fab.setEnabled(true);
                if (isDestroyed() || isFinishing() || cur != tab || document != tab.pageSeq) return;
                if (err != null) App.toast(getString(R.string.open_failed, err));
                else if (r.type == PageResult.Type.CHAPTER) ReaderActivity.start(this, id, chapter);
                else showDetectedBook(tab, document, id);
            });
        });
    }

    private void readDetected() {
        if (cur.sniffed != null && cur.sniffed.type == PageResult.Type.DETAIL) cur.sniffThenRead();
        else enterReadingMode();
    }

    void pickAdElement() {
        if (cur == null || cur.web == null || !AdBlocker.http(cur.url)) return;
        int disabled = !cur.web.getSettings().getJavaScriptEnabled() ? R.string.javascript
                : !App.prefs().getBoolean("adblock", true) ? R.string.pref_adblock
                : AdBlocker.isSiteOff(Urls.host(cur.url)) ? R.string.adblock_site : 0;
        if (disabled != 0) {
            App.toast(getString(R.string.pick_element_disabled, getString(disabled)));
            return;
        }
        try {
            String script = com.rc.novelreader.data.RuleStore.readAsset(this, "element-picker.js");
            if (picker != null) picker.close(false);
            picker = new AdElementPicker(this, cur, (FrameLayout) webHolder.getParent(), script, reopen -> {
                picker = null;
                refreshUi();
            });
            refreshUi();
        } catch (java.io.IOException e) {
            App.toast(getString(R.string.open_failed, e.getMessage()));
        }
    }

    private void showDetectedBook(Tab tab, int document, long id) {
        if (isFinishing() || isDestroyed() || cur != tab || tab.pageSeq != document) return;
        com.rc.novelreader.data.Book book = Db.book(id);
        if (book != null) PageCover.capture(tab, book.cover, id);
        BookSheet.show(this, id, cover -> {
            if (cur != tab || tab.pageSeq != document || tab.web == null) return;
            if (picker != null) picker.close(false);
            picker = new BookPagePicker(this, tab, id, cover, (FrameLayout) webHolder.getParent(),
                    reopen -> {
                        picker = null;
                        updatePageButtons();
                        if (reopen) showDetectedBook(tab, document, id);
                    });
            updatePageButtons();
        });
    }

    // ------------------------------------------------------------------ keys

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        cancelSwipes();
        homeDirty = true;
        if (cur != null) refreshUi();
        if (switcher.gridShown()) {
            // the cards are cut to the shape of the page, which has just changed
            switcher.dismissGrid();
            webHolder.post(() -> {
                if (!isDestroyed()) switcher.showGrid();
            });
        }
    }

    @Override
    public void onBackPressed() {
        if (picker != null) picker.close(true);
        else if (switcher.gridShown()) switcher.dismissGrid();
        else if (switcher.swiping()) return;
        else if (customView != null) hideCustomView();
        else if (!urlBox.hasFocus() && findBar.getVisibility() == View.VISIBLE) closeFind();
        else if (webSpeech.active() && !urlBox.hasFocus()) webSpeech.stop();
        else goBack();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        saveTabs();
    }
}
