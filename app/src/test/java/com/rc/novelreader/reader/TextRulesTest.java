package com.rc.novelreader.reader;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TextRulesTest {
    @Test public void literalHideMapsTheReadingPositionAcrossEveryOccurrence() {
        String text = "before.*middle.*after";
        assertEquals(4, TextRules.offsetAfterHide(text, ".*", 4));
        assertEquals(6, TextRules.offsetAfterHide(text, ".*", 7));
        assertEquals(12, TextRules.offsetAfterHide(text, ".*", text.indexOf("after")));
        assertEquals(5, TextRules.offsetAfterHide(text, "absent", 5));
    }

    @Test public void removingWholeParagraphsAccountsForTheirLineBreaks() {
        String text = "mark\nfirst\nmark\nlast";
        assertEquals(0, TextRules.offsetAfterHide(text, "mark", text.indexOf("first")));
        assertEquals("first\n".length(), TextRules.offsetAfterHide(text, "mark", text.indexOf("last")));
    }
}
