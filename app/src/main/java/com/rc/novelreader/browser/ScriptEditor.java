package com.rc.novelreader.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.UserScripts.Script;
import com.rc.novelreader.net.ScriptFiles;
import com.rc.novelreader.util.Urls;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** A detached working copy shared by browser trials, import review and the manager. */
public final class ScriptEditor {
    public static class Watcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable s) {}
    }

    private final Activity a;
    private final Tab tab;
    private final Script original, s;
    private final String url, draftKey;
    private final int doc;
    private final Runnable changed;
    private final Dialog dialog;
    private final LinearLayout root, options;
    private final ScrollView settings;
    private final ScriptCodeView code;
    private final TextView status, toggle, play;
    private final EditText name, match, exclude, test;
    private final TextView verdict, timing, info;
    private final SharedPreferences drafts;
    private final Runnable autosave = this::store;
    private final Watcher watcher = new Watcher() {
        @Override public void afterTextChanged(Editable text) { dirty(); }
    };
    private final String baseline;
    private ScriptRunner.Run run;
    private boolean restored, editing, initial = true;

    public static void manage(Activity a, Script existing, Script imported, Runnable changed) {
        new ScriptEditor(a, null, existing, imported, changed);
    }

    static void page(BrowserActivity a, Tab tab, Script existing, boolean temporary) {
        Script draft = existing == null ? new Script() : existing.copy();
        if (existing == null) {
            draft.match = "*://" + Urls.host(tab.address()) + "/*";
        }
        new ScriptEditor(a, tab, existing, draft, null).showCode(temporary || existing != null);
    }

    private ScriptEditor(Activity activity, Tab target, Script existing, Script seed, Runnable changed) {
        a = activity;
        tab = target;
        url = tab == null ? "" : tab.address();
        doc = tab == null ? -1 : tab.pageSeq;
        original = existing;
        this.changed = changed;
        drafts = tab != null && tab.incognito ? null : a.getSharedPreferences("script_drafts", Context.MODE_PRIVATE);
        draftKey = existing != null ? existing.id : tab != null ? "page" : "new";
        Script working = seed != null ? seed.copy() : existing != null ? existing.copy() : new Script();
        if (existing == null && seed == null) working.match = "";
        s = working;
        baseline = s.json().toString();
        dialog = new Dialog(a, android.R.style.Theme_Material_Light_NoActionBar) {
            @Override public void onBackPressed() { exit(); }
            @Override protected void onStop() {
                if (!editing) store();
                super.onStop();
            }
        };
        dialog.setCanceledOnTouchOutside(false);
        root = column();
        root.setBackgroundColor(a.getColor(R.color.surface));
        LinearLayout top = new LinearLayout(a);
        top.setBackgroundColor(a.getColor(R.color.field_bg));
        root.addView(top);
        top.addView(button(R.string.verify_close, this::exit), weight());
        toggle = button(R.string.js_editor, () -> showCode(!codeVisible()));
        top.addView(toggle, weight());
        play = button(R.string.js_run, this::run);
        if (tab != null) top.addView(play, weight());
        top.addView(button(R.string.save, () -> save(false)), weight());
        top.addView(button(R.string.js_save_as, () -> save(true)), weight());

        settings = new ScrollView(a);
        options = column();
        options.setPadding(App.dp(18), App.dp(12), App.dp(18), App.dp(32));
        settings.addView(options);
        root.addView(settings, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView title = label(seed != null && tab == null ? R.string.js_review : R.string.user_scripts);
        title.setTextSize(20);
        name = field(R.string.script_name, s.name, true);
        info = label(R.string.js_warning);
        info.setTypeface(Typeface.DEFAULT);
        if (!s.source.isEmpty()) label(R.string.js_source).append("\n" + s.source);
        LinearLayout meta = tools(options);
        meta.addView(button(R.string.js_reparse, this::parseHeader));
        meta.addView(button(R.string.js_fetch, this::fetch));
        label(R.string.js_scope);
        LinearLayout scopes = tools(options);
        if (tab != null) {
            scopes.addView(button(R.string.js_exact, () -> matchValue("=" + url)));
            scopes.addView(button(R.string.js_host, () -> matchValue("*://" + Urls.host(url) + "/*")));
            scopes.addView(button(R.string.js_sub, () -> matchValue(Urls.host(url))));
        }
        scopes.addView(button(R.string.js_all, () -> matchValue("*")));
        match = field(R.string.script_match, s.match, false);
        label(R.string.js_scope_help).setTypeface(Typeface.DEFAULT);
        label(R.string.script_exclude);
        exclude = field(R.string.script_exclude, s.exclude, false);
        label(R.string.js_test);
        test = field(R.string.js_test, url, true);
        verdict = label(R.string.js_test);
        Watcher check = new Watcher() {
            @Override public void afterTextChanged(Editable e) { verify(); }
        };
        for (EditText e : new EditText[]{match, exclude, test}) e.addTextChangedListener(check);
        verify();
        check(R.string.js_enable, s.enabled, value -> s.enabled = value);
        check(R.string.script_auto, s.on, value -> s.on = value);
        check(R.string.js_private, s.privateTabs, value -> s.privateTabs = value);
        timing = button(R.string.js_timing, this::pickTiming);
        options.addView(timing);
        refreshTiming();
        label(R.string.js_delay_ms);
        EditText delay = field(R.string.js_delay_ms, Integer.toString(s.delay), true);
        delay.setInputType(InputType.TYPE_CLASS_NUMBER);
        delay.addTextChangedListener(new Watcher() {
            @Override public void afterTextChanged(Editable value) {
                try { s.delay = Math.min(600000, Integer.parseInt(value.toString())); }
                catch (NumberFormatException e) { s.delay = 0; }
            }
        });
        check(R.string.js_changed, s.changes, value -> s.changes = value);
        check(R.string.js_close, s.close, value -> s.close = value);
        check(R.string.js_pin, s.pinned, value -> s.pinned = value);
        check(R.string.js_star, s.favorite, value -> s.favorite = value);
        check(R.string.js_tool, s.tool, value -> s.tool = value);
        label(R.string.js_group);
        field(R.string.js_group, s.group, true).addTextChangedListener(new Watcher() {
            @Override public void afterTextChanged(Editable value) { s.group = value.toString().trim(); }
        });
        if (existing != null) options.addView(button(R.string.remove, () -> confirmDelete(a, existing, () -> {
            close();
            if (changed != null) changed.run();
        })));

        code = new ScriptCodeView(a, s.code);
        root.addView(code, new LinearLayout.LayoutParams(-1, 0, 1));
        code.addTextChangedListener(watcher);
        status = button(R.string.js_untrusted, () -> {
            if (run != null && !run.running()) ScriptPanel.details(a, run);
        });
        status.setMaxLines(2);
        status.setTextSize(12);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        root.addView(status);
        LinearLayout actions = tools(root);
        actions.addView(button(R.string.js_undo, () -> code.onTextContextMenuItem(android.R.id.undo)));
        actions.addView(button(R.string.js_redo, () -> code.onTextContextMenuItem(android.R.id.redo)));
        if (tab != null) actions.addView(button(R.string.js_eval, () -> run(true)));
        actions.addView(button(R.string.js_find, code::find));
        actions.addView(button(R.string.js_jump, code::jump));
        for (String symbol : new String[]{"  ", "{", "}", "(", ")", "[", "]", "=", ";", "'", "\"", ".", "/", "=>", "$"}) {
            TextView key = button(R.string.js_editor, () -> code.insert(symbol));
            key.setText(symbol.trim().isEmpty() ? "⇥" : symbol);
            actions.addView(key);
        }
        dialog.setContentView(root);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        showCode(false);
        dialog.show();
        initial = false;
        if (drafts != null && drafts.contains(draftKey)) {
            try {
                Script saved = Script.from(new JSONObject(drafts.getString(draftKey, "")));
                if (!saved.json().toString().equals(baseline)) {
                    new AlertDialog.Builder(a).setMessage(R.string.js_draft).setCancelable(false)
                            .setNegativeButton(R.string.js_discard, (d,w) -> drafts.edit().remove(draftKey).apply())
                            .setPositiveButton(R.string.ok, (d,w) -> {
                                editing = true;
                                dialog.dismiss();
                                drafts.edit().remove(draftKey).apply();
                                ScriptEditor e = new ScriptEditor(a, tab, existing, saved, changed);
                                e.restored = true;
                                e.store();
                                e.showCode(true);
                            }).show();
                }
            } catch (Exception ignored) {}
        }
    }

    private void matchValue(String value) { match.setText(value); }
    private boolean codeVisible() { return settings.getVisibility() != View.VISIBLE; }

    private void showCode(boolean show) {
        settings.setVisibility(show ? View.GONE : View.VISIBLE);
        for (int i = 2; i < root.getChildCount(); i++) root.getChildAt(i).setVisibility(show ? View.VISIBLE : View.GONE);
        toggle.setText(show ? R.string.js_options : R.string.js_editor);
        if (show) code.requestFocus();
        else {
            refreshInfo();
            android.view.inputmethod.InputMethodManager ime = (android.view.inputmethod.InputMethodManager)
                    a.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (ime != null) ime.hideSoftInputFromWindow(code.getWindowToken(), 0);
        }
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout tools(LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(a);
        LinearLayout row = new LinearLayout(a);
        scroll.addView(row);
        parent.addView(scroll, -1, -2);
        return row;
    }

    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }

    private TextView label(int title) {
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(a.getColor(R.color.text_primary));
        t.setPadding(0, App.dp(10), 0, App.dp(4));
        options.addView(t);
        return t;
    }

    private TextView button(int label, Runnable action) {
        TextView b = new TextView(a);
        b.setText(label);
        b.setTextSize(13);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(App.dp(46));
        b.setMinWidth(App.dp(40));
        b.setPadding(App.dp(6), 0, App.dp(6), 0);
        b.setTextColor(a.getColor(R.color.brand));
        b.setBackgroundResource(android.R.drawable.list_selector_background);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private EditText field(int hint, String value, boolean single) {
        EditText e = new EditText(a);
        e.setTextSize(15);
        e.setSingleLine(single);
        e.setHint(hint);
        e.setText(value);
        e.addTextChangedListener(watcher);
        options.addView(e);
        return e;
    }

    private interface Change { void set(boolean b); }
    private void check(int label, boolean value, Change change) {
        CheckBox b = new CheckBox(a);
        b.setText(label);
        b.setChecked(value);
        b.setMinHeight(App.dp(46));
        b.setOnCheckedChangeListener((v, checked) -> { change.set(checked); dirty(); });
        options.addView(b);
    }

    private void verify() {
        String address = value(test);
        verdict.setVisibility(address.isEmpty() ? View.GONE : View.VISIBLE);
        int result = !UserScripts.matches("*", address) ? R.string.js_bad_url
                : !UserScripts.matches(value(match), address) ? R.string.js_miss
                : UserScripts.matches(value(exclude), address) ? R.string.js_excluded : R.string.js_matches;
        verdict.setText(result);
        verdict.setTextColor(a.getColor(result == R.string.js_matches ? R.color.brand : R.color.badge));
    }

    private String[] timings() {
        return new String[]{a.getString(R.string.js_start), a.getString(R.string.js_dom),
                a.getString(R.string.js_load), a.getString(R.string.js_delay)};
    }

    private void refreshTiming() {
        timing.setText(a.getString(R.string.js_timing) + " · " + timings()[s.timing] + " ▾");
    }

    private void pickTiming() {
        new AlertDialog.Builder(a).setTitle(R.string.js_timing).setSingleChoiceItems(timings(), s.timing,
                (d, i) -> { s.timing = i; refreshTiming(); dirty(); d.dismiss(); }).show();
    }

    private void refreshInfo() {
        UserScripts.Header h = UserScripts.parse(code.getText().toString());
        StringBuilder b = new StringBuilder();
        if (!h.description.isEmpty()) b.append(h.description).append('\n');
        append(b, R.string.js_author, h.author);
        append(b, R.string.js_version, h.version);
        append(b, R.string.js_grants, TextUtils.join(", ", h.grants));
        append(b, R.string.js_deps, TextUtils.join("\n", h.requires) + "\n" + TextUtils.join("\n", h.resources));
        append(b, R.string.js_unsupported, TextUtils.join(", ", h.unsupported));
        info.setText(b.append(a.getString(R.string.js_warning)));
        info.setTextColor(a.getColor(h.unsupported.isEmpty() ? R.color.text_secondary : R.color.badge));
    }

    private void append(StringBuilder b, int key, String value) {
        if (!value.trim().isEmpty()) b.append(a.getString(key)).append(" · ").append(value.trim()).append('\n');
    }

    private void parseHeader() {
        Script parsed = UserScripts.metadata(code.getText().toString());
        if (!parsed.name.isEmpty()) name.setText(parsed.name);
        match.setText(parsed.match);
        exclude.setText(parsed.exclude);
        s.timing = parsed.timing;
        refreshTiming();
        refreshInfo();
    }

    private void fetch() {
        sync();
        Script snapshot = s.copy();
        UserScripts.Header h = UserScripts.parse(snapshot.code);
        if (!h.dependencies()) { App.toast(a.getString(R.string.js_no_deps)); return; }
        new AlertDialog.Builder(a).setTitle(R.string.js_fetch).setMessage(a.getString(R.string.js_deps_confirm)
                + "\n\n" + TextUtils.join("\n", h.requires) + "\n" + TextUtils.join("\n", h.resources))
                .setNegativeButton(R.string.cancel, null).setPositiveButton(App.prefs().getBoolean("script_dependencies", false)
                        ? R.string.js_fetch : R.string.js_authorize, (d,w) -> {
                    App.prefs().edit().putBoolean("script_dependencies", true).apply();
                    App.toast(a.getString(R.string.download_started, a.getString(R.string.js_deps)));
                    App.IO.execute(() -> {
                        try {
                            ScriptFiles.dependencies(snapshot, h, true);
                            App.toast(a.getString(R.string.js_ready));
                        } catch (Exception ex) { App.toast(a.getString(R.string.download_failed, ex.getMessage())); }
                    });
                }).show();
    }

    private static String value(EditText e) { return e.getText().toString().trim(); }

    private void sync() {
        s.name = value(name);
        s.match = value(match);
        s.exclude = value(exclude);
        s.code = code.getText().toString();
    }

    private void dirty() {
        if (initial || drafts == null) return;
        App.MAIN.removeCallbacks(autosave);
        App.MAIN.postDelayed(autosave, 600);
    }

    private void store() {
        if (drafts == null || editing || initial) return;
        sync();
        String data = s.json().toString();
        if (restored || !baseline.equals(data)) drafts.edit().putString(draftKey, data).apply();
        else drafts.edit().remove(draftKey).apply();
    }

    private void close() {
        editing = true;
        App.MAIN.removeCallbacks(autosave);
        if (drafts != null) drafts.edit().remove(draftKey).apply();
        dialog.dismiss();
    }

    private void exit() {
        sync();
        if (!restored && baseline.equals(s.json().toString())) { close(); return; }
        new AlertDialog.Builder(a).setMessage(R.string.js_unsaved)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.js_discard, (d,w) -> close())
                .setPositiveButton(R.string.save, (d,w) -> save(false)).show();
    }

    private boolean valid() {
        sync();
        if (s.code.trim().isEmpty() || s.code.getBytes(StandardCharsets.UTF_8).length > ScriptFiles.LIMIT) {
            showCode(true);
            code.setError(a.getString(s.code.trim().isEmpty() ? R.string.script_code : R.string.script_file_limit));
            return false;
        }
        if (original == null && s.match.isEmpty() && s.name.isEmpty() && s.code.contains("==UserScript==")) {
            parseHeader();
            showCode(false);
            return false;
        }
        if (s.match.isEmpty()) {
            showCode(false);
            match.requestFocus();
            match.setError(a.getString(R.string.js_empty_scope));
            return false;
        }
        return true;
    }

    private void run() { run(false); }

    private void run(boolean expression) {
        if (run != null && run.running()) { run.stop(); return; }
        if (!valid()) return;
        if (tab.a.current() != tab || !tab.scriptPage(url, doc)) {
            App.toast(a.getString(R.string.script_page_unavailable));
            return;
        }
        if (!s.allowed(url, tab.incognito && original != null) || UserScripts.paused(url)) {
            showCode(false);
            App.toast(a.getString(R.string.js_blocked));
            return;
        }
        showCode(true);
        play.setText(R.string.stop);
        status.setText(R.string.js_running);
        Script trial = s.copy();
        if (tab.incognito && original == null) trial.privateTabs = true;
        if (expression) trial.code = "return (" + trial.code.trim().replaceFirst(";+$", "") + "\n)";
        run = tab.scripts.run(trial, url, -1, false, result -> {
            play.setText(R.string.js_run);
            if (!dialog.isShowing() || a.isDestroyed()) return;
            status.setText(a.getString(result.state) + " · " + a.getString(R.string.js_elapsed, result.elapsed)
                    + "   " + result.message + (result.log.isEmpty() ? "" : "\n" + result.log));
            if (s.close && result.state == R.string.js_success) exit();
        });
    }

    private void save(boolean as) {
        if (!valid()) return;
        if (as) {
            EditText input = new EditText(a);
            input.setSingleLine(true);
            input.setText(a.getString(R.string.js_copy, display(a, s)));
            input.selectAll();
            new AlertDialog.Builder(a).setTitle(R.string.js_save_as).setView(input)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.save, (d,w) -> {
                        Script copy = s.copy();
                        copy.id = UUID.randomUUID().toString();
                        copy.name = value(input);
                        copy.on = copy.tool = false;
                        commit(copy, null);
                    }).show();
            return;
        }
        if (original == null && !s.name.isEmpty()) for (Script other : UserScripts.all()) {
            if (!other.name.equals(s.name)) continue;
            new AlertDialog.Builder(a).setMessage(a.getString(R.string.js_duplicate, s.name))
                    .setNegativeButton(R.string.cancel, null)
                    .setNeutralButton(R.string.js_keep, (d,w) -> commit(s, null))
                    .setPositiveButton(R.string.js_replace, (d,w) -> commit(s, other)).show();
            return;
        }
        commit(s, original);
    }

    private void commit(Script next, Script old) {
        Runnable apply = () -> {
            if (old != null) {
                int pos = UserScripts.all().indexOf(old);
                if (pos < 0) { App.toast(a.getString(R.string.js_blocked)); return; }
                next.id = old.id;
                UserScripts.all().set(pos, next);
            } else UserScripts.all().add(next);
            UserScripts.save();
            close();
            if (changed != null) changed.run();
            App.toast(a.getString(R.string.js_saved));
        };
        if (next.on && next.enabled && (old == null || !old.on || !old.enabled
                || !old.match.equals(next.match) || !old.exclude.equals(next.exclude)
                || (!old.privateTabs && next.privateTabs))) {
            confirmAuto(a, next, apply);
        } else apply.run();
    }

    public static String display(Context a, Script s) {
        return s.name.isEmpty() ? a.getString(R.string.script_unnamed) : s.name;
    }

    public static void confirmAuto(Activity a, Script s, Runnable apply) {
        new AlertDialog.Builder(a).setTitle(display(a, s))
                .setMessage(s.match + (s.exclude.isEmpty() ? "" : "\n− " + s.exclude)
                        + "\n\n" + a.getString(R.string.js_global_confirm))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d,w) -> apply.run()).show();
    }

    public static void confirmDelete(Activity a, Script s, Runnable after) {
        new AlertDialog.Builder(a).setMessage(a.getString(R.string.js_remove, display(a, s)))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.remove, (d,w) -> {
                    UserScripts.all().remove(s);
                    UserScripts.save();
                    App.prefs().edit().remove("script_recent_" + s.id).apply();
                    a.getSharedPreferences("script_drafts", Context.MODE_PRIVATE).edit().remove(s.id).apply();
                    after.run();
                }).show();
    }
}
