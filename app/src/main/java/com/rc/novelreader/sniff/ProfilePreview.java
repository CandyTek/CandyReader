package com.rc.novelreader.sniff;

import org.jsoup.nodes.Element;

/** One review of the visible page. Keep the matched text separate from the cleaned book fields. */
public final class ProfilePreview {
    public static final class Field {
        public String value = "", selector = "", matched = "";

        void record(String selector, String matched) {
            this.selector = selector;
            this.matched = matched;
        }

        void record(Element element, String matched) {
            String css = Dom.stableSelector(element, element.ownerDocument());
            record(css != null ? css : element.normalName(), matched);
        }
    }

    public final Field cover = new Field(), title = new Field(), author = new Field(),
            start = new Field(), description = new Field();

    ProfilePreview() {}
}
