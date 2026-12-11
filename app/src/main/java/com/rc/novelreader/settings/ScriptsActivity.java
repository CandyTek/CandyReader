package com.rc.novelreader.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.UserScripts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Manages user scripts: JavaScript that runs on matching pages after they load. */
public class ScriptsActivity extends Activity {
    private final BaseAdapter adapter = new BaseAdapter() {
        @Override
        public int getCount() {
            return UserScripts.all().size();
        }

        @Override
        public Object getItem(int position) {
            return UserScripts.all().get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View v, ViewGroup parent) {
            final UserScripts.Script s = UserScripts.all().get(position);
            LinearLayout row = new LinearLayout(ScriptsActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(App.dp(16), App.dp(8), App.dp(8), App.dp(8));
            LinearLayout texts = new LinearLayout(ScriptsActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = new TextView(ScriptsActivity.this), t2 = new TextView(ScriptsActivity.this);
            t1.setText(s.name.isEmpty() ? getString(R.string.script_unnamed) : s.name);
            t1.setTextSize(15);
            t1.setTextColor(getColor(R.color.text_primary));
            t2.setText(s.match.replace('\n', ' '));
            t2.setTextSize(12);
            t2.setSingleLine(true);
            texts.addView(t1);
            texts.addView(t2);
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            CheckBox on = new CheckBox(ScriptsActivity.this);
            on.setContentDescription(getString(R.string.script_auto));
            on.setChecked(s.on);
            on.setFocusable(false);
            on.setOnCheckedChangeListener((b, checked) -> {
                s.on = checked;
                UserScripts.save();
            });
            row.addView(on);
            return row;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        ListView list = new ListView(this);
        TextView empty = new TextView(this);
        empty.setText(R.string.scripts_empty);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(App.dp(32), 0, App.dp(32), 0);
        empty.setVisibility(View.GONE);
        addContentView(list, new ViewGroup.LayoutParams(-1, -1));
        addContentView(empty, new ViewGroup.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> edit(UserScripts.all().get(pos), null));
    }

    private void edit(final UserScripts.Script existing, UserScripts.Script imported) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(App.dp(20), App.dp(8), App.dp(20), 0);
        final EditText name = new EditText(this), match = new EditText(this), code = new EditText(this);
        final EditText exclude = new EditText(this);
        exclude.setHint(R.string.script_exclude);
        exclude.setTextSize(13);
        CheckBox auto = new CheckBox(this);
        auto.setText(R.string.script_auto);
        name.setHint(R.string.script_name);
        name.setSingleLine(true);
        match.setHint(R.string.script_match);
        match.setTextSize(13);
        code.setHint(R.string.script_code);
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextSize(12.5f);
        code.setGravity(Gravity.TOP | Gravity.START);
        code.setMinLines(8);
        code.setHorizontallyScrolling(true);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        UserScripts.Script initial = existing != null ? existing : imported;
        auto.setChecked(initial == null || initial.on);
        if (initial != null) {
            name.setText(initial.name);
            match.setText(initial.match);
            exclude.setText(initial.exclude);
            code.setText(initial.code);
        }
        box.addView(name);
        box.addView(match);
        box.addView(exclude);
        box.addView(auto);
        box.addView(code);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(R.string.user_scripts).setView(scroll)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null);
        if (existing != null) {
            b.setNeutralButton(R.string.remove, (d, w) -> {
                UserScripts.all().remove(existing);
                UserScripts.save();
                adapter.notifyDataSetChanged();
            });
        }
        AlertDialog dialog = b.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (code.getText().toString().trim().isEmpty()) {
                code.setError(getString(R.string.script_code));
                return;
            }
            UserScripts.Script previous = UserScripts.metadata(initial == null ? "" : initial.code);
            UserScripts.Script parsed = UserScripts.metadata(code.getText().toString());
            UserScripts.Script s = existing == null ? new UserScripts.Script() : existing;
            s.name = fieldValue(name, previous.name, parsed.name);
            s.match = fieldValue(match, previous.match, parsed.match);
            s.exclude = fieldValue(exclude, previous.exclude, parsed.exclude);
            s.on = auto.isChecked();
            s.code = parsed.code;
            if (existing == null) UserScripts.all().add(s);
            UserScripts.save();
            adapter.notifyDataSetChanged();
            dialog.dismiss();
        });
    }

    private static String fieldValue(EditText field, String oldDefault, String newDefault) {
        String value = field.getText().toString().trim();
        return value.isEmpty() || value.equals(oldDefault) ? newDefault : value;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, R.string.new_script).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 2, 1, R.string.script_import);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) finish();
        else if (item.getItemId() == 1) edit(null, null);
        else if (item.getItemId() == 2) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2);
        return true;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 2 || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        App.IO.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException();
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (bytes.size() + count > 1024 * 1024) throw new IOException(getString(R.string.script_file_limit));
                    bytes.write(buffer, 0, count);
                }
                UserScripts.Script draft = UserScripts.metadata(StandardCharsets.UTF_8.newDecoder()
                        .decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString());
                if (draft.code.indexOf('\0') >= 0 || draft.code.trim().isEmpty())
                    throw new IOException(getString(R.string.script_invalid));
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) edit(null, draft); });
            } catch (Exception e) {
                App.toast(getString(R.string.sh_import_failed, e.getLocalizedMessage()));
            }
        });
    }
}
