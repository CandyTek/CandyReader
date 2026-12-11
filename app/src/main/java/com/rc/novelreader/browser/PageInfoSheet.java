package com.rc.novelreader.browser;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.http.SslCertificate;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.webkit.CookieManager;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.settings.ScriptsActivity;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.util.QrDialog;
import com.rc.novelreader.util.Urls;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

final class PageInfoSheet {
    private PageInfoSheet() {}

    static void show(BrowserActivity a, Tab tab) {
        String url = tab.address();
        String host = Urls.host(url);
        boolean online = url.startsWith("https://") || url.startsWith("http://");
        ScrollView scroll = new ScrollView(a);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(App.dp(20), App.dp(20), App.dp(20), App.dp(12));
        scroll.addView(body);
        Dialog sheet = a.sheet(scroll);
        sheet.setTitle(R.string.page_info);

        LinearLayout header = new LinearLayout(a);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(a);
        icon.setBackgroundResource(R.drawable.field_bg);
        int inset = App.dp(10);
        icon.setPadding(inset, inset, inset, inset);
        Favicons.show(icon, url, online ? R.drawable.ic_globe : R.drawable.ic_local_page, a.getColor(R.color.brand));
        header.addView(icon, App.dp(48), App.dp(48));
        LinearLayout heading = new LinearLayout(a);
        heading.setOrientation(LinearLayout.VERTICAL);
        heading.setPadding(App.dp(12), 0, 0, 0);
        String title = tab.title.isEmpty() ? host : tab.title;
        TextView name = label(a, title.isEmpty() ? a.getString(R.string.page_info) : title, 20, R.color.text_primary);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(name);
        boolean https = url.startsWith("https://");
        SslCertificate cert = https && tab.web != null && url.equals(tab.web.getUrl()) ? tab.web.getCertificate() : null;
        int source = tab.pageSourceLabel();
        if (online) source = R.string.info_insecure;
        if (https) source = cert != null && tab.secure() ? R.string.info_secure : R.string.info_unverified;
        if (source != 0) heading.addView(label(a, a.getString(source), 13, R.color.text_secondary));
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(header);

        TextView address = label(a, url, 14, R.color.text_secondary);
        address.setPadding(0, App.dp(12), 0, App.dp(12));
        address.setMaxLines(3);
        address.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(address);
        if (online) {
            LinearLayout actions = new LinearLayout(a);
            actions.setBackgroundResource(R.drawable.field_bg);
            actions.addView(a.sheetButton(R.drawable.ic_lock, R.string.page_certificate, () -> certificate(a, cert)));
            actions.addView(a.sheetButton(R.drawable.ic_cookie, R.string.clear_cookies, () -> {
                String cookies = CookieManager.getInstance().getCookie(url);
                details(a, R.string.clear_cookies, TextUtils.isEmpty(cookies) ? a.getString(R.string.no_page_cookies)
                        : TextUtils.join("\n", cookies.split(";\\s*")));
            }));
            actions.addView(a.sheetButton(R.drawable.ic_code, R.string.user_scripts, () -> scripts(a, tab)));
            actions.addView(a.sheetButton(R.drawable.ic_qr, R.string.page_qr, () -> QrDialog.show(a, R.string.page_qr, url)));
            body.addView(actions);

            StringBuilder info = new StringBuilder(a.getString(R.string.info_blocked, tab.blocked));
            info.append("\n").append(a.getString(AdBlocker.isOn(host) ? R.string.adblock_site_on : R.string.adblock_site_off));
            if (AdBlocker.isStrict(host)) info.append("\n").append(a.getString(R.string.info_strict));
            if (tab.web != null && !tab.web.getSettings().getJavaScriptEnabled()) info.append("\n").append(a.getString(R.string.js_site_off));
            PageResult r = tab.sniffed;
            if (r != null) info.append("\n").append(a.getString(R.string.sniff_result,
                    a.getString(r.type == PageResult.Type.CHAPTER ? R.string.type_chapter : R.string.type_detail), r.engine, r.confidence()));
            TextView summary = label(a, info, 14, R.color.text_secondary);
            summary.setPadding(0, App.dp(14), 0, App.dp(6));
            body.addView(summary);
        }
        TextView copy = label(a, a.getString(R.string.copy_link), 15, R.color.brand);
        copy.setGravity(Gravity.CENTER);
        copy.setMinHeight(App.dp(48));
        copy.setBackgroundResource(a.selectable());
        copy.setOnClickListener(v -> LinkMenu.copy(a, url, R.string.link_copied));
        body.addView(copy);
        sheet.show();
    }

