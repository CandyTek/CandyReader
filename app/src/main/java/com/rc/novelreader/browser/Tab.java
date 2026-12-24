package com.rc.novelreader.browser;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Message;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.net.RenderedPage;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.util.Urls;

import java.io.File;
import java.io.InputStream;

/**
 * One browser tab: a lazily created WebView plus everything that belongs to the page in it (ad-block counters,
 * sniffing result, per-tab switches). Restored and background-opened tabs cost nothing until they are shown.
 */
final class Tab {
    static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    static final String IPHONE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";
    // Responsive sites sometimes recreate the viewport after load. Keep the last viewport directive
    // effective for this document, including after a client-side route change.
    private static final String DESKTOP_VIEWPORT = "(function(){if(!document.head)return;"
            // The CSS case-insensitive attribute flag is not supported by WebView 44.
            + "function apply(){var metas=document.getElementsByTagName('meta'),m;"
            + "for(var i=metas.length-1;i>=0;i--)if(metas[i].name.toLowerCase()==='viewport'){m=metas[i];break;}"
            + "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m)}"
            + "var target='width='+Math.max(1100,screen.width)+', user-scalable=yes';if(m.content!==target)m.content=target}"
            + "apply();if(!window.__nsDesktopViewport){var observer=new MutationObserver(apply);"
            + "observer.observe(document.head,{childList:true,subtree:true,attributes:true,attributeFilter:['name','content']});"
            + "window.__nsDesktopViewport=observer}})()";
    private static final String NIGHT_JS = "(function(on){var id='__ns_night',s=document.getElementById(id);"
            + "if(on){if(!s){s=document.createElement('style');s.id=id;s.textContent="
            + "'html{filter:invert(1) hue-rotate(180deg)!important;background:#fff!important}"
            + "img,video,picture,canvas,iframe,embed,object,svg image{filter:invert(1) hue-rotate(180deg)!important}';"
            + "(document.head||document.documentElement).appendChild(s);}}else if(s){s.remove();}})";

    final BrowserActivity a;
    final boolean incognito;
    /** Names the tab across restarts (its saved preview is filed under it). */
    long id = newId();
    /** What the tab showed when it was last left, for the tab views; null until one was taken or read back. */
    Bitmap thumb;
    WebView web;
    /** Address of the page ("" = start page) and what to load when the tab is first shown. */
    volatile String url = "";
    String title = "", pendingUrl;
    /** The single HTML document handed to this tab by a file manager. */
    private volatile Uri localDocument;
    private volatile String localFileUrl;

    void allowDocument(Uri document) {
        localDocument = document;
        // WebView refuses content: before interception when content access is off.
        // This tab's virtual file is streamed from the one grant, never written to disk.
        localFileUrl = Uri.fromFile(new File(a.getCacheDir(), "local-page-" + id + ".html")).toString();
    }

    private boolean isDocumentFile(String u) {
        return localFileUrl != null && u != null && localFileUrl.equals(Urls.stripFragment(u));
    }

    private String pageAddress(String u) {
        return isDocumentFile(u) ? localDocument.toString() + u.substring(localFileUrl.length()) : u;
    }
    Tab parent;
    private Bitmap icon, pendingIcon;
    private String iconPage;

    Bitmap pageIcon() {
        String page = address();
        if (icon != null && page.equals(iconPage)) return icon;
        return incognito ? null : Favicons.get(page);
    }

    private void rememberIcon(WebView view) {
        if (view != web || !documentVisible || !url.startsWith("http") || !url.equals(view.getUrl())) return;
        // The bitmap callback has no URL. Read the URL and bitmap from one history entry
        // so a delayed callback cannot attach the previous page's icon to this page.
        WebHistoryItem entry = view.copyBackForwardList().getCurrentItem();
        if (entry == null || !Urls.host(url).equals(Urls.host(entry.getUrl()))) return;
        Bitmap current = entry.getFavicon();
        Bitmap received = pendingIcon;
        pendingIcon = null;
        // WebView.getFavicon() can retain the previous site's bitmap on an iconless page.
        // Only accept a live fallback on notification, and reject that stale bitmap even
        // when a delayed notification agrees with getFavicon(). A history icon has a URL.
        if (current == null && received != null && received.sameAs(view.getFavicon())
                && (icon == null || !received.sameAs(icon) || Urls.sameSite(iconPage, url))) current = received;
        if (current == null || (url.equals(iconPage) && current.sameAs(icon))) return;
        iconPage = url;
        icon = current;
        if (!incognito) {
            Favicons.put(url, icon);
            String original = entry.getOriginalUrl();
            // Search templates often redirect to a mobile or regional host.
            if (Urls.sameSite(url, original) && !Urls.host(url).equals(Urls.host(original)))
                Favicons.put(original, icon);
            a.onIconChanged();
        }
    }
    long lastActive;

    volatile String pageHost = "";
    volatile int blocked;
    private int blockedBeforeLoad;
    private boolean documentVisible;
    // Set only for a page click, so HTTP redirects keep its site even in a newly opened tab.
    private volatile String clickSite;
    private volatile String committedPage;
    boolean loading, cosmeticInjected;
    private int filterDocument = -1, filterGeneration = -1;
    private boolean filterStrict, filterAutomatic;
    Boolean desktopOverride;
    private boolean desktopScale;
    int pageColor;
    private int pendingColorDocument = -1;
    /** Asked for but not answered yet: onPageStarted only comes once the server has replied. */
    boolean starting;
    int progress;
    private String sslBadHost;

    int sniffSeq;
    /** Counts page loads: what was started for an earlier page gives up. */
    int pageSeq;
    final ScriptRunner scripts = new ScriptRunner(this);
    private final WebFont webFont = new WebFont();

    boolean scriptPage(String address, int document) {
        return web != null && documentVisible && document == pageSeq && address != null
                && (address.startsWith("http://") || address.startsWith("https://"))
                && address.equals(web.getUrl()) && web.getSettings().getJavaScriptEnabled();
    }

    void runScript(String address, int document, String code, ValueCallback<String> callback) {
        if (!scriptPage(address, document)) return;
        UserScripts.Script temp = new UserScripts.Script();
        temp.code = code;
        temp.privateTabs = incognito;
        scripts.run(temp, address, -1, false, r -> {
            if (callback != null) callback.onReceiveValue(r.raw != null ? r.raw
                    : new org.json.JSONArray().put("error").put(r.message).toString());
        });
    }
    /** The reading-mode button asked for this look: a novel found by it is opened at once. */
    private boolean readAfterSniff;
    PageResult sniffed;
    private boolean shelfDetailOffered;
    boolean hideDiscovery, hideReadButton, onShelf, deferred, restoreFromCache;
    private boolean cacheOnly, bypassCache;
    private PageResult referringProfile;
    /** The page has loaded but the sniffer has not yet said what it is. */
    private boolean sniffPending;
    /** A script-initiated jump to another site, held back until the sniffer has decided (see Client). */
    private String heldNavigation;
    /** The address the current navigation was started for (before any redirect), and how often it was re-asked. */
    private String navUrl;
    private int navRetries;
    private static final int NAV_RETRIES = 2;

