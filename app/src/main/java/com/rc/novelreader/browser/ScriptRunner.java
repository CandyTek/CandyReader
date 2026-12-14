package com.rc.novelreader.browser;

import android.os.SystemClock;
import android.webkit.ConsoleMessage;
import android.webkit.ValueCallback;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.UserScripts.Script;
import com.rc.novelreader.net.ScriptFiles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** All state except recent-use timestamps belongs to this one live document. */
final class ScriptRunner {
    private static final Executor PREPARE = Executors.newSingleThreadExecutor();
    private static final String APIS = "GM_addStyle,GM_getValue,GM_setValue,GM_deleteValue,GM_listValues,"
            + "GM_registerMenuCommand,GM_getResourceURL,GM_getResourceText,GM_xmlhttpRequest";
    private static String runtime;
    private final Tab tab;
    private final Set<String> scheduled = new HashSet<>();
    final Map<String,Run> runs = new HashMap<>();
    private String route;
    private int stage = -1;
    Runnable observer;

    private void notifyPanel() {
        if (observer != null) App.MAIN.post(observer);
    }

    ScriptRunner(Tab tab) { this.tab = tab; }

    void reset() {
        App.MAIN.removeCallbacksAndMessages(this);
        for (Run r : new ArrayList<>(runs.values())) {
            if (r.running()) r.finish(R.string.js_stopped, tab.a.getString(R.string.js_stopped));
        }
        runs.clear();
        scheduled.clear();
        route = null;
        stage = -1;
        notifyPanel();
    }

    int count() {
        int n = 0;
        for (Run r : runs.values()) if (r.state == R.string.js_success && r.url.equals(tab.address())
                && UserScripts.find(r.script.id) != null) n++;
        return n;
    }

    void committed(String url) {
        stage(url, UserScripts.START);
        if (stage >= UserScripts.DOM) return;
        for (Script s : UserScripts.all()) {
            if (s.on && s.timing == UserScripts.DOM && s.allowed(url, tab.incognito)) {
                ready(url, tab.pageSeq, 0);
                break;
            }
        }
    }

    private void ready(String url, int doc, int attempt) {
        if (stage >= UserScripts.DOM || !tab.scriptPage(url, doc) || attempt >= 160) return;
        tab.web.evaluateJavascript("document.readyState !== 'loading'", value -> {
            if (stage >= UserScripts.DOM || !tab.scriptPage(url, doc)) return;
            if ("true".equals(value)) stage(url, UserScripts.DOM);
            else App.MAIN.postDelayed(() -> ready(url, doc, attempt + 1), attempt < 10 ? 50 : 200);
        });
    }

    void stage(String url, int reached) {
        if (stage >= reached || !tab.scriptPage(url, tab.pageSeq)) return;
        route = url;
        int start = stage + 1;
        stage = reached;
        notifyPanel();
        if (UserScripts.paused(url)) return;
        for (int i = start; i <= reached; i++) {
            for (Script s : UserScripts.all()) {
                if (Math.min(s.timing, UserScripts.LOAD) == i && s.on && s.allowed(url, tab.incognito)
                        && scheduled.add(s.id)) schedule(s, url);
            }
        }
    }

    void changed(String url) {
        if (route == null || route.equals(url) || !tab.scriptPage(url, tab.pageSeq)) return;
        route = url;
        notifyPanel();
        App.MAIN.removeCallbacksAndMessages(this);
        for (Run r : new ArrayList<>(runs.values())) if (r.running()) r.stop();
        if (UserScripts.paused(url)) return;
        for (Script s : UserScripts.all()) {
            if (s.on && s.changes && Math.min(s.timing, UserScripts.LOAD) <= stage
                    && s.allowed(url, tab.incognito)) schedule(s, url);
        }
    }

    private void schedule(Script s, String url) {
        int doc = tab.pageSeq;
        Runnable action = () -> {
            if (tab.scriptPage(url, doc) && UserScripts.find(s.id) == s && s.on
                    && s.allowed(url, tab.incognito) && !UserScripts.paused(url))
                run(s, url, -1, true, null);
        };
        if (s.timing == UserScripts.DELAY) App.MAIN.postAtTime(action, this, SystemClock.uptimeMillis() + s.delay);
        else action.run();
    }

    Run run(Script script, String url, int command, boolean automatic, ValueCallback<Run> callback) {
        Run previous = runs.get(script.id);
        if (previous != null && previous.running()) previous.stop();
        Run r = new Run(script, url, command, automatic, callback);
        runs.put(script.id, r);
        notifyPanel();
        if (previous != null && command >= 0) r.commands.addAll(previous.commands);
        if (!r.current() || !script.allowed(url, tab.incognito) || UserScripts.paused(url)) {
            r.fail(tab.a.getString(R.string.js_blocked));
            return r;
        }
        if (!tab.incognito && UserScripts.find(script.id) != null)
            App.prefs().edit().putLong("script_recent_" + script.id, System.currentTimeMillis()).apply();
        App.MAIN.postDelayed(r.timeout, 30000);
        PREPARE.execute(r::prepare);
        return r;
    }

    boolean console(ConsoleMessage msg) {
        if (msg.sourceId() == null || msg.messageLevel() != ConsoleMessage.MessageLevel.ERROR) return false;
        for (Run r : runs.values()) {
            if (r.running() && r.file.equals(msg.sourceId()) && msg.message().contains("SyntaxError")) {
                r.fail(tab.a.getString(R.string.js_line, Math.max(1, msg.lineNumber() - r.lines)) + " " + msg.message());
                return true;
            }
        }
        return false;
    }

