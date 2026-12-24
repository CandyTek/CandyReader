package com.rc.novelreader.browser;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.BrowserActivity.Item;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Both menu layouts and the position editor use the same ordered set of actions. */
final class ToolsPanel {
    private static final int COLUMNS = 5, PAGE_SIZE = 2 * COLUMNS;
    private final BrowserActivity activity;
    private final List<Item> items = new ArrayList<>();
    private final Runnable refresh;
    private final Dialog dialog;
    private final LinearLayout header, grid;
    private final ScrollView scroll;
    private final TextView hint;
    private final boolean paged = !"expanded".equals(App.prefs().getString("tools_layout", "paged"));
    private boolean editing;
    private int page, selected = -1;

    ToolsPanel(BrowserActivity activity, List<Item> defaults, Runnable refresh) {
        this.activity = activity;
        this.refresh = refresh;
        // Resource names survive upgrades and locale changes. Append any newly available tools.
        Map<String, Item> available = new LinkedHashMap<>();
        Item customize = new Item(R.drawable.ic_tune, R.string.tools_customize, false, true, this::toggleEditor);
        for (Item item : defaults) available.put(key(item), item);
        available.put(key(customize), customize);
        for (String id : App.prefs().getString("tools_order", "").split(",")) {
            // The shared tool used to occupy one slot, and switching to exceptions changed its key.
            if ("strict_blacklist_add".equals(id)) {
                Item click = available.remove("strict_click_add");
                if (click != null) items.add(click);
                id = "strict_navigation_add";
            }
            if ("strict_click_except".equals(id)) id = "strict_click_add";
            if ("strict_navigation_except".equals(id)) id = "strict_navigation_add";
            Item item = available.remove(id);
            if (item != null) items.add(item);
        }
        items.addAll(available.values());

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(App.dp(8), App.dp(paged ? 4 : 16), App.dp(8), App.dp(4));
        dialog = activity.sheet(panel);
        header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(header);
        hint = new TextView(activity);
        hint.setText(R.string.tools_swap_hint);
        hint.setPadding(App.dp(12), 0, App.dp(12), App.dp(4));
        panel.addView(hint);
        grid = new LinearLayout(activity);
        grid.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(activity) {
            private float startX, startY;

            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    startX = e.getX();
                    startY = e.getY();
                } else if (paged && !editing && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    float dx = e.getX() - startX;
                    if (Math.abs(dx) > App.dp(40) && Math.abs(dx) > 2 * Math.abs(e.getY() - startY)) {
                        MotionEvent cancel = MotionEvent.obtain(e);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        turn(dx < 0 ? 1 : -1);
                        return true;
                    }
                }
                return super.dispatchTouchEvent(e);
            }
        };
        scroll.addView(grid);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));

        View divider = new View(activity);
        divider.setBackgroundColor(activity.getColor(R.color.divider));
        panel.addView(divider, new LinearLayout.LayoutParams(-1, App.dp(1)));
        LinearLayout footer = new LinearLayout(activity);
        footer.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, COLUMNS - 2));
        footer.addView(iconButton(R.drawable.ic_power, R.string.exit, () -> {
            dialog.dismiss();
            activity.exitApp();
        }), new LinearLayout.LayoutParams(0, App.dp(48), 1));
        footer.addView(iconButton(R.drawable.ic_collapse, R.string.tools_collapse, dialog::dismiss),
                new LinearLayout.LayoutParams(0, App.dp(48), 1));
        panel.addView(footer);
    }

    void show() {
        render();
        dialog.show();
    }

    private String key(Item item) {
        return item.customKey == null ? activity.getResources().getResourceEntryName(item.orderKey) : item.customKey;
    }

    private int pages() {
        return (items.size() + PAGE_SIZE - 1) / PAGE_SIZE;
    }

    private void turn(int delta) {
        int next = page + delta;
        if (next < 0 || next >= pages()) return;
        page = next;
        scroll.scrollTo(0, 0);
        render();
    }

    private void toggleEditor() {
        if (editing) {
            List<String> order = new ArrayList<>();
            for (Item item : items) order.add(key(item));
            App.prefs().edit().putString("tools_order", TextUtils.join(",", order)).apply();
        }
        editing = !editing;
        selected = -1;
        scroll.scrollTo(0, 0);
        render();
    }

    private void render() {
        header.removeAllViews();
        if (editing) header.addView(button(R.string.save, this::toggleEditor));
        hint.setVisibility(editing ? View.VISIBLE : View.GONE);
        if (paged && !editing) {
            header.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
            arrow(-1);
            TextView count = new TextView(activity);
            count.setText(activity.getString(R.string.tools_page, page + 1, pages()));
            header.addView(count);
            arrow(1);
        }
        renderGrid();
    }

    private void renderGrid() {
        grid.removeAllViews();
        int start = paged && !editing ? page * PAGE_SIZE : 0;
        int end = paged && !editing ? start + PAGE_SIZE : items.size();
        for (int first = start; first < end; first += COLUMNS) {
            LinearLayout row = new LinearLayout(activity);
            row.setBaselineAligned(false);
            row.setWeightSum(COLUMNS);
            row.setMinimumHeight(App.dp(72));
            grid.addView(row);
            for (int i = first; i < Math.min(first + COLUMNS, items.size()); i++) {
                row.addView(tile(i), new LinearLayout.LayoutParams(0, -2, 1));
            }
        }
    }

    private TextView tile(int index) {
        Item item = items.get(index);
        TextView t = item.count == 0 ? new TextView(activity) : new TextView(activity) {
            final android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                float x = getWidth() / 2f + App.dp(13), y = App.dp(11);
                ink.setColor(activity.getColor(R.color.brand));
                canvas.drawCircle(x, y, App.dp(9), ink);
                ink.setColor(activity.getColor(R.color.surface));
                ink.setTextSize(App.dp(10));
                ink.setTextAlign(android.graphics.Paint.Align.CENTER);
                canvas.drawText(item.count > 99 ? "99+" : Integer.toString(item.count),
                        x, y - (ink.ascent() + ink.descent()) / 2, ink);
            }
        };
        if (item.title != null) {
            t.setText(item.title);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
        } else t.setText(item.label);
        if (item.count > 0) t.setContentDescription(activity.getString(item.label) + " · " + item.count);
        t.setTextSize(11.5f);
        t.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        t.setMinHeight(App.dp(72));
        t.setPadding(App.dp(2), App.dp(10), App.dp(2), App.dp(4));
        int color = activity.getColor(item.on ? R.color.brand : R.color.text_primary);
        t.setTextColor(color);
        t.setCompoundDrawablesWithIntrinsicBounds(0, item.icon, 0, 0);
        t.setCompoundDrawableTintList(ColorStateList.valueOf(color));
        t.setCompoundDrawablePadding(App.dp(4));
        t.setBackgroundResource(activity.selectable());
        if (index == selected) {
            t.setBackgroundColor(activity.getColor(R.color.field_bg));
            t.setSelected(true);
        }
        t.setOnClickListener(v -> {
            if (editing) {
                if (selected < 0) selected = index;
                else {
                    Collections.swap(items, selected, index);
                    selected = -1;
                }
                renderGrid();
            } else if (item.label == R.string.tools_customize) {
                item.action.run();
            } else {
                dialog.dismiss();
                item.action.run();
                refresh.run();
            }
        });
        t.setEnabled(editing || item.enabled);
        t.setAlpha(t.isEnabled() ? 1f : 0.3f);
        return t;
    }

    private TextView button(int label, Runnable action) {
        TextView t = new TextView(activity);
        t.setText(label);
        t.setTextColor(activity.getColor(R.color.brand));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(App.dp(48));
        t.setMinWidth(App.dp(64));
        t.setPadding(App.dp(12), 0, App.dp(12), 0);
        t.setBackgroundResource(activity.selectable());
        t.setOnClickListener(v -> action.run());
        return t;
    }

    private ImageButton iconButton(int icon, int label, Runnable action) {
        ImageButton b = new ImageButton(activity);
        b.setLayoutParams(new LinearLayout.LayoutParams(App.dp(48), App.dp(48)));
        b.setImageResource(icon);
        b.setContentDescription(activity.getString(label));
        if (android.os.Build.VERSION.SDK_INT >= 26) b.setTooltipText(b.getContentDescription());
        b.setBackgroundResource(activity.selectable());
        b.setImageTintList(ColorStateList.valueOf(activity.getColor(R.color.text_primary)));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void arrow(int delta) {
        ImageButton b = iconButton(delta < 0 ? R.drawable.ic_back : R.drawable.ic_forward,
                delta < 0 ? R.string.rd_zone_prev : R.string.rd_zone_next, () -> turn(delta));
        b.setEnabled(page + delta >= 0 && page + delta < pages());
        b.setAlpha(b.isEnabled() ? 1f : 0.3f);
        header.addView(b);
    }
}
