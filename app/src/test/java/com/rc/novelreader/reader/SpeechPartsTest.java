package com.rc.novelreader.reader;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class SpeechPartsTest {
    private static List<String> split(String text, int mode, int maximum) {
        List<String> result = new ArrayList<>();
        for (int start = SpeechParts.start(text, 0); start < text.length();) {
            int end = SpeechParts.end(text, start, mode, -1, maximum);
            assertTrue(end > start && end <= start + maximum);
            result.add(text.substring(start, end));
            start = SpeechParts.start(text, end);
        }
        return result;
    }

    @Test public void punctuationStaysWithTheWordsAndNumbersStayIntact() {
        String text = " \u3000“看\uFF0C下雪了\uFF01\uFF1F”\r\n\n等一下。再见……\nCost 1,200.50, today. Done!";
        assertEquals(Arrays.asList("“看\uFF0C下雪了\uFF01\uFF1F”", "等一下。", "再见……", "Cost 1,200.50, today.", "Done!"),
                split(text, SpeechParts.SENTENCE, 500));
        assertEquals(Arrays.asList("“看\uFF0C", "下雪了\uFF01\uFF1F”", "等一下。", "再见……", "Cost 1,200.50,", "today.", "Done!"),
                split(text, SpeechParts.COMMA, 500));
        assertEquals(Arrays.asList("“看\uFF0C下雪了\uFF01\uFF1F”", "等一下。再见……", "Cost 1,200.50, today. Done!"),
                split(text, SpeechParts.PARAGRAPH, 500));
    }

    @Test public void pageCanCrossParagraphsAndBeginOrEndInsideOne() {
        String text = "今天。明天。\n第二段仍在第一页\n最后一段";
        int end = text.indexOf("在");
        assertEquals(end, SpeechParts.end(text, 3, SpeechParts.PAGE, end, 500));
        assertEquals(text.length(), SpeechParts.end(text, end, SpeechParts.PAGE, text.length(), 500));
        assertEquals(text.indexOf('\n'), SpeechParts.end(text, 3, SpeechParts.PAGE, -1, 500));
        assertEquals(text.length(), SpeechParts.start(text, text.length() + 1));
    }

    @Test public void punctuationOnlyHasNoSpeechButSingleCharacterRepliesDo() {
        for (String line : new String[]{"……", "“……”", "——", "  * * *", " \uFF01\uFF1F ", "…\n..."})
            assertFalse(line, SpeechParts.readable(line, 0, line.length()));
        for (String line : new String[]{"“好。”", "嗯", "7", "A", "②", "Ⅲ", "\uD840\uDC00", "……\n“走。”"})
            assertTrue(line, SpeechParts.readable(line, 0, line.length()));
        assertFalse(SpeechParts.readable("好……好", 1, 3));
    }

    @Test public void veryLongParagraphKeepsEveryCharacterIncludingSurrogatePairs() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 6000; i++) text.append("山河\uD83C\uDF19");
        for (int mode = SpeechParts.SENTENCE; mode <= SpeechParts.PAGE; mode++) {
            List<String> parts = split(text.toString(), mode, 3999);
            for (String part : parts) assertFalse(Character.isHighSurrogate(part.charAt(part.length() - 1)));
            assertEquals(text.toString(), String.join("", parts));
        }
        assertEquals(2, SpeechParts.start(text.toString(), 3));
        assertEquals(1, split(text.substring(0, 400), SpeechParts.PARAGRAPH, 3999).size());
    }
}