    private static long lastId;

    private static synchronized long newId() {
        long n = System.currentTimeMillis();
        if (n <= lastId) n = lastId + 1;
        lastId = n;
        return n;
    }

    Tab(BrowserActivity a, boolean incognito) {
        this.a = a;
        this.incognito = incognito;
    }

    boolean isHome() {
        return url.isEmpty() && pendingUrl == null;
    }

    boolean secure() {
        return url.startsWith("https://") && !pageHost.equals(sslBadHost);
    }

    int pageSourceLabel() {
        String u = address();
        if (u.startsWith("file:")) {
            String path = Uri.parse(u).getPath();
            String name = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
            if (name.endsWith(".mht") || name.endsWith(".mhtml")) return R.string.offline_page;
            return R.string.local_web_page;
        }
        return u.startsWith("content:") || u.startsWith("view-source:") || u.startsWith("data:")
                ? R.string.local_web_page : 0;
    }

    String label() {
        if (!title.isEmpty()) return title;
        return url.isEmpty() ? (pendingUrl == null ? a.getString(R.string.new_tab) : pendingUrl) : url;
    }

    String address() {
        return url.isEmpty() && pendingUrl != null ? pendingUrl : url;
    }

    static File offlineDir() {
        File d = new File(App.I.getFilesDir(), "offline");
        d.mkdirs();
        return d;
    }

