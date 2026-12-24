package com.rc.novelreader.browser;

import android.content.SharedPreferences;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.Urls;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public enum StrictSites {
    CLICK("strict_click", R.string.strict_click_sites, R.string.strict_click_add, R.string.strict_click_remove,
            R.string.strict_click_exceptions, R.string.strict_click_except, R.string.strict_click_restore),
    NAVIGATION("strict_navigation", R.string.strict_navigation_sites, R.string.strict_navigation_add,
            R.string.strict_navigation_remove, R.string.strict_navigation_exceptions,
            R.string.strict_navigation_except, R.string.strict_navigation_restore);

    public final String key;
    public final SiteList blacklist, exceptions;

    StrictSites(String key, int title, int add, int remove, int exceptionsTitle, int except, int restore) {
        this.key = key;
        blacklist = new SiteList(key + "_sites", title, add, remove, R.string.strict_blacklist_summary);
        exceptions = new SiteList(key + "_exceptions", exceptionsTitle, except, restore, R.string.strict_list_summary);
    }

    public boolean allSites() {
        return App.prefs().getBoolean(key, false);
    }

    public static final class SiteList {
        public final String key;
        public final int title, add, remove, summary;

        private SiteList(String key, int title, int add, int remove, int summary) {
            this.key = key;
            this.title = title;
            this.add = add;
            this.remove = remove;
            this.summary = summary;
        }

        public Set<String> hosts() {
            return App.prefs().getStringSet(key, Collections.emptySet());
        }

        public void save(Set<String> hosts) {
            App.prefs().edit().putStringSet(key, new HashSet<>(hosts)).apply();
        }
    }

    /** Shared entries used to protect both modes. Older separate lists already have the right keys. */
    public static void migrate(SharedPreferences prefs) {
        String shared = "strict_blacklist";
        if (!prefs.contains(shared)) return;
        Set<String> sites = prefs.getStringSet(shared, Collections.emptySet());
        SharedPreferences.Editor edit = prefs.edit().remove(shared);
        for (StrictSites mode : values()) {
            String key = mode.blacklist.key;
            Set<String> merged = new HashSet<>(prefs.getStringSet(key, Collections.emptySet()));
            merged.addAll(sites);
            edit.putStringSet(key, merged);
        }
        edit.apply();
    }

    boolean enabled(String source) {
        boolean all = allSites();
        Set<String> sites = (all ? exceptions : blacklist).hosts();
        return sites.isEmpty() ? all : all != sites.contains(Urls.host(source));
    }
}
