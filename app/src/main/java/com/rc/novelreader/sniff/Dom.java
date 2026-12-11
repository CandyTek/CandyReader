package com.rc.novelreader.sniff;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

/** DOM helpers shared by both engines. */
final class Dom {
    private Dom() {}

    static final Set<String> BLOCK = new HashSet<>(Arrays.asList(
            "div", "p", "table", "ul", "ol", "dl", "li", "h1", "h2", "h3", "h4", "h5", "h6", "form",
            "article", "section", "tr", "td", "th", "blockquote", "pre", "dd", "dt", "header",
            "footer", "nav", "aside", "main", "figure", "center", "hr"));

    private static final Pattern HIDDEN = Pattern.compile(
            "display\\s*:\\s*none|visibility\\s*:\\s*hidden|font-size\\s*:\\s*0(px)?\\s*(;|$)", Pattern.CASE_INSENSITIVE);

    /** Removes everything that is never content: scripts, frames, hidden nodes. */
    static void clean(Document doc) {
        restoreIndexedParagraphs(doc);
        expandParagraphStyles(doc);
        markInlineCharacters(doc);
        if (doc.selectFirst("html[data-reader-layout]") == null) {
            // A script alongside a series of wrapped glyph paragraphs can rearrange
            // them. Only a layout snapshot establishes their order and visibility.
            Set<Element> checked = new HashSet<>();
            for (Element img : doc.select("div > div > p > img[data-reader-inline]")) {
                Element group = img.parent().parent().parent();
                if (!checked.add(group) || group.childrenSize() < 3 || group.parent() == null) continue;
                for (Element sibling : group.parent().children()) {
                    if (sibling.normalName().equals("script") && sibling.hasAttr("src")) {
                        group.attr("data-reader-pending", "");
                        break;
                    }
                }
            }
        }
        // Readers sometimes attach a comment count to every paragraph and to the title.
        // Requiring the same numeric badge in prose avoids stripping ordinary numbers in italics.
        for (Element badge : doc.select("h1 i[class],h2 i[class]")) {
            if (!badge.text().matches("\\d{1,6}")) continue;
            for (String name : badge.classNames()) {
                if (!name.toLowerCase(java.util.Locale.ROOT).matches("num|count|comment-count")) continue;
                Elements badges = doc.getElementsByClass(name);
                int paragraphs = 0;
                for (Element e : badges) if (e.parent() != null && "p".equals(e.parent().normalName())) paragraphs++;
                if (paragraphs >= 3) {
                    for (Element e : badges)
                        if ("i".equals(e.normalName()) && e.text().matches("\\d{0,6}")) e.remove();
                }
                break;
            }
        }
        doc.select("script,style,noscript,iframe,ins,svg,canvas,template,textarea,object,embed,video,audio,link:not([rel=next]):not([rel=prev])").remove();
        List<Element> hidden = new ArrayList<>(doc.select("[hidden],[aria-hidden=true]"));
        for (Element e : doc.select("[style]")) {
            if (HIDDEN.matcher(e.attr("style")).find()) hidden.add(e);
        }
        // Long chapter lists are often collapsed behind a "show all chapters" button: the links are in the page
        // but hidden, either one by one or as a block. A run of hidden links is such a list, not hidden junk.
        java.util.IdentityHashMap<Element, Integer> hiddenLinks = new java.util.IdentityHashMap<>();
        for (Element e : hidden) {
            if (e.parent() != null && e.normalName().equals("a") && e.hasAttr("href")) {
                Integer n = hiddenLinks.get(e.parent());
                hiddenLinks.put(e.parent(), n == null ? 1 : n + 1);
            }
        }
        for (Element e : hidden) {
            if (e.parent() == null || "body".equals(e.normalName()) || "html".equals(e.normalName())) continue;
            Integer siblings = hiddenLinks.get(e.parent());
            boolean isLink = e.normalName().equals("a") && e.hasAttr("href");
            if (isLink ? siblings != null && siblings >= COLLAPSED_LIST : e.select("a[href]").size() >= COLLAPSED_LIST) continue;
            e.remove();
        }
    }

    private static final int COLLAPSED_LIST = 8;