    private static TextView label(BrowserActivity a, CharSequence value, int size, int color) {
        TextView text = new TextView(a);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(a.getColor(color));
        return text;
    }

    private static void certificate(BrowserActivity a, SslCertificate cert) {
        String value = a.getString(R.string.no_page_certificate);
        if (cert != null) {
            value = a.getString(R.string.certificate_fields,
                    cert.getIssuedTo().getDName(), cert.getIssuedBy().getDName(),
                    date(a, cert.getValidNotBeforeDate()), date(a, cert.getValidNotAfterDate()));
        }
        details(a, R.string.page_certificate, value);
    }

    private static String date(BrowserActivity a, Date date) {
        return date == null ? a.getString(R.string.none) : DateFormat.getDateTimeInstance().format(date);
    }

    static void scripts(BrowserActivity a, Tab tab) {
        String url = tab.address();
        int document = tab.pageSeq;
        List<UserScripts.Script> matches = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (UserScripts.Script s : UserScripts.all()) {
            if (!s.applies(url)) continue;
            matches.add(s);
            String name = s.name.isEmpty() ? a.getString(R.string.script_unnamed) : s.name;
            names.add(s.on ? name : a.getString(R.string.script_disabled_name, name));
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(a).setTitle(R.string.run_script)
                .setPositiveButton(R.string.temporary_script, (d, w) -> scriptEditor(a, tab, url, document, null))
                .setNeutralButton(R.string.manage_scripts, (d, w) -> a.startActivity(new Intent(a, ScriptsActivity.class)));
        if (matches.isEmpty()) dialog.setMessage(R.string.no_page_scripts);
        else dialog.setItems(names.toArray(new String[0]), (d, index) -> scriptEditor(a, tab, url, document, matches.get(index)));
        dialog.show();
    }

    private static void scriptEditor(BrowserActivity a, Tab tab, String url, int document, UserScripts.Script script) {
        android.widget.EditText code = new android.widget.EditText(a);
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextSize(14);
        code.setMinLines(4);
        code.setMaxLines(10);
        code.setHint(R.string.script_return_hint);
        if (script != null) code.setText(script.code);
        AlertDialog editor = new AlertDialog.Builder(a)
                .setTitle(script == null || script.name.isEmpty() ? a.getString(R.string.script_code) : script.name)
                .setView(code).setPositiveButton(R.string.run_script, null)
                .setNegativeButton(R.string.cancel, null).show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (a.current() != tab || !tab.scriptPage(url, document)) {
                App.toast(a.getString(R.string.script_page_unavailable));
                return;
            }
            if (code.getText().toString().trim().isEmpty()) { code.setError(a.getString(R.string.script_code)); return; }
            tab.runScript(url, document, code.getText().toString(), value -> {
                if (!editor.isShowing() || a.isFinishing() || a.isDestroyed() || a.current() != tab
                        || !tab.scriptPage(url, document)) return;
                try {
                    org.json.JSONArray result = new org.json.JSONArray(value);
                    details(a, "ok".equals(result.getString(0)) ? R.string.script_result : R.string.script_error,
                            result.optString(1, a.getString(R.string.script_done)));
                } catch (Exception e) { details(a, R.string.script_error, a.getString(R.string.script_invalid)); }
            });
        });
    }

    private static void details(BrowserActivity a, int title, String message) {
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle(title).setMessage(message)
                .setPositiveButton(R.string.ok, null).show();
        TextView text = dialog.findViewById(android.R.id.message);
        if (text != null) text.setTextIsSelectable(true);
    }
}
