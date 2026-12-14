package com.rc.novelreader.reader;

import java.text.BreakIterator;
import java.text.Normalizer;
import java.util.Locale;

/** Keep paragraph boundaries stable across languages, including blank and illustrated lines. */
final class TranslationText {
    interface Engine {
        String translate(String text);
    }

    interface Progress {
        boolean keepGoing(int done, int length, CharSequence translated);
    }

    private static final int LIMIT = 300;

    static String translate(String text, Engine engine, Progress progress) {
        StringBuilder out = new StringBuilder(text.length());
        BreakIterator sentences = BreakIterator.getSentenceInstance(Locale.ENGLISH);
        for (int start = 0; start < text.length();) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            String line = text.substring(start, end);
            if (english(line)) {
                sentences.setText(line);
                int boundary = sentences.next();
                for (int a = 0; a < line.length();) {
                    if (!progress.keepGoing(start + a, text.length(), out)) return null;
                    int b = line.length();
                    if (b - a > LIMIT) {
                        b = a;
                        while (boundary != BreakIterator.DONE && boundary <= a + LIMIT) {
                            b = boundary;
                            boundary = sentences.next();
                        }
                        if (b <= a) {
                            b = line.lastIndexOf(' ', a + LIMIT);
                            if (b <= a) b = a + LIMIT;
                            if (Character.isLowSurrogate(line.charAt(b))) b--;
                        }
                    }
                    String part = line.substring(a, b);
                    String trimmed = part.trim();
                    if (trimmed.isEmpty()) out.append(part);
                    else {
                        int left = part.indexOf(trimmed);
                        String result = render(trimmed, engine, 0);
                        if (trimmed.equals(result)) out.append(part);
                        else {
                            if (a == 0) out.append(part, 0, left);
                            out.append(result);
                            if (b == line.length()) out.append(part, left + trimmed.length(), part.length());
                        }
                    }
                    a = b;
                }
            } else out.append(line);
            if (end < text.length()) out.append('\n');
            start = end + 1;
        }
        return out.toString();
    }

    private static boolean english(String line) {
        int letters = 0;
        for (int i = 0; i < line.length(); ++i) {
            char c = line.charAt(i);
            if (c == '\uFFFC' || c >= '\u3400' && c <= '\u9fff') return false;
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') letters++;
        }
        return letters >= 2;
    }

    private static String render(String part, Engine engine, int depth) {
        String result = engine.translate(part);
        if (result != null && !result.isEmpty()) return result;
        // Token counts vary even for equal character counts. Retry an overlong segment
        // on a word boundary, retaining the original if the decoder still cannot finish.
        if (depth >= 3 || part.length() < 40) return part;
        int mid = part.length() / 2;
        int cut = part.lastIndexOf(' ', mid);
        if (cut < mid / 2) cut = part.indexOf(' ', mid);
        if (cut <= 0 || cut >= part.length() - 1) return part;
        String first = part.substring(0, cut).trim(), second = part.substring(cut + 1).trim();
        String left = render(first, engine, depth + 1);
        String right = render(second, engine, depth + 1);
        if (first.equals(left) && second.equals(right)) return part;
        return left + (english(left) && english(right) ? " " : "") + right;
    }

    static String normalize(String text) {
        return "\u2581" + Normalizer.normalize(text, Normalizer.Form.NFKC).trim().replaceAll("\\s+", "\u2581");
    }

    static String chinese(String pieces) {
        if (pieces.indexOf('\uFFFD') >= 0) return "";
        String text = pieces.replace('\u2581', ' ').trim();
        if (english(text)) return text;
        StringBuilder out = new StringBuilder(text);
        for (int i = 0; i < text.length(); ++i) {
            char c = text.charAt(i);
            if (",!?:;()".indexOf(c) < 0) continue;
            if (i > 0 && i + 1 < text.length() && Character.isDigit(text.charAt(i - 1))
                    && Character.isDigit(text.charAt(i + 1))) continue;
            out.setCharAt(i, (char) (c + 0xFEE0));
        }
        return out.toString();
    }

    /** Map a place to the corresponding paragraph and relative position within it. */
    static int mapOffset(String from, String to, int offset) {
        if (from == null || to == null || offset <= 0) return 0;
        int a = 0, b = 0;
        while (true) {
            int end = from.indexOf('\n', a), target = to.indexOf('\n', b);
            if (end < 0) end = from.length();
            if (target < 0) target = to.length();
            if (offset <= end || end == from.length() || target == to.length())
                return b + (int) ((long) (Math.min(end, offset) - a) * (target - b) / Math.max(1, end - a));
            a = end + 1;
            b = target + 1;
        }
    }
}