    // The raw HTML sometimes gives its character images a shared CSS class instead of
    // inline dimensions. Require baseline alignment and a single-character display size.
    private static final Pattern IMAGE_STYLE = Pattern.compile("(?:^|\\})\\s*img\\.([\\w-]{1,60})\\s*\\{([^{}]{1,512})(?=\\})", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHARACTER_HEIGHT = Pattern.compile("(?:^|;)\\s*height\\s*:\\s*(?:1em|(?:1[2-9]|2\\d|3[0-2])px)\\s*(?:!important\\s*)?(?:;|$)", Pattern.CASE_INSENSITIVE);

    private static void markInlineCharacters(Document doc) {
        if (doc.selectFirst("p img[class]") == null) return;
        for (Element style : doc.select("style")) {
            Matcher rule = IMAGE_STYLE.matcher(style.data());
            while (rule.find()) {
                String css = rule.group(2);
                if (!css.contains("vertical-align") || !CHARACTER_HEIGHT.matcher(css).find()) continue;
                Elements images = doc.getElementsByClass(rule.group(1));
                if (images.size() < 2) continue;
                for (Element image : images) {
                    if (image.normalName().equals("img") && image.closest("p") != null)
                        image.attr("data-reader-inline", "");
                }
            }
        }
    }

    private static final Pattern INDEX_ARRAY = Pattern.compile("\\[\\s*\\d{1,4}(?:\\s*,\\s*\\d{1,4}){3,1000}+\\s*\\]");

    /** Some unrendered chapters include all paragraphs and their display order. Require an
     * explicit decoy, a complete permutation, and independent evidence for the opening paragraph. */
    private static void restoreIndexedParagraphs(Document doc) {
        Element decoy = doc.selectFirst("p[class*=decoy]");
        if (decoy == null) return;
        Element parent = decoy.parent();
        List<Element> paragraphs = new ArrayList<>(parent.children());
        paragraphs.remove(decoy);
        if (paragraphs.size() < 4 || paragraphs.size() > 1000) return;
        for (Element p : paragraphs) if (!p.normalName().equals("p")) return;
        Element description = doc.selectFirst("meta[name=description][content],meta[property=og:description][content]");
        if (description == null) return;
        String preview = description.attr("content");
        for (Element script : doc.select("script:not([src])")) {
            String data = script.data();
            if (data.length() > 64000) continue;
            Matcher arrays = INDEX_ARRAY.matcher(data);
            while (arrays.find()) {
                String array = arrays.group();
                String[] indices = array.substring(1, array.length() - 1).split(",");
                if (indices.length != paragraphs.size()) continue;
                Element[] ordered = new Element[indices.length];
                boolean valid = true;
                for (int i = 0; i < indices.length; i++) {
                    int at = Integer.parseInt(indices[i].trim());
                    if (at >= ordered.length || ordered[at] != null) { valid = false; break; }
                    ordered[at] = paragraphs.get(i);
                }
                if (!valid) continue;
                String opening = ordered[0].text();
                if (opening.length() < 8 || !preview.contains(opening.substring(0, Math.min(32, opening.length())))) continue;
                for (Element p : ordered) parent.appendChild(p);
                decoy.remove();
                return;
            }
        }
    }

    // Some readers put each paragraph in the CSS content of its own otherwise empty span.
    // Only accept literal strings scoped to the containing block. Ignore icons and shared UI styles.
    private static final Pattern PARAGRAPH_STYLE = Pattern.compile(
            "#([\\w-]+)\\s+\\.([\\w-]+)::?after\\s*\\{\\s*content\\s*:\\s*(['\"])([^\\\\\\r\\n]{1,8000}?)\\3\\s*;?\\s*\\}");

    private static void expandParagraphStyles(Document doc) {
        for (Element style : doc.select("body style")) {
            Element block = style.parent();
            if (block == null || block.id().isEmpty()) continue;
            Map<String, String> lines = new HashMap<>();
            Matcher matcher = PARAGRAPH_STYLE.matcher(style.data());
            while (matcher.find()) {
                if (block.id().equals(matcher.group(1))) lines.put(matcher.group(2), matcher.group(4));
            }
            if (lines.size() < 2) continue;
            for (Element node : block.select("span[class],p[class]")) {
                if (node.childrenSize() != 0 || !node.text().trim().isEmpty()) continue;
                for (String name : node.classNames()) {
                    if (lines.containsKey(name)) {
                        node.appendText(lines.get(name));
                        break;
                    }
                }
            }
        }
    }

    static Element first(Element root, String selector) {
        try {
            return root.selectFirst(stripAttr(selector));
        } catch (RuntimeException e) {
            return null;
        }
    }

    static Elements all(Element root, String selector) {
        try {
            return root.select(stripAttr(selector));
        } catch (RuntimeException e) {
            return new Elements();
        }
    }

    /** Value of "css@attr" (attribute) or "css" (text) for the first match; null when missing/empty. */
    static String value(Element root, String selector) {
        if (selector == null) return null;
        String attr = attrOf(selector);
        Element e = first(root, selector);
        if (e == null) return null;
        String v;
        if (attr == null) v = e.text();
        else if (attr.equals("href") || attr.equals("src")) v = e.absUrl(attr);
        else v = e.attr(attr);
        v = v.trim();
        return v.isEmpty() ? null : v;
    }

    private static String attrOf(String selector) {
        int at = selector.lastIndexOf('@');
        if (at <= 0 || selector.indexOf(']', at) >= 0 || selector.indexOf(')', at) >= 0) return null;
        return selector.substring(at + 1).trim();
    }

    private static String stripAttr(String selector) {
        return attrOf(selector) == null ? selector : selector.substring(0, selector.lastIndexOf('@')).trim();
    }

    static boolean hasBlockDescendant(Element e) {
        for (Element c : e.children()) {
            if (BLOCK.contains(c.normalName())) return true;
            if (hasBlockDescendant(c)) return true;
        }
        return false;
    }

    static String idClass(Element e) {
        return (e.id() + " " + e.className()).toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * A reasonably stable selector for e ("div#content", "div.read-content"), or null when the
     * element has no usable id/class or the selector would not be unique in the document.
     */
    static String stableSelector(Element e, Document doc) {
        String tag = e.normalName();
        String id = e.id();
        if (!id.isEmpty() && id.matches("[A-Za-z][A-Za-z_\\-]*[0-9]{0,2}")) return tag + "#" + id;
        StringBuilder sb = new StringBuilder(tag);
        int n = 0;
        for (String c : e.classNames()) {
            if (c.matches("[A-Za-z][A-Za-z_\\-]*[0-9]{0,2}")) {
                sb.append('.').append(c);
                n++;
            }
        }
        if (n == 0) return null;
        String sel = sb.toString();
        try {
            return doc.select(sel).size() == 1 ? sel : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
