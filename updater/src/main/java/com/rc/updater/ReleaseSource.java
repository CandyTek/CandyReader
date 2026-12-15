package com.rc.updater;

import java.io.IOException;

/** A single request per check, with an optional publisher-supplied index on API failure. */
final class ReleaseSource {
    final String repo, prefix, page;
    final UpdateHttp.Source http;
    final String[] abis;
    long retryAt;

    ReleaseSource(String repo, String prefix, String[] abis, UpdateHttp.Source http) {
        this.repo = repo;
        this.prefix = prefix;
        this.abis = abis;
        this.http = http;
        page = "https://github.com/" + repo + "/releases";
    }

    static final class Unavailable extends IOException {}

    Release check(boolean preview, boolean fallback, long blockedUntil) throws IOException {
        retryAt = blockedUntil;
        if (blockedUntil <= System.currentTimeMillis()) {
            retryAt = 0;
            try {
                String api = "https://api.github.com/repos/" + repo + "/releases"
                        + (preview ? "?per_page=20" : "/latest");
                return fetch(api, preview);
            } catch (IOException failure) {
                if (failure instanceof UpdateHttp.Status) retryAt = ((UpdateHttp.Status) failure).retryAt;
                if (!fallback) throw failure;
            }
        } else if (!fallback) {
            throw new Unavailable();
        }
        // This file is attached to the latest stable release. It can contain both channels.
        return fetch(page + "/latest/download/updates.json", preview);
    }

    private Release fetch(String url, boolean preview) throws IOException {
        Release r = Release.parse(UpdateHttp.read(http, url), repo, prefix, preview, abis);
        if (r == null) throw new Unavailable();
        return r;
    }
}
