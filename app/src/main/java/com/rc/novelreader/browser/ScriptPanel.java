package com.rc.novelreader.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.ScriptRunner.Run;
import com.rc.novelreader.browser.UserScripts.Script;
import com.rc.novelreader.settings.ScriptsActivity;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.util.Urls;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

final class ScriptPanel {
    private final BrowserActivity a;
    private final Tab tab;
    private final String url;
    private final int doc;
    private final Dialog sheet;
    private final LinearLayout body;

    static void show(BrowserActivity a, Tab tab) {
        if (tab == null || !UserScripts.matches("*", tab.address())) {
            a.startActivity(new Intent(a, ScriptsActivity.class));
        } else new ScriptPanel(a, tab);
    }

    private ScriptPanel(BrowserActivity activity, Tab target) {
        a = activity;
        tab = target;
        url = tab.address();
        doc = tab.pageSeq;
        ScrollView scroll = new ScrollView(a);
        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(App.dp(18), App.dp(16), App.dp(18), App.dp(12));
        scroll.addView(body);
        sheet = a.sheet(scroll);
        render();
        sheet.show();
        Runnable refresh = () -> {
            if (!sheet.isShowing()) return;
            if (a.current() != tab || !tab.address().equals(url) || doc != tab.pageSeq) sheet.dismiss();
            else render();
        };
        tab.scripts.observer = refresh;
        sheet.setOnDismissListener(d -> {
            if (tab.scripts.observer == refresh) tab.scripts.observer = null;
            App.MAIN.removeCallbacks(refresh);
        });
    }

    private void render() {
        body.removeAllViews();
        TextView title = text(a.getString(R.string.run_script) + "   ·   " + Urls.host(url), 18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        body.addView(title);
        if (!App.prefs().getBoolean("javascript", true)) {
            body.addView(action(R.string.js_global_off, () -> a.startActivity(new Intent(a, SettingsActivity.class))));
        } else if (BrowserActivity.jsOff(Urls.host(url))) {
            body.addView(action(R.string.js_enable_site, () -> a.toggleSiteJs(tab, url)));
        } else if (!tab.scriptPage(url, doc)) body.addView(text(a.getString(R.string.script_page_unavailable), 14));

        LinearLayout actions = new LinearLayout(a);
        actions.addView(action(R.string.temporary_script, () -> edit(null, true)), weight());
        actions.addView(action(R.string.new_script, () -> edit(null, false)), weight());
        actions.addView(action(R.string.manage_scripts, () -> a.startActivity(new Intent(a, ScriptsActivity.class))), weight());
        body.addView(actions);
        LinearLayout switches = new LinearLayout(a);
        switches.addView(pause(true), weight());
        switches.addView(pause(false), weight());
        body.addView(switches);
        boolean paused = UserScripts.paused(url);
        List<Script> scripts = new ArrayList<>();
        for (Script s : UserScripts.all()) if (s.applies(url)) scripts.add(s);
        Collections.sort(scripts, (l,r) -> l.pinned != r.pinned ? Boolean.compare(r.pinned, l.pinned)
                : Boolean.compare(r.favorite, l.favorite));
        TextView hint = text(a.getString(paused ? R.string.js_pause_hint : scripts.isEmpty()
                ? R.string.no_page_scripts : R.string.js_panel_hint), 13);
        hint.setTextColor(a.getColor(R.color.text_secondary));
        body.addView(hint);
        for (Script s : scripts) {
            Run r = tab.scripts.runs.get(s.id);
            boolean allowed = s.allowed(url, tab.incognito) && !paused;
            String name = ScriptEditor.display(a, s);
            String label = !s.on ? a.getString(R.string.script_disabled_name, name) : name;
            if (s.favorite || s.pinned) label = "★ " + label;
            int state = !s.enabled ? R.string.js_disabled : tab.incognito && !s.privateTabs
                    ? R.string.js_private_off : r == null ? R.string.js_waiting : r.state;
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout names = new LinearLayout(a);
            names.setOrientation(LinearLayout.VERTICAL);
            TextView main = text(label, 16);
            main.setMaxLines(2);
            main.setEllipsize(TextUtils.TruncateAt.END);
            names.addView(main);
            TextView detail = text((s.on ? a.getString(R.string.js_auto) + " · " : "") + a.getString(state)
                    + (r == null ? "" : " · " + time(a, r)), 12);
            detail.setTextColor(a.getColor(state == R.string.script_error ? R.color.badge : R.color.text_secondary));
            names.addView(detail);
            names.setAlpha(allowed ? 1f : .65f);
            names.setBackgroundResource(a.selectable());
            names.setOnLongClickListener(v -> { sheet.dismiss(); edit(s, false); return true; });
            names.setOnClickListener(v -> {
                sheet.dismiss();
                if (!allowed) edit(s, false);
                else if (r != null && r.running()) details(a, r);
                else quick(a, tab, s, url, doc, -1);
            });
            row.addView(names, weight());
            if (r != null) row.addView(action(r.running() ? R.string.stop : R.string.js_details, () -> {
                if (r.running()) r.stop();
                else details(a, r);
            }));
            row.addView(action(R.string.edit, () -> edit(s, false)));
            body.addView(row);
            if (allowed && r != null && r.url.equals(url)) for (int i = 0; i < r.commands.size(); i++) {
                int index = i;
                TextView command = action(R.string.js_menu_title, () -> quick(a, tab, s, url, doc, index));
                command.setText("↳  " + r.commands.get(i));
                body.addView(command);
            }
        }
    }

    private void edit(Script s, boolean temp) {
        if (tab != a.current() || doc != tab.pageSeq || !url.equals(tab.address())) {
            App.toast(a.getString(R.string.script_page_unavailable)); return;
        }
        ScriptEditor.page(a, tab, s, temp);
    }

    private CheckBox pause(boolean all) {
        CheckBox b = new CheckBox(a);
        b.setText(all ? R.string.js_pause : R.string.js_site_pause);
        b.setTextSize(14);
        b.setMinHeight(App.dp(46));
        b.setChecked(all ? App.prefs().getBoolean("scripts_paused", false) : UserScripts.sitePaused(url));
        b.setOnCheckedChangeListener((v,on) -> {
            if (all) App.prefs().edit().putBoolean("scripts_paused", on).apply();
            else UserScripts.pauseSite(url, on);
            render();
        });
        return b;
    }

    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }

