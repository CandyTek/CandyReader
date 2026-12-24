package com.rc.novelreader.reader;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class ArticleLinksTest {
    private static final String SOURCE = "https://library.invalid/book/";

    private static JSONArray at(int pos, String text, String left, String right) {
        return new JSONArray().put(pos).put(text).put(left).put(right);
    }

    @Test public void reflowPreservesTheRightOccurrenceAndOriginalCharacterOffsets() throws Exception {
        String text = "山路。🌊 走过石桥\u3000石\n桥\u00a0后有古塔。";
        JSONArray items = new JSONArray()
                .put(new JSONObject().put("label", "石桥").put("url", SOURCE + "chapter42#tower")
                        .put("at", at(99, "石桥", "过石桥", "后有")).put("jump", at(55, "古塔", "后有", "。")))
                .put(new JSONObject().put("label", "石桥").put("tap", 5).put("at", at(72, "石桥", "", "")));
        ArticleLinks links = new ArticleLinks(text, new JSONObject().put("items", items));
        assertEquals(2, links.all.size());
        assertEquals(1, links.inline.size());
        ArticleLinks.Link span = links.inline.get(0);
        assertEquals(text.lastIndexOf("石"), span.start);
        assertEquals("石\n桥", text.substring(span.start, span.end));
        assertEquals(text.indexOf("古塔"), span.jump);
        assertEquals(SOURCE + "chapter42#tower", span.url);
        assertEquals(5, links.all.get(1).tap);
    }

    @Test public void aLargeCatalogueHasNoQuickButtonLimitAndAdjacentNumbersStayDistinct() throws Exception {
        StringBuilder text = new StringBuilder();
        JSONArray items = new JSONArray();
        int pos = 0;
        for (int i = 1; i <= 3000; i++) {
            String label = "第" + i + "章";
            text.append(label).append('\n');
            items.put(new JSONObject().put("label", label).put("url", SOURCE + i)
                    .put("at", at(pos, label, "", "")));
            pos += label.length();
        }
        ArticleLinks links = new ArticleLinks(text.toString(), new JSONObject().put("items", items));
        assertEquals(3000, links.all.size());
        assertEquals(3000, links.inline.size());
        for (int i = 0; i < links.inline.size(); i++) {
            ArticleLinks.Link link = links.inline.get(i);
            assertEquals(i, links.firstEndingAfter(link.start));
            assertEquals(i, links.firstEndingAfter(link.end - 1));
            assertEquals(i + 1, links.firstEndingAfter(link.end));
            assertEquals(link.label, text.substring(link.start, link.end));
        }
    }

    @Test public void nonWebAddressesAreNeverLoadedAndOffArticleTargetsRemainAvailable() throws Exception {
        JSONArray items = new JSONArray();
        for (String url : new String[]{"", "file:///example", "javascript:alert(1)", "content://example",
                "about:blank", "intent://app", "data:text/plain,hello", "https://"}) {
            items.put(new JSONObject().put("url", url));
        }
        items.put(new JSONObject().put("label", "目录").put("url", SOURCE));
        items.put(new JSONObject().put("tap", 0).put("label", "页面操作"));
        items.put(new JSONObject().put("url", "https://elsewhere.invalid/other"));
        ArticleLinks links = new ArticleLinks("目录", new JSONObject().put("items", items));
        assertEquals(3, links.all.size());
        assertTrue(links.inline.isEmpty());
        assertEquals(0, links.all.get(1).tap);
        assertTrue(new ArticleLinks("", new JSONObject()).all.isEmpty());
    }
}
