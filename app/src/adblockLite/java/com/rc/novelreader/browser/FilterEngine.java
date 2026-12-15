package com.rc.novelreader.browser;

import com.rc.novelreader.util.Urls;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Java host filter. A request only walks the labels of its hostname, regardless of list size. */
final class FilterEngine implements AutoCloseable {
    private static volatile FilterEngine active;
    private static final Pattern DOMAIN = Pattern.compile(
            "(?i)^(@@)?\\|\\|([a-z0-9_-]+(?:\\.[a-z0-9_-]+)*\\.[a-z]{2,})\\^(\\$third-party)?$");
    private static final Pattern SCOPE = Pattern.compile("[a-z0-9_-]+(?:\\.[a-z0-9_-]+)*|\\[[a-f0-9:]+\\]");
    private static final Pattern CLASS = Pattern.compile("\\.[a-zA-Z_][a-zA-Z0-9_-]*");
    private static final Pattern AD_HOST = Pattern.compile(
            "(?:^|[.-])(?:ads|adserver|adservice|adnetwork|adverts|popads|popunder)[.-]");
    private static final Pattern BANNER = Pattern.compile("(?i)/banner(?:[-_]?[0-9]+x[0-9]+)?\\.gif$");
    // Same-site paths need a stronger signal than an ad-related word anywhere in the URL.
    private static final Pattern AD_FILE = Pattern.compile(
            "(?i)/(?:ads?|adserver|adframe|advertising|advertisement|banner[-_]?ads?|popunder|popads?)(?:/|\\.m?js$)");

    private final Set<String> hosts = new HashSet<>(), allowed = new HashSet<>();
    private final Set<String> thirdParty = new HashSet<>(), allowedThirdParty = new HashSet<>();
    private final Map<String, Set<String>> hidden = new HashMap<>(), visible = new HashMap<>();

    FilterEngine(byte[][] lists, int[] counts) throws IOException {
        for (int i = 0; i < lists.length; i++) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new ByteArrayInputStream(lists[i]), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    if (line.startsWith("\ufeff")) line = line.substring(1);
                    if (add(line.trim(), i == 0)) counts[i]++;
                }
            }
        }
    }

    private boolean add(String line, boolean bundled) {
        if (line.isEmpty() || line.length() > 4400 || line.startsWith("!")) return false;
        int split = line.indexOf("#@#");
        boolean exception = split >= 0;
        if (!exception) split = line.indexOf("##");
        if (split >= 0) {
            String scope = line.substring(0, split).toLowerCase(Locale.ROOT);
            if (!scope.isEmpty() && !SCOPE.matcher(scope).matches()) return false;
            String selector = line.substring(split + (exception ? 3 : 2));
            // Only packaged rules may use arbitrary selectors. A subscription cannot inject
            // declarations, external resources, procedural actions or scriptlets.
            if (!bundled && !CLASS.matcher(selector).matches() && !AdElementPicker.safeSelector(selector))
                return false;
            Map<String, Set<String>> index = exception ? visible : hidden;
            Set<String> rules = index.get(scope);
            if (rules == null) index.put(scope, rules = new HashSet<>());
            rules.add(selector);
            return true;
        }
        if (line.startsWith("#") || line.length() > 512) return false;
        Matcher plain = AdFilterLists.HOST.matcher(line);
        if (plain.matches()) {
            String host = plain.group(1).toLowerCase(Locale.ROOT);
            if (host.equals("localhost.localdomain")) return false;
            hosts.add(host);
            return true;
        }
        // Do not silently turn a path, resource option or domain restriction into a host ban.
        Matcher rule = DOMAIN.matcher(line);
        if (!rule.matches()) return false;
        boolean allow = rule.group(1) != null;
        Set<String> target = rule.group(3) == null ? (allow ? allowed : hosts)
                : (allow ? allowedThirdParty : thirdParty);
        target.add(rule.group(2).toLowerCase(Locale.ROOT));
        return true;
    }

    void publish() { active = this; }
    @Override public void close() { /* No native resources. */ }

    static String match(String url, String source, String type, String method) {
        FilterEngine rules = active;
        if (rules == null) return null;
        String host = Urls.host(url);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        boolean block = false;
        for (String h = host; h.indexOf('.') >= 0; h = h.substring(h.indexOf('.') + 1)) {
            if (rules.allowed.contains(h)) return "allow";
            if (rules.hosts.contains(h)) block = true;
            if ((rules.thirdParty.contains(h) || rules.allowedThirdParty.contains(h))
                    && !Urls.registrable(host).equals(Urls.registrable(Urls.host(source)))) {
                if (rules.allowedThirdParty.contains(h)) return "allow";
                block = true;
            }
        }
        if (block) return "block";
        if ("script".equals(type) || "image".equals(type) || "subdocument".equals(type)) {
            String path = Urls.path(url);
            if (AD_FILE.matcher(path).find()) return "block";
            if ((AD_HOST.matcher(host).find() || ("image".equals(type) && BANNER.matcher(path).find()))
                    && !Urls.sameSite(url, source)) return "block";
        }
        return null;
    }

    static String pageRules(String url) throws JSONException {
        FilterEngine rules = active;
        if (rules == null) return null;
        Set<String> selected = new HashSet<>(), except = new HashSet<>();
        String host = Urls.host(url);
        while (true) {
            Set<String> hide = rules.hidden.get(host), show = rules.visible.get(host);
            if (hide != null) selected.addAll(hide);
            if (show != null) except.addAll(show);
            if (host.isEmpty()) break;
            int dot = host.indexOf('.');
            host = dot < 0 ? "" : host.substring(dot + 1);
        }
        selected.removeAll(except);
        StringBuilder css = new StringBuilder();
        for (String selector : selected) css.append(selector).append("{display:none!important}\n");
        return new JSONObject().put("css", css.toString()).put("generic", true)
                .put("actions", new JSONArray()).toString();
    }
}
