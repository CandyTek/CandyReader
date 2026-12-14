package com.rc.novelreader.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.ScriptEditor;
import com.rc.novelreader.browser.UserScripts;
import com.rc.novelreader.browser.UserScripts.Script;
import com.rc.novelreader.net.ScriptFiles;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class ScriptsActivity extends Activity {
    private final List<Script> visible = new ArrayList<>();
    private EditText filter;
    private TextView empty;
    private int sort;
    private String export;
    private boolean share;
    private final int[] orders = {R.string.js_order, R.string.script_name, R.string.js_recent, R.string.js_star, R.string.js_group};

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return visible.size(); }
        @Override public Script getItem(int i) { return visible.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Script s = getItem(i);
            LinearLayout row = new LinearLayout(ScriptsActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(App.dp(14), App.dp(8), App.dp(6), App.dp(8));
            LinearLayout titles = new LinearLayout(ScriptsActivity.this);
            titles.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(ScriptsActivity.this);
            name.setTextSize(16);
            name.setTextColor(getColor(R.color.text_primary));
            name.setText((s.pinned ? "↑ " : "") + (s.favorite ? "★ " : "") + display(s));
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            titles.addView(name);
            TextView scope = new TextView(ScriptsActivity.this);
            scope.setText(s.match.replace('\n', ' ') + (s.exclude.isEmpty() ? "" : "  − " + s.exclude.replace('\n', ' ')));
            scope.setSingleLine();
            scope.setEllipsize(TextUtils.TruncateAt.END);
            scope.setTextSize(13);
            titles.addView(scope);
            TextView state = new TextView(ScriptsActivity.this);
            state.setTextSize(12);
            state.setTextColor(getColor(s.enabled ? R.color.brand : R.color.text_secondary));
            state.setText((sort == 0 ? "#" + (UserScripts.all().indexOf(s) + 1) + " · " : "")
                    + (s.group.isEmpty() ? "" : s.group + " · ") + getString(!s.enabled ? R.string.js_disabled
                    : s.on ? R.string.js_auto : R.string.js_manual)
                    + (s.recent() == 0 ? "" : " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(new Date(s.recent()))));
            titles.addView(state);
            row.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
            CheckBox enabled = new CheckBox(ScriptsActivity.this);
            enabled.setFocusable(false);
            enabled.setContentDescription(getString(R.string.js_enable) + " · " + display(s));
            enabled.setChecked(s.enabled);
            enabled.setOnClickListener(v -> {
                boolean on = enabled.isChecked();
                enabled.setChecked(s.enabled);
                Runnable apply = () -> { s.enabled = on; save(); };
                if (on && s.on) ScriptEditor.confirmAuto(ScriptsActivity.this, s, apply);
                else apply.run();
            });
            row.addView(enabled, App.dp(46), App.dp(48));
            ImageButton more = new ImageButton(ScriptsActivity.this);
            more.setContentDescription(getString(R.string.js_more));
            more.setImageResource(R.drawable.ic_more);
            more.setColorFilter(getColor(R.color.brand));
            more.setBackgroundColor(0);
            more.setFocusable(false);
            more.setOnClickListener(v -> actions(s));
            row.addView(more, App.dp(46), App.dp(48));
            return row;
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        sort = App.prefs().getInt("scripts_sort", 0);
        if (sort < 0 || sort >= orders.length) sort = 0;
        if (state != null) {
            export = state.getString("export");
            share = state.getBoolean("share");
        }
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(App.dp(12), App.dp(6), App.dp(12), 0);
        filter = new EditText(this);
        filter.setHint(R.string.js_filter);
        filter.setTextSize(15);
        filter.setSingleLine();
        bar.addView(filter, new LinearLayout.LayoutParams(0, -2, 1));
        TextView order = new TextView(this);
        order.setGravity(Gravity.CENTER);
        order.setTextColor(getColor(R.color.brand));
        order.setText(getString(orders[sort]) + " ▾");
        order.setOnClickListener(v -> {
            String[] names = new String[orders.length];
            for (int i = 0; i < orders.length; i++) names[i] = getString(orders[i]);
            new AlertDialog.Builder(this).setTitle(R.string.sort).setSingleChoiceItems(names, sort, (d,i) -> {
                sort = i;
                App.prefs().edit().putInt("scripts_sort", i).apply();
                order.setText(names[i] + " ▾");
                d.dismiss();
                refresh();
            }).show();
        });
        bar.addView(order, -2, App.dp(48));
        body.addView(bar);
        CheckBox pause = new CheckBox(this);
        pause.setText(R.string.js_pause);
        pause.setChecked(App.prefs().getBoolean("scripts_paused", false));
        pause.setOnCheckedChangeListener((v,on) -> App.prefs().edit().putBoolean("scripts_paused", on).apply());
        body.addView(pause);
        ListView list = new ListView(this);
        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(App.dp(32), 0, App.dp(32), 0);
        body.addView(empty, -1, -1);
        body.addView(list, -1, -1);
        list.setEmptyView(empty);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p,v,i,id) -> ScriptEditor.manage(this, visible.get(i), null, this::refresh));
        list.setOnItemLongClickListener((p,v,i,id) -> { actions(visible.get(i)); return true; });
        filter.addTextChangedListener(new ScriptEditor.Watcher() {
            @Override public void afterTextChanged(Editable text) { refresh(); }
        });
        setContentView(body);
        refresh();
        String url = getIntent().getStringExtra("install");
        getIntent().removeExtra("install");
        Uri source = getIntent().getData();
        getIntent().setData(null);
        if (source != null) importFile(source);
        else if (url != null) importUrl(url);
        else if (App.prefs().getBoolean("script_updates", false)
                && System.currentTimeMillis() - App.prefs().getLong("scripts_checked", 0) > 86400000L) {
            App.prefs().edit().putLong("scripts_checked", System.currentTimeMillis()).apply();
            checkUpdates(new ArrayList<>(UserScripts.all()), true);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("export", export);
        state.putBoolean("share", share);
    }

    private String display(Script s) { return ScriptEditor.display(this, s); }
    private void save() { UserScripts.save(); refresh(); }

    private void refresh() {
        visible.clear();
        String q = filter.getText().toString().toLowerCase(Locale.ROOT).trim();
        for (Script s : UserScripts.all()) {
            if (sort == 3 && !s.favorite) continue;
            if ((s.name + "\n" + s.group + "\n" + s.match).toLowerCase(Locale.ROOT).contains(q)) visible.add(s);
        }
        Collections.sort(visible, (a,b) -> {
            if (sort == 2) return Long.compare(b.recent(), a.recent());
            if (a.pinned != b.pinned) return Boolean.compare(b.pinned, a.pinned);
            if (sort == 1) return a.name.compareToIgnoreCase(b.name);
            if (sort == 4) return a.group.compareToIgnoreCase(b.group);
            return 0;
        });
        empty.setText(UserScripts.all().isEmpty() ? R.string.scripts_empty : R.string.js_no_match);
        adapter.notifyDataSetChanged();
    }

    private void actions(Script s) {
        List<String> names = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        class MenuRows {
            void add(int title, Runnable action) { names.add(getString(title)); actions.add(action); }
            void toggle(int title, boolean state, Runnable action) {
                names.add((state ? "✓ " : "") + getString(title));
                actions.add(() -> { action.run(); save(); });
            }
        }
        MenuRows m = new MenuRows();
        m.add(R.string.edit, () -> ScriptEditor.manage(this, s, null, this::refresh));
        m.toggle(R.string.js_star, s.favorite, () -> s.favorite = !s.favorite);
        m.toggle(R.string.js_pin, s.pinned, () -> s.pinned = !s.pinned);
        m.toggle(R.string.js_tool, s.tool, () -> s.tool = !s.tool);
        int i = UserScripts.all().indexOf(s);
        if (i > 0) m.add(R.string.js_move_up, () -> move(s, -1));
        if (i + 1 < UserScripts.all().size()) m.add(R.string.js_move_down, () -> move(s, 1));
        m.add(R.string.rd_copy, () -> {
            Script copy = s.copy();
            copy.id = UUID.randomUUID().toString();
            copy.name = getString(R.string.js_copy, display(s));
            copy.on = copy.tool = false;
            ScriptEditor.manage(this, null, copy, this::refresh);
        });
        m.add(R.string.js_export, () -> export(s, false));
        m.add(R.string.share, () -> {
            if (s.code.length() > 120000) export(s, true);
            else startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, s.code), getString(R.string.share)));
        });
        m.add(R.string.js_update, () -> checkUpdates(Collections.singletonList(s), false));
        m.add(R.string.remove, () -> ScriptEditor.confirmDelete(this, s, this::refresh));
        new AlertDialog.Builder(this).setTitle(display(s)).setItems(names.toArray(new String[0]),
                (d,index) -> actions.get(index).run()).show();
    }

    private void move(Script s, int amount) {
        int i = UserScripts.all().indexOf(s);
        Collections.swap(UserScripts.all(), i, i + amount);
        save();
        App.toast(getString(R.string.js_order) + " · " + (i + 1 + amount));
    }

    private void export(Script s, boolean thenShare) {
        export = s.id;
        share = thenShare;
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/javascript")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,
                        display(s).replaceAll("[\\\\/:*?\"<>|]", "_") + ".user.js"), 3);
    }

    @Override public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, R.string.new_script).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 2, 1, R.string.script_import);
        menu.add(0, 4, 2, R.string.js_from_url);
        menu.add(0, 5, 3, R.string.js_update);
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home: finish(); break;
            case 1: ScriptEditor.manage(this, null, null, this::refresh); break;
            case 2:
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2);
                break;
            case 4:
                EditText address = new EditText(this);
                address.setSingleLine();
                address.setHint(R.string.js_source);
                new AlertDialog.Builder(this).setTitle(R.string.js_from_url).setView(address)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.js_review, (d,w) -> importUrl(address.getText().toString().trim())).show();
                break;
            case 5: checkUpdates(new ArrayList<>(UserScripts.all()), false); break;
            default: return super.onOptionsItemSelected(item);
        }
        return true;
    }

    private void importFile(Uri uri) {
        App.IO.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                review(UserScripts.metadata(ScriptFiles.code(ScriptFiles.read(in))));
            } catch (Exception e) { App.toast(getString(R.string.sh_import_failed, e.getLocalizedMessage())); }
        });
    }

    private void importUrl(String url) {
        if (!UserScripts.matches("*", url)) { App.toast(getString(R.string.js_bad_url)); return; }
        App.toast(getString(R.string.download_started, url));
        App.IO.execute(() -> {
            try { review(ScriptFiles.download(url)); }
            catch (Exception e) { App.toast(getString(R.string.sh_import_failed, e.getLocalizedMessage())); }
        });
    }

    private void review(Script next) {
        runOnUiThread(() -> {
            if (!isDestroyed() && !isFinishing()) ScriptEditor.manage(this, null, next, this::refresh);
        });
    }

    private void checkUpdates(List<Script> scripts, boolean automatic) {
        if (!automatic) App.toast(getString(R.string.checking_updates));
        App.IO.execute(() -> {
            List<Script> installed = new ArrayList<>(), updates = new ArrayList<>();
            List<String> names = new ArrayList<>();
            String error = null;
            boolean checked = false;
            for (Script s : scripts) {
                if (automatic && (!s.enabled || !App.prefs().getBoolean("script_updates", false))) continue;
                if (!UserScripts.matches("*", ScriptFiles.updateUrl(s))) continue;
                checked = true;
                try {
                    Script next = ScriptFiles.update(s);
                    if (next == null) continue;
                    installed.add(s);
                    updates.add(next);
                    names.add(display(s) + "  " + UserScripts.parse(s.code).version + " → " + UserScripts.parse(next.code).version);
                } catch (Exception e) { error = getString(R.string.download_failed, e.getMessage()); }
            }
            if (!automatic && error != null) App.toast(error);
            if (updates.isEmpty()) {
                if (!automatic && error == null) App.toast(getString(checked ? R.string.js_latest : R.string.js_no_source));
                return;
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                new AlertDialog.Builder(this).setTitle(R.string.js_update).setItems(names.toArray(new String[0]), (d,i) -> {
                    Script old = installed.get(i), next = updates.get(i);
                    if (!UserScripts.all().contains(old)) return;
                    Script working = old.copy();
                    working.code = next.code;
                    if (working.source.isEmpty()) working.source = next.source;
                    ScriptEditor.manage(this, old, working, this::refresh);
                }).setNegativeButton(R.string.cancel, null).show();
            });
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == 2) importFile(uri);
        else if (request == 3) {
            Script s = UserScripts.find(export);
            boolean thenShare = share;
            if (s == null) return;
            App.IO.execute(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException();
                    out.write(s.code.getBytes(StandardCharsets.UTF_8));
                } catch (Exception e) {
                    App.toast(getString(R.string.export_failed, e.getLocalizedMessage()));
                    return;
                }
                App.toast(getString(R.string.js_exported));
                if (thenShare) runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                            .setType("text/javascript").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), getString(R.string.share)));
                });
            });
        }
    }
}