    final class Run {
        final Script script;
        final String url, key = "candy_" + UUID.randomUUID(), file = "CandyScript-" + key + ".js";
        final int doc = tab.pageSeq, command;
        final boolean automatic;
        final long started = SystemClock.elapsedRealtime(), at = System.currentTimeMillis();
        final List<String> commands = new ArrayList<>();
        private ValueCallback<Run> callback;
        private int lines, polls;
        int state = R.string.js_running;
        String message = "", log = "";
        long elapsed;
        String raw;
        private final Runnable poll = this::read;
        private final Runnable timeout = () -> {
            abort();
            fail(tab.a.getString(R.string.js_timeout));
        };

        Run(Script script, String url, int command, boolean automatic, ValueCallback<Run> callback) {
            this.script = script;
            this.url = url;
            this.command = command;
            this.automatic = automatic;
            this.callback = callback;
        }

        boolean running() { return state == R.string.js_running; }

        boolean current() {
            return running() && runs.get(script.id) == this && tab.scriptPage(url, doc);
        }

        void prepare() {
            try {
                if (runtime == null) try (InputStream in = App.I.getAssets().open("userscript.js")) {
                    runtime = ScriptFiles.code(ScriptFiles.read(in));
                }
                UserScripts.Header h = UserScripts.parse(script.code);
                ScriptFiles.Bundle b = ScriptFiles.dependencies(script, h, false);
                JSONObject opts = new JSONObject().put("url", url).put("key", key).put("id", script.id)
                        .put("privateTab", tab.incognito).put("storage", "candy_values_" + script.id)
                        .put("command", command >= 0).put("index", command).put("menu", "candy_menu_" + script.id)
                        .put("network", App.prefs().getBoolean("script_network", false))
                        .put("off", App.I.getString(R.string.js_network_off))
                        .put("resources", b.resources).put("grants", new JSONArray(h.grants))
                        .put("apis", new JSONArray(Arrays.asList(APIS.split(","))));
                String prefix = runtime + "(";
                String async = script.code.contains("await") ? "async " : "";
                String body = ",function(console,setTimeout,setInterval," + APIS + "){return ("
                        + async + "function(){\n" + b.libraries;
                lines = countLines(prefix) + countLines(body);
                String js = prefix + opts.put("lines", lines) + body + script.code + "\n}).call(window)})\n//# sourceURL=" + file;
                App.MAIN.post(() -> {
                    if (!current() || UserScripts.paused(url) || (automatic && (UserScripts.find(script.id) != script
                            || !script.on || !script.allowed(url, tab.incognito)))) { stop(); return; }
                    tab.web.evaluateJavascript(js, value -> {
                        if (!current()) { stop(); return; }
                        if ("true".equals(value)) read();
                        else App.MAIN.postDelayed(() -> fail(tab.a.getString(R.string.script_invalid)), 100);
                    });
                });
            } catch (Exception e) { App.MAIN.post(() -> fail(String.valueOf(e.getMessage()))); }
        }

        private void read() {
            if (!current()) { stop(); return; }
            tab.web.evaluateJavascript("(function(){var a=window['" + key + "'];if(!a)return false;"
                    + "if(a.result){delete window['" + key + "'];return a.result}return null})()", value -> {
                if (!current()) { stop(); return; }
                if ("null".equals(value)) {
                    App.MAIN.postDelayed(poll, ++polls < 10 ? 60 : 250);
                    return;
                }
                try {
                    JSONArray answer = new JSONArray(value);
                    raw = value;
                    String text = answer.isNull(1) ? tab.a.getString(R.string.script_done) : answer.getString(1);
                    if (answer.optBoolean(3)) text += "\n" + tab.a.getString(R.string.js_truncated);
                    if (answer.optInt(5) > 0) text = tab.a.getString(R.string.js_line, answer.getInt(5)) + " " + text;
                    log = answer.optString(2);
                    JSONArray items = answer.optJSONArray(4);
                    if (command < 0 && items != null)
                        for (int i = 0; i < Math.min(50, items.length()); i++) commands.add(items.optString(i));
                    finish("ok".equals(answer.getString(0)) ? R.string.js_success : R.string.script_error, text);
                } catch (Exception e) { fail(tab.a.getString(R.string.script_invalid)); }
            });
        }

        void stop() {
            if (!running()) return;
            abort();
            finish(R.string.js_stopped, tab.a.getString(R.string.js_stopped));
        }

        private void abort() {
            if (tab.web != null && tab.pageSeq == doc)
                tab.web.evaluateJavascript("window['" + key + "'] && window['" + key + "'].stop()", null);
        }

        private void fail(String reason) { finish(R.string.script_error, reason); }

        private void finish(int result, String text) {
            if (!running()) return;
            state = result;
            notifyPanel();
            message = text;
            elapsed = SystemClock.elapsedRealtime() - started;
            ValueCallback<Run> listener = callback;
            release();
            if (listener != null) listener.onReceiveValue(this);
            if (automatic && result == R.string.script_error && tab.a.current() == tab)
                App.toast(tab.a.getString(R.string.js_failed, script.name, message.substring(0, Math.min(120, message.length()))));
        }

        void release() {
            callback = null;
            App.MAIN.removeCallbacks(poll);
            App.MAIN.removeCallbacks(timeout);
        }
    }

    private static int countLines(String source) {
        int count = 0;
        for (int i = 0; i < source.length(); i++) if (source.charAt(i) == '\n') count++;
        return count;
    }
}
