package com.rc.novelreader.sniff;

import com.rc.novelreader.util.Texts;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds text at the start and end of a chapter that is not the story: author notes, begging for votes, thanks
 * to donors, group and account plugs, "end of chapter" marks, and repeated site promotions.
 * Only the first and last few lines are ever looked at, and only an unbroken run from the edge is removed, so
 * a sentence in the middle of the story that mentions a vote stays. One instance per book (it remembers the
 * edge lines of the chapters it has seen).
 */
public final class FillerFilter {
    // Match a request to the reader, not a topic. Tickets, gifts, group chats and the night watch
    // all occur in fiction, especially in short closing lines.
    private static final Pattern PROMOTION = Pattern.compile(
            "^[(\\uFF08\\[\\u3010]?\\s*(?:"
                    + "(?:跪求|求|恳求|拜求|请)(?:一下|个|点|些|大家|各位|书友们?)?(?:多多)?(?:投点?|支持)?"
                    + "(?:推荐票|月票|收藏|订阅|打赏|票票|首订|追读|三连|正版阅读)(?:$|[求呀啊啦吧和、\\p{P}\\s])"
                    + "|(?:感谢|谢谢|多谢)(?:.{0,30}(?:打赏|推荐票|飘红|盟主支持)|(?:书友|读者|大家|各位).{0,24}月票)"
                    + "|(?:(?:欢迎|请)?(?:加|进)入?)?(?:书友群|读者群|粉丝群|QQ群|群号)[号码:\\uFF1A\\s]*[0-9\\uFF10-\\uFF19]{5,}"
                    + "|(?:欢迎|请|记得)(?:大家)?关注.{0,12}(?:公众号|微博)"
                    + "|新书.{0,14}(?:已发|已上传|求收藏)|(?:上架感言|请假条|第?[一二两三四五六七八九十]更(?:送到|奉上)?)[\\p{P}\\s]*$"
                    + "|(?:今天|今晚|明天|本章).{0,10}(?:加更|补更|爆更|欠更|[一二两三四五]更(?:送到|奉上|完毕))(?:$|[\\p{P}\\s])"
                    + "|(?:join (?:my|our) discord|support (?:me|us|the (?:author|translator)) on (?:patreon|ko-?fi)"
                    + "|please (?:vote|rate|review|leave a (?:review|comment))"
                    + "(?:(?: for)? (?:this|the|my) (?:book|novel|story|chapter|translation)|(?=[\\p{P}\\s]*$))"
                    + "|thanks? (?:you )?for reading)\\b)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DIALOGUE = Pattern.compile("[“”「」『』\"]");
    private static final Pattern POSTSCRIPT = Pattern.compile(
            "^[(\\uFF08\\[\\u3010]?\\s*(?:pp?s|p\\.s\\.?)\\s*[:\\uFF1A)\\uFF09\\u3011\\]]", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOTE = Pattern.compile(
            "^[(\\uFF08\\[\\u3010]?\\s*(?:作者(?:的话|有话要?说|留言|感言|按)|题外话"
                    + "|写在(?:前面|后面|最后)|本章说|章末感言|后记|author'?s? note|a/n|t/n|translator'?s? note)"
                    + "\\s*(?:[:\\uFF1A)\\uFF09\\u3011\\]]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOTE_TEXT = Pattern.compile(
            "本章|这一章|下一章|本书|主角|剧情|读者|书友|各位|作者|码字|存稿|更新|连载|月票|推荐票|订阅|打赏|"
                    + "\\b(?:chapter|readers?|patrons?|translator|translation|updates?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern BOILERPLATE = Pattern.compile(
            "(?:书屋|书城|书阁).{0,10}(?:与您|与你|为您|为你|提供|欢迎|更新|阅读)"
                    + "|小说网|阅读网|本站(?:地址|网址|域名|首发|提供)|最新网址|请收藏本站|正版阅读|https?://|www\\.|patreon|ko-?fi",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern END = Pattern.compile(
            "^[(\\uFF08\\u3010\\[]?\\s*(本章完|未完待续|待续|本卷完|end of chapter)\\s*[)\\uFF09\\u3011\\]]?[\\u3002.!\\uFF01]*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern RULE = Pattern.compile("^[-\\u2014=*_~\\u00B7.\\s]{4,}$");

    private static final class Edge {
        int lastChapter, count, learnedAt;

        void observe(int chapter) {
            if (chapter == lastChapter || learnedAt != 0) return;
            lastChapter = chapter;
            if (++count == 3) learnedAt = chapter;
        }
    }

    private final Map<String, Edge> edges = new HashMap<>();
    private final Map<Long, Integer> chapterOrder = new HashMap<>();

    private static boolean filler(String s) {
        if (s.length() > 100 || DIALOGUE.matcher(s).find()) return false;
        if (END.matcher(s).matches() || PROMOTION.matcher(s).find() || NOTE.matcher(s).find()) return true;
        // A character's letter can end in a PS too. Look for a request or a writing-related remark.
        Matcher ps = POSTSCRIPT.matcher(s);
        return ps.find() && (NOTE_TEXT.matcher(s).find() || PROMOTION.matcher(s.substring(ps.end()).trim()).find());
    }

    /** A heading alone cannot vouch for all subsequent paragraphs, e.g. a PS in a letter. */
    private static boolean noteBlock(String[] lines, int start, int end) {
        if (end - start > 4 || lines[start].length() > 100 || !NOTE.matcher(lines[start]).find()
                || DIALOGUE.matcher(lines[start]).find()) return false;
        for (int i = start + 1; i < end; i++) {
            String line = lines[i];
            if (line.length() > 100 || DIALOGUE.matcher(line).find()
                    || !line.isEmpty() && !NOTE_TEXT.matcher(line).find() && !filler(line)) return false;
        }
        return true;
    }

    private static String edgeKey(String line) {
        if (line.length() > 100 || DIALOGUE.matcher(line).find() || !BOILERPLATE.matcher(line).find()) return null;
        String b = Texts.bare(line);
        return b.length() >= 8 && b.length() <= 80 ? b : null;
    }

    private boolean repeated(int chapter, String line) {
        Edge edge = edges.get(edgeKey(line));
        return edge != null && edge.learnedAt > 0 && chapter >= edge.learnedAt;
    }

    private void learn(int chapter, String[] lines) {
        int n = lines.length;
        for (int i = 0; i < n; i++) {
            if (i >= 2 && i < n - 3) continue;
            String k = edgeKey(lines[i]);
            if (k == null) continue;
            Edge edge = edges.get(k);
            if (edge == null) edges.put(k, edge = new Edge());
            edge.observe(chapter);
        }
    }

    /** Stateless: no knowledge of other chapters. */
    public static String strip(String text) {
        return new FillerFilter().strip(0, text);
    }

    /** The chapter text without the filler at its two ends; the text itself when nothing was found. */
    public synchronized String strip(long chapterId, String text) {
        if (text == null || text.isEmpty()) return text;
        String[] lines = text.split("\n");
        int n = lines.length;
        // A refresh uses the evidence available when this chapter was first shown.
        // Loading neighbours must not retroactively remove paragraphs from it.
        Integer chapter = chapterOrder.get(chapterId);
        if (chapter == null) {
            chapter = chapterOrder.size() + 1;
            chapterOrder.put(chapterId, chapter);
            learn(chapter, lines);
        }
        if (n < 4) return text;
        int head = 0, tail = n;
        int headZone = Math.min(3, n / 4), tailZone = Math.min(6, n / 4);
        while (head < headZone && (filler(lines[head]) || repeated(chapter, lines[head])
                || head > 0 && RULE.matcher(lines[head]).matches())) head++;
        int floor = n - tailZone;
        while (tail > floor) {
            String line = lines[tail - 1];
            if (filler(line) || repeated(chapter, line) || tail < n && RULE.matcher(line).matches()) {
                tail--;
                continue;
            }
            int start = Math.max(floor, tail - 4);
            while (start < tail - 1 && !noteBlock(lines, start, tail)) start++;
            if (start == tail - 1) break;
            tail = start;
        }
        if (head == 0 && tail == n) return text;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = head; i < tail; i++) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        // a chapter that is mostly "filler" was misjudged
        if (tail - head < 3 || sb.length() * 10 < text.length() * 6) return text;
        return sb.toString();
    }
}
