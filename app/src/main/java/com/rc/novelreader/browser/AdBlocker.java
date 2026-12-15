package com.rc.novelreader.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.WebResourceResponse;

import com.rc.novelreader.App;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.util.Urls;

import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** WebView integration for filter lists, user page marks and novel-site navigation safeguards. */
public final class AdBlocker {
    private AdBlocker() {}
    private static volatile String cosmeticJs = "";
    private static final Set<String> siteOff = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static volatile boolean enabled = true, cosmetic = true, strict = true;
    private static volatile AdPageRules markedPages = new AdPageRules(Collections.emptySet());
    private static volatile boolean blockPopups;

    private static final Pattern AD_PATH = Pattern.compile(
            "(?i)[/._\\-](ads?|adv|adverts?|advertising|adserver|adsense|adframe|popunder|popads?|banner_?ads?|ad_?code|adjs|gg)[/._\\-]");
    /** Third parties that novel sites legitimately depend on (libraries, captchas, anti-bot checks). */
    private static final Pattern CDN = Pattern.compile(
            "(?i)jquery|bootcdn|bootcss|cloudflare|jsdelivr|googleapis|gstatic|unpkg|staticfile|cdnjs|baomitu|recaptcha|hcaptcha"
                    + "|geetest|aliyuncs|qiniu|alicdn|bdimg|bdstatic|fonts\\.|polyfill|disqus|gravatar|wp\\.com");

    public static void init(final Context ctx) {
        if (!BuildConfig.ADBLOCK) return;
        reload();
        siteOff.addAll(App.prefs().getStringSet("adblock_off_hosts", new HashSet<String>()));
        App.IO.execute(() -> {
            try {
                cosmeticJs = RuleStore.readAsset(ctx, "cosmetic.js");
            } catch (Exception e) {
                android.util.Log.e("AdBlocker", "assets", e);
            }
        });
    }

    public static Set<String> sitesOff() {
        return new java.util.TreeSet<>(siteOff);
    }

    /** Re-reads the switches from preferences. */
    public static synchronized void reload() {
        if (!BuildConfig.ADBLOCK) return;
        SharedPreferences p = App.prefs();
        enabled = p.getBoolean("adblock", true);
        cosmetic = p.getBoolean("cosmetic", true);
        strict = p.getBoolean("aggressive", true);
        blockPopups = p.getBoolean("block_popups", false);
        markedPages = new AdPageRules(p.getStringSet("marked_ad_pages", Collections.emptySet()));
    }

    public static Set<String> markedPages() {
        return new java.util.TreeSet<>(markedPages.entries);
    }

    static boolean isMarked(String url) {
        return matchingRule(url) != null;
    }

    static String matchingRule(String url) {
        return markedPages.match(url);
    }

    public static synchronized void setMarked(String url, boolean marked) {
        boolean exact = url.startsWith("https://") || url.startsWith("http://");
        if (!exact && !url.startsWith(AdPageRules.HOST) && !url.startsWith(AdPageRules.PORT)
                && !url.startsWith(AdPageRules.REGEX)) return;
        Set<String> next = new HashSet<>(markedPages.entries);
        String address = exact ? Urls.stripFragment(url) : url;
        if (marked) next.add(address);
        else next.remove(address);
        App.prefs().edit().putStringSet("marked_ad_pages", next).apply();
        markedPages = new AdPageRules(next);
    }

    static boolean blocksPopups(String pageHost) {
        return blockPopups && isOn(pageHost);
    }

    public static boolean isOn(String pageHost) {
        return BuildConfig.ADBLOCK && enabled && !siteOff.contains(pageHost);
    }

    public static boolean isSiteOff(String pageHost) {
        return siteOff.contains(pageHost);
    }

    public static void setSiteOff(String pageHost, boolean off) {
        if (off) siteOff.add(pageHost);
        else siteOff.remove(pageHost);
        App.prefs().edit().putStringSet("adblock_off_hosts", new HashSet<>(siteOff)).apply();
    }

    /** Strict rules apply on this page (a recognised novel site with blocking enabled). */
    public static boolean isStrict(String pageHost) {
        return strict && isOn(pageHost) && RuleStore.isNovelHost(pageHost);
    }

    /** Strict mode would apply here if the site turned out to be a novel site. */
    public static boolean strictPossible(String pageHost) {
        return strict && isOn(pageHost);
    }

