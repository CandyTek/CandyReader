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
    private final Button smaller, larger, previous, next, hide;
    private int revision;
    private String selected;

    AdElementPicker(BrowserActivity activity, Tab tab, FrameLayout holder, String script, Finished finished) {
        super(activity, tab, holder, finished);
        this.script = script;
        host = Urls.host(tab.url);
        button(R.string.cancel, () -> close(false));
        previous = arrow(R.string.pick_previous, 180, "previous");
        larger = arrow(R.string.pick_larger, 270, "larger");
        smaller = arrow(R.string.pick_smaller, 90, "smaller");
        next = arrow(R.string.pick_next, 0, "next");
        hide = button(R.string.pick_hide, () -> select("confirm", 0, 0));
        buttons(false, false, false, false, false);
        App.toast(activity.getString(R.string.pick_element_hint));
    }

    private Button arrow(int label, int degrees, String action) {
        Button b = button(label, () -> select(action, 0, 0));
        b.setContentDescription(b.getText());
        b.setText(null);
        b.setPadding(0, 0, 0, 0);
        android.graphics.drawable.Drawable icon = activity.getDrawable(R.drawable.ic_forward).mutate();
        icon.setTintList(b.getTextColors());
        android.graphics.drawable.RotateDrawable rotated = new android.graphics.drawable.RotateDrawable();
        rotated.setDrawable(icon);
        rotated.setPivotXRelative(true);
        rotated.setPivotYRelative(true);
        rotated.setPivotX(0.5f);
        rotated.setPivotY(0.5f);
        rotated.setFromDegrees(0);
        rotated.setToDegrees(degrees);
        rotated.setLevel(10000);
        b.setForeground(rotated);
        b.setForegroundGravity(android.view.Gravity.CENTER);
        return b;
    }

    private void buttons(boolean down, boolean up, boolean left, boolean right, boolean ready) {
        smaller.setEnabled(down);
        larger.setEnabled(up);
        previous.setEnabled(left);
        next.setEnabled(right);
        hide.setEnabled(ready);
    }

    @Override void pick(float x, float y) { select("pick", x, y); }

    private void select(String action, float x, float y) {
        if (!valid()) return;
        int request = ++revision;
        buttons(false, false, false, false, false);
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
                buttons(result.getBoolean(1), result.getBoolean(2), result.getBoolean(3), result.getBoolean(4), true);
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