    private TextView text(String value, int size) {
        TextView t = new TextView(a);
        t.setTextSize(size);
        t.setTextColor(a.getColor(R.color.text_primary));
        t.setText(value);
        t.setPadding(App.dp(5), App.dp(5), App.dp(5), App.dp(5));
        return t;
    }

    private TextView action(int label, Runnable click) {
        TextView t = text(a.getString(label), 14);
        t.setTextColor(a.getColor(R.color.brand));
        t.setBackgroundResource(a.selectable());
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(App.dp(48));
        t.setMinWidth(App.dp(50));
        t.setOnClickListener(v -> { sheet.dismiss(); click.run(); });
        return t;
    }

    static void quick(BrowserActivity a, Tab tab, Script s, String address, int document, int command) {
        if (a.current() != tab || !tab.scriptPage(address, document)) {
            App.toast(a.getString(R.string.script_page_unavailable));
            return;
        }
        if (UserScripts.find(s.id) != s || !s.allowed(address, tab.incognito) || UserScripts.paused(address)) {
            App.toast(a.getString(R.string.js_blocked));
            return;
        }
        AlertDialog progress = new AlertDialog.Builder(a).setTitle(ScriptEditor.display(a, s))
                .setMessage(R.string.js_running).setNegativeButton(R.string.stop, null).create();
        Run r = tab.scripts.run(s, address, command, false, result -> {
            progress.dismiss();
            if (a.isDestroyed() || a.isFinishing() || tab != a.current() || !tab.scriptPage(address, document)) return;
            if (s.close && result.state == R.string.js_success) App.toast(a.getString(result.state));
            else if (result.state != R.string.js_stopped) details(a, result);
        });
        Runnable show = () -> {
            if (r.running() && !a.isDestroyed() && !a.isFinishing() && a.current() == tab && tab.scriptPage(address, document))
                progress.show();
        };
        progress.setOnCancelListener(d -> r.stop());
        progress.setOnShowListener(d -> progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> r.stop()));
        App.MAIN.postDelayed(show, 250);
    }

    private static String time(Activity a, Run r) {
        return a.getString(R.string.js_time, DateFormat.getTimeInstance().format(new Date(r.at)), r.elapsed);
    }

    static void details(Activity a, Run r) {
        String text = r.message + (r.log.isEmpty() ? "" : "\n\n" + a.getString(R.string.js_log) + "\n" + r.log);
        AlertDialog result = new AlertDialog.Builder(a).setTitle(a.getString(r.state) + " · " + time(a, r))
                .setMessage(text).setPositiveButton(R.string.ok, null)
                .setNeutralButton(R.string.rd_copy, (d,w) -> LinkMenu.copy(a, text, R.string.rd_copied))
                .show();
        TextView message = result.findViewById(android.R.id.message);
        if (message != null) message.setTextIsSelectable(true);
    }
}