    /** WebView resolves request destinations when it exposes Sec-Fetch-Dest. Older versions
     * provide only Accept and the URL, which cannot identify every extensionless script or XHR. */
    static String resourceType(String url, Map<String, String> headers) {
        String dest = header(headers, "Sec-Fetch-Dest").toLowerCase(java.util.Locale.ROOT);
        switch (dest) {
            case "script": case "worker": case "sharedworker": case "serviceworker": return "script";
            case "image": return "image";
            case "style": return "stylesheet";
            case "font": return "font";
            case "iframe": case "frame": case "document": return "subdocument";
            case "video": case "audio": case "track": return "media";
            case "object": case "embed": return "object";
            case "empty": return "xmlhttprequest";
        }
        String accept = header(headers, "Accept").toLowerCase(java.util.Locale.ROOT);
        if (accept.startsWith("image/")) return "image";
        if (accept.startsWith("text/css")) return "stylesheet";
        if (accept.startsWith("text/html")) return "subdocument";
        if (accept.startsWith("font/")) return "font";
        if (accept.startsWith("audio/") || accept.startsWith("video/")) return "media";
        if (accept.contains("json") || "XMLHttpRequest".equalsIgnoreCase(header(headers, "X-Requested-With")))
            return "xmlhttprequest";
        String path = Urls.path(url).toLowerCase(java.util.Locale.ROOT);
        switch (path.substring(path.lastIndexOf('.') + 1)) {
            case "js": case "mjs": return "script";
            case "css": return "stylesheet";
            case "jpg": case "jpeg": case "png": case "webp": case "avif": case "gif": case "svg": case "ico": return "image";
            case "woff": case "woff2": case "ttf": case "otf": case "eot": return "font";
            case "mp4": case "webm": case "mp3": case "ogg": case "m3u8": return "media";
            case "html": case "htm": return "subdocument";
            default: return "other";
        }
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers != null) for (Map.Entry<String, String> h : headers.entrySet())
            if (name.equalsIgnoreCase(h.getKey()) && h.getValue() != null) return h.getValue();
        return "";
    }

    static boolean http(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    public static WebResourceResponse intercept(android.webkit.WebResourceRequest request, String page) {
        if (!BuildConfig.ADBLOCK) return null;
        String url = request.getUrl().toString();
        if (!http(url) || !isOn(Urls.host(request.isForMainFrame() ? url : page))) return null;
        // The first document can contain an immediate inline redirect without any subresource
        // requests. Finish local initialization on WebView's I/O thread before that script runs.
        AdFilterLists.awaitReady();
        if (request.isForMainFrame()) return null;
        String decision = decision(url, page, request.getRequestHeaders(), request.getMethod());
        if (decision == null || decision.equals("allow")) return null;
        if (decision.startsWith("data:")) {
            int split = decision.indexOf(";base64,");
            if (split > 5) {
                try {
                    byte[] data = android.util.Base64.decode(decision.substring(split + 8), android.util.Base64.DEFAULT);
                    return new WebResourceResponse(decision.substring(5, split), null, new ByteArrayInputStream(data));
                } catch (IllegalArgumentException ignored) {}
            }
        }
        return emptyResponse();
    }

    static String decision(String url, String page, Map<String, String> headers, String method) {
        if (!BuildConfig.ADBLOCK) return null;
        if (isMarked(url)) return "block";
        String source = header(headers, "Referer");
        if (!http(source)) source = page;
        if (!http(source)) return null;
        String type = resourceType(url, headers);
        String result = FilterEngine.match(url, source, type, method);
        if (result != null) return result;
        String pageHost = Urls.host(page), host = Urls.host(url);
        if (Urls.registrable(host).equals(Urls.registrable(pageHost))) return null;
        if (AD_PATH.matcher(Urls.path(url)).find()) return "block";
        return isStrict(pageHost) && !CDN.matcher(host).find() && (type.equals("script") || type.equals("subdocument"))
                ? "block" : null;
    }

    public static boolean shouldBlockNavigation(String url, String pageUrl, boolean hasGesture, boolean isRedirect) {
        return blockWindow(url, pageUrl, hasGesture, isRedirect, "document");
    }

    static boolean blockWindow(String url, String pageUrl, boolean hasGesture, boolean isRedirect, String type) {
        String host = Urls.host(pageUrl);
        if (!isOn(host) || !http(url)) return false;
        if (isMarked(url)) return true;
        String result = FilterEngine.match(url, pageUrl, type, "GET");
        if (result != null) return !result.equals("allow");
        return isStrict(host) && !hasGesture && !isRedirect && !Urls.sameSite(url, pageUrl);
    }

    public static WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }

    static boolean automaticHiding() { return cosmetic; }

    static String cosmeticScript(String url, boolean strictPage, boolean automatic, boolean updateDocument)
            throws org.json.JSONException {
        AdFilterLists.awaitReady();
        int generation = AdFilterLists.generation();
        int version = automatic ? generation : ~generation;
        org.json.JSONObject rules;
        if (automatic) {
            String data = FilterEngine.pageRules(url);
            if (data == null) return null;
            rules = new org.json.JSONObject(data);
            if (!rules.has("css")) return null;
        } else {
            rules = AdFilterLists.manualElementRules(Urls.host(url), url, updateDocument);
            if (rules == null) return null;
        }
        String scriptlets = rules.optString("script");
        rules.remove("script");
        String overlays = automatic && (rules.optBoolean("generic") || strictPage)
                ? cosmeticJs.replace("__STRICT__", Boolean.toString(strictPage)) : "";
        return "(function(){if(location.href.split('#')[0]!==" + org.json.JSONObject.quote(Urls.stripFragment(url))
                + ")return;\n" + overlays + "\nif(window.__candyFilterVersion===" + version + ")return;"
                + "window.__candyFilterVersion=" + version + ";"
                + AdFilterLists.procedures() + "(" + rules + ");\n"
                + "const scriptletGlobals = Object.create(null);\n" + scriptlets + "\n})()";
    }
}
