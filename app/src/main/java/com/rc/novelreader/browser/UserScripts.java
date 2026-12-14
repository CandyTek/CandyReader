package com.rc.novelreader.browser;

import com.rc.novelreader.App;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import com.rc.novelreader.util.Urls;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Saved overrides and userscript headers. The visible scope is authoritative on every edit. */
public final class UserScripts {
    private UserScripts() {}

    public static final int START = 0, DOM = 1, LOAD = 2, DELAY = 3;
    public static final class Script {
        public String id = UUID.randomUUID().toString(), name = "", match = "*", exclude = "", code = "";
        public String group = "", source = "";
        public boolean on, enabled = true, privateTabs, favorite, pinned, tool, changes, close;
        public int timing = LOAD, delay = 1000;

        public boolean applies(String url) {
            return matches(match, url) && !matches(exclude, url);
        }

        public boolean allowed(String url, boolean incognito) {
            return enabled && (!incognito || privateTabs) && applies(url);
        }

        public JSONObject json() {
            try {
                return new JSONObject().put("id", id).put("name", name).put("code", code)
                        .put("match", match).put("exclude", exclude).put("on", on)
                        .put("enabled", enabled).put("private", privateTabs).put("group", group)
                        .put("favorite", favorite).put("pinned", pinned).put("tool", tool)
                        .put("timing", timing).put("delay", delay).put("changes", changes)
                        .put("source", source).put("close", close);
            } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        }

        public static Script from(JSONObject o) {
            Script s = new Script();
            String id = o.optString("id");
            if (id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) s.id = id;
            s.name = o.optString("name");
            s.code = o.optString("code");
            s.match = o.has("match") ? o.optString("match") : metadata(s.code).match;
            s.exclude = o.has("exclude") ? o.optString("exclude") : metadata(s.code).exclude;
            s.on = o.optBoolean("on", true); // old installs
            s.enabled = o.optBoolean("enabled", true);
            s.privateTabs = o.optBoolean("private");
            s.favorite = o.optBoolean("favorite");
            s.pinned = o.optBoolean("pinned");
            s.tool = o.optBoolean("tool");
            s.group = o.optString("group");
            s.timing = Math.max(START, Math.min(DELAY, o.optInt("timing", LOAD)));
            s.delay = Math.max(0, Math.min(600000, o.optInt("delay", 1000)));
            s.changes = o.optBoolean("changes");
            s.close = o.optBoolean("close");
            s.source = o.optString("source");
            return s;
        }

        public Script copy() { return from(json()); }

        public long recent() { return App.prefs().getLong("script_recent_" + id, 0); }
    }

    public static Script find(String id) {
        for (Script s : all()) if (s.id.equals(id)) return s;
        return null;
    }

    public static boolean paused(String url) {
        return App.prefs().getBoolean("scripts_paused", false) || sitePaused(url);
    }

    public static boolean sitePaused(String url) {
        return App.prefs().getStringSet("scripts_paused_sites", new HashSet<>()).contains(Urls.host(url));
    }

    static void pauseSite(String url, boolean pause) {
        Set<String> sites = new HashSet<>(App.prefs().getStringSet("scripts_paused_sites", new HashSet<>()));
        if (pause) sites.add(Urls.host(url)); else sites.remove(Urls.host(url));
        App.prefs().edit().putStringSet("scripts_paused_sites", sites).apply();
    }

    private static List<Script> cache;

