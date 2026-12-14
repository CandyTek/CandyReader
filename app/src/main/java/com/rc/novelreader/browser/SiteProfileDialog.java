package com.rc.novelreader.browser;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.SiteTests.Check;
import com.rc.novelreader.net.RenderedPage;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.sniff.ProfilePreview;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;

/** Manual review in debug builds. Only the link and checked fields are saved. */
final class SiteProfileDialog {
    private final BrowserActivity a;
    private final String page;
    private final Tab tab;
    private final int document;
    private final EnumMap<Check, LinearLayout> rows = new EnumMap<>(Check.class);
    private final TextView status;
    private final AlertDialog dialog;

    SiteProfileDialog(BrowserActivity a, SiteTests.Entry entry, String page, Runnable changed) {
        this.a = a;
        this.page = page;
        tab = a.current();
        document = tab == null ? -1 : tab.pageSeq;
        boolean editing = page.equals(entry.profile);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(App.dp(22), App.dp(12), App.dp(22), App.dp(6));
        TextView addresses = new TextView(a);
        addresses.setText(a.getString(R.string.site_test_addresses, entry.url, page));
        if (entry.profile != null && !editing) addresses.append(a.getString(R.string.site_test_replace, entry.profile));
        addresses.setTextIsSelectable(true);
        addresses.setPadding(0, 0, 0, App.dp(8));
        box.addView(addresses);
        status = new TextView(a);
        box.addView(status);

        Set<Check> checks = EnumSet.noneOf(Check.class);
        if (editing) checks.addAll(entry.checks);
        for (Check check : Check.values()) {
            CheckBox option = new CheckBox(a);
            option.setText(check.label);
            option.setMinHeight(App.dp(44));
            option.setChecked(checks.contains(check));
            option.setOnCheckedChangeListener((button, correct) -> {
                if (correct) checks.add(check);
                else checks.remove(check);
            });
            box.addView(option);
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(option.getCompoundPaddingLeft(), 0, 0, App.dp(6));
            rows.put(check, row);
            box.addView(row);
        }
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        AlertDialog.Builder builder = new AlertDialog.Builder(a)
                .setTitle(editing ? R.string.site_test_edit_profile : R.string.site_test_bind_profile)
                .setView(scroll).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> {
                    if (SiteTests.bind(entry.url, page, checks)) {
                        App.toast(a.getString(R.string.site_test_profile_saved));
                        changed.run();
                    }
                });
        if (editing) builder.setNeutralButton(R.string.site_test_unbind, (d, w) -> {
            SiteTests.unbind(entry.url);
            changed.run();
        });
        dialog = builder.create();
    }

    void show() {
        dialog.show();
        // A saved review can be edited from the test list while another page is open.
        if (tab == null || !page.equals(tab.url)) {
            status.setText(R.string.site_test_open_profile);
            return;
        }
        if (!tab.scriptPage(page, document)) {
            status.setText(R.string.site_test_preview_failed);
            return;
        }
        status.setText(R.string.sniffing);
        tab.web.evaluateJavascript(RenderedPage.BROWSER_SNAPSHOT, raw -> {
            if (!dialog.isShowing()) return;
            App.IO.execute(() -> {
                ProfilePreview preview = inspect(raw);
                App.MAIN.post(() -> display(preview));
            });
        });
    }

    private ProfilePreview inspect(String raw) {
        String snapshot = WebFetcher.decodeJs(raw);
        int cut = snapshot.indexOf('\n');
        if (cut < 0 || !page.equals(snapshot.substring(0, cut))) return null;
        try {
            return App.SNIFFER.previewProfile(page, snapshot.substring(cut + 1));
        } catch (RuntimeException | StackOverflowError ex) {
            android.util.Log.w("SiteProfileDialog", "Preview failed", ex);
            return null;
        }
    }

    private boolean current() {
        return dialog.isShowing() && !a.isDestroyed() && tab == a.current() && tab.scriptPage(page, document);
    }

    private void display(ProfilePreview preview) {
        if (!dialog.isShowing() || a.isDestroyed()) return;
        if (preview == null || !current()) {
            status.setText(R.string.site_test_preview_failed);
            return;
        }
        status.setVisibility(View.GONE);
        field(Check.COVER, preview.cover);
        field(Check.TITLE, preview.title);
        field(Check.AUTHOR, preview.author);
        field(Check.START, preview.start);
        field(Check.DESCRIPTION, preview.description);
        if (!preview.cover.value.isEmpty()) PageCover.preview(tab, preview.cover.value, bitmap -> {
            if (!current()) return;
            ImageView image = new ImageView(a);
            image.setImageBitmap(bitmap);
            image.setAdjustViewBounds(true);
            image.setMaxWidth(App.dp(76));
            image.setMaxHeight(App.dp(100));
            image.setPadding(0, 0, 0, App.dp(4));
            rows.get(Check.COVER).addView(image, 0, new LinearLayout.LayoutParams(-2, -2));
        });
    }

    private void field(Check check, ProfilePreview.Field field) {
        LinearLayout row = rows.get(check);
        TextView value = new TextView(a);
        value.setTextSize(14);
        boolean missing = field.value.isEmpty();
        value.setTextColor(a.getColor(missing ? R.color.text_secondary : R.color.text_primary));
        value.setText(missing ? a.getString(R.string.site_test_no_match) : bounded(field.value));
        value.setTextIsSelectable(true);
        row.addView(value);
        if (field.selector.isEmpty()) return;
        TextView source = new TextView(a);
        source.setTextSize(12);
        source.setTextColor(a.getColor(R.color.brand));
        source.setTypeface(Typeface.MONOSPACE);
        source.setText(field.matched.equals(field.value) ? bounded(field.selector)
                : a.getString(R.string.site_test_source, bounded(field.selector), bounded(field.matched)));
        source.setTextIsSelectable(true);
        row.addView(source);
    }

    // A broad user selector can match the whole document.
    private static String bounded(String text) {
        return text.length() <= 4096 ? text : text.substring(0, 4096) + "\u2026";
    }
}
