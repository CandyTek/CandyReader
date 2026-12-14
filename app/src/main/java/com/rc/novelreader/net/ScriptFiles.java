package com.rc.novelreader.net;

import android.util.Base64;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.UserScripts;
import com.rc.novelreader.util.AppUpdate;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Explicit downloads, never WebView cookies or a native network bridge exposed to page code. */
public final class ScriptFiles {
    private ScriptFiles() {}
    public static final int LIMIT = 1024 * 1024;

    public static byte[] read(InputStream in) throws IOException {
        if (in == null) throw new IOException();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) >= 0;) {
            if (out.size() + n > LIMIT) throw new IOException(App.I.getString(R.string.script_file_limit));
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    public static String code(byte[] bytes) throws IOException {
        String code = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (code.indexOf('\0') >= 0 || code.trim().isEmpty()
                || code.trim().matches("(?is)^(?:<!doctype\\s+html|<html\\b).*"))
            throw new IOException(App.I.getString(R.string.script_invalid));
        return code;
    }

    private static byte[] fetch(String address) throws IOException {
        URL url = new URL(address);
        for (int i = 0; i < 5; i++) {
            if (!("http".equals(url.getProtocol()) || "https".equals(url.getProtocol())) || url.getUserInfo() != null)
                throw new IOException(App.I.getString(R.string.js_bad_url));
            RequestPace.beforeRequest();
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", App.UA);
            try {
                int status = c.getResponseCode();
                if (status >= 300 && status < 400 && c.getHeaderField("Location") != null) {
                    URL next = new URL(url, c.getHeaderField("Location"));
                    if ("https".equals(url.getProtocol()) && !"https".equals(next.getProtocol()))
                        throw new IOException(App.I.getString(R.string.js_bad_url));
                    url = next;
                    continue;
                }
                if (status != 200) throw new IOException("HTTP " + status);
                try (InputStream in = c.getInputStream()) {
                    byte[] body = read(in);
                    if (c.getContentEncoding() == null && c.getContentLength() >= 0 && c.getContentLength() != body.length)
                        throw new IOException(App.I.getString(R.string.script_invalid));
                    return body;
                }
            } finally { c.disconnect(); }
        }
        throw new IOException(App.I.getString(R.string.js_bad_url));
    }

    public static UserScripts.Script download(String url) throws IOException {
        UserScripts.Script script = UserScripts.metadata(code(fetch(url)));
        script.source = url;
        return script;
    }

    public static String updateUrl(UserScripts.Script s) {
        UserScripts.Header h = UserScripts.parse(s.code);
        return h.update.isEmpty() ? (h.download.isEmpty() ? s.source : h.download) : h.update;
    }

    /** A metadata check never installs code. Downloads are reviewed separately. */
    public static UserScripts.Script update(UserScripts.Script s) throws IOException {
        String url = updateUrl(s);
        UserScripts.Header old = UserScripts.parse(s.code);
        UserScripts.Script next = download(url);
        UserScripts.Header h = UserScripts.parse(next.code);
        if (!h.version.isEmpty() && !old.version.isEmpty()) {
            if (!AppUpdate.newer(h.version, old.version)) return null;
        } else if (s.code.equals(next.code)) return null;
        String full = old.download.isEmpty() ? s.source : old.download;
        if (!full.isEmpty() && !url.equals(full)) next = download(full);
        if (next.code.replaceFirst("(?s)^.*?//\\s*==/UserScript==", "").trim().isEmpty())
            throw new IOException(App.I.getString(R.string.script_invalid));
        return next;
    }

    public static final class Bundle {
        public final StringBuilder libraries = new StringBuilder();
        public final JSONObject resources = new JSONObject();
    }

    /** A changed dependency list requires a fresh, deliberate download. Publish the bundle atomically. */
    public static Bundle dependencies(UserScripts.Script s, UserScripts.Header h, boolean download) throws Exception {
        Bundle result = new Bundle();
        if (!h.dependencies()) return result;
        String key = s.id + "\n" + new org.json.JSONArray(h.requires) + "\n" + new org.json.JSONArray(h.resources);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        File dir = new File(App.I.getCacheDir(), "script-libs");
        File file = new File(dir, Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_WRAP));
        if (!download && !file.isFile()) throw new IOException(App.I.getString(R.string.js_need_deps));
        if (download && !App.prefs().getBoolean("script_dependencies", false))
            throw new IOException(App.I.getString(R.string.js_network_off));
        if (h.requires.size() + h.resources.size() > 32) throw new IOException(App.I.getString(R.string.js_limit_deps));
        java.util.List<String> entries = new java.util.ArrayList<>(h.requires);
        entries.addAll(h.resources);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(buffer);
             java.io.DataInputStream input = download ? null : new java.io.DataInputStream(new FileInputStream(file))) {
            int total = 0;
            for (int i = 0; i < entries.size(); i++) {
                boolean resource = i >= h.requires.size();
                String[] parts = entries.get(i).split("\\s+", 2);
                if (resource && parts.length != 2) throw new IOException(App.I.getString(R.string.js_bad_url));
                String url = parts[resource ? 1 : 0];
                byte[] bytes;
                if (download) {
                    bytes = fetch(url);
                    out.writeInt(bytes.length);
                    out.write(bytes);
                } else {
                    int n = input.readInt();
                    if (n < 0 || n > LIMIT) throw new IOException(App.I.getString(R.string.js_need_deps));
                    bytes = new byte[n];
                    input.readFully(bytes);
                }
                if ((total += bytes.length) > 2 * LIMIT) throw new IOException(App.I.getString(R.string.js_limit_deps));
                if (resource) {
                    String type = java.net.URLConnection.guessContentTypeFromName(url.toLowerCase(Locale.ROOT));
                    result.resources.put(parts[0], new JSONObject()
                            .put("url", "data:" + (type == null ? "application/octet-stream" : type) + ";base64,"
                                    + Base64.encodeToString(bytes, Base64.NO_WRAP)));
                } else result.libraries.append(code(bytes)).append("\n;\n");
            }
        }
        if (download) {
            dir.mkdirs();
            File tmp = File.createTempFile("fetch", ".tmp", dir);
            try {
                try (FileOutputStream out = new FileOutputStream(tmp)) { buffer.writeTo(out); }
                if (!tmp.renameTo(file)) throw new IOException(App.I.getString(R.string.js_need_deps));
            } finally { tmp.delete(); }
        }
        return result;
    }
}