    static boolean isOfflinePage(String u) {
        if (u == null || !u.startsWith("file://")) return false;
        try {
            String path = new File(Uri.parse(u).getPath()).getCanonicalPath();
            return path.startsWith(offlineDir().getCanonicalPath() + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ WebView

    @SuppressLint("SetJavaScriptEnabled")
    WebView view() {
        if (web != null) return web;
        web = new LinkWebView(a);
        web.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
        WebSettings s = web.getSettings();
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setAllowFileAccess(true); // saved offline pages only, see isOfflinePage()
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(true);
        if (incognito) {
            s.setCacheMode(WebSettings.LOAD_NO_CACHE);
            s.setSaveFormData(false);
        }
        applySettings();
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((u, ua, disposition, mime, length) -> a.onDownload(this, u, ua, disposition, mime, length));
        web.setOnLongClickListener(v -> a.onLongPress(this));
        a.trimWebViews();
        return web;
    }

    private String preferredUserAgent() {
        SharedPreferences p = App.prefs();
        switch (p.getString("ua", "default")) {
            case "desktop": return DESKTOP_UA;
            case "iphone": return IPHONE_UA;
            case "custom":
                String ua = p.getString("ua_custom", "").trim();
                return ua.isEmpty() ? App.UA : ua;
            default: return App.UA;
        }
    }

    private boolean prefersDesktop() {
        String ua = preferredUserAgent();
        if (ua.equals(App.UA)) return false;
        String lower = ua.toLowerCase(java.util.Locale.ROOT);
        return !(lower.contains("android") || lower.contains("mobile") || lower.contains("ipad") || lower.contains("iphone"));
    }

    boolean desktopMode() {
        return desktopOverride != null ? desktopOverride : prefersDesktop();
    }

    void toggleUserAgent() {
        boolean next = !desktopMode();
        desktopOverride = next == prefersDesktop() ? null : Boolean.valueOf(next);
        String original = web == null ? null : web.getOriginalUrl();
        boolean navigate = web != null && !isHome();
        if (navigate) {
            if (busy()) web.stopLoading();
            // Some servers vary their HTML by UA but omit the Vary header.
            bypassCacheForLoad();
        }
        applySettings();
        if (navigate) {
            // Give a site's original entry point the new UA after a mobile-subdomain redirect.
            if (original != null && Urls.sameSite(url, original) && !Urls.host(url).equals(Urls.host(original))) load(original);
            else reload();
        }
    }

    /** Applies the global preferences and this tab's own switches. */
    void applySettings() {
        if (web == null) return;
        SharedPreferences p = App.prefs();
        WebSettings s = web.getSettings();
        String ua = desktopOverride == null ? preferredUserAgent() : desktopOverride ? DESKTOP_UA : App.UA;
        if (!ua.equals(s.getUserAgentString())) s.setUserAgentString(ua);
        boolean desktop = desktopMode();
        if (desktopScale != desktop) {
            desktopScale = desktop;
            int width = web.getWidth() > 0 ? web.getWidth() : a.getResources().getDisplayMetrics().widthPixels;
            web.setInitialScale(desktop ? Math.max(1, Math.round(100f * width /
                    Math.max(1100f, width / a.getResources().getDisplayMetrics().density))) : 0);
        }
        s.setTextZoom(WebTextSize.percent());
        applyImages();
        applySite(address());
        configurePageTaps();
        if (documentVisible) webFont.apply(web);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(p.getBoolean("cookies", true));
        cm.setAcceptThirdPartyCookies(web, p.getBoolean("third_party_cookies", false));
    }

    static String imageMode() {
        return App.prefs().getString("image_mode", App.prefs().getBoolean("block_images", false) ? "none" : "all");
    }

    void applyImages() {
        if (web == null) return;
        String mode = imageMode();
        boolean noImages = "none".equals(mode);
        if ("cell".equals(mode)) {
            android.net.ConnectivityManager cm = a.getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            noImages = caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR);
        }
        WebSettings s = web.getSettings();
        s.setLoadsImagesAutomatically(!noImages);
        s.setBlockNetworkImage(noImages);
    }

    /** JavaScript can be switched off globally or for single sites. */
    private void applySite(String u) {
        if (web == null) return;
        boolean js = App.prefs().getBoolean("javascript", true) && !BrowserActivity.jsOff(Urls.host(u));
        if (web.getSettings().getJavaScriptEnabled() != js) web.getSettings().setJavaScriptEnabled(js);
    }

    // Home is native, outside WebView history. Keep the forward list in memory only
    // so going back to Home still stops scripts and releases the WebView.
    private String forwardUrl;
    private android.os.Bundle forwardHistory;
    private boolean forwardDeferred, forwardCache;

    boolean canGoForward() {
        return isHome() ? forwardUrl != null : web != null && web.canGoForward();
    }

    void rememberForward() {
        forwardUrl = address();
        forwardDeferred = deferred;
        forwardCache = cacheOnly || restoreFromCache;
        forwardHistory = null;
        if (web != null && !busy()) {
            android.os.Bundle state = new android.os.Bundle();
            if (web.saveState(state) != null) forwardHistory = state;
        }
    }

    void forwardFromHome() {
        pendingUrl = forwardUrl;
        deferred = forwardDeferred;
        restoreFromCache = forwardCache;
        android.os.Bundle history = forwardHistory;
        forwardUrl = null;
        forwardHistory = null;
        if (deferred) return;
        if (history != null) {
            view();
            setCacheOnly(restoreFromCache);
            if (web.restoreState(history) != null) {
                url = pendingUrl;
                pendingUrl = null;
                restoreFromCache = false;
                begin();
                return;
            }
        }
        load(pendingUrl);
    }

    void load(String u) {
        forwardUrl = null;
        forwardHistory = null;
        clickSite = null;
        cancelReadingClick();
        boolean cachedRestore = restoreFromCache && u.equals(pendingUrl);
        deferred = false;
        pendingUrl = null;
        view();
        setCacheOnly(cachedRestore);
        restoreFromCache = false;
        applySite(u);
        pageColor = 0;
        url = u;
        if (!cachedRestore) title = "";
        navUrl = u;
        navRetries = 0;
        String doc = localDocument == null ? null : localDocument.toString();
        web.loadUrl(doc != null && doc.equals(Urls.stripFragment(u)) ? localFileUrl + u.substring(doc.length()) : u);
        if (!u.startsWith("javascript:")) begin();
    }

    /**
     * Novel sites sell their own navigation: a tap on "next chapter" lands on an advertiser, either because a
     * script replaced the jump or because the server answered the chapter address with a redirect. Both are
     * random, so the address the reader actually asked for is requested again instead.
     * @return the address to load in place of u, or null when u is not such a hijack.
     */
    private String hijackedFrom(WebView view, String u, String cur, boolean gesture, boolean redirect) {
        if (redirect) {
            if (navUrl == null || Urls.sameSite(u, navUrl) || !AdBlocker.isStrict(Urls.host(navUrl))) return null;
            // the same redirect every time is the site's own doing (login, a moved domain): let it through
            return navRetries++ < NAV_RETRIES ? navUrl : null;
        }
        navUrl = u;
        navRetries = 0;
        if (cur == null || !gesture || Urls.sameSite(u, cur) || !AdBlocker.isStrict(Urls.host(cur))) return null;
        WebView.HitTestResult hit = view.getHitTestResult();
        String href = hit != null && hit.getType() == WebView.HitTestResult.SRC_ANCHOR_TYPE ? hit.getExtra() : null;
        if (href == null || !href.startsWith("http") || !Urls.sameSite(href, cur)) return null;
        if (Urls.normalize(href).equals(Urls.normalize(cur))) return null;
        navUrl = href;
        return href;
    }

    /** Called when the tab is brought to the front. */
    void activate() {
        if (deferred) return;
        view();
        if (pendingUrl != null) load(pendingUrl);
        else offerShelfDetail();
    }

    /** Frees the WebView but keeps the tab, which reloads when shown again. */
    void sleep() {
        if (web == null) return;
        if (!url.isEmpty()) {
            pendingUrl = url;
            // Recreating the WebView is not a request to refresh the restored page.
            restoreFromCache = cacheOnly;
        }
        destroyWeb();
    }

    private boolean strictNavigation() {
        return documentVisible && StrictSites.NAVIGATION.enabled(url);
    }

    private boolean guardNovelRedirect(String from, String target) {
        if (!documentVisible || Urls.sameSite(from, target)) return false;
        // Once identified, the filter engine handles this host, including allow rules.
        if (!sniffPending || !AdBlocker.strictPossible(Urls.host(from))) return false;
        heldNavigation = target;
        return true;
    }

    /** Shows the progress bar from the moment a page is asked for, not from the moment it answers. */
    void begin() {
        earlyFinish = null;
        rejectedNavigation = rejectedStart = null;
        documentVisible = false;
        heldNavigation = null;
        starting = true;
        progress = FIRST_PROGRESS;
        a.onTabChanged(this);
    }

    void reload() {
        clickSite = null;
        if (deferred) {
            restoreFromCache = false;
            // A preview has no document for WebView.reload(). Make its first load a refresh.
            bypassCacheForLoad();
            load(pendingUrl);
            return;
        }
        if (web == null) return;
        setCacheOnly(false);
        web.reload();
        begin();
    }

    private void bypassCacheForLoad() {
        cacheOnly = false;
        bypassCache = true;
        view().getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE);
    }

    private void setCacheOnly(boolean enabled) {
        if (cacheOnly == enabled) return;
        cacheOnly = enabled;
        web.getSettings().setCacheMode(enabled ? WebSettings.LOAD_CACHE_ONLY : WebSettings.LOAD_DEFAULT);
    }

    /** Keep the previous thumbnail until a cached page is actually available to draw. */
    boolean awaitingCache() {
        return cacheOnly && (!documentVisible || busy());
    }

    void stop() {
        if (web == null) return;
        earlyFinish = null;
        cancelReadingClick();
        web.stopLoading();
        starting = false;
        a.onTabChanged(this);
    }

    boolean busy() {
        return loading || starting;
    }

    /** Wide enough to be seen on a 2dp line; the engine's own first values are smaller. */
    static final int FIRST_PROGRESS = 12;

    void destroyWeb() {
        webFont.reset();
        earlyFinish = null;
        clickSite = null;
        committedPage = null;
        documentVisible = false;
        desktopScale = bypassCache = cacheOnly = false;
        cancelReadingClick();
        sniffSeq++;
        scripts.reset();
        pageSeq++;
        sniffed = null;
        shelfDetailOffered = false;
        referringProfile = null;
        loading = starting = false;
        if (web == null) return;
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        web.stopLoading();
        web.setWebViewClient(null);
        web.setWebChromeClient(null);
        web.destroy();
        web = null;
    }

    void applyNight() {
        if (web != null) web.evaluateJavascript(NIGHT_JS + "(" + App.prefs().getBoolean("web_night", false) + ")", null);
    }

    void readPageColor() {
        if (web == null || pendingColorDocument == pageSeq || !web.getSettings().getJavaScriptEnabled()) return;
        int document = pageSeq;
        pendingColorDocument = document;
        web.evaluateJavascript("(function(){var m=document.querySelector('meta[name=theme-color]'),"
                + "colors=[m&&m.content,document.body&&getComputedStyle(document.body).backgroundColor,"
                + "getComputedStyle(document.documentElement).backgroundColor],canvas=document.createElement('canvas');"
                + "canvas.width=canvas.height=1;var ctx=canvas.getContext('2d');"
                + "for(var i=0;i<colors.length;i++){if(!colors[i]||!CSS.supports('color',colors[i]))continue;"
                + "ctx.fillStyle=colors[i];ctx.fillRect(0,0,1,1);var p=ctx.getImageData(0,0,1,1).data;"
                + "if(p[3])return Array.prototype.join.call(p,',')}return ''})()", raw -> {
            if (pendingColorDocument == document) pendingColorDocument = -1;
            if (web == null || document != pageSeq) return;
            String[] rgba = WebFetcher.decodeJs(raw).split(",");
            if (rgba.length != 4 || "0".equals(rgba[3])) {
                pageColor = 0;
                if (a.current() == this) a.updateChromeColor();
                return;
            }
            try {
                pageColor = android.graphics.Color.rgb(Integer.parseInt(rgba[0]), Integer.parseInt(rgba[1]), Integer.parseInt(rgba[2]));
                if (a.current() == this) a.updateChromeColor();
            } catch (NumberFormatException ignored) {}
        });
    }

    private String readingDestination;
    // WebView 44 can send title, finish, start, commit in that order for a fast page.
    private String earlyFinish;
    // Older WebViews can report starts for both legs of an already refused redirect,
    // sometimes after the finish callback. Neither leg replaced the displayed page.
    private String rejectedNavigation, rejectedStart;
    // evaluateJavascript clicks have no WebView gesture flag. Still enforce the source click policy.
    private volatile String readingClickSite;
    // WebView can report a main-frame HTTP error before onPageStarted or after onPageFinished.
    private boolean readingError;
    // A scheduled sniff of the old document must not satisfy a pending button click.
    private int readingSource = -1;

    /** Native reader taps bypass shouldOverrideUrlLoading. Check the source before leaving it. */
    boolean allowReadingLink(String from, String next) {
        if (!AdBlocker.http(next)) return false;
        if (!offSiteClick(from, next) && !AdBlocker.shouldBlockNavigation(next, from, true, false)) return true;
        blockedRedirect(next);
        return false;
    }

    void loadReadingPage(String from, String next) {
        readingSource = pageSeq;
        load(next);
        clickSite = from;
        readingDestination = next;
    }

    void awaitReadingClick(boolean scripted) {
        rejectedNavigation = rejectedStart = null;
        readingSource = pageSeq;
        readingDestination = address();
        readingClickSite = scripted ? readingDestination : null;
        readingError = false;
    }

    void cancelReadingClick() {
        readingDestination = null;
        readingClickSite = null;
        readingError = false;
    }

    private void restoreCommittedPage() {
        if (web != null && committedPage != null && (loading || starting)) {
            if (loading && !documentVisible) blocked += blockedBeforeLoad;
            url = pageAddress(committedPage);
            pageHost = Urls.host(url);
            title = web.getTitle() == null ? "" : web.getTitle();
            navUrl = clickSite = null;
            loading = starting = false;
            documentVisible = true;
        }
    }

    private void navigationBlocked(String target) {
        earlyFinish = null;
        rejectedNavigation = target;
        rejectedStart = navUrl;
        navUrl = clickSite = null;
        if (!documentVisible) {
            if (committedPage != null) restoreCommittedPage();
            else {
                // A newly opened tab can hit the redirect before even its first start.
                starting = loading = false;
            }
        }
        if (readingDestination != null) a.reading.blocked(this);
    }

    void readChangedText() {
        if (readingDestination == null || pageSeq != readingSource) return;
        readingSource = -1;
        sniffed = null;
        scheduleSniff(100, 2);
    }

    private boolean tapsInstalled;

    private void configurePageTaps() {
        if (!web.getSettings().getJavaScriptEnabled()) return;
        int divisor = WebPaging.tapDivisor();
        if (divisor > 0 || tapsInstalled) WebPaging.configureTaps(web, divisor);
        tapsInstalled = divisor > 0;
    }

    void injectFilters() {
        final String page = url;
        if (web == null || !documentVisible || !web.getSettings().getJavaScriptEnabled() || !AdBlocker.http(page)) return;
        if (!AdBlocker.isOn(Urls.host(page))) {
            if (filterDocument == pageSeq) {
                filterDocument = -1;
                web.evaluateJavascript("if(window.__nsStop)window.__nsStop();"
                        + "if(window.__candyClearFilters)window.__candyClearFilters();", null);
            }
            return;
        }
        int generation = AdFilterLists.generation();
        final boolean strict = AdBlocker.isStrict(pageHost);
        final boolean automatic = AdBlocker.automaticHiding();
        final int seq = pageSeq;
        boolean updateDocument = filterDocument == seq;
        if (updateDocument && filterGeneration == generation && filterStrict == strict && filterAutomatic == automatic) return;
        filterDocument = seq;
        filterGeneration = generation;
        filterStrict = strict;
        filterAutomatic = automatic;
        final WebView target = web;
        App.IO.execute(() -> {
            try {
                String js = AdBlocker.cosmeticScript(page, strict, automatic, updateDocument);
                if (js != null) App.MAIN.post(() -> {
                    if (web == target && seq == pageSeq && filterDocument == seq && filterGeneration == generation && filterStrict == strict
                            && AdBlocker.automaticHiding() == automatic && AdBlocker.isOn(Urls.host(page)))
                        target.evaluateJavascript(js, null);
                });
            } catch (org.json.JSONException e) { android.util.Log.w("AdBlocker", "Cosmetic rules", e); }
        });
    }

    private void inject() {
        configurePageTaps();
        if (documentVisible) webFont.apply(web);
        if (desktopMode()) web.evaluateJavascript(DESKTOP_VIEWPORT, null);
        if (a.current() == this) a.schedulePageColor();
        injectFilters();
        cosmeticInjected = true;
        if (App.prefs().getBoolean("web_night", false)) applyNight();
    }

    static boolean linksInNewTabs() {
        return App.prefs().getBoolean("links_new_tab", false);
    }

    private boolean samePageAnchor(String u, String from) {
        return from != null && u.contains("#") && Urls.stripFragment(u).equals(Urls.stripFragment(from));
    }

    // Only a navigation replacing this document may take the restored tab online.
    private void allowLinkLoad(String u, String from) {
        if (cacheOnly && !samePageAnchor(u, from)) setCacheOnly(false);
    }

    private boolean openLinkInNewTab(String u, String from) {
        if (samePageAnchor(u, from)) return false;
        Tab child = a.openLinkInNewTab(this, u);
        if (child == null) return false;
        child.clickSite = clickSite;
        clickSite = null;
        navUrl = null;
        return true;
    }

    static boolean offSiteClick(String from, String target) {
        return from != null && target != null && StrictSites.CLICK.enabled(from)
                && !Urls.stripFragment(from).equals(Urls.stripFragment(target)) && !Urls.sameSite(from, target);
    }

    private boolean blockClick(String from, String target) {
        if (!offSiteClick(from, target)) return false;
        navigationBlocked(target);
        blocked++;
        a.onTabChanged(this);
        return true;
    }

    final class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String u) {
            WebView.HitTestResult hit = view.getHitTestResult();
            String from = view.getUrl();
            // Android 6 has neither a gesture flag nor a redirect flag.
            boolean linkHit = hit != null && (hit.getType() == WebView.HitTestResult.SRC_ANCHOR_TYPE
                    || hit.getType() == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE);
            // HitTestResult outlives the tap. A timer on an already displayed page is not
            // a user click, even when the last thing touched was a link.
            boolean exact = linkHit && u.equals(hit.getExtra());
            boolean strict = strictNavigation();
            boolean gesture = (!strict || exact) && ((LinkWebView) view).consumeLinkTap(u, true);
            String source = readingClickSite != null ? readingClickSite : gesture ? from : clickSite;
            if (blockClick(source, u)) return true;
            boolean redirect = !documentVisible && !gesture;
            if (strict && !gesture) return true;
            if (from != null && AdBlocker.shouldBlockNavigation(u, from, gesture, redirect)) {
                navigationBlocked(u);
                blockedRedirect(u);
                return true;
            }
            if (from != null && !gesture && !redirect && AdBlocker.http(u) && guardNovelRedirect(from, u)) return true;
            clickSite = source;
            if (gesture && linkHit && a.current() == Tab.this && a.offerScript(u)) return true;
            if (gesture && linkHit && (exact || hit.getType() == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)
                    && openLinkInNewTab(u, from)) return true;
            if (gesture) allowLinkLoad(u, from);
            if (gesture) navUrl = u;
            rejectedNavigation = rejectedStart = null;
            heldNavigation = null;
            return false;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            final String u = request.getUrl().toString();
            boolean userGesture = request.hasGesture();
            boolean gesture = userGesture;
            boolean redirect = android.os.Build.VERSION.SDK_INT >= 24 && request.isRedirect();
            if (request.isForMainFrame()) {
                if (redirect) {
                    if (blockClick(clickSite, u) || (strictNavigation() && clickSite == null)) return true;
                } else {
                    String from = view.getUrl();
                    if ((gesture || readingClickSite != null) && blockClick(from, u)) return true;
                    if (strictNavigation()) {
                        if (!((LinkWebView) view).consumeLinkTap(u, gesture)) return true;
                        if (!gesture && blockClick(from, u)) return true;
                        gesture = true;
                    }
                    clickSite = gesture ? from : readingClickSite;
                }
            }
            if (!u.startsWith("http://") && !u.startsWith("https://")) {
                if (u.startsWith("content:")) return true;
                if (isDocumentFile(u)) return !request.isForMainFrame();
                if (u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:")) return false;
                if (u.startsWith("file:")) return !isOfflinePage(u);
                if (request.hasGesture() && request.isForMainFrame()) a.askOpenApp(u);
                return true; // pages never launch other apps on their own
            }
            if (!request.isForMainFrame()) return false;
            String cur = view.getUrl();
            final String real = hijackedFrom(view, u, cur, userGesture, redirect);
            if (real != null) {
                if (!App.prefs().getBoolean("mute_ad_toasts", false)) App.toast(a.getString(R.string.blocked_hijack, Urls.host(u)));
                blocked++;
                a.onTabChanged(Tab.this);
                view.post(() -> {
                    if (web != view) return;
                    if (userGesture && !redirect) {
                        if (openLinkInNewTab(real, cur)) return;
                        allowLinkLoad(real, cur);
                    }
                    navUrl = real;
                    view.loadUrl(real);
                });
                return true;
            }
            if (cur != null && AdBlocker.shouldBlockNavigation(u, cur, gesture, redirect)) {
                navigationBlocked(u);
                blockedRedirect(u);
                return true;
            }
            if (cur != null && !gesture && !redirect && guardNovelRedirect(cur, u)) return true;
            if (gesture && !redirect && "GET".equals(request.getMethod())
                    && a.current() == Tab.this && a.offerScript(u)) return true;
            if (gesture && !redirect && "GET".equals(request.getMethod())
                    && openLinkInNewTab(u, cur)) return true;
            rejectedNavigation = rejectedStart = null;
            heldNavigation = null;
            if (gesture && !redirect) allowLinkLoad(u, cur);
            applySite(u);
            return false;
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
            readingFailed(view, request);
        }

