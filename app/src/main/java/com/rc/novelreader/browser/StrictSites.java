package com.rc.novelreader.browser;

import android.content.SharedPreferences;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.Urls;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public enum StrictSites {
    CLICK("strict_click", R.string.strict_click_exceptions),
    NAVIGATION("strict_navigation", R.string.strict_navigation_exceptions);

    public static final SiteList BLACKLIST = new SiteList("strict_blacklist", R.string.strict_blacklist);
    public final String key;
    public final SiteList exceptions;

    StrictSites(String key, int exceptionsTitle) {
        this.key = key;
        exceptions = new SiteList(key + "_exceptions", exceptionsTitle);
    }

    public boolean allSites() {
        return App.prefs().getBoolean(key, false);
    }

    public static final class SiteList {
        public final String key;
        public final int title;

        private SiteList(String key, int title) {
            this.key = key;
            this.title = title;
        }

        public Set<String> hosts() {
            return App.prefs().getStringSet(key, Collections.emptySet());
        }

        public void save(Set<String> hosts) {
            App.prefs().edit().putStringSet(key, new HashSet<>(hosts)).apply();
        }
    }

    /** Merge the old source lists once, including after restoring an earlier backup. */
    public static void migrate(SharedPreferences prefs) {
        if (!prefs.contains("strict_click_sites") && !prefs.contains("strict_navigation_sites")) return;
        Set<String> sites = new HashSet<>(prefs.getStringSet(BLACKLIST.key, Collections.emptySet()));
        SharedPreferences.Editor edit = prefs.edit();
        for (StrictSites mode : values()) {
            String old = mode.key + "_sites";
            sites.addAll(prefs.getStringSet(old, Collections.emptySet()));
            edit.remove(old);
        }
        edit.putStringSet(BLACKLIST.key, sites).apply();
    }

    boolean enabled(String source) {
        boolean all = allSites();
        Set<String> sites = (all ? exceptions : BLACKLIST).hosts();
        return sites.isEmpty() ? all : all != sites.contains(Urls.host(source));
    }
}
