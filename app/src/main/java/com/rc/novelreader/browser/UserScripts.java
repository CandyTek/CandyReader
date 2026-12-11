package com.rc.novelreader.browser;

import com.rc.novelreader.App;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Greasemonkey-style user scripts: JavaScript run on matching pages after they load. A script's metadata block
 * (@name, @match / @include) is understood; GM_* APIs are not provided.
 */
public final class UserScripts {
    private UserScripts() {}

    public static final class Script {
        public String name = "", match = "*", exclude = "", code = "";
        public boolean on = true;

        boolean applies(String url) {
            return matches(match, url) && !matches(exclude, url);
        }
    }

    private static List<Script> cache;

    public static synchronized List<Script> all() {
        if (cache == null) {
            cache = new ArrayList<>();
            try {
                JSONArray arr = new JSONArray(App.prefs().getString("user_scripts", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Script s = new Script();
                    s.code = o.optString("code");
                    if (!o.has("exclude")) s.exclude = metadata(s.code).exclude;
                    s.name = o.optString("name");
                    s.match = o.optString("match", "*");
                    s.exclude = o.optString("exclude", s.exclude);
                    s.on = o.optBoolean("on", true);
                    cache.add(s);
                }
            } catch (Exception ignored) {
            }
        }
        return cache;
    }

    public static synchronized void save() {
        JSONArray arr = new JSONArray();
        try {
            for (Script s : all()) {
                arr.put(new JSONObject().put("name", s.name).put("match", s.match)
                        .put("exclude", s.exclude).put("code", s.code).put("on", s.on));
            }
        } catch (Exception ignored) {
        }
        App.prefs().edit().putString("user_scripts", arr.toString()).apply();
    }

    private static final Pattern HEADER = Pattern.compile("(?ms)^[\\t \\uFEFF]*//[\\t ]*==UserScript==[\\t ]*\\r?\\n(.*?)^[\\t ]*//[\\t ]*==/UserScript==[\\t ]*\\r?$");
    private static final Pattern META = Pattern.compile("(?m)^[\\t ]*//[\\t ]*@(name|match|include|exclude|exclude-match)[\\t ]+([^\\r\\n]+)");

    public static Script metadata(String code) {
        Script s = new Script();
        s.code = code;
        Matcher header = HEADER.matcher(code);
        if (!header.find()) return s;
        StringBuilder match = new StringBuilder(), exclude = new StringBuilder();
        Matcher m = META.matcher(header.group(1));
        while (m.find()) {
            if (m.group(1).equals("name")) {
                if (s.name.isEmpty()) s.name = m.group(2).trim();
            } else {
                StringBuilder rules = m.group(1).startsWith("exclude") ? exclude : match;
                if (rules.length() > 0) rules.append('\n');
                rules.append(m.group(2).trim());
            }
        }
        if (match.length() > 0) s.match = match.toString();
        s.exclude = exclude.toString();
        return s;
    }

    /** Patterns are separated by commas or new lines; "*" is a wildcard; a bare host matches that site. */
    static boolean matches(String patterns, String url) {
        if (patterns.isEmpty() || url == null) return false;
        URI uri;
        try { uri = URI.create(url); } catch (IllegalArgumentException e) { return false; }
        String host = uri.getHost();
        if (host == null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) return false;
        for (String p : patterns.split("[,\\n]")) {
            p = p.trim();
            if (p.isEmpty()) continue;
            if (p.equals("*")) return true;
            int scheme = p.indexOf("://");
            if (scheme < 0) {
                if (p.contains("/") || p.contains("*")) {
                    if (glob(p, url)) return true;
                } else if (site(host, p)) return true;
                continue;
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
