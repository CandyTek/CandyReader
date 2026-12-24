package com.rc.novelreader.shelf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.BookFiles;
import com.rc.novelreader.util.BookFiles.Entry;
import com.rc.novelreader.util.BookFiles.Format;
import com.rc.novelreader.util.BookFiles.Order;

import java.util.ArrayList;
import java.util.List;

/** A manual, metadata-only search of shared volumes. Only checked files reach the importer. */
public final class BookScanActivity extends Activity implements BookImport.Host {
    private static final int ACCESS = 1;
    private static final String TAG = "scan";
    private BookScan scan;
    private BookScanRows rows;
    private ListView list;
    private EditText search;
    private Button format, minimum, sort, submit, emptyAction;
    private CheckBox all;
    private TextView count, status;
    private String[] types, orders, shortOrders;
    private boolean requested, resumed, importing;
    private AlertDialog access, dialog;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setBackgroundDrawableResource(R.color.surface);
        setContentView(R.layout.activity_book_scan);
        requested = state != null && state.getBoolean("requested");
        importing = state != null && state.getBoolean("importing");
        scan = (BookScan) getFragmentManager().findFragmentByTag(TAG);
        if (scan == null) {
            scan = new BookScan();
            getFragmentManager().beginTransaction().add(scan, TAG).commit();
        }
        types = getResources().getStringArray(R.array.scan_formats);
        orders = getResources().getStringArray(R.array.scan_order);
        shortOrders = getResources().getStringArray(R.array.scan_order_short);
        list = findViewById(R.id.scanFiles);
        rows = new BookScanRows(this, scan, types);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, row, position, id) -> {
            if (scan.ready()) scan.toggle(rows.getItem(position));
        });
        count = findViewById(R.id.scanCount);
        status = findViewById(R.id.status);
        emptyAction = findViewById(R.id.scanEmptyAction);
        format = findViewById(R.id.scanFormat);
        minimum = findViewById(R.id.scanMinimum);
        sort = findViewById(R.id.scanSort);
        all = findViewById(R.id.scanAll);
        submit = findViewById(R.id.scanImport);
        // A landscape phone has very little height left once both system bars are reserved.
        android.content.res.Configuration screen = getResources().getConfiguration();
        if (screen.screenWidthDp >= 560 && screen.screenHeightDp < 500) compactHeader();
        findViewById(R.id.btnBack).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.scanPickFiles).setOnClickListener(v -> pickFiles());
        findViewById(R.id.clearFilters).setOnClickListener(v -> clear());
        findViewById(R.id.scanClearQuery).setOnClickListener(v -> search.setText(""));
        format.setOnClickListener(v -> chooseTypes());
        minimum.setOnClickListener(v -> chooseSize());
        sort.setOnClickListener(v -> chooseOrder());
        emptyAction.setOnClickListener(v -> {
            if (scan.count == 0) pickFiles();
            else clear();
        });
        all.setOnClickListener(v -> scan.toggleAll());
        submit.setOnClickListener(v -> submit());
        search = findViewById(R.id.search);
        search.setText(scan.query);
        App.numpadEnter(search);
        search.setOnEditorActionListener((v, action, event) -> {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(v.getWindowToken(), 0);
            findViewById(R.id.scanSearchBar).requestFocus();
            return true;
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                findViewById(R.id.scanClearQuery).setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                if (scan.query.contentEquals(s)) return;
                scan.query = s.toString();
                scan.refresh(true);
            }
        });
        if (importing) showImportProgress(getString(R.string.sh_importing));
    }

    private void compactHeader() {
        LinearLayout header = findViewById(R.id.scanHeader);
        LinearLayout tools = findViewById(R.id.scanTools);
        LinearLayout footer = findViewById(R.id.scanFooter);
        View field = findViewById(R.id.scanSearchBar);
        tools.removeView(field);
        LinearLayout.LayoutParams input = new LinearLayout.LayoutParams(0, App.dp(42), 1.5f);
        input.setMargins(App.dp(8), 0, App.dp(8), 0);
        header.addView(field, 2, input);
        ((LinearLayout) count.getParent()).removeView(count);
        count.setBackground(null);
        count.setGravity(Gravity.CENTER);
        footer.addView(count, 1, new LinearLayout.LayoutParams(0, -2, 1.5f));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("requested", requested);
        out.putBoolean("importing", importing);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!importing) resumeScan();
    }

    @Override protected void onPause() {
        resumed = false;
        if (access != null) access.dismiss();
        access = null;
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }

    private void pickFiles() {
        // Let the shelf launch its normal picker, which does not require shared-storage access.
        setResult(RESULT_OK);
        finish();
    }

    private boolean permitted() {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
                : checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void resumeScan() {
        if (isFinishing()) return;
        if (permitted()) {
            scan.start();
            render(false);
            return;
        }
        list.setVisibility(View.GONE);
        access = new AlertDialog.Builder(this).setTitle(R.string.sh_scan_books)
                .setMessage(requested ? R.string.sh_scan_denied : Build.VERSION.SDK_INT >= 30
                        ? R.string.sh_scan_permission : R.string.sh_scan_permission_legacy)
                .setNegativeButton(R.string.cancel, (d, w) -> finish())
                .setNeutralButton(R.string.sh_import_file, (d, w) -> pickFiles())
                .setPositiveButton(R.string.sh_scan_allow, (d, w) -> requestAccess())
                .setOnCancelListener(d -> finish()).show();
    }

    private void requestAccess() {
        requested = true;
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, ACCESS);
            return;
        }
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())), ACCESS);
        } catch (RuntimeException missing) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), ACCESS);
            } catch (RuntimeException unavailable) {
                pickFiles();
            }
        }
        // Settings does not return a grant in its result. Check again in onResume.
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == ACCESS && resumed) {
            if (access != null) access.dismiss();
            access = null;
            resumeScan();
        }
    }

    void render(boolean resetScroll) {
        if (importing || isFinishing() || access != null) return;
        int shown = scan.visible.size(), selected = scan.selected.size();
        boolean ready = scan.ready(), filtered = scan.filtered();
        list.setVisibility(shown > 0 ? View.VISIBLE : View.GONE);
        list.setEnabled(ready);
        rows.notifyDataSetChanged();
        if (resetScroll) list.setSelection(0);
        findViewById(R.id.scanMessage).setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
        findViewById(R.id.scanProgress).setVisibility(ready ? View.GONE : View.VISIBLE);
        emptyAction.setVisibility(ready ? View.VISIBLE : View.GONE);
        emptyAction.setText(scan.count == 0 ? R.string.sh_import_file : R.string.sh_clear_filters);
        if (!ready) status.setText(scan.filtering ? getString(R.string.sh_scan_filtering)
                : getString(R.string.sh_scan_progress, scan.count));
        else status.setText(scan.count == 0 ? R.string.sh_scan_empty : R.string.sh_scan_no_matches);
        count.setVisibility(ready || shown > 0 ? View.VISIBLE : View.GONE);
        String summary = getString(R.string.sh_scan_count, shown, scan.count);
        int hidden = selected - scan.checkedVisible;
        if (hidden > 0) summary += " · " + getString(R.string.sh_scan_hidden, hidden);
        count.setText(ready ? summary : getString(R.string.sh_scan_filtering));
        findViewById(R.id.scanClearQuery).setVisibility(scan.query.isEmpty() ? View.GONE : View.VISIBLE);
        findViewById(R.id.clearFilters).setVisibility(filtered ? View.VISIBLE : View.GONE);

        int n = scan.formats.size();
        format.setSelected(n > 0);
        format.setText(n == 0 ? getString(R.string.sh_scan_type) : n == 1
                ? types[scan.formats.iterator().next().ordinal()] : getString(R.string.sh_scan_types, n));
        minimum.setSelected(!scan.amount.isEmpty());
        minimum.setText(scan.amount.isEmpty() ? getString(R.string.sh_scan_minimum)
                : getString(R.string.sh_scan_filter_size, scan.amount,
                getString(scan.megabytes ? R.string.sh_scan_mb : R.string.sh_scan_kb)));
        sort.setText(shortOrders[scan.order.ordinal()]);
        sort.setContentDescription(getString(R.string.sort) + " · " + orders[scan.order.ordinal()]);
        sort.setSelected(scan.order != Order.NAME_ASC);
        boolean checked = shown > 0 && scan.checkedVisible == shown;
        all.setEnabled(ready && shown > 0);
        all.setChecked(checked);
        all.setText(filtered ? (checked ? R.string.sh_scan_none_visible : R.string.sh_scan_all_visible)
                : (checked ? R.string.sh_scan_none : R.string.sh_scan_all));
        submit.setEnabled(ready && selected > 0);
        submit.setAlpha(submit.isEnabled() ? 1 : .45f);
        submit.setText(selected == 0 ? getString(R.string.sh_import_now) : getString(R.string.sh_scan_import, selected));
    }

    private void clear() {
        scan.query = scan.amount = "";
        scan.formats.clear();
        search.setText("");
        scan.refresh(false);
    }

    private void chooseOrder() {
        dialog = new AlertDialog.Builder(this).setTitle(R.string.sort)
                .setSingleChoiceItems(orders, scan.order.ordinal(), (d, which) -> {
                    d.dismiss();
                    scan.order = Order.values()[which];
                    scan.refresh(false);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void chooseTypes() {
        boolean[] chosen = new boolean[types.length];
        for (Format type : scan.formats) chosen[type.ordinal()] = true;
        dialog = new AlertDialog.Builder(this).setTitle(R.string.sh_scan_type)
                .setMultiChoiceItems(types, chosen, (d, which, checked) -> chosen[which] = checked)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    scan.formats.clear();
                    for (Format type : Format.values()) if (chosen[type.ordinal()]) scan.formats.add(type);
                    if (scan.formats.size() == types.length) scan.formats.clear();
                    scan.refresh(false);
                }).setNeutralButton(R.string.sh_scan_no_limit, (d, w) -> {
                    scan.formats.clear();
                    scan.refresh(false);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void chooseSize() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(App.dp(22), App.dp(8), App.dp(18), 0);
        EditText amount = new EditText(this);
        amount.setSingleLine();
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setHint(R.string.sh_scan_size_hint);
        amount.setText(scan.amount);
        amount.selectAll();
        box.addView(amount, new LinearLayout.LayoutParams(0, -2, 1));
        RadioGroup units = new RadioGroup(this);
        units.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton kb = new RadioButton(this), mb = new RadioButton(this);
        kb.setText(R.string.sh_scan_kb);
        mb.setText(R.string.sh_scan_mb);
        units.addView(kb);
        units.addView(mb);
        units.check((scan.megabytes ? mb : kb).getId());
        box.addView(units);
        AlertDialog choice = new AlertDialog.Builder(this).setTitle(R.string.sh_scan_size_prompt).setView(box)
                .setPositiveButton(R.string.ok, null).setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.sh_scan_no_limit, (d, w) -> {
                    scan.amount = "";
                    scan.refresh(false);
                }).show();
        dialog = choice;
        choice.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = amount.getText().toString().trim();
            long bytes = BookFiles.minimumBytes(value, mb.isChecked());
            if (bytes < 0) {
                amount.setError(getString(R.string.sh_scan_size_invalid));
                return;
            }
            scan.amount = bytes == 0 ? "" : value;
            scan.megabytes = mb.isChecked();
            choice.dismiss();
            scan.refresh(false);
        });
    }

    private void submit() {
        if (importing || !scan.ready() || scan.selected.isEmpty()) return;
        if (!permitted()) {
            resumeScan();
            return;
        }
        importing = true;
        showImportProgress(getString(R.string.sh_importing));
        List<Uri> files = new ArrayList<>(scan.selected.size());
        for (Entry entry : scan.selected) files.add(Uri.fromFile(entry.file));
        BookImport.start(this, files);
    }

    @Override public void showImportProgress(String message) {
        findViewById(R.id.scanPickFiles).setVisibility(View.GONE);
        findViewById(R.id.scanSearchBar).setVisibility(View.GONE);
        findViewById(R.id.scanTools).setVisibility(View.GONE);
        findViewById(R.id.scanFooter).setVisibility(View.GONE);
        list.setVisibility(View.GONE);
        count.setVisibility(View.GONE);
        emptyAction.setVisibility(View.GONE);
        findViewById(R.id.scanMessage).setVisibility(View.VISIBLE);
        findViewById(R.id.scanProgress).setVisibility(message == null ? View.GONE : View.VISIBLE);
        status.setText(message);
    }

    @Override public void importFinished() { finish(); }
}
