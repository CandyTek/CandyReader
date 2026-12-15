package com.rc.novelreader.browser;

import android.util.AtomicFile;
import android.util.Log;

import com.rc.novelreader.App;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.net.Http;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local list storage. A failed download, compilation or write leaves the previous generation active. */
public final class AdFilterLists {
    public static final String EASYLIST = "https://easylist-downloads.adblockplus.org/easylistchina+easylist.txt";
    public static final String LEGACY_URL = "https://anti-ad.net/domains.txt";
    private static final String CUSTOM = "custom";
    private static final int MAX_TOTAL = 24 * 1024 * 1024;
    static final Pattern HOST = Pattern.compile("(?i)^(?:(?:0\\.0\\.0\\.0|127\\.0\\.0\\.1|::1|::)\\s+)?([a-z0-9_-]+(?:\\.[a-z0-9_-]+)*\\.[a-z]{2,})(?:\\s+#.*)?$");
    private static final CountDownLatch ready = new CountDownLatch(1);
    private static final java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile Map<String, Integer> counts = Collections.emptyMap();
    private static volatile String custom = "";
    private static volatile Map<String, Set<String>> elementSelectors = Collections.emptyMap();
    private static volatile int generation;
    private static volatile int totalCount;
    private static volatile String procedureJs = "", overlayJs = "";
    private AdFilterLists() {}

    private static AtomicFile store() {
        return new AtomicFile(new File(App.I.getFilesDir(), "adblock-lists.json"));
    }

