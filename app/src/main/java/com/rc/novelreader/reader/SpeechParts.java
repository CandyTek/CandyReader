package com.rc.novelreader.reader;

import com.rc.novelreader.util.Texts;

/** UTF-16 offsets into the displayed chapter. Find only the current and next boundaries. */
final class SpeechParts {
    static final int SENTENCE = 0, COMMA = 1, PARAGRAPH = 2, PAGE = 3;
    private static final String STOPS = "。\uFF01\uFF1F!?…";
    private static final String CLOSING = "”’」』】\uFF09)]\"'";

    private SpeechParts() {}

    /** Some engines reject a stand-alone ellipsis, empty quotes or a scene divider. */
    static boolean readable(String text, int from, int end) {
        for (int i = from; i < end; ) {
            int c = text.codePointAt(i);
            int type = Character.getType(c);
            if (Character.isLetterOrDigit(c) || type == Character.LETTER_NUMBER
                    || type == Character.OTHER_NUMBER) return true;
            i += Character.charCount(c);
        }
        return false;
    }

    static int start(String text, int from) {
        int i = Math.min(text.length(), Math.max(0, from));
        if (i > 0 && i < text.length() && Character.isLowSurrogate(text.charAt(i))
                && Character.isHighSurrogate(text.charAt(i - 1))) i--;
        while (i < text.length() && Texts.isSpace(text.charAt(i))) i++;
        return i;
    }

    static int end(String text, int start, int mode, int pageEnd, int maximum) {
        boolean page = mode == PAGE && pageEnd > start;
        int end = page ? Math.min(text.length(), pageEnd) : text.length();
        int limit = start + Math.min(maximum, end - start);
        int boundary = start, space = start;
        for (int i = start; i < limit; i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029') {
                if (!page) return i;
                boundary = i + 1;
            }
            if (Texts.isSpace(c)) space = i + 1;
            boolean stop = STOPS.indexOf(c) >= 0 || c == '.' && (i + 1 == end
                    || Texts.isSpace(text.charAt(i + 1)) || CLOSING.indexOf(text.charAt(i + 1)) >= 0);
            boolean comma = c == '\uFF0C' || c == ',' && !(i > start && i + 1 < end
                    && Character.isDigit(text.charAt(i - 1)) && Character.isDigit(text.charAt(i + 1)));
            if (stop || mode == COMMA && comma) {
                while (i + 1 < limit && (STOPS.indexOf(text.charAt(i + 1)) >= 0
                        || CLOSING.indexOf(text.charAt(i + 1)) >= 0)) i++;
                boundary = i + 1;
                if (mode == SENTENCE || mode == COMMA) return boundary;
            }
        }
        // Never truncate a large page or paragraph at the engine input limit.
        if (limit < end) {
            if (boundary > start) return boundary;
            if (space > start) return space;
        }
        if (limit < text.length() && limit > start + 1 && Character.isHighSurrogate(text.charAt(limit - 1))) limit--;
        return limit;
    }
}
