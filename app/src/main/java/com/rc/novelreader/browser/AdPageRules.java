package com.rc.novelreader.browser;

import com.rc.novelreader.util.Urls;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** An immutable snapshot shared by WebView request threads and the settings screen. */
final class AdPageRules {
    static final String PORT = "port:", HOST = "host:", REGEX = "regex:";
    final Set<String> entries;
    private final Map<String, Pattern> patterns = new LinkedHashMap<>();
    private final boolean hasHosts;

    AdPageRules(Set<String> saved) {
        entries = Collections.unmodifiableSet(new HashSet<>(saved));
        boolean hosts = false;
        for (String rule : entries) {
            if (rule.startsWith(HOST) || rule.startsWith(PORT)) hosts = true;
            if (rule.startsWith(REGEX)) {
                try {
                    patterns.put(rule, Pattern.compile(rule.substring(REGEX.length())));
                } catch (PatternSyntaxException ignored) {
                    // Keep an invalid imported rule visible so it can be removed.
                }
            }
        }
        hasHosts = hosts;
    }

    static String hostRule(String address, boolean withPort) {
        try {
            URL url = new URL(address);
            String host = url.getHost().toLowerCase(Locale.ROOT);
            if (host.isEmpty()) return null;
            return withPort ? PORT + host + ":" + (url.getPort() < 0 ? url.getDefaultPort() : url.getPort()) : HOST + host;
        } catch (MalformedURLException e) {
            return null;
        }
    }

    String match(String url) {
        if (entries.isEmpty() || url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return null;
        String address = Urls.stripFragment(url);
        if (entries.contains(address)) return address;
        if (hasHosts) {
            String rule = hostRule(address, true);
            if (entries.contains(rule)) return rule;
            rule = hostRule(address, false);
            if (entries.contains(rule)) return rule;
        }
        for (Map.Entry<String, Pattern> p : patterns.entrySet()) {
            if (p.getValue().matcher(address).find()) return p.getKey();
        }
        return null;
    }
}