    static byte[] read(InputStream source) throws IOException {
        try (InputStream in = source; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static JSONObject saved() throws IOException, JSONException {
        try {
            return new JSONObject(new String(store().readFully(), StandardCharsets.UTF_8));
        } catch (FileNotFoundException e) {
            JSONObject initial = new JSONObject();
            File old = new File(App.I.getFilesDir(), "adhosts_subscribed.txt");
            if (old.isFile()) initial.put(App.prefs().getString("ad_list_url", LEGACY_URL),
                    new String(read(new FileInputStream(old)), StandardCharsets.UTF_8));
            return initial;
        }
    }

    static void start() {
        if (started.compareAndSet(false, true)) App.IO.execute(AdFilterLists::init);
    }

    static synchronized void init() {
        try {
            overlayJs = RuleStore.readAsset(App.I, "cosmetic.js");
            procedureJs = RuleStore.readAsset(App.I, "adblock/cosmetics.js");
            install(saved(), null);
        } catch (Exception e) {
            Log.e("AdFilterLists", "Loading saved lists", e);
            try { install(new JSONObject(), null); }
            catch (Exception fallback) { Log.e("AdFilterLists", "Loading bundled rules", fallback); }
        } finally {
            ready.countDown();
        }
    }

    /** For request/worker threads only. Startup does no network I/O. */
    static void awaitReady() {
        start();
        try { ready.await(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    static int generation() { return generation; }
    static String procedures() { return procedureJs; }
    static String overlays() { return overlayJs; }
    public static void whenReady(Runnable action) {
        if (ready.getCount() == 0) action.run();
        else App.IO.execute(() -> { awaitReady(); App.MAIN.post(action); });
    }

    public static int totalCount() { return totalCount; }
    public static String custom() { return custom; }
    public static Map<String, Integer> counts() { return counts; }

    // Picker rules live in the editable list. Rebuild the index from that same text so
    // existing marks, edits and deletions all work when automatic element hiding is off.
    private static Map<String, Set<String>> indexElements(String rules) {
        Map<String, Set<String>> index = new HashMap<>();
        for (String line : rules.split("\n")) {
            line = line.trim();
            int split = line.indexOf("##");
            if (split <= 0) continue;
            String selector = line.substring(split + 2);
            if (!AdElementPicker.safeSelector(selector)) continue;
            String host = line.substring(0, split).toLowerCase(Locale.ROOT);
            Set<String> selectors = index.get(host);
            if (selectors == null) {
                selectors = new HashSet<>();
                index.put(host, selectors);
            }
            selectors.add(selector);
        }
        return index;
    }

    private static Set<String> elementSelectors(String host) {
        Map<String, Set<String>> index = elementSelectors;
        if (index.isEmpty()) return Collections.emptySet();
        Set<String> selected = new HashSet<>();
        while (!host.isEmpty()) {
            Set<String> matches = index.get(host);
            if (matches != null) selected.addAll(matches);
            int dot = host.indexOf('.');
            if (dot < 0) break;
            host = host.substring(dot + 1);
        }
        return selected;
    }

    static synchronized JSONObject manualElementRules(String host, String url, boolean updateDocument) throws JSONException {
        Set<String> selected = elementSelectors(host);
        // On a live document an empty stylesheet removes a previous selection after an edit.
        if (selected.isEmpty() && !updateDocument) return null;
        StringBuilder css = new StringBuilder();
        if (!selected.isEmpty()) {
            // Intersect with the engine's resolved CSS so filter exceptions still apply.
            String data = FilterEngine.pageRules(url);
            if (data == null) return null;
            for (String rule : new JSONObject(data).optString("css").split("\n")) {
                int brace = rule.indexOf('{');
                if (brace > 0 && selected.contains(rule.substring(0, brace))) css.append(rule).append('\n');
            }
        }
        return new JSONObject().put("css", css.toString()).put("actions", new org.json.JSONArray());
    }

    public static int update(String url) throws Exception {
        if (!(url.startsWith("https://") || url.startsWith("http://"))) throw new IOException("HTTP(S) URL required");
        String text = Http.filterList(url);
        return change(url, text);
    }

    public static void remove(String url) throws Exception { change(url, null); }
    static synchronized void appendElement(String host, String selector) throws Exception {
        if (!host.matches("(?:[a-zA-Z0-9_.-]+|\\[[a-fA-F0-9:]+\\])") || !AdElementPicker.safeSelector(selector))
            throw new IOException("Invalid element filter");
        JSONObject state = saved();
        String existing = state.optString(CUSTOM);
        String rule = host + "##" + selector;
        for (String line : existing.split("\n")) if (rule.equals(line.trim())) return;
        state.put(CUSTOM, existing.isEmpty() ? rule : existing + "\n" + rule);
        install(state, CUSTOM);
    }
    public static void setCustom(String rules) throws Exception { change(CUSTOM, rules.trim().isEmpty() ? null : rules); }

    private static synchronized int change(String key, String value) throws Exception {
        JSONObject next = saved();
        if (value == null) next.remove(key);
        else next.put(key, value);
        return install(next, key);
    }

    /** Keep ABP syntax intact. Only complete hosts-file entries become domain-anchored rules. */
    static String normalize(String input) {
        String text = input.startsWith("\ufeff") ? input.substring(1) : input;
        if (text.startsWith("[Adblock")) return text;
        StringBuilder out = new StringBuilder(text.length());
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("# ") || line.equals("#")) continue;
            Matcher host = HOST.matcher(line);
            if (host.matches()) {
                String h = host.group(1);
                if (!h.equalsIgnoreCase("localhost.localdomain"))
                    out.append("||").append(h).append("^\n||").append(h).append("^$document\n");
            } else if (!line.startsWith("0.0.0.0 ") && !line.startsWith("127.0.0.1 ") && !line.startsWith("::1 ")) {
                out.append(line).append('\n');
            }
        }
        return out.toString();
    }

    private static int install(JSONObject state, String changed) throws IOException, JSONException {
        List<String> keys = new ArrayList<>();
        if (BuildConfig.ADBLOCK) keys.add(EASYLIST);
        for (Iterator<String> it = state.keys(); it.hasNext();) {
            String k = it.next();
            if (!BuildConfig.ADBLOCK || !k.equals(EASYLIST)) keys.add(k);
        }
        List<byte[]> lists = new ArrayList<>();
        String defaults = prepare(RuleStore.readAsset(App.I, "adhosts.txt"))
                + "\n" + RuleStore.readAsset(App.I, "adblock/browser-filters.txt");
        lists.add(defaults.getBytes(StandardCharsets.UTF_8));
        long bytes = 0;
        for (String k : keys) {
            byte[] list;
            if (!state.has(k)) list = read(App.I.getAssets().open("adblock/easylist.txt"));
            else {
                String raw = state.getString(k).trim();
                if (raw.startsWith("<") || raw.indexOf('\0') >= 0) throw new IOException("Invalid filter list");
                list = prepare(raw).getBytes(StandardCharsets.UTF_8);
            }
            bytes += list.length;
            if (bytes > MAX_TOTAL) throw new IOException("Filter lists exceed 24 MiB");
            lists.add(list);
        }
        int[] totals = new int[lists.size()];
        try (FilterEngine next = new FilterEngine(lists.toArray(new byte[0][]), totals)) {
            Map<String, Integer> active = new LinkedHashMap<>();
            for (int i = 0; i < keys.size(); i++) active.put(keys.get(i), totals[i + 1]);
            int count = active.containsKey(changed) ? active.get(changed) : 0;
            if (changed != null) {
                if (state.has(changed) && count == 0) throw new IOException("No supported rules");
                AtomicFile file = store();
                FileOutputStream out = file.startWrite();
                try {
                    out.write(state.toString().getBytes(StandardCharsets.UTF_8));
                    file.finishWrite(out);
                } catch (IOException e) {
                    file.failWrite(out);
                    throw e;
                }
            }
            next.publish();
            int total = 0;
            for (int value : totals) total += value;
            totalCount = total;
            custom = state.optString(CUSTOM);
            elementSelectors = indexElements(custom);
            counts = Collections.unmodifiableMap(active);
            generation++;
            return count;
        }
    }

    private static String prepare(String raw) {
        // Lite indexes hosts directly. Only the Rust engine needs synthetic $document rules.
        return BuildConfig.ADBLOCK ? normalize(raw) : raw;
    }
}
