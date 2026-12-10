package com.rc.novelreader.browser;

import com.rc.novelreader.util.Texts;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Navigation uses paragraphs. Playback uses short phrases so engines without word timing
 * can resume near the point where the listener paused. Offsets are UTF-16, as in the TTS API. */
final class SpeechText {
    /** Used only when the page has no language tag. */
    static Locale fallbackLanguage(String text, Locale system) {
        if (Texts.mostlyCjk(text)) {
            for (int i = 0; i < Math.min(2000, text.length()); i++) {
                char c = text.charAt(i);
                if (c >= 0x3040 && c <= 0x30ff) return Locale.JAPANESE;
                if (c >= 0xac00 && c <= 0xd7af) return Locale.KOREAN;
            }
            return system.getLanguage().equals("zh") ? system : Locale.CHINA;
        }
        // Unlabelled English articles and English selections are common on Chinese devices.
        if (system.getLanguage().equals("zh")) {
            for (int i = 0; i < Math.min(2000, text.length()); i++) {
                char c = text.charAt(i);
                if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') return Locale.ENGLISH;
            }
        }
        return system;
    }

    static List<String> paragraphs(String text) {
        List<String> result = new ArrayList<>();
        for (String line : text.split("[\\r\\n\\u2028\\u2029]+")) {
            String paragraph = Texts.trim(line);
            if (!paragraph.isEmpty()) result.add(paragraph);
        }
        return result;
    }

    static int end(String text, int start) {
        int limit = Math.min(text.length(), start + 240);
        int space = -1;
        for (int i = start; i < limit; i++) {
            char c = text.charAt(i);
            if (Texts.isSpace(c)) space = i + 1;
            if ("。\uFF01\uFF1F!?".indexOf(c) >= 0 || (c == '.' && (i + 1 == text.length()
                    || Texts.isSpace(text.charAt(i + 1))))) {
                int end = i + 1;
                while (end < limit && "。\uFF01\uFF1F!?.\u201d\u2019」』\"".indexOf(text.charAt(end)) >= 0) end++;
                return end;
            }
        }
        if (limit == text.length()) return limit;
        if (space > start + 1) return space;
        return Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
    }
}
