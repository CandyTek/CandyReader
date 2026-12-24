package com.rc.novelreader.browser;

import com.rc.novelreader.sniff.PageResult.ChapterContent;
import com.rc.novelreader.util.Urls;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One direction on the displayed page. An empty target is a scripted button, null is absent. */
final class ReadingLinks {
    final String page, chapter;

    ReadingLinks(String address, ChapterContent content, JSONObject links, boolean next) {
        String prefix = next ? "next" : "prev";
        String page = first(address, content, links.optJSONArray(prefix + "Page"));
        String chapter = first(address, content, links.optJSONArray(prefix + "Chapter"));
        // A detected chapter supplies a fallback for navigation hidden in script or a learned rule.
        // An explicit label on the displayed page is better evidence than an inferred chapter URL.
        if (content != null) {
            String known = target(address, content, next ? content.nextUrl : content.prevUrl);
            if (known != null && !known.equals(page) && !known.equals(chapter)) {
                boolean split = next ? content.nextInChapter : Urls.sameChapter(known, address);
                if (split && page == null) page = known;
                if (!split && chapter == null) chapter = known;
            }
        }
        this.page = page;
        this.chapter = page != null && !page.isEmpty() && page.equals(chapter) ? null : chapter;
    }

    static JSONObject parse(String raw) {
        if (raw != null) try { return new JSONObject(raw); } catch (JSONException ignored) {}
        return new JSONObject();
    }

    private static String first(String address, ChapterContent content, JSONArray urls) {
        if (urls != null) for (int i = 0; i < urls.length(); i++) {
            String url = urls.optString(i, null);
            if ("".equals(url)) return url;
            String resolved = target(address, content, url);
            if (resolved != null) return resolved;
        }
        return null;
    }

    private static String target(String address, ChapterContent content, String url) {
        String target = Urls.resolve(address, url);
        if (target == null || !Urls.sameSite(address, target) || target.equals(Urls.stripFragment(address))) return null;
        // At a book boundary, many templates reuse the contents link for the missing neighbor.
        if (content != null && content.tocUrl != null
                && Urls.normalize(target).equals(Urls.normalize(content.tocUrl))) return null;
        return target;
    }
}
