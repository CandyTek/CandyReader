package com.rc.novelreader.reader;

import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

import com.rc.novelreader.util.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Collections;

/**
 * A chapter typeset as one continuous column of lines, plus its division into pages.
 * Paged modes draw one page slice; scroll mode draws the column at an offset.
 */
final class ChapterLayout {
    static final class Line {
        StaticLayout layout;
        int line;
        /** y of the layout's origin inside the column. */
        float layoutTop;
        float top, bottom;
        /** Offset of the line's first character in the chapter text. */
        int offset;
        /** Chapter offset just past the line's last character. */
        int end;
        /** Chapter offset of the paragraph the line belongs to; -1 for the heading, which is not chapter text. */
        int paraStart = -1;
        /** Characters of indentation put in front of the paragraph (they are not chapter text either). */
        int indentLen;
        /**
         * A line stretched to the right margin: x of every character from the line's start to its visible end
         * (one more than there are characters), null when the line is drawn as the layout has it.
         */
        float[] xs;
        /** Added after every character of a stretched line, and the layout index stretching starts at. */
        float gap;
        int stretchFrom;
        boolean stretchPending;

        // Pagination only needs line breaks and heights. Measure character advances once,
        // when the line first becomes visible or selection needs its horizontal positions.
        boolean stretched() {
            if (stretchPending) {
                stretchPending = false;
                stretch(this);
            }
            return xs != null;
        }
    }

    final List<Line> lines = new ArrayList<>();
    /** {first line, end line (exclusive)} per page. */
    final List<int[]> pages = new ArrayList<>();
    float height;

    static ChapterLayout build(String title, String text, TextPaint paint, TextPaint titlePaint,
                               int width, int pageHeight, float lineMult, float paraMult, boolean indentOn, boolean justify) {
        return build(title, text, paint, titlePaint, width, pageHeight, lineMult, paraMult, indentOn, justify, Collections.emptyMap());
    }

    static ChapterLayout build(String title, String text, TextPaint paint, TextPaint titlePaint,
                               int width, int pageHeight, float lineMult, float paraMult, boolean indentOn, boolean justify,
                               Map<Character, Bitmap> images) {
        ChapterLayout cl = new ChapterLayout();
        float y = 0;
        float textSize = paint.getTextSize();
        if (title != null && !title.isEmpty()) {
            y += textSize * 0.4f;
            StaticLayout tl = heading(title, titlePaint, width);
            cl.add(tl, y, -1, 0, false);
            y += tl.getHeight() + textSize * 1.3f;
        }
        boolean cjk = Texts.mostlyCjk(text);
        String indent = cjk && indentOn ? "　　" : "";
        float paraGap = textSize * (cjk ? 0.55f : 0.9f) * Math.max(0.6f, lineMult - 0.8f) / 0.75f * paraMult;
        int pos = 0, n = text.length();
        while (pos <= n) {
            int nl = text.indexOf('\n', pos);
            if (nl < 0) nl = n;
            if (nl > pos) {
                // words are spread by the layout itself; text without spaces between words is spread here
                CharSequence paragraph = withImages(indent + text.substring(pos, nl), images);
                StaticLayout pl = make(paragraph, paint, width, lineMult, justify && !cjk);
                cl.add(pl, y, pos, indent.length(), justify && cjk && !(paragraph instanceof Spanned));
                y += pl.getHeight() + paraGap;
            }
            pos = nl + 1;
        }
        cl.height = Math.max(0, y - (cl.lines.isEmpty() ? 0 : paraGap));
        cl.paginate(pageHeight);
        return cl;
    }

    /** A height-only window resize changes page breaks but leaves all the typeset lines intact. */
    void paginate(int pageHeight) {
        pages.clear();
        int s = 0, total = lines.size();
        while (s < total) {
            float top = lines.get(s).top;
            int e = s + 1;
            while (e < total && lines.get(e).bottom - top <= pageHeight) e++;
            pages.add(new int[]{s, e});
            s = e;
        }
        if (pages.isEmpty()) pages.add(new int[]{0, 0});
    }

    /** The chapter heading as the column starts with it (0.4 of the text size below the column's top). */
    static StaticLayout heading(String title, TextPaint titlePaint, int width) {
        return make(title, titlePaint, width, 1.25f, false);
    }

