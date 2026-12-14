package com.rc.novelreader.reader;

import org.junit.Test;

import static org.junit.Assert.*;

public class TranslationTextTest {
    private final TranslationText.Progress proceed = (n, total, prefix) -> true;

    @Test public void preservesParagraphsGraphicsAndChinese() {
        String text = "  Hello!  \n\n夜晚 ABC\nTurn \uFFFC\uE012 left.\n***\n42\nGood night.\n";
        assertEquals("  你好  \n\n夜晚 ABC\nTurn \uFFFC\uE012 left.\n***\n42\n晚安\n",
                TranslationText.translate(text, s -> s.startsWith("Hello") ? "你好" : "晚安", proceed));
    }

    @Test public void punctuationAndWhitespace() {
        assertEquals("\u2581He\u2581said\u2581hello!", TranslationText.normalize("  He   said\thello\uFF01"));
        assertEquals("你好\uFF0C现在是12:45\uFF01",
                TranslationText.chinese("\u2581你好,现在是12:45!"));
    }

    @Test public void splitsAtSentencesAndHonorsCancellation() {
        StringBuilder longLine = new StringBuilder();
        for (int i = 0; i < 120; i++) longLine.append("The cat slept. ");
        String output = TranslationText.translate(longLine.toString(), s -> {
            assertTrue(s.length() <= 300);
            assertTrue(s.endsWith("."));
            return s.replace("The cat slept.", "猫睡了。").replace(" ", "");
        }, proceed);
        assertEquals(120, output.split("。", -1).length - 1);
        assertNull(TranslationText.translate(longLine.toString(), s -> s, (n, total, prefix) -> n == 0));
    }

    @Test public void retryAndFallbackDoNotDiscardText() {
        String input = "The postman rang the bell three times before anybody came downstairs.";
        assertEquals("译译", TranslationText.translate(input, s -> s.length() > 40 ? "" : "译", proceed));
        assertEquals(input, TranslationText.translate(input, s -> "", proceed));
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 200; i++) huge.append(input).append("   ");
        assertEquals(huge.toString(), TranslationText.translate(huge.toString(), s -> "", proceed));
    }

    @Test public void keepsParagraphAndRelativePosition() {
        String english = "Day one\n\nHello!\nEnd";
        String chinese = "第一天\n\n你好\uFF01\n完";
        assertEquals(5, TranslationText.mapOffset(english, chinese, 9));
        assertEquals(6, TranslationText.mapOffset(english, chinese, 11));
        assertEquals(11, TranslationText.mapOffset(chinese, english, 6));
        assertEquals(10, TranslationText.mapOffset(english, chinese, 100));
    }
}
