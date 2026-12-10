package com.rc.novelreader.browser;

import android.widget.Button;
import android.widget.FrameLayout;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.Urls;

import org.json.JSONArray;
import org.json.JSONException;
import java.util.regex.Pattern;

final class AdElementPicker extends PageElementPicker {
    // Page JavaScript can influence evaluateJavascript results. Accept only our selector grammar
    // before putting anything into the user's filter list.
    private static final String NAME = "[A-Za-z_][A-Za-z0-9_-]{0,79}";
    private static final Pattern SEGMENT = Pattern.compile("(?:#" + NAME + "|" + NAME
            + "(?:\\." + NAME + "){0,6}(?::nth-of-type\\([1-9][0-9]{0,8}\\))?)");
    private final String script, host;
    private final Button smaller, larger, hide;
    private int revision;
    private String selected;

    AdElementPicker(BrowserActivity activity, Tab tab, FrameLayout holder, String script, Finished finished) {
        super(activity, tab, holder, finished);
        this.script = script;
        host = Urls.host(tab.url);
        button(R.string.cancel, () -> close(false));
        smaller = button(R.string.pick_smaller, () -> select("smaller", 0, 0));
        larger = button(R.string.pick_larger, () -> select("larger", 0, 0));
        hide = button(R.string.pick_hide, () -> select("confirm", 0, 0));
        buttons(false, false, false);
        App.toast(activity.getString(R.string.pick_element_hint));
    }

    private void buttons(boolean down, boolean up, boolean ready) {
        smaller.setEnabled(down);
        larger.setEnabled(up);
        hide.setEnabled(ready);
    }

    @Override void pick(float x, float y) { select("pick", x, y); }

    private void select(String action, float x, float y) {
        if (!valid()) return;
        int request = ++revision;
        buttons(false, false, false);
        web.evaluateJavascript(script + "('" + action + "'," + x + "," + y + ")", raw -> {
            if (!valid() || revision != request) return;
            try {
                JSONArray result = new JSONArray(raw == null ? "null" : raw);
                String selector = result.getString(0);
                if (!safeSelector(selector)) throw new JSONException("Invalid selector");
                if ("confirm".equals(action) && selector.equals(selected)) {
                    close(false);
                    save(selector);
                    return;
                }
                selected = selector;
                buttons(result.getBoolean(1), result.getBoolean(2), true);
            } catch (JSONException e) {
                selected = null;
                App.toast(activity.getString(R.string.pick_again));
            }
        });
    }

    static boolean safeSelector(String value) {
        if (value.length() > 4096 || value.equals("body") || value.equals("html")) return false;
        for (String part : value.split(" > ", -1)) if (!SEGMENT.matcher(part).matches()) return false;
        return true;
    }

    private void save(String selector) {
        App.IO.execute(() -> {
            try {
                AdFilterLists.appendElement(host, selector);
                App.MAIN.post(() -> {
                    if (activity.isDestroyed()) return;
                    for (Tab t : activity.tabs) t.injectFilters();
                    App.toast(activity.getString(R.string.pick_element_saved));
                });
            } catch (Exception e) {
                App.MAIN.post(() -> App.toast(activity.getString(R.string.open_failed, e.getMessage())));
            }
        });
    }

    @Override void close(boolean reopen) {
        if (tab.web == web && tab.pageSeq == document) web.evaluateJavascript(script + "('close')", null);
        super.close(false);
    }
}
