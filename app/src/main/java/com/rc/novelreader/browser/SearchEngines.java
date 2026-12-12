package com.rc.novelreader.browser;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.ListPopupWindow;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.Urls;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class SearchEngines {
    private SearchEngines() {}

    static final class Engine {
        final String id, name, url;
        final int builtin;

        Engine(String id, String name, String url, int builtin) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.builtin = builtin;
        }

        String label(Context c) {
            return builtin < 0 ? name : c.getString(builtin);
        }
    }

    private static final Engine[] BUILTINS = {
            new Engine("bing", null, "https://www.bing.com/search?q=%s", R.string.engine_bing),
            new Engine("baidu", null, "https://www.baidu.com/s?wd=%s", R.string.engine_baidu),
            new Engine("google", null, "https://www.google.com/search?q=%s", R.string.engine_google),
            new Engine("ddg", null, "https://duckduckgo.com/?q=%s", R.string.engine_ddg),
            new Engine("sogou", null, "https://www.sogou.com/web?query=%s", R.string.engine_sogou),
            new Engine("so360", null, "https://www.so.com/s?q=%s", R.string.engine_so360),
            new Engine("shenma", null, "https://m.sm.cn/s?q=%s", R.string.engine_shenma),
            new Engine("toutiao", null, "https://so.toutiao.com/search?keyword=%s", R.string.engine_toutiao),
            new Engine("brave", null, "https://search.brave.com/search?q=%s", R.string.engine_brave),
            new Engine("yahoo", null, "https://search.yahoo.com/search?p=%s", R.string.engine_yahoo),
            new Engine("yandex", null, "https://yandex.com/search/?text=%s", R.string.engine_yandex),
            new Engine("ecosia", null, "https://www.ecosia.org/search?q=%s", R.string.engine_ecosia),
            new Engine("startpage", null, "https://www.startpage.com/sp/search?query=%s", R.string.engine_startpage),
            new Engine("qwant", null, "https://www.qwant.com/?q=%s", R.string.engine_qwant),
            new Engine("mojeek", null, "https://www.mojeek.com/search?q=%s", R.string.engine_mojeek)
    };
    private static final String SELECTED = "search_engine", CUSTOMS = "search_engines";
    private static final LinkedHashMap<String, Engine> entries = new LinkedHashMap<>();
    private static String loaded;

    static boolean validTemplate(String template) {
        if (!template.contains("%s")) return false;
        try {
            URI uri = new URI(template.replace("%s", "query"));
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && !uri.toURL().getHost().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    static String queryUrl(String template, String words) {
        try {
            // %20 works in both a query parameter and a path segment.
            String encoded = URLEncoder.encode(words, "UTF-8").replace("+", "%20");
            return template.replace("%s", encoded);
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    // Main thread. Comparing the stored string also picks up a restored backup without parsing on progress ticks.
    private static void load() {
        SharedPreferences prefs = App.prefs();
        String raw = prefs.getString(CUSTOMS, "");
        if (raw.equals(loaded) && !prefs.contains("search_custom")) return;
        loaded = raw;
        entries.clear();
        for (Engine e : BUILTINS) entries.put(e.id, e);
        if (!raw.isEmpty()) {
            try {
                JSONArray rows = new JSONArray(raw);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    String id = row.optString("id"), name = row.optString("name"), url = row.optString("url");
                    if (!id.isEmpty() && !entries.containsKey(id) && !name.isEmpty() && validTemplate(url))
                        entries.put(id, new Engine(id, name, url, -1));
                }
            } catch (JSONException ignored) {}
        }
        if (prefs.contains("search_custom")) {
            String old = prefs.getString("search_custom", "").trim();
            if (validTemplate(old) && !entries.containsKey("custom"))
                entries.put("custom", new Engine("custom", Urls.host(old.replace("%s", "query")), old, -1));
            persist(prefs.edit().remove("search_custom"));
        }
    }

    private static void persist(SharedPreferences.Editor editor) {
        JSONArray rows = new JSONArray();
        for (Engine e : entries.values()) {
            if (e.builtin >= 0) continue;
            try {
                rows.put(new JSONObject().put("id", e.id).put("name", e.name).put("url", e.url));
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
        loaded = rows.toString();
        editor.putString(CUSTOMS, loaded).apply();
    }

    static List<Engine> all() {
        load();
        return new ArrayList<>(entries.values());
    }

    static Engine current() {
        load();
        Engine selected = entries.get(App.prefs().getString(SELECTED, BUILTINS[0].id));
        return selected == null ? BUILTINS[0] : selected;
    }

    public static String name(Context c) {
        return current().label(c);
    }

    static void select(Engine e) {
        App.prefs().edit().putString(SELECTED, e.id).apply();
    }

    static void save(String id, String name, String url) {
        load();
        if (id == null) id = UUID.randomUUID().toString();
        else if (!entries.containsKey(id) || entries.get(id).builtin >= 0) return;
        entries.put(id, new Engine(id, name, url, -1));
        persist(App.prefs().edit());
    }

    static void remove(String id) {
        Engine selected = current();
        Engine e = entries.get(id);
        if (e == null || e.builtin >= 0) return;
        SharedPreferences.Editor editor = App.prefs().edit();
        if (selected.id.equals(id)) editor.putString(SELECTED, BUILTINS[0].id);
        entries.remove(id);
        persist(editor);
    }

    static Bitmap cachedIcon(Engine e) {
        String url = e.url.replace("%s", "query");
        Bitmap exact = Favicons.get(url);
        if (exact != null) return exact;
        // A visit to the mobile home page may never touch the desktop search host.
        // Keep custom subdomains separate, even if they share a registrable domain.
        String host = Urls.host(url);
        String root = Urls.registrable(host);
        if (!host.equals(root) && !host.equals("www." + root) && !host.equals("m." + root)) return null;
        for (String prefix : new String[]{"www.", "", "m."}) {
            if ((prefix + root).equals(host)) continue;
            Bitmap other = Favicons.get("https://" + prefix + root);
            if (other != null) return other;
        }
        return null;
    }

    static Bitmap icon(Context context, Engine e, int size) {
        Bitmap have = cachedIcon(e);
        if (have != null) return have;
        String name = e.label(context);
        String letter = name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
        int color;
        switch (e.id) {
            case "bing": color = 0xFF0E8A8A; break;
            case "baidu": color = 0xFF3A5BD9; break;
            case "google": color = 0xFF4A8AF4; break;
            case "ddg": color = 0xFFDE5833; break;
            case "sogou": color = 0xFFF0782A; break;
            case "so360": color = 0xFF35A652; break;
            case "shenma": color = 0xFFF47222; break;
            case "toutiao": color = 0xFFDC3545; break;
            case "brave": color = 0xFFF05420; break;
            case "yahoo": color = 0xFF6600CC; break;
            case "yandex": color = 0xFFD62620; break;
            case "ecosia": color = 0xFF168962; break;
            case "startpage": color = 0xFF4054BB; break;
            case "qwant": color = 0xFF2857BF; break;
            case "mojeek": color = 0xFF388252; break;
            default: color = 0xFF6B5B95;
        }
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        c.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(size * 0.56f);
        p.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics m = p.getFontMetrics();
        c.drawText(letter, size / 2f, size / 2f - (m.ascent + m.descent) / 2, p);
        return b;
    }

    static void pick(Activity a, View anchor, Runnable changed) {
        ListPopupWindow pop = new ListPopupWindow(a);
        List<Engine> engines = all();
        Engine selected = current();
        pop.setAnchorView(anchor);
        pop.setWidth(App.dp(248));
        pop.setModal(true);
        pop.setInputMethodMode(ListPopupWindow.INPUT_METHOD_NOT_NEEDED);
        // The manager stays within reach even when the list is long.
        Button manage = new Button(a, null, android.R.attr.borderlessButtonStyle);
        manage.setText(R.string.manage_engines);
        manage.setOnClickListener(v -> {
            pop.dismiss();
            a.startActivity(new Intent(a, SearchEnginesActivity.class));
        });
        pop.setPromptPosition(ListPopupWindow.POSITION_PROMPT_BELOW);
        pop.setPromptView(manage);
        pop.setAdapter(new ArrayAdapter<Engine>(a, android.R.layout.simple_list_item_single_choice, engines) {
            @Override
            public View getView(int position, View recycled, ViewGroup parent) {
                CheckedTextView row = (CheckedTextView) (recycled == null
                        ? a.getLayoutInflater().inflate(android.R.layout.simple_list_item_single_choice, parent, false) : recycled);
                Engine e = getItem(position);
                row.setText(e.label(a));
                row.setSingleLine(true);
                row.setEllipsize(TextUtils.TruncateAt.END);
                row.setChecked(e == selected);
                BitmapDrawable icon = new BitmapDrawable(a.getResources(), icon(a, e, App.dp(24)));
                icon.setBounds(0, 0, App.dp(24), App.dp(24));
                row.setCompoundDrawablesRelative(icon, null, null, null);
                row.setCompoundDrawablePadding(App.dp(12));
                return row;
            }
        });
        pop.setOnItemClickListener((p, v, pos, id) -> {
            pop.dismiss();
            select(engines.get(pos));
            changed.run();
        });
        pop.show();
    }
}