        private void readingFailed(WebView view, WebResourceRequest request) {
            if (view != web || !request.isForMainFrame() || readingDestination == null) return;
            if (busy() || readingSource == pageSeq) {
                readingError = true;
                return;
            }
            // WebView 44 can finish a 503 page before delivering its status. No further finish
            // callback will release the reader. Ignore late errors from a different document.
            String current = view.getUrl();
            if (current != null && Urls.stripFragment(current).equals(Urls.stripFragment(request.getUrl().toString())))
                a.reading.failed(Tab.this);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            readingFailed(view, request);
            if (web != view || !cacheOnly || !request.isForMainFrame()
                    || !error.getDescription().toString().contains("ERR_CACHE_MISS")) return;
            // Discard the error document before it can replace the saved preview or enter history.
            pendingUrl = url.isEmpty() ? request.getUrl().toString() : url;
            url = "";
            deferred = true;
            destroyWeb();
            a.onTabChanged(Tab.this);
        }

        @Override
        public void onPageStarted(WebView view, String u, Bitmap favicon) {
            if (view != web) return;
            if (u != null && (u.equals(rejectedStart) || !u.equals(view.getUrl())
                    && (u.equals(rejectedNavigation) || readingDestination != null && offSiteClick(clickSite, u)))) return;
            String finished = earlyFinish;
            earlyFinish = null;
            rejectedNavigation = rejectedStart = null;
            // A chain of HTTP redirects may report several starts before any document commits.
            if (!loading || documentVisible) {
                blockedBeforeLoad = blocked;
                blocked = 0;
            }
            readingClickSite = null;
            webFont.reset();
            documentVisible = false;
            pageColor = 0;
            hideReadButton = hideDiscovery = onShelf = false;
            u = pageAddress(u);
            if (u == null || u.startsWith("about:")) url = url.startsWith("view-source:") ? url : "";
            else url = u;
            pageHost = Urls.host(url);
            if (!cacheOnly) title = "";
            // Keep the last confirmed icon and URL together to recognize stale callbacks.
            pendingIcon = null;
            progress = Math.max(progress, FIRST_PROGRESS);
            loading = true;
            starting = false;
            cosmeticInjected = false;
            if (!incognito && !linksTo(referringProfile, url)) {
                PageResult from = sniffed;
                if (!linksTo(from, url) && parent != null && !parent.incognito) from = parent.sniffed;
                referringProfile = linksTo(from, url) ? from : null;
            }
            sniffed = null;
            shelfDetailOffered = false;
            sniffSeq++;
            scripts.reset();
            pageSeq++;
            readAfterSniff = false;
            if (readingDestination != null && !readingDestination.equals(url)
                    && !Urls.sameSite(url, readingDestination)) cancelReadingClick();
            sniffPending = false;
            heldNavigation = null;
            a.onTabChanged(Tab.this);
            if (finished != null && finished.equals(u) && web == view && finished.equals(view.getUrl())
                    && view.getProgress() == 100) finishPage(view, finished);
        }

