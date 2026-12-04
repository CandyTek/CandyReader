package com.rc.novelreader.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DialogFragment;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.SearchEngines.Engine;

import java.util.List;

public class SearchEnginesActivity extends Activity {
    private List<Engine> engines;
    private Engine selected;
    private ListView list;
    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return engines.size(); }
        @Override public Engine getItem(int position) { return engines.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            Engine e = getItem(position);
            Row row = recycled == null ? new Row() : (Row) recycled;
            row.name.setText(e.label(SearchEnginesActivity.this));
            row.url.setText(e.url);
            row.radio.setChecked(e.id.equals(selected.id));
            row.edit.setVisibility(e.builtin < 0 ? View.VISIBLE : View.GONE);
            row.edit.setContentDescription(getString(R.string.edit_named_engine, e.label(SearchEnginesActivity.this)));
            row.edit.setOnClickListener(v -> edit(e));
            return row;
        }
    };

    private final class Row extends LinearLayout {
        final RadioButton radio;
        final TextView name, url;
        final Button edit;

        Row() {
            super(SearchEnginesActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(App.dp(12), App.dp(6), App.dp(12), App.dp(6));
            setMinimumHeight(App.dp(64));
            radio = new RadioButton(getContext());
            radio.setFocusable(false);
            radio.setClickable(false);
            radio.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(radio);
            LinearLayout labels = new LinearLayout(getContext());
            labels.setOrientation(VERTICAL);
            labels.setPadding(App.dp(8), 0, App.dp(8), 0);
            name = new TextView(getContext());
            name.setTextSize(16);
            name.setTextColor(getColor(R.color.text_primary));
            url = new TextView(getContext());
            url.setTextSize(13);
            for (TextView line : new TextView[]{name, url}) {
                line.setSingleLine(true);
                line.setEllipsize(TextUtils.TruncateAt.END);
                labels.addView(line);
            }
            addView(labels, new LayoutParams(0, -2, 1));
            edit = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
            edit.setText(R.string.edit);
            edit.setFocusable(false);
            addView(edit);
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setCheckable(true);
            info.setChecked(radio.isChecked());
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        list = new ListView(this);
        list.setId(android.R.id.list);
        reload();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, v, position, id) -> {
            selected = engines.get(position);
            SearchEngines.select(selected);
            adapter.notifyDataSetChanged();
        });
        setContentView(list);
    }

    private void reload() {
        engines = SearchEngines.all();
        selected = SearchEngines.current();
        adapter.notifyDataSetChanged();
    }

    private void edit(Engine e) {
        Editor editor = new Editor();
        Bundle args = new Bundle();
        if (e != null) {
            args.putString("id", e.id);
            args.putString("name", e.name);
            args.putString("url", e.url);
        }
        editor.setArguments(args);
        editor.show(getFragmentManager(), "editor");
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, R.string.add_engine).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) finish();
        else if (item.getItemId() == 1) edit(null);
        else return super.onOptionsItemSelected(item);
        return true;
    }

    public static class Editor extends DialogFragment {
        @Override
        public Dialog onCreateDialog(Bundle state) {
            SearchEnginesActivity a = (SearchEnginesActivity) getActivity();
            Bundle args = getArguments();
            String id = args.getString("id");
            LinearLayout fields = new LinearLayout(a);
            fields.setPadding(App.dp(20), App.dp(8), App.dp(20), 0);
            fields.setOrientation(LinearLayout.VERTICAL);
            EditText name = new EditText(a), url = new EditText(a);
            // Stable IDs let DialogFragment restore unfinished edits on rotation.
            name.setId(android.R.id.text1);
            name.setSingleLine(true);
            name.setHint(R.string.engine_name);
            name.setText(args.getString("name"));
            url.setId(android.R.id.text2);
            url.setSingleLine(true);
            url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            url.setHint(R.string.pref_search_custom);
            url.setText(args.getString("url"));
            fields.addView(name);
            fields.addView(url);
            TextView help = new TextView(a);
            help.setText(R.string.pref_search_custom_sum);
            fields.addView(help);
            ScrollView scroll = new ScrollView(a);
            scroll.addView(fields);
            AlertDialog.Builder builder = new AlertDialog.Builder(a)
                    .setTitle(id == null ? R.string.add_engine : R.string.edit_engine)
                    .setView(scroll).setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.save, null);
            if (id != null) builder.setNeutralButton(R.string.remove, (d, w) -> {
                SearchEngines.remove(id);
                a.reload();
            });
            AlertDialog dialog = builder.create();
            dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String label = name.getText().toString().trim(), template = url.getText().toString().trim();
                if (label.isEmpty()) {
                    name.requestFocus();
                    name.setError(getString(R.string.engine_name_required));
                } else if (!SearchEngines.validTemplate(template)) {
                    url.requestFocus();
                    url.setError(getString(R.string.search_custom_bad));
                } else {
                    SearchEngines.save(id, label, template);
                    a.reload();
                    if (id == null) a.list.setSelection(a.engines.size() - 1);
                    dismiss();
                }
            }));
            return dialog;
        }
    }
}
