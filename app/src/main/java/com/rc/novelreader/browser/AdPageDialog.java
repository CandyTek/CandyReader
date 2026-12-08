package com.rc.novelreader.browser;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.Urls;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public final class AdPageDialog {
    static void show(Context c, String url) {
        String match = AdBlocker.matchingRule(url);
        if (match != null) {
            new AlertDialog.Builder(c).setTitle(R.string.unmark_ad_page).setMessage(label(c, match))
                    .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.ok, (d, w) -> {
                        AdBlocker.setMarked(match, false);
                        App.toast(c.getString(R.string.ad_page_removed));
                    }).show();
            return;
        }
        String host = AdPageRules.hostRule(url, false), port = AdPageRules.hostRule(url, true);
        String[] choices = {c.getString(R.string.ad_exact), port == null ? c.getString(R.string.ad_authority) : label(c, port),
                host == null ? c.getString(R.string.ad_host) : label(c, host), c.getString(R.string.ad_regex)};
        new AlertDialog.Builder(c).setTitle(R.string.mark_ad_page).setItems(choices, (d, i) -> {
            if (i == 3) regex(c, url, host);
            else save(c, i == 0 ? url : i == 1 ? port : host);
        }).show();
    }

    public static String label(Context c, String rule) {
        if (rule.startsWith(AdPageRules.REGEX)) return c.getString(R.string.ad_regex) + "\n" + rule.substring(AdPageRules.REGEX.length());
        if (rule.startsWith(AdPageRules.HOST)) return c.getString(R.string.ad_host) + "\n" + rule.substring(AdPageRules.HOST.length());
        if (rule.startsWith(AdPageRules.PORT)) return c.getString(R.string.ad_authority) + "\n" + rule.substring(AdPageRules.PORT.length());
        return rule;
    }

    private static void save(Context c, String rule) {
        if (rule == null) return;
        AdBlocker.setMarked(rule, true);
        App.toast(c.getString(R.string.ad_page_added));
    }

    // Escape individual metacharacters so replacing part of the address with \d+ stays editable.
    private static String literal(String value) {
        StringBuilder escaped = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if ("\\.^$|?*+()[]{}".indexOf(ch) >= 0) escaped.append('\\');
            escaped.append(ch);
        }
        return escaped.toString();
    }

    private static void regex(Context c, String url, String host) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = App.dp(16);
        box.setPadding(pad, 0, pad, 0);
        EditText field = new EditText(c);
        field.setSingleLine();
        field.setText(literal(Urls.stripFragment(url)));
        field.setSelection(field.length());
        box.addView(field);
        Button trim = new Button(c);
        trim.setText(R.string.ad_trim);
        trim.setEnabled(host != null);
        trim.setOnClickListener(v -> {
            field.setText(literal(host.substring(AdPageRules.HOST.length())));
            field.setSelection(field.length());
        });
        box.addView(trim);
        HorizontalScrollView scroll = new HorizontalScrollView(c);
        LinearLayout row = new LinearLayout(c);
        for (String token : new String[]{"\\w+", "\\d+", ".", "+", "?"}) {
            Button key = new Button(c);
            key.setText(token);
            key.setAllCaps(false);
            key.setOnClickListener(v -> {
                int a = Math.max(0, field.getSelectionStart()), b = Math.max(0, field.getSelectionEnd());
                field.getText().replace(Math.min(a, b), Math.max(a, b), token);
            });
            row.addView(key, App.dp(54), -2);
        }
        scroll.addView(row);
        box.addView(scroll);
        AlertDialog dialog = new AlertDialog.Builder(c).setTitle(R.string.ad_regex).setMessage(R.string.ad_regex_help)
                .setView(box).setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.ok, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String expression = field.getText().toString();
            try {
                if (!expression.trim().isEmpty()) {
                    Pattern.compile(expression);
                    save(c, AdPageRules.REGEX + expression);
                    dialog.dismiss();
                    return;
                }
            } catch (PatternSyntaxException ignored) {}
            field.setError(c.getString(R.string.rd_regex_bad));
        });
    }
}