        @Override
        public void onPageCommitVisible(WebView view, String u) {
            if (web != view || u == null || !u.equals(view.getUrl())) return;
            if (!documentVisible) ((LinkWebView) view).clearTap();
            documentVisible = true;
            committedPage = u;
            scripts.committed(u);
            rememberIcon(view);
            clickSite = null;
            inject();
            // the new document is in place from here on: before, the script would still answer for the old one
            if (u != null && u.startsWith("http")) watchDom(pageSeq, 0);
        }

        @Override
        public void onPageFinished(WebView view, String u) {
            if (web != view || u == null) return;
            // Older WebViews can start AND finish a rejected redirect or POST (204) without
            // replacing the document. Keep its address, source-site rules and existing block count.
            if (!u.equals(view.getUrl())) {
                if (loading && u.equals(url) && committedPage != null && committedPage.equals(view.getUrl())) {
                    restoreCommittedPage();
                    a.onTabChanged(Tab.this);
                }
                return;
            }
            if (!loading && AdBlocker.http(u)) {
                // Wait for the matching start so scripts, history and reading belong to the new
                // document. A fragment change can legitimately finish without a start.
                earlyFinish = u;
                int document = pageSeq;
                boolean duplicate = documentVisible && !starting && u.equals(committedPage);
                App.MAIN.postDelayed(() -> {
                    if (view != web || document != pageSeq || !u.equals(earlyFinish)) return;
                    earlyFinish = null;
                    if (!duplicate && u.equals(view.getUrl())) finishPage(view, u);
                }, 250);
                return;
            }
            finishPage(view, u);
        }

