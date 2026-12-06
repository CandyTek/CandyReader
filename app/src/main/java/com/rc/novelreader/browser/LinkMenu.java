package com.rc.novelreader.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.net.Uri;
import android.text.TextUtils;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Db;

import java.util.ArrayList;
import java.util.List;

/** Shared link actions. Each surface can append actions specific to the item being pressed. */
final class LinkMenu {
    enum Open { NEW_TAB, INCOGNITO, BACKGROUND }
    interface Opener { void open(Open mode); }

    private final Activity activity;
    private final List<String> labels = new ArrayList<>();
    private final List<Runnable> actions = new ArrayList<>();

    LinkMenu(Activity activity) {
        this.activity = activity;
    }

    static boolean canOpen(String url) {
        if (url == null) return false;
        String scheme = Uri.parse(url).getScheme();
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) || Tab.isOfflinePage(url);
    }

    void link(String url, String title, Opener opener, Runnable fillName, Runnable saved) {
        if (TextUtils.isEmpty(url)) return;
        String name = TextUtils.isEmpty(title) || title.trim().isEmpty() ? url : title;
        boolean navigable = canOpen(url);
        if (navigable) {
            add(R.string.open_new_tab, () -> opener.open(Open.NEW_TAB));
            add(R.string.open_incognito, () -> opener.open(Open.INCOGNITO));
            add(R.string.open_background, () -> opener.open(Open.BACKGROUND));
        }
        add(R.string.copy_link, () -> copy(activity, url, R.string.link_copied));
        add(R.string.copy_name, () -> copy(activity, name, R.string.rd_copied));
        if (fillName != null) add(R.string.fill_link_name, fillName);
        if (navigable) {
            add(R.string.add_bookmark, () -> {
                if (!Db.isBookmarked(url)) Db.addBookmark(url, name);
                App.toast(activity.getString(R.string.bookmark_added));
                saved.run();
            });
            add(R.string.add_home_favorite, () -> {
                saveHomeFavorite(activity, url, name);
                saved.run();
            });
        }
    }

    static void saveHomeFavorite(Activity activity, String url, String title) {
        Db.addHomeFavorite(url, TextUtils.isEmpty(title) ? url : title);
        App.toast(activity.getString(R.string.home_favorite_added));
    }

    static void copy(Activity activity, String text, int confirmation) {
        activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("text", text));
        App.toast(activity.getString(confirmation));
    }

    void add(int label, Runnable action) {
        labels.add(activity.getString(label));
        actions.add(action);
    }

    void show(String title) {
        if (actions.isEmpty()) return;
        new AlertDialog.Builder(activity).setTitle(title != null && title.length() > 100 ? title.substring(0, 100) + "…" : title)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run()).show();
    }
}
