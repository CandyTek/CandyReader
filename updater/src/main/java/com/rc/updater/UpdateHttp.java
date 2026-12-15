package com.rc.updater;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** No browser state, embedded credentials or cleartext redirects. */
final class UpdateHttp {
    interface Source {
        HttpURLConnection open(String url, long offset) throws IOException;
    }

    static HttpURLConnection open(String url, long offset) throws IOException {
        URL target = new URL(url);
        for (int i = 0; i <= 5; i++) {
            if (!"https".equals(target.getProtocol()) || target.getUserInfo() != null) throw new IOException();
            HttpURLConnection c = (HttpURLConnection) target.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(12000);
            c.setReadTimeout(25000);
            c.setRequestProperty("User-Agent", "CandyReader-Updater");
            c.setRequestProperty("Accept-Encoding", "identity");
            if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
            if ("api.github.com".equals(target.getHost())) {
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            }
            try {
                int status = c.getResponseCode();
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) return c;
                String location = c.getHeaderField("Location");
                if (location == null) throw new IOException();
                target = new URL(target, location);
            } catch (IOException e) {
                c.disconnect();
                throw e;
            }
            c.disconnect();
        }
        throw new IOException();
    }

    static class Status extends IOException {
        final int code;
        final long retryAt;
        Status(HttpURLConnection c, int code, long now) {
            super("HTTP " + code);
            this.code = code;
            long wait = 0;
            if (code == 429 || code == 403) {
                wait = 60;
                try { wait = Math.max(wait, Long.parseLong(c.getHeaderField("Retry-After"))); }
                catch (NumberFormatException ignored) {}
                if ("0".equals(c.getHeaderField("X-RateLimit-Remaining"))) {
                    try { wait = Math.max(wait, Long.parseLong(c.getHeaderField("X-RateLimit-Reset")) - now / 1000); }
                    catch (NumberFormatException ignored) {}
                }
            }
            retryAt = wait == 0 ? 0 : now + Math.min(86400, wait) * 1000;
        }
    }

    static String read(Source source, String url) throws IOException {
        HttpURLConnection c = source.open(url, 0);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Status(c, code, System.currentTimeMillis());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) != -1; ) {
                    if (data.size() + n > 2_000_000) throw new IOException();
                    data.write(buf, 0, n);
                }
                return new String(data.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }
}