        private void finishPage(WebView view, String u) {
            earlyFinish = null;
            committedPage = u;
            // When finish comes first, clear the previous page's tap now. A later commit
            // callback must not consume a tap the user has already made on this page.
            if (!documentVisible) ((LinkWebView) view).clearTap();
            documentVisible = true;
            loading = starting = false;
            if (bypassCache) {
                bypassCache = false;
                view.getSettings().setCacheMode(cacheOnly ? WebSettings.LOAD_CACHE_ONLY : WebSettings.LOAD_DEFAULT);
            }
            navUrl = clickSite = null; // a late commit must not leave the previous click active
            if (u != null && !u.startsWith("about:")) url = pageAddress(u);
            rememberIcon(view);
            String t = view.getTitle();
            title = t == null || t.equals(u) || t.startsWith("http") ? "" : t;
            a.onTabChanged(Tab.this);
            if (readingError && readingDestination != null) a.reading.failed(Tab.this);
            if (!u.startsWith("http")) {
                if (isOfflinePage(u)) inject();
                if (readingDestination != null && readingDestination.equals(url) && readingSource != pageSeq)
                    a.reading.updated(Tab.this);
                return;
            }
            inject();
            if (web == view) scripts.stage(u, UserScripts.LOAD);
            final String pageTitle = title;
            if (!incognito) App.IO.execute(() -> Db.addHistory(u, pageTitle));
            if (readingDestination != null && a.current() == Tab.this && Urls.sameSite(u, readingDestination)) {
                scheduleSniff(0, 0);
            } else if (App.prefs().getBoolean("auto_sniff", true)) {
                sniffPending = true;
                scheduleSniff(250, 0);
            }
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String u, boolean isReload) {
            if (view != web) return;
            if (u != null && !u.startsWith("about:") && !u.startsWith("data:")) url = pageAddress(u);
            a.onTabChanged(Tab.this);
            if (web == view && u != null) scripts.changed(u);
            // single-page sites change the URL without a page load
            if (!loading && sniffed != null && u != null && !Urls.normalize(u).equals(Urls.normalize(sniffed.url))) {
                sniffed = null;
                a.onTabChanged(Tab.this);
                if (App.prefs().getBoolean("auto_sniff", true)) scheduleSniff(900, 0);
            }
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            String u = request.getUrl().toString();
            WebResourceResponse font = webFont.intercept(request, u);
            if (font != null) return font;
            // WebView bypasses shouldOverrideUrlLoading for form POSTs. A 204 keeps the current document.
            if (request.isForMainFrame() && "POST".equals(request.getMethod())) {
                String from = committedPage;
                boolean automatic = from != null && StrictSites.NAVIGATION.enabled(from)
                        && (!request.hasGesture() || !((LinkWebView) view).consumeTap());
                if (automatic || ((request.hasGesture() || readingClickSite != null) && offSiteClick(from, u))) {
                    view.post(() -> {
                        if (web == view) {
                            navigationBlocked(u);
                            blocked++;
                            a.onTabChanged(Tab.this);
                        }
                    });
                    return new WebResourceResponse("text/plain", "utf-8", 204, "No Content", null, null);
                }
                clickSite = request.hasGesture() ? from : readingClickSite;
            }
            if (isDocumentFile(u)) {
                if (request.isForMainFrame()) {
                    try {
                        InputStream in = a.getContentResolver().openInputStream(localDocument);
                        if (in != null) return new WebResourceResponse("text/html", null, in);
                    } catch (java.io.IOException | SecurityException ignored) {
                    }
                    App.MAIN.post(() -> {
                        if (!a.isDestroyed() && a.current() == Tab.this && web == view)
                            App.toast(a.getString(R.string.local_page_denied));
                    });
                }
                return AdBlocker.emptyResponse();
            }
            if (u.startsWith("file:")) return isOfflinePage(u) ? null : AdBlocker.emptyResponse();
            WebResourceResponse filtered = AdBlocker.intercept(request, url);
            if (filtered != null) blocked++;
            return filtered;
        }

