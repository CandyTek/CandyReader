package com.rc.novelreader.browser;

import org.junit.Test;
import java.util.Arrays;
import java.util.Locale;
import static org.junit.Assert.*;

public class SpeechTextTest {
    @Test public void unlabelledTextOnChineseDevices() {
        assertEquals(Locale.ENGLISH, SpeechText.fallbackLanguage("wind", Locale.CHINA));
        assertEquals(Locale.CHINA, SpeechText.fallbackLanguage("一阵清风。", Locale.CHINA));
        assertEquals(Locale.JAPANESE, SpeechText.fallbackLanguage("こんにちは", Locale.CHINA));
        assertEquals(Locale.FRENCH, SpeechText.fallbackLanguage("Une promenade.", Locale.FRENCH));
    }

    @Test public void paragraphsAndSentenceBoundaries() {
        assertEquals(Arrays.asList("第一段。", "Two."), SpeechText.paragraphs(" 第一段。\r\n\n Two.\u2029"));
        assertEquals(4, SpeechText.end("好啊\uFF01」下一句", 0));
        assertEquals(10, SpeechText.end("Value 3.5. More.", 0));
        assertEquals(Arrays.asList("A", "B"), SpeechText.paragraphs("A\n\u00a0\n\u3000B"));
    }

    @Test public void longUnbrokenParagraphPreservesEveryCodePoint() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 320; i++) text.append("字\uD83D\uDE00");
        String value = "a" + text;
        for (int start = 0, end; start < value.length(); start = end) {
            end = SpeechText.end(value, start);
            assertTrue(end > start && end - start <= 240);
            assertFalse(Character.isHighSurrogate(value.charAt(end - 1)));
        }
    }
}
