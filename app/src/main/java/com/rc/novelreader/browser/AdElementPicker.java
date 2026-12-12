package com.rc.novelreader.browser;

import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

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
    private final Button cancel, smaller, larger, previous, next, hide, confirm;
    private final LinearLayout row, directions;
    private int revision;
    private String selected;
    private boolean preview, saving;

    AdElementPicker(BrowserActivity activity, Tab tab, FrameLayout holder, String script, Finished finished) {
        super(activity, tab, holder, finished);
        this.script = script;
        host = Urls.host(tab.url);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(App.dp(4), 0, App.dp(4), App.dp(4));
        row = new LinearLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(MeasureSpec.getSize(widthSpec), App.dp(520));
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        row.setBaselineAligned(false);
        controls.addView(row, new LinearLayout.LayoutParams(-1, App.dp(48)));
        cancel = actionButton(R.string.cancel, () -> close(false));
        cancel.setTextColor(activity.getColor(R.color.text_secondary));
        directions = new LinearLayout(activity);
        directions.setBackground(new InsetDrawable(activity.getDrawable(R.drawable.field_bg), 0, App.dp(4), 0, App.dp(4)));
        directions.setPadding(0, 0, 0, 0);
        row.addView(directions, new LinearLayout.LayoutParams(0, -1, 4));
        previous = arrow(R.string.pick_previous, 180, "previous");
        larger = arrow(R.string.pick_larger, 270, "larger");
        smaller = arrow(R.string.pick_smaller, 90, "smaller");
        next = arrow(R.string.pick_next, 0, "next");
        hide = actionButton(R.string.pick_hide, () -> select(preview ? "undo" : "hide", 0, 0));
        confirm = actionButton(R.string.ok, () -> select("confirm", 0, 0));
        confirm.setTextColor(activity.getColor(R.color.surface));
        confirm.setBackground(new InsetDrawable(activity.getDrawable(R.drawable.btn_primary), 0, App.dp(4), App.dp(3), App.dp(4)));
        confirm.setPadding(0, 0, App.dp(3), 0);
        buttons(false, false, false, false, false);
        App.toast(activity.getString(R.string.pick_element_hint));
    }

    private Button actionButton(int label, Runnable action) {
        Button button = button(row, label, action);
        button.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 1.2f));
        button.setStateListAnimator(null);
        button.setBackgroundResource(activity.selectable());
        button.setPadding(0, 0, 0, 0);
        button.setTextColor(activity.getColor(R.color.brand));
        button.setSingleLine();
        button.setTextSize(14);
        if (Build.VERSION.SDK_INT >= 26)
            button.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP);
        return button;
    }

    private Button arrow(int label, int degrees, String action) {
        Button b = button(directions, label, () -> select(action, 0, 0));
        b.setStateListAnimator(null);
        b.setBackgroundResource(activity.selectable());
        b.setTextColor(activity.getColor(R.color.text_primary));
        b.setMinHeight(App.dp(48));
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

    private void enable(Button button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.32f);
    }

    private void buttons(boolean down, boolean up, boolean left, boolean right, boolean ready) {
        enable(smaller, down);
        enable(larger, up);
        enable(previous, left);
        enable(next, right);
        enable(hide, ready);
        enable(confirm, ready && preview);
    }

    @Override void pick(float x, float y) { select("pick", x, y); }

    private void select(String action, float x, float y) {
        if (!valid() || saving) return;
        int request = ++revision;
        buttons(false, false, false, false, false);
        web.evaluateJavascript(script + "('" + action + "'," + x + "," + y + ")", raw -> {
            if (!valid() || revision != request) return;
            try {
                JSONArray result = new JSONArray(raw == null ? "null" : raw);
                String selector = result.getString(0);
                if (!safeSelector(selector)) throw new JSONException("Invalid selector");
                if ("confirm".equals(action)) {
                    if (!preview || !selector.equals(selected)) throw new JSONException("Selection changed");
                    saving = true;
                    enable(cancel, false);
                    save(selector);
                    return;
                }
                preview = "hide".equals(action);
                hide.setText(preview ? R.string.pick_undo : R.string.pick_hide);
                selected = selector;
                buttons(result.getBoolean(1), result.getBoolean(2), result.getBoolean(3), result.getBoolean(4), true);
            } catch (JSONException e) {
                web.evaluateJavascript(script + "('close')", null);
                preview = false;
                hide.setText(R.string.pick_hide);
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
                    if (valid()) close(false);
                    for (Tab t : activity.tabs) t.injectFilters();
                    App.toast(activity.getString(R.string.pick_element_saved));
                });
            } catch (Exception e) {
                App.MAIN.post(() -> {
                    if (valid()) close(false);
                    App.toast(activity.getString(R.string.open_failed, e.getMessage()));
                });
            }
        });
    }

    @Override void close(boolean reopen) {
        if (tab.web == web && tab.pageSeq == document) web.evaluateJavascript(script + "('close')", null);
        super.close(false);
    }
}
