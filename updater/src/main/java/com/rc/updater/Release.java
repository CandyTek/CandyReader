package com.rc.updater;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** A small, validated snapshot suitable for sending to the UI and download service. */
final class Release implements Serializable {
    final String tag, page, notes;
    final ArrayList<Apk> packages = new ArrayList<>();

    static final class Apk implements Serializable {
        final String tag, edition, arch, name, url, sha256;
        final long size;

        Apk(String tag, String edition, String arch, String name, String url, String sha256, long size) {
            this.tag = tag;
            this.edition = edition;
            this.arch = arch;
            this.name = name;
            this.url = url;
            this.sha256 = sha256;
            this.size = size;
        }
    }

    private Release(String tag, String page, String body) {
        this.tag = tag;
        this.page = page;
        notes = body.length() > 2000 ? body.substring(0, 2000) + "…" : body;
    }

    Apk find(String edition) {
        for (Apk apk : packages) if (edition.equals(apk.edition)) return apk;
        return null;
    }

    int compare(String installed) {
        return ReleaseVersion.parse(tag).compareTo(ReleaseVersion.parse(installed));
    }

    // The stable API returns one release. The preview API and fallback index can also return a list.
    static Release parse(String json, String repo, String prefix, boolean preview, String[] abis) {
        try {
            JSONArray releases = json.trim().startsWith("[") ? new JSONArray(json)
                    : new JSONArray().put(new JSONObject(json));
            ReleaseVersion best = null;
            JSONObject chosen = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject o = releases.optJSONObject(i);
                if (o == null || o.optBoolean("draft")) continue;
                ReleaseVersion v = ReleaseVersion.parse(o.optString("tag_name"));
                if (v == null || (!preview && (o.optBoolean("prerelease") || v.stage != null))) continue;
                if (best == null || v.compareTo(best) > 0) {
                    best = v;
                    chosen = o;
                }
            }
            if (chosen == null) return null;
            String tag = chosen.getString("tag_name");
            String root = "https://github.com/" + repo + "/releases/";
            Release release = new Release(tag, root + "tag/" + tag,
                    chosen.isNull("body") ? "" : chosen.optString("body").trim());
            Map<String, JSONObject> byName = new HashMap<>();
            JSONArray assets = chosen.optJSONArray("assets");
            for (int i = 0; assets != null && i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) continue;
                String name = a.optString("name");
                // Ambiguous entries cannot be resolved safely by array order.
                byName.put(name, byName.containsKey(name) ? null : a);
            }
            java.util.List<String> architectures = Catalog.architectures(abis);
            for (String edition : Catalog.EDITIONS) {
                for (String arch : architectures) {
                    String name = Catalog.name(prefix, edition, arch);
                    JSONObject a = byName.get(name);
                    if (a == null || !"uploaded".equals(a.optString("state", "uploaded"))) continue;
                    String url = root + "download/" + tag + "/" + name;
                    if (!url.equals(a.optString("browser_download_url"))) continue;
                    String hash = a.optString("digest");
                    long size = a.optLong("size");
                    if (!hash.matches("sha256:[0-9a-f]{64}") || size <= 0 || size > 2_147_483_648L) continue;
                    release.packages.add(new Apk(tag, edition, arch, name, url, hash.substring(7), size));
                    break;
                }
            }
            return release;
        } catch (JSONException invalid) {
            return null;
        }
    }
}
