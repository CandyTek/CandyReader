package com.rc.novelreader.reader;

import com.rc.novelreader.util.Urls;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** A snapshot of the displayed document. Text offsets never include the title or any extra navigation. */
public final class ArticleLinks {
    public interface Listener { void follow(Link link); }

    public static final class Link {
        public final String label, url;
        public final int tap, jump;
        final int start, end;

        private Link(String label, String url, int tap, int jump, int start, int end) {
            this.label = label;
            this.url = url;
            this.tap = tap;
            this.jump = jump;
            this.start = start;
            this.end = end;
        }
    }

    final List<Link> all = new ArrayList<>();
    final List<Link> inline = new ArrayList<>();
    public final int anchor;

    public ArticleLinks(String text, JSONObject snapshot) {
        JSONArray items = snapshot.optJSONArray("items");
        if ((items == null || items.length() == 0) && snapshot.optJSONArray("anchor") == null) {
            anchor = 0;
            return;
        }
        Index index = new Index(text);
        int initial = index.find(snapshot.optJSONArray("anchor"));
        anchor = initial < 0 ? 0 : index.offsets[initial];
        if (items == null) return;
        int lastEnd = 0;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String url = item.optString("url", "");
            int tap = item.optInt("tap", -1);
            // Only the original element may run a script. Never give a page-supplied script to loadUrl.
            if (url.isEmpty()) {
                if (tap < 0) continue;
            } else if (!(url.startsWith("https://") || url.startsWith("http://")) || Urls.host(url).isEmpty()) {
                continue;
            }
            JSONArray at = item.optJSONArray("at");
            int pos = index.find(at), jump = index.find(item.optJSONArray("jump"));
            if (jump < 0 && item.has("jump") && tap >= 0) url = "";
            int start = pos < 0 ? -1 : index.offsets[pos];
            int end = pos < 0 ? -1 : index.offsets[pos + at.optString(1).length() - 1] + 1;
            Link link = new Link(item.optString("label").trim(), url, tap,
                    jump < 0 ? -1 : index.offsets[jump], start, end);
            all.add(link);
            // Nested controls and uncertain matches stay individually accessible in the link list.
            if (start >= lastEnd) {
                inline.add(link);
                lastEnd = end;
            }
        }
    }

    public boolean isEmpty() { return all.isEmpty(); }

    /** Binary search keeps page drawing and hit testing independent of the length of a catalogue. */
    int firstEndingAfter(int offset) {
        int lo = 0, hi = inline.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (inline.get(mid).end <= offset) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private static final class Index {
        final String flat;
        final int[] offsets;

        Index(String text) {
            StringBuilder buffer = new StringBuilder(text.length());
            offsets = new int[text.length()];
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\ufeff') continue;
                offsets[buffer.length()] = i;
                buffer.append(c);
            }
            flat = buffer.toString();
        }

        int find(JSONArray range) {
            if (range == null) return -1;
            int pos = range.optInt(0, -1);
            String text = range.optString(1, "");
            if (pos < 0 || text.isEmpty()) return -1;
            String left = range.optString(2, ""), right = range.optString(3, "");
            if (flat.startsWith(text, pos) && flat.startsWith(left, pos - left.length())
                    && flat.startsWith(right, pos + text.length())) return pos;
            // Cleaned chapters can move a link. Do not turn an arbitrary occurrence of its label into a tap.
            int match = unique(left + text + right);
            if (match >= 0) return match + left.length();
            int before = left.isEmpty() ? -1 : unique(left + text);
            int after = right.isEmpty() ? -1 : unique(text + right);
            if (before >= 0) before += left.length();
            if (before >= 0 && after >= 0 && before != after) return -1;
            return Math.max(before, after);
        }

        private int unique(String needle) {
            int at = flat.indexOf(needle);
            return at < 0 || flat.indexOf(needle, at + 1) >= 0 ? -1 : at;
        }
    }
}