        @Override
        public void onReceivedSslError(WebView view, final SslErrorHandler handler, SslError error) {
            final String host = Urls.host(error.getUrl());
            if (a.isFinishing() || !host.equals(pageHost) || a.current() != Tab.this) {
                handler.cancel();
                return;
            }
            new AlertDialog.Builder(a)
                    .setMessage(a.getString(R.string.ssl_error) + "\n\n" + host)
                    .setPositiveButton(R.string.proceed, (d, w) -> {
                        sslBadHost = host;
                        handler.proceed();
                        a.onTabChanged(Tab.this);
                    })
                    .setNegativeButton(R.string.cancel, (d, w) -> handler.cancel())
                    .setOnCancelListener(d -> handler.cancel())
                    .show();
        }

        @Override
        public void onReceivedHttpAuthRequest(WebView view, final HttpAuthHandler handler, String host, String realm) {
            if (a.isFinishing() || a.current() != Tab.this) {
                handler.cancel();
                return;
            }
            LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = App.dp(20);
            box.setPadding(pad, App.dp(8), pad, 0);
            final EditText user = new EditText(a), pass = new EditText(a);
            user.setHint(R.string.username);
            user.setSingleLine(true);
            pass.setHint(R.string.password);
            pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            box.addView(user);
            box.addView(pass);
            new AlertDialog.Builder(a).setTitle(host).setMessage(realm).setView(box)
                    .setPositiveButton(R.string.ok, (d, w) -> handler.proceed(user.getText().toString(), pass.getText().toString()))
                    .setNegativeButton(R.string.cancel, (d, w) -> handler.cancel())
                    .setOnCancelListener(d -> handler.cancel())
                    .show();
        }

        @Override
        public void onFormResubmission(WebView view, final Message dontResend, final Message resend) {
            if (a.isFinishing() || a.current() != Tab.this) {
                dontResend.sendToTarget();
                return;
            }
            new AlertDialog.Builder(a).setMessage(R.string.resubmit_form)
                    .setPositiveButton(R.string.ok, (d, w) -> resend.sendToTarget())
                    .setNegativeButton(R.string.cancel, (d, w) -> dontResend.sendToTarget())
                    .setOnCancelListener(d -> dontResend.sendToTarget())
                    .show();
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // the renderer crashed or was killed for memory: drop the view, keep the tab
            App.MAIN.post(() -> a.onTabCrashed(Tab.this));
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage message) {
            return scripts.console(message) || super.onConsoleMessage(message);
        }
        @Override
        public void onProgressChanged(WebView view, int p) {
            if (view != web) return;
            // link taps, history moves and redirects report progress before onPageStarted: that is a load too
            if (p >= 100) starting = false;
            else if (!loading) starting = true;
            progress = Math.max(p, FIRST_PROGRESS);
            if (p >= 35 && !cosmeticInjected && loading) inject();
            a.onTabChanged(Tab.this);
        }

        @Override
        public void onReceivedTitle(WebView view, String t) {
            if (view != web) return;
            title = t == null || t.startsWith("http") || t.startsWith("about:") ? "" : t;
            a.onTabChanged(Tab.this);
        }

        @Override
        public void onReceivedIcon(WebView view, Bitmap bitmap) {
            if (view != web || !url.equals(view.getUrl())) return;
            pendingIcon = bitmap; // A fast icon may arrive before the document commits.
            rememberIcon(view);
        }

        /**
         * target=_blank and window.open(). Without a tap it is a pop-up and dropped; otherwise a throw-away view
         * learns the address first so ad pop-ups can be refused before a tab is opened.
         */
        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
            final boolean strict = strictNavigation();
            final LinkWebView source = (LinkWebView) view;
            final long tap = strict ? source.recentTap() : -1;
            if (!isUserGesture || AdBlocker.blocksPopups(pageHost)
                    || (strict && tap < 0)) {
                blocked++;
                a.onTabChanged(Tab.this);
                return false;
            }
            final String from = view.getUrl();
            final WebView probe = new WebView(a);
            probe.getSettings().setBlockNetworkLoads(true);
            probe.setWebViewClient(new WebViewClient() {
                private boolean handled;

                private void handle(String u) {
                    if (handled) return;
                    handled = true;
                    App.MAIN.post(probe::destroy);
                    if (web != source || blockClick(from, u)) return;
                    boolean ad = u == null || !u.startsWith("http")
                            || (from != null && AdBlocker.blockWindow(u, from, false, false, "popup"));
                    if (ad) {
                        if (!App.prefs().getBoolean("mute_ad_toasts", false)) App.toast(a.getString(R.string.blocked_popup));
                        blocked++;
                        a.onTabChanged(Tab.this);
                        return;
                    }
                    // A rejected popup must leave the click available for the page's ordinary link.
                    if (strict && !source.claimTap(tap)) return;
                    if (!linksInNewTabs() && App.prefs().getBoolean("new_window_same_tab", false)) {
                        load(u);
                        clickSite = from;
                    } else {
                        a.openTab(u, Tab.this, incognito, false).clickSite = from;
                    }
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView v, String u) {
                    handle(u);
                    return true;
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                    handle(request.getUrl().toString());
                    return true;
                }

                @Override
                public void onPageStarted(WebView v, String u, Bitmap favicon) {
                    v.stopLoading();
                    handle(u);
                }
            });
            ((WebView.WebViewTransport) resultMsg.obj).setWebView(probe);
            resultMsg.sendToTarget();
            return true;
        }

        @Override
        public void onCloseWindow(WebView window) {
            if (parent != null) a.closeTab(Tab.this);
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            a.showCustomView(view, callback);
        }

        @Override
        public void onHideCustomView() {
            a.hideCustomView();
        }