    public static synchronized List<Script> all() {
        if (cache == null) {
            cache = new ArrayList<>();
            try {
                JSONArray arr = new JSONArray(App.prefs().getString("user_scripts", "[]"));
                boolean migrate = false;
                Set<String> ids = new HashSet<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Script s = Script.from(o);
                    if (!ids.add(s.id)) s.id = UUID.randomUUID().toString();
                    migrate |= !s.id.equals(o.optString("id"));
                    cache.add(s);
                }
                if (migrate) save();
            } catch (Exception ignored) {
            }
        }
        return cache;
    }

    public static synchronized void save() {
        JSONArray arr = new JSONArray();
        for (Script s : all()) arr.put(s.json());
        App.prefs().edit().putString("user_scripts", arr.toString()).apply();
    }

    private static final Pattern HEADER = Pattern.compile("(?ms)^[\\t \\uFEFF]*//[\\t ]*==UserScript==[\\t ]*\\r?\\n(.*?)^[\\t ]*//[\\t ]*==/UserScript==[\\t ]*\\r?$");
    private static final Pattern META = Pattern.compile("(?m)^[\\t ]*//[\\t ]*@([\\w:-]+)[\\t ]+([^\\r\\n]+)");

    public static final class Header {
        public String author = "", version = "", description = "", download = "", update = "", runAt = "";
        public final List<String> grants = new ArrayList<>(), requires = new ArrayList<>(),
                resources = new ArrayList<>(), unsupported = new ArrayList<>();
        public final Script defaults = new Script();

        public boolean dependencies() { return !requires.isEmpty() || !resources.isEmpty(); }
    }

    public static Script metadata(String code) { return parse(code).defaults; }

    public static Header parse(String code) {
        Header h = new Header();
        Script s = h.defaults;
        s.code = code;
        Matcher header = HEADER.matcher(code);
        if (!header.find()) return h;
        StringBuilder match = new StringBuilder(), exclude = new StringBuilder();
        Matcher m = META.matcher(header.group(1));
        while (m.find()) {
            String key = m.group(1), v = m.group(2).trim();
            switch (key) {
                case "name": if (s.name.isEmpty()) s.name = v; break;
                case "name:zh-CN": s.name = v; break;
                case "author": h.author = v; break;
                case "description": h.description = v; break;
                case "version": h.version = v; break;
                case "downloadURL": h.download = v; break;
                case "updateURL": h.update = v; break;
                case "require": h.requires.add(v); break;
                case "resource": h.resources.add(v); break;
                case "grant":
                    h.grants.add(v);
                    if (!v.matches("none|GM_(addStyle|getValue|setValue|deleteValue|listValues|registerMenuCommand|xmlhttpRequest|getResourceText|getResourceURL)"))
                        h.unsupported.add(v);
                    break;
                case "run-at":
                    h.runAt = v;
                    if ("document-start".equals(v)) s.timing = START;
                    else if ("document-end".equals(v) || "document-body".equals(v)) s.timing = DOM;
                    else if (!"document-idle".equals(v)) h.unsupported.add("@run-at " + v);
                    break;
                case "match": case "include": case "exclude": case "exclude-match":
                    StringBuilder rules = key.startsWith("exclude") ? exclude : match;
                    if (rules.length() > 0) rules.append('\n');
                    rules.append(v);
                    if (v.startsWith("/") && v.endsWith("/")) h.unsupported.add(v);
                    break;
            }
        }
        if (match.length() > 0) s.match = match.toString();
        s.exclude = exclude.toString();
        return h;
    }

    /** One rule per line. Comma-separated bare hosts remain valid. A comma in a URL is literal. */
    public static boolean matches(String patterns, String url) {
        if (patterns.isEmpty() || url == null) return false;
        URI uri;
        try { uri = URI.create(url); } catch (IllegalArgumentException e) { return false; }
        String host = uri.getHost();
        if (host == null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) return false;
        for (String line : patterns.split("\n")) {
            if (line.trim().startsWith("=")) {
                if (url.equals(line.trim().substring(1))) return true;
                continue;
            }
            for (String rule : line.trim().split(line.contains("/") ? ",\\s+(?=\\S)|,(?=(?:https?|\\*)://)" : ",")) {
                String p = rule.trim();
                if (p.isEmpty()) continue;
                if (p.equals("*") || p.equals("<all_urls>")) return true;
                int scheme = p.indexOf("://");
                if (scheme < 0) {
                    if (p.startsWith("/")) continue;
                    if (p.startsWith("*.") || p.contains("/") || p.contains(":")) {
                        p = "*://" + p;
                        scheme = 1;
                    } else {
                        if (p.contains("*") ? glob(p, url) : site(host, p)) return true;
                        continue;
                    }
                }
                String protocol = p.substring(0, scheme);
                if (!glob(protocol.toLowerCase(Locale.ROOT), uri.getScheme().toLowerCase(Locale.ROOT))) continue;
                String rest = p.substring(scheme + 3);
                int slash = rest.indexOf('/');
                String domain = slash < 0 ? rest : rest.substring(0, slash);
                String authority = host;
                if (uri.getPort() >= 0 && domain.contains(":")) authority += ":" + uri.getPort();
                if (!glob(domain.toLowerCase(Locale.ROOT), authority.toLowerCase(Locale.ROOT))
                        && !(domain.startsWith("*.") && domain.substring(2).equalsIgnoreCase(authority))) continue;
                String path = uri.getRawPath();
                if (path == null || path.isEmpty()) path = "/";
                if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
                if (p.contains("#") && uri.getRawFragment() != null) path += "#" + uri.getRawFragment();
                if (glob(slash < 0 ? "/*" : rest.substring(slash), path)) return true;
            }
        }
        return false;
    }

    private static boolean site(String host, String domain) {
        int offset = host.length() - domain.length();
        return offset >= 0 && host.regionMatches(true, offset, domain, 0, domain.length())
                && (offset == 0 || host.charAt(offset - 1) == '.');
    }

    private static boolean glob(String pattern, String value) {
        int start = pattern.indexOf('*');
        if (start < 0) return pattern.equals(value);
        String prefix = pattern.substring(0, start);
        String suffix = pattern.substring(pattern.lastIndexOf('*') + 1);
        if (!value.startsWith(prefix) || !value.endsWith(suffix)
                || prefix.length() + suffix.length() > value.length()) return false;
        int position = prefix.length();
        for (int end = pattern.indexOf('*', start + 1); end >= 0; end = pattern.indexOf('*', start + 1)) {
            String part = pattern.substring(start + 1, end);
            int found = value.indexOf(part, position);
            if (found < 0) return false;
            position = found + part.length();
            start = end;
        }
        return position <= value.length() - suffix.length();
    }
}