    private static CharSequence withImages(String text, Map<Character, Bitmap> images) {
        if (images.isEmpty() || text.indexOf('\uFFFC') < 0) return text;
        SpannableString spans = new SpannableString(text);
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) != '\uFFFC') continue;
            Bitmap image = images.get(text.charAt(i + 1));
            if (image != null) spans.setSpan(new GlyphSpan(image), i, i + 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return spans;
    }

    private static final class GlyphSpan extends ReplacementSpan {
        final Bitmap bitmap;
        GlyphSpan(Bitmap bitmap) { this.bitmap = bitmap; }
        @Override public int getSize(Paint p, CharSequence s, int start, int end, Paint.FontMetricsInt fm) {
            return Math.round(p.getTextSize());
        }
        @Override public void draw(Canvas canvas, CharSequence s, int start, int end, float x, int top, int y, int bottom, Paint p) {
            float size = p.getTextSize(), baseline = y + p.descent();
            Paint image = new Paint(Paint.FILTER_BITMAP_FLAG);
            if ((bitmap.getPixel(0, 0) >>> 24) == 0)
                image.setColorFilter(new PorterDuffColorFilter(p.getColor(), PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(bitmap, null, new RectF(x, baseline - size, x + size, baseline), image);
        }
    }

    private static StaticLayout make(CharSequence s, TextPaint paint, int width, float mult, boolean justify) {
        StaticLayout.Builder b = StaticLayout.Builder.obtain(s, 0, s.length(), paint, Math.max(width, 10));
        if (justify && Build.VERSION.SDK_INT >= 26)
            b.setJustificationMode(android.graphics.text.LineBreaker.JUSTIFICATION_MODE_INTER_WORD);
        return b
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0, mult)
                .setIncludePad(false)
                .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build();
    }

    private void add(StaticLayout l, float y, int paraStart, int indentLen, boolean stretch) {
        for (int i = 0; i < l.getLineCount(); i++) {
            Line ln = new Line();
            ln.layout = l;
            ln.line = i;
            ln.layoutTop = y;
            ln.top = y + l.getLineTop(i);
            ln.bottom = y + l.getLineBottom(i);
            ln.paraStart = paraStart;
            ln.indentLen = indentLen;
            ln.stretchPending = stretch && i + 1 < l.getLineCount();
            int base = Math.max(0, paraStart);
            ln.offset = base + Math.max(0, l.getLineStart(i) - indentLen);
            ln.end = paraStart < 0 ? 0 : base + Math.max(0, l.getLineEnd(i) - indentLen);
            lines.add(ln);
        }
    }

    /**
     * Stretches a non-final line of a paragraph to the right margin by widening
     * the space after every character alike. Line breaking leaves a ragged edge wherever a punctuation mark
     * may not start a line or a narrow character (a digit, a Latin letter) sits among the wide ones.
     */
    private static void stretch(Line ln) {
        StaticLayout l = ln.layout;
        int start = l.getLineStart(ln.line), end = l.getLineVisibleEnd(ln.line);
        int from = start + (ln.line == 0 ? ln.indentLen : 0);
        if (end - from < 8) return;
        float[] adv = new float[end - start];
        l.getPaint().getTextWidths(l.getText(), start, end, adv);
        float natural = 0;
        int gaps = -1;
        for (int k = 0; k < adv.length; k++) {
            natural += adv[k];
            // a character without an advance of its own (second half of a pair, a combining mark) is not spaced
            if (start + k >= from && adv[k] > 0) gaps++;
        }
        float slack = l.getWidth() - natural;
        // a line that falls far short was broken for another reason (a long address): leave it alone
        if (gaps < 4 || slack < 0.5f || slack > l.getPaint().getTextSize() * 3) return;
        ln.gap = slack / gaps;
        ln.stretchFrom = from;
        ln.xs = new float[adv.length + 1];
        float x = 0;
        for (int k = 0; k < adv.length; k++) {
            ln.xs[k] = x;
            x += adv[k];
            if (start + k >= from && adv[k] > 0) x += ln.gap;
        }
        ln.xs[adv.length] = x - ln.gap;
    }

    int pageOfOffset(int offset) {
        int p = 0;
        for (int i = 0; i < pages.size(); i++) {
            int[] pg = pages.get(i);
            if (pg[0] < lines.size() && lines.get(pg[0]).offset <= offset) p = i;
            else break;
        }
        return p;
    }

    int pageOffset(int page) {
        if (page < 0 || page >= pages.size()) return 0;
        int first = pages.get(page)[0];
        return first < lines.size() ? lines.get(first).offset : 0;
    }

    /** Column y of the line containing the text offset. */
    float yOfOffset(int offset) {
        float y = 0;
        for (Line l : lines) {
            if (l.offset <= offset) y = l.top;
            else break;
        }
        return offset <= 0 ? 0 : y;
    }

    /** Index of the first line whose bottom is below y. */
    int lineAt(float y) {
        int lo = 0, hi = lines.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).bottom <= y) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** Index of the text line that holds the chapter offset, -1 when there is no text. */
    int lineOfOffset(int offset) {
        int found = -1;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.paraStart < 0) continue;
            if (l.offset <= offset || found < 0) found = i;
            else break;
        }
        return found;
    }

    /** Chapter offset of the character at x on the line, -1 for the heading. */
    int offsetAt(int lineIdx, float x) {
        Line l = lines.get(lineIdx);
        if (l.paraStart < 0) return -1;
        int at;
        if (l.stretched()) {
            // as the layout answers: the character boundary nearest to x
            int k = 0;
            while (k < l.xs.length - 1 && x >= (l.xs[k] + l.xs[k + 1]) / 2) k++;
            at = l.layout.getLineStart(l.line) + k;
        } else at = l.layout.getOffsetForHorizontal(l.line, x);
        int o = l.paraStart + Math.max(0, at - l.indentLen);
        return Math.max(l.offset, Math.min(o, Math.max(l.offset, l.end - 1)));
    }

    /**
     * Chapter offset of the gap between two characters that is nearest to x on the line; unlike
     * {@link #offsetAt} the gap behind the last character counts too (a selection can end there). -1 for the
     * heading.
     */
    int boundaryAt(int lineIdx, float x) {
        Line l = lines.get(lineIdx);
        if (l.paraStart < 0) return -1;
        int at;
        if (l.stretched()) {
            int k = 0;
            while (k < l.xs.length - 1 && x >= (l.xs[k] + l.xs[k + 1]) / 2) k++;
            at = l.layout.getLineStart(l.line) + k;
        } else at = l.layout.getOffsetForHorizontal(l.line, x);
        int o = l.paraStart + Math.max(0, at - l.indentLen);
        return Math.max(l.offset, Math.min(o, Math.max(l.offset, l.end)));
    }

    /** x of the chapter offset on the line; an offset at or past the line's end gives its right edge. */
    float xOf(int lineIdx, int offset) {
        Line l = lines.get(lineIdx);
        if (l.stretched()) {
            int k = offset >= l.end ? l.xs.length - 1
                    : Math.max(l.offset, offset) - l.paraStart + l.indentLen - l.layout.getLineStart(l.line);
            return l.xs[Math.max(0, Math.min(k, l.xs.length - 1))];
        }
        if (offset >= l.end) return l.layout.getLineRight(l.line);
        return l.layout.getPrimaryHorizontal(Math.max(l.offset, offset) - l.paraStart + l.indentLen);
    }

    /** Draws lines [from, to) with the column's y=0 at the canvas origin. */
    void draw(Canvas c, int from, int to, int width) {
        int i = from;
        while (i < to) {
            Line a = lines.get(i);
            if (a.stretched()) {
                drawStretched(c, a);
                i++;
                continue;
            }
            int j = i;
            while (j + 1 < to && lines.get(j + 1).layout == a.layout && !lines.get(j + 1).stretched()) j++;
            Line b = lines.get(j);
            c.save();
            c.translate(0, a.layoutTop);
            c.clipRect(0, a.layout.getLineTop(a.line), width, b.layout.getLineBottom(b.line));
            a.layout.draw(c);
            c.restore();
            i = j + 1;
        }
    }

    /**
     * One call with wider letter spacing. The engine puts half of the spacing in front of each character, so
     * the start moves back by half of what was added to keep the first character where the layout has it.
     */
    private static void drawStretched(Canvas c, Line l) {
        TextPaint p = l.layout.getPaint();
        float spacing = p.getLetterSpacing();
        int start = l.layout.getLineStart(l.line);
        p.setLetterSpacing(spacing + l.gap / p.getTextSize());
        c.drawText(l.layout.getText(), l.stretchFrom, start + l.xs.length - 1,
                l.xs[l.stretchFrom - start] - l.gap / 2, l.layoutTop + l.layout.getLineBaseline(l.line), p);
        p.setLetterSpacing(spacing);
    }

    /** Paints the background of the chapter text [a, b) on lines [from, to). */
    void mark(Canvas c, int from, int to, int a, int b, Paint p) {
        for (int i = from; i < to; i++) {
            Line l = lines.get(i);
            if (l.paraStart < 0 || l.end <= a || l.offset >= b || l.end <= l.offset) continue;
            float x1 = xOf(i, a);
            float x2 = xOf(i, b);
            if (x2 > x1) c.drawRect(x1, l.top, x2, l.bottom, p);
        }
    }

    /** Use the same positions as selection, including stretched CJK lines and paragraph indents. */
    void underline(Canvas c, int from, int to, ArticleLinks links, Paint paint, float density) {
        for (int i = from; i < to; i++) {
            Line line = lines.get(i);
            if (line.paraStart < 0 || line.end <= line.offset) continue;
            float y = line.layoutTop + line.layout.getLineBaseline(line.line) + 2 * density;
            for (int k = links.firstEndingAfter(line.offset); k < links.inline.size(); k++) {
                ArticleLinks.Link link = links.inline.get(k);
                if (link.start >= line.end) break;
                float a = xOf(i, link.start), b = xOf(i, link.end);
                c.drawRect(Math.min(a, b), y, Math.max(a, b), y + Math.max(1f, density), paint);
            }
        }
    }
}