        @Override
        public Bitmap getDefaultVideoPoster() {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            return a.chooseFile(callback, params);
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            a.askLocation(Tab.this, origin, callback);
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            a.askMedia(Tab.this, request);
        }
    }

    // ------------------------------------------------------------------ sniffing

    void scheduleSniff(long delay, final int attempt) {
        if (readAfterSniff) return;
        final int seq = ++sniffSeq;
        App.MAIN.postDelayed(() -> sniff(seq, false, attempt), delay);
    }

    /**
     * A page is looked at twice (owner's request): two seconds after its markup has been read
     * (DOMContentLoaded), and again after its load event (onPageFinished). The first does not wait for
     * pictures and ad scripts, which on some sites never finish, so the reading-mode button no longer depends
     * on a page that "loads" for ever. This waits for the markup; it reads nothing from the network.
     */
    private void watchDom(final int seq, final int tries) {
        if (seq != pageSeq || web == null || !App.prefs().getBoolean("auto_sniff", true)) return;
        web.evaluateJavascript("document.readyState", v -> {
            if (seq != pageSeq || web == null) return;
            String state = WebFetcher.decodeJs(v);
            if (state.equals("interactive") || state.equals("complete")) {
                // A slow image can keep the load event pending past the first scripted jump.
                if (loading && sniffed == null) sniffPending = true;
                App.MAIN.postDelayed(() -> domScan(seq), 2000);
            } else if (state.equals("loading") && tries < 240) {
                App.MAIN.postDelayed(() -> watchDom(seq, tries + 1), 250);
            }
        });
    }

    private void domScan(int seq) {
        if (seq != pageSeq || web == null || sniffed != null || readAfterSniff) return;
        // while the page still loads, the look after the load event does the repeating
        sniff(++sniffSeq, false, loading ? 2 : 1);
    }

    /** The reading-mode button on a page that was not recognised (yet): look now, and read if it is a novel. */
    void sniffThenRead() {
        if (web == null || web.getUrl() == null || !web.getUrl().startsWith("http")) return;
        readAfterSniff = true;
        sniff(++sniffSeq, true, 9);
    }

    /** Hands the rendered DOM to the dual-engine sniffer on a background thread. */
    private void sniff(final int seq, final boolean manual, final int attempt) {
        if (seq != sniffSeq || web == null) return;
        final String u = web.getUrl();
        if (u == null || !u.startsWith("http")) return;
        web.evaluateJavascript(RenderedPage.BROWSER_SNAPSHOT, v -> {
            final String page = WebFetcher.decodeJs(v);
            final int cut = page.indexOf('\n');
            if (cut < 0 || !Urls.sameSite(u, page.substring(0, cut)) || seq != sniffSeq) {
                if (manual) App.toast(a.getString(R.string.sniff_none, 0, 0));
                if (seq == sniffSeq) {
                    readAfterSniff = false;
                    if (readingDestination != null && readingSource != pageSeq && !loading)
                        a.reading.failed(this);
                    settleHeldNavigation(false);
                }
                return;
            }
            final String shownUrl = page.substring(0, cut), html = page.substring(cut + 1);
            App.IO.execute(() -> {
                if (manual) dumpForDebugging(shownUrl, html);
                PageResult r;
                try {
                    r = App.SNIFFER.analyzeReadingPage(shownUrl, html);
                } catch (Throwable t) {
                    android.util.Log.w("Sniffer", t);
                    r = null;
                }
                final PageResult result = r;
                App.MAIN.post(() -> onSniffed(seq, result, manual, attempt));
            });
        });
    }

    /** Debuggable builds keep the DOM of manually sniffed pages so misdetections can be replayed in tests. */
    private void dumpForDebugging(String u, String html) {
        if ((a.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        try {
            File dir = new File(a.getFilesDir(), "sniff");
            dir.mkdirs();
            File f = new File(dir, System.currentTimeMillis() + ".html");
            try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(f), "UTF-8")) {
                w.write("<!--URL:" + u + "-->\n");
                w.write(html);
            }
        } catch (Exception ignored) {
        }
    }

    private void settleHeldNavigation(boolean novel) {
        sniffPending = false;
        String held = heldNavigation;
        heldNavigation = null;
        if (held == null || web == null) return;
        if (novel || strictNavigation()) blockedRedirect(held);
        else load(held);
    }

    private void blockedRedirect(String target) {
        if (!App.prefs().getBoolean("mute_ad_toasts", false))
            App.toast(a.getString(R.string.blocked_redirect, Urls.host(target)));
        blocked++;
        a.onTabChanged(this);
    }

    private void onSniffed(int seq, PageResult r, boolean manual, int attempt) {
        if (seq != sniffSeq || web == null) return;
        final boolean read = manual && readAfterSniff;
        if (manual) readAfterSniff = false;
        settleHeldNavigation(r != null && r.isNovel());
        if (r != null && r.isNovel()) {
            sniffed = r;
            if (a.current() == this) PageCover.capture(this, r.book.cover, 0);
            shelfDetailOffered = false;
            offerShelfDetail();
            if (r.confidence() >= 70 && !RuleStore.isNovelHost(pageHost)) {
                RuleStore.addNovelHost(pageHost);
                cosmeticInjected = false;
                inject(); // re-run in strict mode now that the site is known
            }
            a.onTabChanged(this);
            if (readingDestination != null && !readingError && readingSource != pageSeq) {
                readingDestination = null;
                a.reading.updated(this);
            } else if (read) a.readFrom(this);
            return;
        }
        if (readingDestination != null && !readingError && readingSource != pageSeq && (attempt >= 2 || !loading && attempt >= 1)) {
            readingDestination = null;
            a.reading.updated(this);
        }
        if (manual) {
            if (read) {
                sniffed = null;
                a.onTabChanged(this);
            }
            App.toast(a.getString(R.string.sniff_none, r == null ? 0 : r.chapterScore, r == null ? 0 : r.detailScore));
        } else if (attempt < 2) {
            // content rendered late by script: look again
            App.MAIN.postDelayed(() -> sniff(seq, false, attempt + 1), attempt == 0 ? 1500 : 3500);
        }
    }

    private void offerShelfDetail() {
        final PageResult detail = sniffed;
        if (shelfDetailOffered || detail == null || detail.type != PageResult.Type.DETAIL || a.current() != this) return;
        shelfDetailOffered = true;
        final PageResult profile = referringProfile;
        App.IO.execute(() -> {
            if (!incognito) Library.observeShelfDetail(detail, profile);
            updateShelfMark(detail);
        });
    }

    void updateShelfMark(PageResult detail) {
        boolean marked = Library.isShelfDetail(detail);
        App.MAIN.post(() -> {
            if (sniffed != detail || web == null) return;
            onShelf = marked;
            a.onTabChanged(this);
        });
    }

    private static boolean linksTo(PageResult profile, String catalogue) {
        return profile != null && profile.type == PageResult.Type.DETAIL && profile.moreTocUrl != null
                && profile.moreTocUrl.equals(Urls.stripFragment(catalogue));
    }
}
