package com.rc.novelreader.sniff;

import com.rc.novelreader.sniff.PageResult.ChapterContent;
import com.rc.novelreader.sniff.PageResult.ChapterRef;
import com.rc.novelreader.util.Texts;
import com.rc.novelreader.util.Urls;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Engine #2: site-independent heuristics.
 *
 * Three independent detectors run on every page:
 *  - main text block (text density, link density, paragraph structure, id/class hints)
 *  - chapter navigation (previous / next / contents links, also from inline script variables)
 *  - chapter list (the DOM container whose links look most like an ordered run of chapters)
 * Their evidence is combined into a chapter score and a detail score; the larger one above its
 * threshold decides the page type. Selectors supplied by a matching {@link SiteRule} replace the
 * corresponding detector, so rules only need to describe what the heuristics get wrong.
 */
public final class HeuristicEngine {
    private static final int CI = Pattern.CASE_INSENSITIVE;

    private static final Pattern NEXT = Pattern.compile(
            "^(?:加载|载入|阅读|继续阅读|继续|进入|点击进入|点击|翻到)?(下一?[章页頁节節篇话話回张張]|下一章节|后一[章页]|next ?(chapter|page|part|episode)?)$", CI);
    private static final Pattern PREV = Pattern.compile(
            "^(?:加载|载入|阅读|继续阅读|继续|进入|点击进入|点击|翻到)?(上一?[章页頁节節篇话話回张張]|上一章节|前一[章页]|prev(ious)? ?(chapter|page|part|episode)?)$", CI);
    private static final Pattern PAGEISH = Pattern.compile("[页頁]|page", CI);
    private static final Pattern PAGE_COUNT = Pattern.compile("(\\d{1,4})\\s*/\\s*(\\d{1,4})\\s*[页頁]?\\s*[)\\uFF09]?\\s*[页頁]?\\s*$");
    private static final Pattern TOC = Pattern.compile(
            "^(返?回?(章节|章節|全文|小说|本书)?(目录|目錄)(列表)?|章节列表|章節列表|返回书页|返回列表|返回书籍|书页"
                    + "|index|contents?|table of contents|toc|chapter list|all chapters|chapters)$", CI);
    private static final Pattern MORE_TOC = Pattern.compile(
            "^((查看|点击查看|显示|展开)?(全部|所有|完整|更多)(章节|章節)?(目录|目錄|列表)?(列表)?|(查看)?(章节|章節)?(目录|目錄)"
                    + "|(章节|章節)列表|all chapters|view all( chapters)?|table of contents|full (chapter )?list|chapter list)$", CI);
    private static final Pattern READ_BOOK = Pattern.compile("开始阅读|開始閱讀|从头阅读|從頭閱讀|阅读第一章|start reading|read first chapter", CI);
    private static final Pattern NAV_ID = Pattern.compile("^(next|pb_next|next_url|nextchapter|next_chapter|next_chap|btn-next|linknext|btn_?(load)?_?next_?(chapter)?)$", CI);
    private static final Pattern PREV_ID = Pattern.compile("^(prev|pb_prev|prev_url|prevchapter|prev_chapter|prev_chap|btn-prev|linkprev)$", CI);

    private static final Pattern POS_HINT = Pattern.compile(
            "content|chapter|article|read|txt|text|nr1|novel|post-body|entry|story|booktext|htmlcontent|acontent");
    private static final Pattern NEG_HINT = Pattern.compile(
            "comment|footer|foot|header|nav|menu|side|recommend|related|copyright|tip|notice|share|banner|intro|desc|info|list|hot|rank|reply|review|synopsis|summary|jianjie");
    /** Sub-blocks inside the text container that are never story text. */
    private static final Pattern JUNK_BLOCK = Pattern.compile(
            "(^|[\\s_\\-])(ad|ads|adv|advert|adsense|banner|gg|guanggao|tips?|notice|share|recommend|footer|nav|bottem|pager?|pagination|operate|btn|button|toolbar|tool|comments?|reward|vote|social|related|copyright|chapter-nav|read-set|setting)s?\\d*($|[\\s_\\-])");
    private static final Pattern TITLE_HINT = Pattern.compile("title|chaptername|chapter-name|bookname|headline|chapter_name|h1title");

    private static final Pattern TITLE_SPLIT = Pattern.compile(
            "\\s*[_|—–]+\\s*|\\s+-\\s+|(?<=[\\u4e00-\\u9fff\\uFF09】》\\uFF01\\uFF1F。0-9])-|-(?=[\\u4e00-\\u9fff《【])");
    /** "(某某网站)" / "[xx.com]" appended to titles. */
    private static final Pattern SITE_TAIL = Pattern.compile(
            "[\\s\u3000]*[(\\uFF08【\\[][^)\\uFF09】\\]]*(网|站|吧|阁|屋|com|net|www|org)[^)\\uFF09】\\]]*[)\\uFF09】\\]][\\s\u3000]*$", CI);
    private static final Pattern BOOK_TITLE_TAIL = Pattern.compile(
            "(小说(?=免费|最新章节|在线阅读)|最新章节|全文阅读|全文免费|无弹窗|免费阅读|在线阅读|TXT下载|txt下载|章节目录|章节列表|章节更新|[\\(\\uFF08][^()\\uFF08\\uFF09]*[)\\uFF09]$|全集$|目录$).*$");
    private static final Pattern AUTHOR_CN = Pattern.compile("作\\s*者\\s*[:\\uFF1A]\\s*([^\\s:\\uFF1A,\\uFF0C|/<>()\\uFF08\\uFF09]{1,20})");
    private static final Pattern SERIAL_HEADING = Pattern.compile("^【([^】]{1,70})】\\s*[\\(\\uFF08]?\\s*([0-9\\uFF10-\\uFF19]{1,6})\\s*[-\\uFF0D至]\\s*([0-9\\uFF10-\\uFF19]{1,6})(?![0-9\\uFF10-\\uFF19])");
    private static final Pattern READING_TITLE = Pattern.compile("(?:在线阅读|阅读)\\s*《([^》]{1,100})》");
    private static final Pattern QUOTED_SUBTITLE = Pattern.compile("《([^《》]{1,80}[\\(\uFF08][^《》]{1,30}[)\uFF09])》");
    private static final Pattern SITE_BRAND = Pattern.compile("[_|\\-\\s]([^_|\\s\\-]{2,8}(?:小说|阅读|文学))(?:网|网站)$");
    private static final Pattern AUTHOR_EN = Pattern.compile("(?i)^\\s*(?:author|written by|by)\\s*[:\\uFF1A]\\s*(.{2,40})$");
    private static final Pattern AUTHOR_ZHU = Pattern.compile("^(?:[\\[【(\\uFF08〔][\u4e00-\u9fff]{1,2}[\\]】)\\uFF09〕])?\\s*([\u4e00-\u9fff·]{2,8})\\s*[著撰]$");
    private static final Pattern NOVEL_WORDS = Pattern.compile("小说|小說|章节|章節|连载|連載|完结|完本|novel|chapter|fiction|light novel", CI);
    private static final Pattern DETAIL_WORDS = Pattern.compile("最新章节|全文阅读|章节目录|章节列表|目录|table of contents|chapters|chapter list", CI);
    private static final Pattern COVER_HINT = Pattern.compile("cover|fengmian|bookimg|book-img|fmimg|thumb|poster", CI);
    private static final Pattern INTRO_HINT = Pattern.compile("intro|desc|summary|synopsis|jianjie|book-info-detail", CI);

    private static final Pattern VAR_NEXT = Pattern.compile("(?:next_page|nextpage|next_url|nexturl|url_next|nextChapterUrl|next_chapter)\\s*[=:]\\s*[\"']([^\"']{1,300})[\"']");
    private static final Pattern VAR_PREV = Pattern.compile("(?:preview_page|prev_page|prevpage|prev_url|url_previous|url_prev|preChapterUrl|prev_chapter)\\s*[=:]\\s*[\"']([^\"']{1,300})[\"']");
    private static final Pattern VAR_INDEX = Pattern.compile("(?:index_page|url_index|index_url|bookurl|book_url)\\s*[=:]\\s*[\"']([^\"']{1,300})[\"']");

    // ------------------------------------------------------------------ entry point

    public PageResult analyze(String url, Document doc, SiteRule rule) {
        return analyze(url, doc, rule, true, null);
    }

    PageResult analyze(String url, Document doc, SiteRule rule, boolean catalogue, ProfilePreview preview) {
        PageResult r = new PageResult();
        r.url = url;
        String[] vars = scriptVars(doc, url);
        resolveNavigationHandlers(doc);
        Dom.clean(doc);
        Element body = doc.body();
        if (body == null) return r;
        Map<String, String> meta = metas(doc);
        String docTitle = Texts.trim(doc.title());
        boolean ruleUsed = false;

        Nav nav = findNav(doc, url, vars, rule);
        Content content = findContent(doc, rule);
        Toc toc = catalogue ? findToc(doc, url, rule) : null;

        boolean ogNovel = meta.containsKey("og:novel:book_name") || meta.containsKey("og:novel:author")
                || String.valueOf(meta.get("og:type")).matches("(?i).*(novel|book).*");
        boolean novelWords = ogNovel || NOVEL_WORDS.matcher(docTitle).find();
        // A list whose titles do not look like chapters is only told from a list of books (a category, a
        // ranking, "newly added" in id order) by where it leads: a book's chapters lie under the book's own
        // address or carry its id or name.
        if (toc != null && toc.weak && !ogNovel && !ownLinks(url, toc.links)) toc = null;
        if (toc != null && !toc.weak && content != null && !content.byRule && isJunkBlock(content.el)) content = null;

        // ---- chapter evidence
        int cs = 0;
        String chapterTitle = "";
        String[] titleAndBook = null;
        if (content != null) {
            titleAndBook = chapterTitle(doc, url, docTitle, rule);
            chapterTitle = titleAndBook[0];
            if (!nav.nextInChapter && nav.next != null && nav.next.equals(nav.nextPage)) {
                Matcher count = PAGE_COUNT.matcher(chapterTitle);
                if (count.find()) nav.nextInChapter = Integer.parseInt(count.group(1)) < Integer.parseInt(count.group(2));
            }
            if (!nav.nextInChapter) nav.nextInChapter = Urls.zeroBasedContinuation(url, nav.next, chapterTitle);
            serialDirectory(content, chapterTitle, url, nav);
            if (nav.next == null && !nav.nextOffsite && !nav.nextIsToc && toc != null) {
                for (int i = 0; i + 1 < toc.links.size(); i++) {
                    Link here = toc.links.get(i), following = toc.links.get(i + 1);
                    if (Urls.normalize(here.url).equals(Urls.normalize(url))
                            && Urls.sameSite(url, following.url)
                            && Texts.chapterNumber(following.a.attr("title")) == Texts.chapterNumber(chapterTitle) + 1
                            && Texts.chapterNumber(chapterTitle) >= 0) {
                        nav.next = following.url;
                        nav.hasNext = nav.hasChapterNav = true;
                        break;
                    }
                }
            }
            String text = ContentCleaner.clean(content.raw, chapterTitle, rule == null ? null : rule.purify);
            Matcher brand = SITE_BRAND.matcher(docTitle);
            if (brand.find()) {
                // A short sign-off beginning with the site's own brand, at the end of the text.
                text = text.replaceFirst("\\n" + Pattern.quote(brand.group(1))
                        + "[,\\uFF0C][^\\n。]{2,14}[!\\uFF01](?=(?:\\n[^\\n]{1,80})?$)", "");
            }
            int wl = Texts.wlen(text);
            if (wl >= 20) {
                ChapterContent c = new ChapterContent();
                c.title = chapterTitle;
                c.text = text;
                c.glyphs = content.glyphs;
                if (!c.glyphs.isEmpty()) {
                    Map<String, String> pixels = new HashMap<>();
                    for (Element img : doc.select("img[data-reader-glyph]")) {
                        String data = img.attr("data-reader-glyph"), src = imgSrc(img);
                        if (src != null && data.length() <= 128000 && data.startsWith("data:image/png;base64,"))
                            pixels.put(src, data.substring("data:image/png;base64,".length()));
                    }
                    c.glyphPixels = pixels;
                }
                c.wlen = wl;
                c.nextUrl = nav.next;
                c.prevUrl = nav.prev;
                c.nextInChapter = nav.nextInChapter;
                c.nextIsToc = nav.nextIsToc;
                c.nextHijacked = nav.next == null && nav.nextOffsite && !nav.nextIsToc;
                c.tocUrl = nav.toc;
                String detail = Urls.resolve(url, meta.get("og:novel:book_url"));
                c.detailUrl = Urls.sameSite(url, detail) ? detail : nav.detail;
                c.tocGuessed = nav.tocGuessed;
                c.errorPage = ErrorPage.looksLike(docTitle, chapterTitle, text);
                r.chapter = c;
                r.contentSelector = content.byRule ? null : Dom.stableSelector(content.el, doc);
                if (wl >= 400) cs += 40;
                else if (wl >= 120) cs += 20;
                // A chapter is where most of the page's words are. Search results, portals and
                // comment threads spread their text over many small blocks instead.
                if (!content.byRule) {
                    double share = wl / (double) Math.max(1, Texts.wlen(body.text()));
                    r.contentShare = share;
                    if (share < 0.15) cs -= 40;
                    else if (share < 0.3) cs -= 15;
                }
                if (content.byRule) {
                    cs += 40;
                    ruleUsed = true;
                }
            }
        }
        boolean tocStrong = toc != null && !toc.weak && toc.links.size() >= 10;
        if (r.chapter != null) {
            if (nav.hasChapterNav || nav.nextInChapter) cs += nav.hasNext && nav.hasPrev ? 35 : 25;
            else if (nav.hasPageNav && !tocStrong) cs += nav.hasNext && nav.hasPrev ? 20 : 10;
            if (nav.tocFromLink) cs += 10;
            if (Texts.isChapterTitle(chapterTitle)) cs += 25;
            else if (SERIAL_HEADING.matcher(chapterTitle).find() && r.contentShare > 0.55
                    && Texts.isChapterTitle(r.chapter.text.substring(0, Math.min(300, r.chapter.text.length())))) cs += 25;
            if (novelWords) cs += 5;
        }

        // ---- detail evidence
        int ds = 0;
        if (toc != null) {
            if (toc.byRule) {
                ds += 80;
                ruleUsed = true;
            } else if (toc.weak) {
                int n = toc.links.size();
                ds += (n >= 50 ? 50 : n >= 20 ? 35 : 20) + (novelWords ? 20 : 0);
            }
            else ds += toc.links.size() >= 10 ? 55 : 40;
        }
        if (ogNovel) ds += 30;
        String author = author(doc, body, meta, rule, preview);
        if (catalogue) r.moreTocUrl = moreToc(doc, url, toc, meta);
        fillBook(r, doc, body, meta, docTitle, author, rule, preview);
        // Profiles can put the entire catalogue behind a link. Require book metadata as well:
        // navigation to a contents page alone is common on chapter pages.
        boolean profile = toc == null && !nav.hasChapterNav && !Texts.empty(r.book.title)
                && !Texts.isChapterTitle(r.book.title) && !author.isEmpty() && !r.book.intro.isEmpty()
                && (meta.containsKey("og:novel:book_name") || (r.moreTocUrl != null && body.selectFirst("h1") != null));
        if (profile) ds = Math.max(ds, 50);
        if (!author.isEmpty()) ds += 10;
        if (DETAIL_WORDS.matcher(docTitle).find()) ds += 10;
        if (r.chapter != null && cs >= 60 && nav.hasChapterNav && r.chapter.wlen >= 400) ds -= 30;

        r.chapterScore = cs;
        r.detailScore = ds;

        boolean chapterOk = r.chapter != null && cs >= 60 && !r.chapter.errorPage
                && (r.chapter.wlen >= 120 || (content.byRule && nav.hasChapterNav));
        boolean detailOk = ds >= 50 && (toc != null || profile || (ogNovel && meta.containsKey("og:novel:book_name")));
        if (!catalogue) {
            String entry = chapterOk ? null : readingEntry(doc, url, preview);
            if (!chapterOk && entry == null && meta.containsKey("og:novel:book_name")) {
                String declared = Urls.resolve(url, meta.get("og:novel:read_url"));
                if (Urls.sameSite(url, declared) && !Urls.normalize(url).equals(Urls.normalize(declared))) {
                    for (Element a : doc.select("a[href]")) {
                        if (declared.equals(abs(a, url)) && Texts.isChapterTitle(a.text())) {
                            entry = declared;
                            if (preview != null) preview.start.record(a, a.text());
                            break;
                        }
                    }
                }
            }
            detailOk = entry != null;
            if (detailOk) {
                r.bookEntryUrls.add(entry);
                collectProfileChapters(doc, url, rule, entry, ogNovel, r);
            }
            r.detailScore = detailOk ? 70 : 0;
        }
        if (chapterOk && detailOk) {
            if (cs > ds || (cs == ds && r.chapter.wlen >= 1000)) detailOk = false;
            else chapterOk = false;
        }

        // ---- fill results (both parts are filled whenever found, the verdict is r.type)
        if (toc != null) {
            for (Link l : toc.links) r.toc.add(new ChapterRef(l.text, l.url));
            r.tocPreview = latestSection(toc.links.get(0).a) && latestSection(toc.links.get(toc.links.size() - 1).a);
            r.tocSelector = toc.selector;
            r.tocPages = tocPages(doc, url, r);
            r.tocNextUrl = nav.rawNext;
            r.tocPrevUrl = nav.rawPrevPage;
        }
        if (catalogue && detailOk && toc == null) {
            for (String key : new String[]{"og:novel:latest_chapter_url", "og:novel:first_chapter_url"}) {
                String entry = Urls.resolve(url, meta.get(key));
                if (Urls.sameSite(url, entry)) r.bookEntryUrls.add(entry);
            }
            // Only an unambiguous reading button can identify a book; recommendation panels
            // often contain reading links for many different books.
            String entry = readingEntry(doc, url, null);
            if (entry != null) r.bookEntryUrls.add(entry);
        }
        if (r.chapter != null) {
            String book = titleAndBook[1];
            if (!Texts.empty(nav.tocText) && !Texts.isChapterTitle(nav.tocText)
                    && !nav.tocText.equals(chapterTitle) && (docTitle.contains(nav.tocText)
                    || Texts.empty(book) || book.matches("免费(?:小说)?"))) book = nav.tocText;
            Matcher serial = SERIAL_HEADING.matcher(chapterTitle);
            if (serial.find()) book = serial.group(1);
            Matcher reading = READING_TITLE.matcher(docTitle);
            if (reading.find()) book = reading.group(1);
            if (Texts.empty(book) && docTitle.matches(".{1,80}\\s+\\S{2,12}(小说|书城|阅读网)"))
                book = docTitle.substring(0, docTitle.lastIndexOf(' '));
            for (Element label : doc.select("dt")) {
                Element value = label.nextElementSibling();
                if (value != null && "dd".equals(value.normalName()) && navText(label.text()).matches("书名|書名|book title")
                        && !value.text().isEmpty() && value.text().length() <= 100) {
                    book = value.text();
                    break;
                }
            }
            if (meta.containsKey("og:novel:book_name")) book = meta.get("og:novel:book_name");
            if (rule != null && rule.bookTitleInChapter != null) book = Texts.or(Dom.value(doc, rule.bookTitleInChapter), book);
            r.chapter.bookTitle = cleanBookTitle(Texts.or(book, ""));
            // A book name printed in both the title and the description can include a parenthetical subtitle.
            String description = meta.get("description");
            if (description != null && !meta.containsKey("og:novel:book_name")
                    && (rule == null || rule.bookTitleInChapter == null)) {
                r.chapter.bookTitle = withPrintedSubtitle(r.chapter.bookTitle, docTitle, description);
                String heading = ContentCleaner.stripPageMark(chapterTitle);
                if (!heading.isEmpty() && docTitle.startsWith(heading + "(")) {
                    int end = docTitle.indexOf(')', heading.length() + 1);
                    if (end > heading.length() + 1) {
                        String candidate = docTitle.substring(heading.length() + 1, end);
                        if (description.startsWith(candidate + "最新章节")) r.chapter.bookTitle = cleanBookTitle(candidate);
                    }
                }
            }
        }
        if (chapterOk) r.type = PageResult.Type.CHAPTER;
        else if (detailOk) r.type = PageResult.Type.DETAIL;
        if (ruleUsed || nav.byRule) r.engine = "rule:" + rule.name;
        return r;
    }

    // ------------------------------------------------------------------ metadata

    /** A collected serial post can start with links to later installments and then contain several
     * complete chapters itself. Match the next range against the prose, even in a newest-first index. */
    private static void serialDirectory(Content content, String title, String url, Nav nav) {
        Matcher heading = SERIAL_HEADING.matcher(title);
        if (!heading.find()) return;
        int first = Integer.parseInt(heading.group(2)), limit = Integer.parseInt(heading.group(3));
        Map<Integer, String> installments = new HashMap<>();
        int after = -1;
        for (Element link : content.el.select("a[href]")) {
            String label = link.text();
            Matcher range = SERIAL_HEADING.matcher(label);
            if (!range.find() || !range.group(1).equals(heading.group(1))) continue;
            String target = abs(link, url);
            int start = Integer.parseInt(range.group(2)), end = Integer.parseInt(range.group(3));
            if (target == null || !Urls.sameSite(target, url) || Urls.normalize(target).equals(Urls.normalize(url))
                    || start <= first || end < start || end > limit) continue;
            int at = content.raw.indexOf(label);
            if (at < 0 || at > 2000) continue;
            if (installments.containsKey(start) && !target.equals(installments.get(start))) return;
            installments.put(start, target);
            after = Math.max(after, at + label.length());
        }
        if (installments.size() < 2) return;
        String prefix = content.raw.substring(0, after);
        // A directory after the story must never truncate the chapter.
        if (Texts.chapterTitleStart(prefix) >= 0 || prefix.matches("(?s).*[。！？].*")) return;
        String story = content.raw.substring(after).replaceFirst("^[\\s\\u0001]*[A-Za-z]{1,8}>", "");
        int last = first - 1;
        for (String line : story.split("\\n")) {
            String text = Texts.trim(line);
            if (text.length() > 70 || Texts.chapterTitleStart(text) != 0) continue;
            int ordinal = Texts.chapterNumber(text);
            if (ordinal == last + 1) last = ordinal;
        }
        if (last < first || !installments.containsKey(last + 1)) return;
        content.raw = story;
        if (nav.next == null && !nav.nextOffsite && !nav.nextIsToc) {
            nav.next = installments.get(last + 1);
            nav.hasNext = nav.hasChapterNav = true;
        }
    }

    private static Map<String, String> metas(Document doc) {
        Map<String, String> m = new HashMap<>();
        for (Element e : doc.select("meta[content]")) {
            String k = e.hasAttr("property") ? e.attr("property") : e.attr("name");
            String v = e.attr("content").trim();
            if (!k.isEmpty() && !v.isEmpty() && !m.containsKey(k.toLowerCase())) m.put(k.toLowerCase(), v);
        }
        return m;
    }

    /** next / prev / index URLs that many templates keep in inline script variables. */
    private static String[] scriptVars(Document doc, String url) {
        String[] out = new String[6];
        Element heading = doc.selectFirst("h1");
        String pageHeading = heading == null ? "" : heading.text();
        boolean paginated = pageHeading.contains("页") || pageHeading.contains("頁");
        for (Element s : doc.select("script:not([src])")) {
            String d = s.data();
            if (d.isEmpty()) continue;
            if (out[3] == null && d.contains("BreadcrumbList") && d.length() < 200000) ldBreadcrumb(d, url, out);
            if (d.length() > 60000) continue;
            if (out[0] == null) out[0] = find(VAR_NEXT, d);
            if (out[1] == null) out[1] = find(VAR_PREV, d);
            if (out[2] == null) out[2] = find(VAR_INDEX, d);
            if (paginated && d.indexOf('_') >= 0) {
                Matcher literal = URL_LITERAL.matcher(d);
                while (literal.find()) {
                    String value = literal.group(3);
                    if (!value.contains("_") || !value.startsWith("/")) continue;
                    String candidate = Urls.resolve(url, value);
                    if (Urls.zeroBasedContinuation(url, candidate, pageHeading))
                        out[5] = out[5] == null || out[5].equals(candidate) ? candidate : "";
                }
            }
        }
        return out;
    }

    private static final Pattern LD_ITEM = Pattern.compile(
            "\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*,\\s*\"item\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\""
                    + "|\"item\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*,\\s*\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** schema.org BreadcrumbList: the entry above the current page is the book. Fills out[3]=url, out[4]=name. */
    private static void ldBreadcrumb(String json, String url, String[] out) {
        List<String[]> items = new ArrayList<>();
        Matcher m = LD_ITEM.matcher(json);
        while (m.find()) {
            String name = m.group(1) != null ? m.group(1) : m.group(4);
            String item = m.group(2) != null ? m.group(2) : m.group(3);
            String abs = Urls.resolve(url, unescapeJson(item));
            if (abs != null) items.add(new String[]{abs, unescapeJson(name)});
        }
        String self = Urls.normalize(url);
        for (int i = items.size() - 1; i >= 1; i--) {
            if (Urls.normalize(items.get(i)[0]).equals(self)) continue;
            out[3] = items.get(i)[0];
            out[4] = items.get(i)[1];
            return;
        }
    }

    private static String unescapeJson(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                sb.append(c);
                continue;
            }
            char n = s.charAt(++i);
            if (n == 'u' && i + 4 < s.length()) {
                try {
                    sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                    i += 4;
                } catch (NumberFormatException e) {
                    sb.append(n);
                }
            } else if (n == 'n' || n == 't' || n == 'r') sb.append(' ');
            else sb.append(n);
        }
        return sb.toString();
    }

    private static final Pattern CRUMB = Pattern.compile("crumb|bread|con_top|(^|[\\s_\\-])(path|location|position|weizhi|srcbox)($|[\\s_\\-])");
    private static final Pattern HOME = Pattern.compile("^(首页|首頁|主页|网站首页|home|index|homepage)$", CI);

    /** Visible breadcrumb trail: its last link (other than "home" and the page itself) is the book. */
    private static String[] htmlBreadcrumb(Document doc, String url) {
        String self = Urls.normalize(url);
        for (Element e : doc.select("div,nav,p,ol,ul,span,section,header")) {
            if (!CRUMB.matcher(Dom.idClass(e)).find()) continue;
            if (e.text().length() > 200) continue;
            List<Element> links = e.select("[href]");
            for (int i = links.size() - 1; i >= 0; i--) {
                Element a = links.get(i);
                String href = abs(a, url);
                String t = Texts.trim(a.text());
                if (href == null || t.isEmpty() || t.length() > 40) continue;
                if (Urls.normalize(href).equals(self) || HOME.matcher(navText(t)).matches()) continue;
                if (NEXT.matcher(navText(t)).matches() || PREV.matcher(navText(t)).matches()) continue;
                return new String[]{href, TOC.matcher(navText(t)).matches() ? null : t};
            }
        }
        return null;
    }

    private static String find(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private void fillBook(PageResult r, Document doc, Element body, Map<String, String> meta,
                          String docTitle, String author, SiteRule rule, ProfilePreview preview) {
        PageResult.BookInfo b = r.book;
        String title = rule != null ? Dom.value(doc, rule.bookTitle) : null;
        if (preview != null && title != null) preview.title.record(rule.bookTitle, title);
        if (title == null) title = metadata(meta, "og:novel:book_name", preview == null ? null : preview.title);
        if (title == null) title = metadata(meta, "og:title", preview == null ? null : preview.title);
        if (title == null) {
            Element h1 = body.selectFirst("h1");
            if (h1 != null && h1.text().length() <= 40 && !h1.text().trim().isEmpty()) {
                title = h1.text();
                if (preview != null) preview.title.record(h1, title);
            }
        }
        if (title == null) {
            String[] seg = TITLE_SPLIT.split(docTitle);
            title = seg.length > 0 ? seg[0] : docTitle;
            if (preview != null && !docTitle.isEmpty()) preview.title.record("title", docTitle);
        }
        b.title = cleanBookTitle(title);
        if (rule == null || rule.bookTitle == null)
            b.title = withPrintedSubtitle(b.title, docTitle, meta.get("description"));
        b.author = author;

        String cover = rule != null ? Dom.value(doc, rule.cover) : null;
        if (preview != null && cover != null) preview.cover.record(rule.cover, cover);
        if (cover == null) cover = Urls.resolve(r.url, metadata(meta, "og:image", preview == null ? null : preview.cover));
        if (cover == null) {
            for (Element img : body.select("img")) {
                String src = imgSrc(img);
                if (src == null) continue;
                String hint = src + " " + Dom.idClass(img) + " " + (img.parent() == null ? "" : Dom.idClass(img.parent()));
                boolean altIsTitle = !b.title.isEmpty() && img.attr("alt").contains(b.title);
                if (COVER_HINT.matcher(hint).find() || altIsTitle) {
                    cover = src;
                    if (preview != null) preview.cover.record(img, src);
                    break;
                }
            }
        }
        b.cover = Texts.or(cover, "");

        String intro = rule != null ? Dom.value(doc, rule.intro) : null;
        if (preview != null && intro != null) preview.description.record(rule.intro, intro);
        if (intro == null) intro = metadata(meta, "og:description", preview == null ? null : preview.description);
        if (intro == null) {
            for (Element e : body.select("div,p,dd,section")) {
                if (INTRO_HINT.matcher(Dom.idClass(e)).find() && Texts.wlen(e.text()) >= 30) {
                    intro = e.text();
                    if (preview != null) preview.description.record(e, intro);
                    break;
                }
            }
        }
        if (intro == null) intro = metadata(meta, "description", preview == null ? null : preview.description);
        b.intro = intro == null ? "" : Texts.trim(intro);
    }

    private static String metadata(Map<String, String> meta, String key, ProfilePreview.Field field) {
        String value = meta.get(key);
        if (field != null && value != null) field.record(key, value);
        return value;
    }

    private static String imgSrc(Element img) {
        for (String a : new String[]{"data-original", "data-src", "data-lazy-src", "src"}) {
            if (img.hasAttr(a)) {
                String u = Urls.resolve(img.baseUri(), img.attr(a));
                if (u != null) return u;
            }
        }
        return null;
    }

    private static String author(Document doc, Element body, Map<String, String> meta, SiteRule rule, ProfilePreview preview) {
        String a = rule != null ? Dom.value(doc, rule.author) : null;
        if (preview != null && a != null) preview.author.record(rule.author, a);
        if (a == null) a = metadata(meta, "og:novel:author", preview == null ? null : preview.author);
        if (a == null) a = metadata(meta, "book:author", preview == null ? null : preview.author);
        if (a == null) {
            String text = body.text();
            if (text.length() > 20000) text = text.substring(0, 20000);
            Matcher m = AUTHOR_CN.matcher(text);
            if (m.find()) {
                a = m.group(1);
                if (preview != null) preview.author.record("body", m.group());
            } else {
                int seen = 0;
                for (Element e : body.select("span,p,div,li,td,dd,h2,h3,h4,h5,font,b,strong,em,small")) {
                    if (++seen > 4000) break;
                    if (e.childrenSize() > 3) continue;
                    String t = e.text();
                    if (t.length() > 60) continue;
                    m = AUTHOR_EN.matcher(t);
                    if (!m.find()) m = AUTHOR_ZHU.matcher(t);
                    else m.reset();
                    if (m.find()) {
                        a = m.group(1);
                        if (preview != null) preview.author.record(e, t);
                        break;
                    }
                }
            }
        }
        if (a == null) return "";
        a = Texts.trim(a).replaceFirst("^作\\s*者\\s*[:\\uFF1A]\\s*", "");
        return a.length() > 40 ? "" : a;
    }

    static String cleanBookTitle(String t) {
        t = SITE_TAIL.matcher(Texts.trim(t)).replaceFirst("");
        t = Texts.trim(t).replace("《", "").replace("》", "");
        String cut = BOOK_TITLE_TAIL.matcher(t).replaceFirst("");
        if (Texts.trim(cut).length() >= 1) t = cut;
        return Texts.trim(t.replaceAll("[\\s\\-_|:\\uFF1A,\\uFF0C]+$", ""));
    }

    private static String withPrintedSubtitle(String book, String docTitle, String description) {
        if (description == null || !description.contains("《")) return book;
        Matcher quoted = QUOTED_SUBTITLE.matcher(description);
        if (quoted.find() && docTitle.contains(quoted.group(1)) && cleanBookTitle(quoted.group(1)).equals(book))
            return quoted.group(1);
        return book;
    }

    // ------------------------------------------------------------------ navigation

    private static final class Nav {
        String next, prev, toc, tocText, detail;
        /** First "next"-type link regardless of meaning; on a list page this is the list's next page. */
        String rawNext, rawPrevPage, nextPage;
        boolean nextInChapter, hasNext, hasPrev, hasChapterNav, hasPageNav, tocFromLink, tocGuessed, byRule;
        /** A next control exists but points at another site (ad hijack): the real link is unknown. */
        boolean nextOffsite, nextIsToc;
    }

    /** Normalised link label: letters and digits only, lower-case, CJK without spaces. */
    static String navText(String t) {
        StringBuilder sb = new StringBuilder();
        boolean cjk = false;
        for (int i = 0; i < t.length() && sb.length() < 60; i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
                if (Texts.isCjk(c)) cjk = true;
            } else if (Texts.isSpace(c)) sb.append(' ');
        }
        String s = sb.toString().trim().replaceAll("\\s+", " ");
        return cjk ? s.replace(" ", "") : s;
    }

    /** Where scripted links keep their address when the href itself is a "javascript:" stub. */
    private static final String[] LINK_ATTRS = {"href", "data-href", "data-url", "data-link", "data-target-url"};
    private static final Pattern ONCLICK_URL = Pattern.compile(
            "(?:location(?:\\.href)?\\s*=|location\\.(?:assign|replace)\\(|window\\.open\\()\\s*['\"]([^'\"]+)['\"]");

    private static final String IDENT = "[A-Za-z_$][\\w$]{0,63}";
    private static final Pattern HANDLER_CALL = Pattern.compile("(" + IDENT + ")\\(\\s*\\)\\s*;?");
    private static final Pattern NAV_FUNCTION = Pattern.compile("\\bfunction\\s+(" + IDENT + ")\\s*\\(\\s*\\)\\s*\\{\\s*"
            + "(?:window\\.)?location(?:\\.href)?\\s*=\\s*(" + IDENT + ")\\s*;?\\s*\\}");
    private static final Pattern URL_LITERAL = Pattern.compile("\\b(?:var|let|const)\\s+(" + IDENT
            + ")\\s*=\\s*(['\"])([^'\"\\\\\\s]{1,512})\\2\\s*[;,]");

    /** Read a labelled control's single location assignment without running page code. */
    private static void resolveNavigationHandlers(Document doc) {
        Map<Element, String> controls = new HashMap<>();
        for (Element el : doc.select("[onclick]:not([data-href])")) {
            Matcher call = HANDLER_CALL.matcher(el.attr("onclick").trim());
            if (!call.matches()) continue;
            String label = navText(el.text());
            if (NEXT.matcher(label).matches() || PREV.matcher(label).matches())
                controls.put(el, call.group(1));
        }
        if (controls.isEmpty()) return;
        Map<String, String> bindings = new HashMap<>(), literals = new HashMap<>();
        for (Element script : doc.select("script:not([src])")) {
            String code = script.data();
            if (code.length() > 64000) continue;
            Matcher functions = NAV_FUNCTION.matcher(code);
            while (functions.find()) putUnique(bindings, functions.group(1), functions.group(2));
            Matcher urls = URL_LITERAL.matcher(code);
            while (urls.find()) putUnique(literals, urls.group(1), urls.group(3));
        }
        for (Map.Entry<Element, String> control : controls.entrySet()) {
            String value = literals.get(bindings.get(control.getValue()));
            if (!Texts.empty(value)) control.getKey().attr("data-href", value);
        }
    }

    private static void putUnique(Map<String, String> values, String key, String value) {
        String previous = values.get(key);
        values.put(key, previous == null || previous.equals(value) ? value : "");
    }

    private static final String RECOMMENDATIONS =
            "aside,footer,[class*=recommend],[id*=recommend],[class*=related],[class*=sidebar]";

    private void collectProfileChapters(Document doc, String url, SiteRule rule, String entry, boolean ogNovel, PageResult r) {
        // Keep the browser verdict and the reader's linked mode independent of catalogue detection.
        doc.select(RECOMMENDATIONS).remove();
        Toc list = findToc(doc, url, rule);
        Set<String> urls = new LinkedHashSet<>();
        if (list != null && (!list.weak || ogNovel || ownLinks(url, list.links))) {
            for (Link link : list.links)
                if (Urls.sameSite(url, link.url) && !link.url.equals(url)) urls.add(link.url);
        }
        // Short previews and extra volumes can fall outside the dominant URL pattern.
        for (Element a : doc.select("a,[data-url],[data-href],[data-link],button[onclick]")) {
            String title = Texts.trim(Texts.or(a.text(), a.attr("title")));
            if (title.length() > 120 || !Texts.isChapterTitle(title)) continue;
            String href = abs(a, url);
            if (Urls.sameSite(url, href) && !href.equals(url)) urls.add(href);
        }
        if (!urls.contains(entry)) r.profileChapters.add(entry);
        r.profileChapters.addAll(urls);
    }

    private static String readingEntry(Document doc, String url, ProfilePreview preview) {
        String result = null;
        Element button = null;
        String text = null;
        for (Element a : doc.select("a,button,input[type=button],[data-href],[data-url],[onclick]")) {
            String label = Texts.or(a.text(), Texts.or(a.attr("aria-label"), a.attr("value")));
            if (!READ_BOOK.matcher(navText(label)).matches()
                    || a.closest(RECOMMENDATIONS) != null) continue;
            String entry = abs(a, url);
            if (!Urls.sameSite(url, entry) || Urls.normalize(url).equals(Urls.normalize(entry))) continue;
            if (result != null && !result.equals(entry)) return null;
            result = entry;
            button = a;
            text = label;
        }
        if (preview != null && button != null) preview.start.record(button, text);
        return result;
    }

    private static String abs(Element a, String pageUrl) {
        String base = a.baseUri();
        if (Texts.empty(base)) base = pageUrl;
        for (String attr : LINK_ATTRS) {
            String u = Urls.resolve(base, a.attr(attr));
            if (u != null) return u;
        }
        String click = a.attr("onclick");
        if (!click.isEmpty()) {
            Matcher m = ONCLICK_URL.matcher(click);
            if (m.find()) return Urls.resolve(base, m.group(1));
        }
        return null;
    }

    private Nav findNav(Document doc, String url, String[] vars, SiteRule rule) {
        Nav n = new Nav();
        String curKey = Urls.normalize(url);
        String nextChapter = null, nextPage = null, prevChapter = null, prevPage = null;

        for (Element a : doc.select("a, [href], [data-href], [data-url], button[onclick]")) {
            String label = a.text();
            if (Texts.trim(label).isEmpty()) label = Texts.or(a.attr("aria-label"), a.attr("title"));
            String t = navText(label);
            if (t.matches("[0-9]{1,3}") && a.parent() != null
                    && Dom.idClass(a.parent()).contains("page")) {
                String numbered = abs(a, url);
                if (numbered != null && Urls.sameChapter(url, numbered)
                        && Integer.toString(Urls.pageNo(numbered)).equals(t)) nextPage = numbered;
            }
            if (t.length() > 24) continue;
            String rel = a.attr("rel");
            boolean isNext = NEXT.matcher(t).matches() || "next".equalsIgnoreCase(rel) || NAV_ID.matcher(a.id()).matches();
            boolean isPrev = !isNext && (PREV.matcher(t).matches() || "prev".equalsIgnoreCase(rel) || PREV_ID.matcher(a.id()).matches());
            boolean isToc = !isNext && !isPrev && TOC.matcher(t).matches();
            if (!isNext && !isPrev && !isToc) continue;
            String href = abs(a, url);
            if (href != null && Urls.normalize(href).equals(curKey)) href = null;
            boolean pageish = PAGEISH.matcher(t).find();
            // chapters never continue on another site: such a target is an ad swapped into the link
            if (href != null && !isToc && !Urls.sameSite(href, url)) {
                if (isNext) n.nextOffsite = true;
                href = null;
            }
            if (isNext) {
                n.hasNext = true;
                if (pageish) n.hasPageNav = true;
                else n.hasChapterNav = true;
                if (href != null) {
                    if (n.rawNext == null) n.rawNext = href;
                    if (pageish && nextPage == null) nextPage = href;
                    if (!pageish && nextChapter == null) nextChapter = href;
                }
            } else if (isPrev) {
                n.hasPrev = true;
                if (pageish) n.hasPageNav = true;
                else n.hasChapterNav = true;
                if (href != null) {
                    if (pageish && prevPage == null) n.rawPrevPage = prevPage = href;
                    if (!pageish && prevChapter == null) prevChapter = href;
                }
            } else if (href != null && n.toc == null && !Urls.path(href).replace("/", "").isEmpty()) {
                n.toc = href;
                n.tocFromLink = true;
            }
        }

        n.nextPage = nextPage;
        boolean split = nextPage != null && (Urls.sameChapter(url, nextPage)
                || nextChapter != null && !nextPage.equals(nextChapter));
        if (split) n.next = nextPage;
        else n.next = nextChapter != null ? nextChapter : nextPage;
        n.prev = prevChapter != null ? prevChapter : prevPage;

        if (rule != null) {
            String v = link(doc, rule.next, url);
            if (v != null && (SiteRule.USER.equals(rule.source) || !split)) {
                n.next = v;
                n.hasNext = n.hasChapterNav = n.byRule = true;
            }
            v = link(doc, rule.prev, url);
            if (v != null) {
                n.prev = v;
                n.hasPrev = n.hasChapterNav = n.byRule = true;
            }
            v = link(doc, rule.tocLink, url);
            if (v != null) {
                n.toc = v;
                n.tocFromLink = n.byRule = true;
            }
        }
        if (n.next == null && vars[0] != null) {
            n.next = Urls.resolve(url, vars[0]);
            if (n.next != null && !Urls.sameSite(n.next, url)) {
                n.next = null;
                n.nextOffsite = true;
            }
            if (n.next != null) n.hasNext = n.hasChapterNav = true;
        }
        if (n.prev == null && vars[1] != null) n.prev = Urls.resolve(url, vars[1]);
        if (n.toc == null && vars[2] != null) n.toc = Urls.resolve(url, vars[2]);
        String[] crumb = htmlBreadcrumb(doc, url);
        if (crumb == null && vars[3] != null) crumb = new String[]{vars[3], vars[4]};
        if (crumb != null && Urls.sameSite(url, crumb[0])) {
            if (n.toc == null) n.toc = crumb[0];
            n.tocText = crumb[1];
            if (!Texts.empty(crumb[1]) && !Texts.isChapterTitle(crumb[1])) n.detail = crumb[0];
        }
        if (n.toc == null) {
            n.toc = guessTocUrl(url);
            n.tocGuessed = n.toc != null;
        }
        if (n.next == null && n.hasNext && !n.nextOffsite) n.next = numberedChapterTarget(doc, url);
        if (n.next == null && n.hasNext && !n.nextOffsite && !Texts.empty(vars[5])) n.next = vars[5];

        String tocKey = n.toc == null ? "" : Urls.normalize(n.toc);
        if (n.toc != null && n.tocText == null) {
            // a link to the contents page labelled with something other than "contents" carries the book title
            for (Element a : doc.select("[href]")) {
                String href = abs(a, url);
                if (href == null || !Urls.normalize(href).equals(tocKey)) continue;
                String t = Texts.trim(a.text());
                String label = navText(t);
                if (t.isEmpty() || t.length() > 60 || TOC.matcher(label).matches()
                        || HOME.matcher(label).matches() || PREV.matcher(label).matches() || NEXT.matcher(label).matches()) continue;
                n.tocText = t;
                break;
            }
        }
        if (n.next != null && !Urls.sameSite(n.next, url)) {
            n.nextOffsite = true;
            n.next = null;
        }
        if (n.next != null) {
            String k = Urls.normalize(n.next);
            n.nextIsToc = k.equals(tocKey);
            if (k.equals(curKey) || n.nextIsToc) n.next = null;
        }
        if (n.prev != null) {
            String k = Urls.normalize(n.prev);
            if (k.equals(curKey) || k.equals(tocKey)) n.prev = null;
        }
        n.nextInChapter = n.next != null && Urls.sameChapter(url, n.next);
        if (n.next != null && n.next.equals(nextPage) && Urls.sameSite(url, n.next)) {
            if (split) n.nextInChapter = true;
            String path = Urls.path(url), nextPath = Urls.path(n.next);
            // /books/891.html -> /books/891/2.html: a numbered page under the chapter's own stem.
            int dot = path.lastIndexOf('.');
            if (dot > path.lastIndexOf('/') && nextPath.equals(path.substring(0, dot) + "/2" + path.substring(dot)))
                n.nextInChapter = true;
            // /891.html is the book's page, /891_1.html is its first chapter. Here the suffix numbers chapters.
            if (n.nextInChapter && prevPage != null && Urls.sameSite(url, prevPage)
                    && path.matches(".*_1\\.\\w+") && Urls.path(prevPage).equals(path.replaceFirst("_1(?=\\.)", "")))
                n.nextInChapter = false;
        }
        return n;
    }

    /** Reader with a numeric /book/chapter route and a scripted next button. The container
     * must identify both this book and this chapter before its next ID can be used. */
    private static String numberedChapterTarget(Document doc, String url) {
        String path = Urls.path(url);
        Matcher route = Pattern.compile("/(\\d+)/(\\d+)$").matcher(path);
        if (!route.find()) return null;
        for (Element e : doc.select("[data-next-chapter-id],[data-next-id],[data-npid]")) {
            String book = Texts.or(e.attr("data-book-id"), e.attr("data-bid"));
            if (!book.equals(route.group(1))) continue;
            String current = Texts.or(e.attr("data-chapter-id"), e.attr("data-pid"));
            String ordinal = Texts.or(e.attr("data-chapter-number"), e.attr("data-pidnumber"));
            String query = Urls.query(url);
            boolean byOrdinal = query.matches("(?i)isnum=(1|true)") && route.group(2).equals(ordinal);
            if (!current.matches("\\d+") || !(byOrdinal || (query.isEmpty() && route.group(2).equals(current)))) continue;
            String next = Texts.or(e.attr("data-next-chapter-id"), Texts.or(e.attr("data-next-id"), e.attr("data-npid")));
            if (next.matches("[1-9]\\d{0,19}") && !next.equals(current)) return Urls.resolve(url, next);
        }
        return null;
    }

    private static String link(Document doc, String selector, String url) {
        if (selector == null) return null;
        Element e = Dom.first(doc, selector);
        if (e == null) return null;
        if (selector.contains("@")) return Urls.resolve(url, Dom.value(doc, selector));
        return abs(e, url);
    }

    /** /book/123/456.html -> /book/123/ ; /456.html -> / (one-book sites). Callers must verify the guess. */
    private static String guessTocUrl(String url) {
        String p = Urls.path(url);
        int i = p.lastIndexOf('/');
        if (i < 0) return null;
        if (i == p.length() - 1 && i > 0) { // directory-style chapter URL: /book/123/456/
            p = p.substring(0, i);
            i = p.lastIndexOf('/');
            if (i < 0) return null;
        }
        String last = p.substring(i + 1);
        if (!last.matches(".*\\d.*")) return null;
        try {
            java.net.URL u = new java.net.URL(url);
            return u.getProtocol() + "://" + u.getAuthority() + p.substring(0, i + 1);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ main text block

    private static final class Content {
        Element el;
        String raw;
        List<String> glyphs = new ArrayList<>();
        boolean byRule;
    }

    private static final Set<String> CANDIDATE = new HashSet<>(java.util.Arrays.asList(
            "div", "article", "section", "td", "main", "p", "span", "body", "dd", "pre", "font", "blockquote"));

    private Content findContent(Document doc, SiteRule rule) {
        Element body = doc.body();
        Content c = new Content();
        if (rule != null && rule.content != null) {
            Element e = Dom.first(doc, rule.content);
            if (e != null) {
                c.el = e;
                c.byRule = true;
            }
        }
        if (c.el == null) {
            double best = 0;
            for (Element e : body.getAllElements()) {
                if (!CANDIDATE.contains(e.normalName())) continue;
                int[] s = stat(e);
                int len = s[0], linkLen = s[1], breaks = s[2];
                if (len < 30) continue;
                double ld = linkLen / (double) (len + linkLen);
                double score = len * (1 - ld) * (1 - ld);
                if (breaks >= 3) score *= 1.3;
                String ic = Dom.idClass(e);
                if (POS_HINT.matcher(ic).find()) score *= 1.6;
                if (NEG_HINT.matcher(ic).find()) score *= 0.35;
                if (score > best) {
                    best = score;
                    c.el = e;
                }
            }
        }
        if (c.el == null) return null;
        if (c.el.closest("[data-reader-pending]") != null || c.el.selectFirst("[data-reader-pending]") != null) return null;
        if (!c.byRule && c.el.hasAttr("data-id")) {
            Element group = c.el.parent();
            if (group != null && POS_HINT.matcher(Dom.idClass(group)).find() && orderParagraphGroups(group)) c.el = group;
        } else if (!c.byRule && c.el.childrenSize() >= 3 && c.el.child(0).hasAttr("data-id")) {
            orderParagraphGroups(c.el);
        }
        int structural = c.el.select("br,p").size();
        StringBuilder sb = new StringBuilder();
        Element bar = null;
        for (Node n : c.el.childNodes()) {
            if (n instanceof TextNode && !((TextNode) n).isBlank()) break;
            if (!(n instanceof Element)) continue;
            Element child = (Element) n;
            if ("p".equals(child.normalName())) break;
            if (!"h1".equals(child.normalName()) && !"h2".equals(child.normalName())) continue;
            Element following = child.nextElementSibling();
            if (isChapterBar(following)) bar = following;
            break;
        }
        if (bar == null) {
            walk(c.el, sb, structural < 3, true, c.glyphs);
        } else {
            // Some readers print the heading, controls and bare prose in the same container.
            // The repeated navigation below the story also bounds prose without a wrapper.
            for (Node n = bar.nextSibling(); n != null; n = n.nextSibling()) {
                if (n instanceof Element && isChapterBar((Element) n)) break;
                walk(n, sb, structural < 3, false, c.glyphs);
            }
        }
        String raw = sb.toString();
        // source line wraps inside a paragraph: drop between CJK, space otherwise
        raw = raw.replaceAll("(?<=[^\\x00-\\x7f])\\u0001(?=[^\\x00-\\x7f])", "").replace('\u0001', ' ');
        c.raw = raw;
        return c;
    }

    private static boolean isChapterBar(Element e) {
        if (e == null || e.childrenSize() < 2) return false;
        boolean prev = false, next = false;
        for (Element link : e.children()) {
            if (!"a".equals(link.normalName()) || !link.hasAttr("href")) continue;
            // Ignore nested shortcut hints when the link has its own printed label.
            String label = navText(Texts.or(link.ownText(), link.text()));
            prev |= PREV.matcher(label).matches();
            next |= NEXT.matcher(label).matches();
        }
        return prev && next;
    }

    /** Reassemble paragraph groups only when their IDs are a complete zero-based permutation. */
    private static boolean orderParagraphGroups(Element group) {
        int count = group.childrenSize();
        if (count < 3 || count > 2000 || !group.ownText().isEmpty() || group.selectFirst("a") != null) return false;
        Element[] ordered = new Element[count];
        for (Element part : group.children()) {
            String id = part.attr("data-id");
            if (!id.matches("\\d{1,4}") || part.selectFirst("p") == null) return false;
            int index = Integer.parseInt(id);
            if (index >= count || ordered[index] != null) return false;
            ordered[index] = part;
        }
        for (Element part : ordered) group.appendChild(part);
        return true;
    }

    /** {own text weighted length, link text weighted length, structural breaks}. */
    private static int[] stat(Element e) {
        int len = 0, link = 0, breaks = 0;
        int wrappedLength = 0, wrappers = 0;
        for (Node n : e.childNodes()) {
            if (n instanceof TextNode) {
                int l = Texts.wlen(((TextNode) n).getWholeText());
                if (l > 0) {
                    len += l;
                    breaks++;
                }
            } else if (n instanceof Element) {
                Element c = (Element) n;
                String tag = c.normalName();
                if (tag.equals("br")) continue;
                if (tag.equals("a")) {
                    link += Texts.wlen(c.text());
                    continue;
                }
                if (isJunkBlock(c)) continue;
                // A paragraph may have its own wrapper, with line breaks or inline glyphs.
                // Count it once at the common parent, without absorbing nested panels.
                if (Dom.hasBlockDescendant(c)) {
                    if (c.childrenSize() == 1 && "p".equals(c.child(0).normalName()) && c.selectFirst("a") == null) {
                        wrappedLength += Texts.wlen(c.text());
                        wrappers++;
                    }
                    continue;
                }
                if (tag.matches("h[1-6]|ul|ol|dl|table|select|button|label|nav|header|footer|aside|form")) continue;
                int linkIn = 0;
                for (Element a : c.select("a")) linkIn += Texts.wlen(a.text());
                int l = Texts.wlen(c.text()) - linkIn;
                link += linkIn;
                if (l > 0) {
                    len += l;
                    if (Dom.BLOCK.contains(tag)) breaks++;
                }
            }
        }
        if (wrappers >= 3 && wrappers >= e.childrenSize() - 2) {
            len += wrappedLength;
            breaks += wrappers;
        }
        return new int[]{len, link, breaks};
    }

    private static boolean isJunkBlock(Element e) {
        String ic = Dom.idClass(e).trim();
        if (ic.isEmpty()) return false;
        if (JUNK_BLOCK.matcher(ic).find()) return true;
        return (ic.contains("info") && e.text().matches("\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}.*作者.*"))
                || (ic.contains("page") && e.childrenSize() > 0 && e.text().matches("[\\s\\d【】\\[\\]]+"))
                || (ic.contains("page") && e.text().matches("^上一[章节].*下一[章节].*"));
    }

    private void walk(Node node, StringBuilder sb, boolean newlineIsBreak, boolean root, List<String> glyphs) {
        if (node instanceof TextNode) {
            String t = ((TextNode) node).getWholeText();
            if (newlineIsBreak) sb.append(t);
            else sb.append(t.replaceAll("\\s*[\\r\\n]+\\s*", "\u0001"));
            return;
        }
        if (!(node instanceof Element)) return;
        Element e = (Element) node;
        String tag = e.normalName();
        if ("span".equals(tag) && "没有了".equals(e.ownText()) && e.parent() != null) {
            for (Element sibling : e.parent().children()) {
                if ("a".equals(sibling.normalName()) && TOC.matcher(navText(sibling.text())).matches()) return;
            }
        }
        switch (tag) {
            case "br":
            case "hr":
                sb.append('\n');
                return;
            case "select":
            case "button":
            case "input":
                return;
            case "img":
                appendGlyph(e, sb, glyphs);
                return;
            case "label":
            case "nav":
            case "footer":
            case "form":
                return;
            case "a": {
                String t = navText(e.text());
                if (NEXT.matcher(t).matches() || PREV.matcher(t).matches() || TOC.matcher(t).matches()) return;
                String raw = e.text();
                if (raw.contains("http") || raw.contains("www.") || e.select("img").size() > 0) return;
                break;
            }
            default:
                break;
        }
        if (!root && isJunkBlock(e)) return;
        boolean block = Dom.BLOCK.contains(tag);
        if (block) sb.append('\n');
        for (Node c : e.childNodes()) walk(c, sb, newlineIsBreak, false, glyphs);
        if (block) sb.append('\n');
    }

    private static final Pattern GLYPH_PATH = Pattern.compile("(?i)/(?:fonts?|glyphs?|characters?|chars?)/[^/]+\\.(?:png|gif|webp|jpe?g)$");

    private static void appendGlyph(Element img, StringBuilder out, List<String> glyphs) {
        if (!(img.previousSibling() instanceof TextNode || img.nextSibling() instanceof TextNode
                || (img.parent() != null && "p".equals(img.parent().normalName())))) return;
        String src = imgSrc(img);
        if (src == null || !Urls.sameSite(img.baseUri(), src)) return;
        String alt = img.attr("alt").trim();
        if (img.hasAttr("data-reader-inline") || GLYPH_PATH.matcher(Urls.path(src)).find()
                || img.attr("style").matches("(?i).*\\b(?:width|height)\\s*:\\s*1em\\b.*")) {
            int at = glyphs.indexOf(src);
            if (at < 0) {
                if (glyphs.size() >= 6400) return;
                at = glyphs.size();
                glyphs.add(src);
            }
            out.append('\uFFFC').append((char) (0xE000 + at));
        } else if (alt.length() == 1 && Texts.isCjk(alt.charAt(0))) {
            out.append(alt);
        }
    }

    /** @return {chapter title, book title guessed from the same sources (may be empty)}. */
    private String[] chapterTitle(Document doc, String pageUrl, String docTitle, SiteRule rule) {
        String book = "";
        // <title>: "第1章 xx_书名_站名" / "书名 第1章 xx - 站名" / "Chapter 1 - Book | Site"
        String fromTitle = null;
        String[] seg = TITLE_SPLIT.split(docTitle);
        for (int i = 0; i < seg.length; i++) {
            int at = Texts.chapterTitleStart(seg[i]);
            if (at < 0) continue;
            fromTitle = Texts.trim(seg[i].substring(at));
            String before = Texts.trim(seg[i].substring(0, at));
            fromTitle = SITE_TAIL.matcher(fromTitle).replaceFirst("");
            if (before.length() >= 2) book = before;
            else if (i > 0) book = seg[i - 1];
            else if (i + 1 < seg.length) book = seg[i + 1];
            break;
        }
        if (fromTitle == null && seg.length >= 3) book = seg[1];

        String title = rule != null ? Dom.value(doc, rule.chapterTitle) : null;
        if (title == null) {
            String firstHeading = null;
            List<Element> cands = new ArrayList<>(doc.select("h1"));
            cands.addAll(doc.select("h2,h3"));
            for (Element e : doc.select("div,span,p,strong")) {
                if (TITLE_HINT.matcher(Dom.idClass(e)).find() && !Dom.hasBlockDescendant(e)) cands.add(e);
            }
            String self = Urls.normalize(pageUrl);
            for (Element e : cands) {
                String t = Texts.trim(e.text());
                if (t.isEmpty() || t.length() > 80) continue;
                Element link = e.selectFirst("a[href]");
                if (link == null) link = e.closest("a[href]");
                if (link != null && Texts.bare(link.text()).equals(Texts.bare(t))) {
                    String href = abs(link, pageUrl);
                    if (href != null && !Urls.normalize(href).equals(self)) continue;
                }
                if (Texts.isChapterTitle(t)) {
                    int at = Texts.chapterTitleStart(t);
                    title = t.substring(at).trim();
                    if (fromTitle != null && title.startsWith(fromTitle) && !fromTitle.isEmpty()
                            && title.substring(fromTitle.length()).matches("[\\(\\uFF08](?:旧版|新版)[\\)\\uFF09]")) title = fromTitle;
                    break;
                }
                // An unnumbered heading alongside the book's H1 is often the chapter heading.
                if (firstHeading != null && TITLE_HINT.matcher(Dom.idClass(e)).find()
                        && !t.equals(firstHeading) && docTitle.contains(ContentCleaner.stripPageMark(t))) {
                    title = ContentCleaner.stripPageMark(t);
                    book = firstHeading;
                    break;
                }
                if (firstHeading == null && e.normalName().equals("h1")) firstHeading = t;
            }
            if (title == null) title = fromTitle;
            if (title == null) title = firstHeading;
            if (title == null) title = seg.length > 0 ? Texts.trim(seg[0]) : "";
            if (firstHeading != null && book.isEmpty() && !firstHeading.equals(title)) book = firstHeading;
            // "<heading><sep>Book<sep>Site" where the heading itself contains a separator ("Prologue——Mirror"):
            // splitting blindly would take a piece of the heading for the book
            String dt = Texts.trim(docTitle);
            if (title.length() >= 2 && dt.startsWith(title) && TITLE_SPLIT.matcher(title).find()) {
                for (String part : TITLE_SPLIT.split(dt.substring(title.length()))) {
                    if (Texts.trim(part).isEmpty()) continue;
                    book = part;
                    break;
                }
            }
            for (int i = 1; i < seg.length; i++) {
                if (seg[i].trim().equals(title) || (firstHeading != null && seg[i].trim().equals(firstHeading))) {
                    book = seg[i - 1];
                    break;
                }
            }
            if (firstHeading != null && !firstHeading.equals(title) && docTitle.contains(firstHeading)
                    && !Texts.isChapterTitle(firstHeading)) book = firstHeading;
            if (docTitle.startsWith(title + " ") && seg.length > 1) {
                String trailing = seg[0].substring(Math.min(title.length(), seg[0].length())).trim();
                if (!trailing.isEmpty() && !trailing.matches("\\d+")) book = trailing;
            }
        }
        book = book.trim().replaceFirst("^(.{2,})\\s+\\1$", "$1");
        if (SERIAL_HEADING.matcher(title).find()) title = AUTHOR_CN.matcher(title).replaceFirst("").trim();
        return new String[]{title, Texts.trim(book)};
    }

    // ------------------------------------------------------------------ chapter list

    private static final class Link {
        Element a;
        String url, text, shape, dir;
        boolean strong, weak;
        int num;
        long urlNum;
    }

    private static final class Toc {
        List<Link> links;
        boolean weak, byRule;
        String selector;
    }

    private static final Pattern RECENT_CHAPTERS = Pattern.compile("最新(章节|章節|更新)|最近更新|latest chapters|recent chapters", CI);

    private static boolean latestSection(Element link) {
        for (Element e = link; e != null && !e.normalName().equals("body"); e = e.parent()) {
            for (Element prev = e.previousElementSibling(); prev != null; prev = prev.previousElementSibling()) {
                switch (prev.normalName()) {
                    case "h2": case "h3": case "h4": case "dt": case "header": case "div": case "strong": case "b": break;
                    default: continue;
                }
                String label = prev.ownText();
                if (!label.isEmpty() && label.length() <= 50) return RECENT_CHAPTERS.matcher(label).find();
            }
        }
        return false;
    }

    private Toc findToc(Document doc, String url, SiteRule rule) {
        Element body = doc.body();
        if (rule != null && rule.chapterList != null) {
            List<Link> list = new ArrayList<>();
            for (Element e : Dom.all(doc, rule.chapterList)) {
                if (e.normalName().equals("a")) addLink(list, e, url);
                else for (Element a : e.select("[href]")) addLink(list, a, url);
            }
            if (!list.isEmpty()) {
                Toc t = new Toc();
                t.links = orient(dedupe(list));
                t.byRule = true;
                return t;
            }
        }
        List<Link> links = new ArrayList<>();
        for (Element a : body.select("[href]")) addLink(links, a, url);
        if (links.size() < 3) return null;

        // pass 1: containers ranked by number and purity of chapter-titled links
        IdentityHashMap<Element, int[]> stats = new IdentityHashMap<>();
        for (Link l : links) {
            boolean cl = l.strong || l.weak;
            for (Element p = l.a.parent(); p != null; p = p.parent()) {
                int[] s = stats.get(p);
                if (s == null) stats.put(p, s = new int[2]);
                s[0]++;
                if (cl) s[1]++;
                if (p == body) break;
            }
        }
        List<Element> cands = new ArrayList<>();
        for (Map.Entry<Element, int[]> en : stats.entrySet()) if (en.getValue()[1] >= 3) cands.add(en.getKey());
        final IdentityHashMap<Element, Double> score = new IdentityHashMap<>();
        for (Element e : cands) {
            int[] s = stats.get(e);
            // purity-weighted size; deeper containers win ties
            score.put(e, s[1] * (double) s[1] / s[0] + Math.min(e.parents().size(), 30) * 0.001);
        }
        Collections.sort(cands, (x, y) -> Double.compare(score.get(y), score.get(x)));
        for (int i = 0; i < cands.size() && i < 5; i++) {
            List<Link> candidates = under(links, cands.get(i));
            Toc t = evaluate(candidates, url, false);
            if (t != null) {
                String sel = t.links.size() == candidates.size() ? Dom.stableSelector(cands.get(i), doc) : null;
                t.selector = sel == null ? null : sel + " a";
                return t;
            }
        }

        // pass 2: titles without numbering - a container of same-shaped links in id order
        IdentityHashMap<Element, List<Link>> near = new IdentityHashMap<>();
        for (Link l : links) {
            Element p = l.a.parent();
            for (int d = 0; d < 5 && p != null; d++, p = p.parent()) {
                List<Link> ls = near.get(p);
                if (ls == null) near.put(p, ls = new ArrayList<>());
                ls.add(l);
                if (p == body) break;
            }
        }
        Toc best = null;
        for (Map.Entry<Element, List<Link>> en : near.entrySet()) {
            if (en.getValue().size() < 8) continue;
            Toc t = evaluate(en.getValue(), url, true);
            if (t != null && (best == null || t.links.size() > best.links.size())) {
                best = t;
                String sel = Dom.stableSelector(en.getKey(), doc);
                t.selector = sel == null ? null : sel + " a";
            }
        }
        return best;
    }

    private static final Pattern ROOT_PAGE = Pattern.compile("/?(?:(?:index|default|home)(?:\\.\\w+)?)?", Pattern.CASE_INSENSITIVE);

    /**
     * Whether most of the links belong to the page they are on: they lie in the page's own folder, or their
     * address contains the page's last name or number ("/info/88.html" and "/read/88/3.html",
     * "book.php?id=88" and "read.php?id=88&cid=3"). The front page of a site has no such name and passes.
     */
    static boolean ownLinks(String pageUrl, List<Link> links) {
        String path = Urls.path(pageUrl);
        if (ROOT_PAGE.matcher(path).matches()) return true;
        int cut = path.lastIndexOf('/');
        // "/novel/name" and "/novel/name/" are the same page: its folder is itself
        String last = path.endsWith("/") ? "" : path.substring(cut + 1);
        String folder = last.isEmpty() || !last.contains(".") ? (path.endsWith("/") ? path : path + "/") : path.substring(0, cut + 1);
        List<String> names = new ArrayList<>();
        String name = last.isEmpty() ? "" : last.replaceAll("\\.\\w+$", "");
        if (name.isEmpty()) {
            String p = path.substring(0, path.length() - 1);
            name = p.substring(p.lastIndexOf('/') + 1);
        }
        if (name.length() >= 2 || name.matches("\\d")) names.add(name);
        int q = pageUrl.indexOf('?');
        if (q >= 0) {
            for (String kv : Urls.stripFragment(pageUrl).substring(q + 1).split("&")) {
                int eq = kv.indexOf('=');
                if (eq >= 0 && kv.length() - eq - 1 >= 1) names.add(kv.substring(eq + 1));
            }
        }
        int own = 0;
        for (Link l : links) {
            String lp = Urls.path(l.url);
            int lq = l.url.indexOf('?');
            String whole = lp + (lq >= 0 ? Urls.stripFragment(l.url).substring(lq) : "");
            boolean mine = folder.length() > 1 && lp.startsWith(folder);
            for (int i = 0; !mine && i < names.size(); i++) {
                String n = names.get(i);
                for (int at = whole.indexOf(n); at >= 0 && !mine; at = whole.indexOf(n, at + 1)) {
                    boolean left = at == 0 || !Character.isLetterOrDigit(whole.charAt(at - 1));
                    boolean right = at + n.length() >= whole.length() || !Character.isLetterOrDigit(whole.charAt(at + n.length()));
                    mine = left && right;
                }
            }
            if (mine) own++;
        }
        return own >= links.size() * 0.7;
    }

    private void addLink(List<Link> out, Element a, String pageUrl) {
        String href = abs(a, pageUrl);
        if (href == null) return;
        String text = Texts.trim(a.text());
        if (text.isEmpty()) text = Texts.trim(a.attr("title"));
        if (text.isEmpty() || text.length() > 120) return;
        String nt = navText(text);
        if (NEXT.matcher(nt).matches() || PREV.matcher(nt).matches() || TOC.matcher(nt).matches()) return;
        Link l = new Link();
        l.a = a;
        l.url = href;
        l.text = text;
        if (!Texts.isChapterTitle(text)) {
            // "第一回 <a>title</a>" or <td>第一回</td><td><a>title</a></td>
            Element p = a.parent();
            String around = null;
            if (p != null && p.select("[href]").size() == 1) {
                String pt = Texts.trim(p.text());
                if (pt.length() <= 100 && pt.contains(text) && Texts.isChapterTitle(pt)) around = pt;
                else {
                    Element prev = p.previousElementSibling();
                    String st = prev == null ? "" : Texts.trim(prev.text());
                    if (!st.isEmpty() && st.length() <= 14 && prev.select("[href]").isEmpty() && Texts.isChapterTitle(st)) {
                        around = st.replaceAll("[\\s\u3000\u00a0]+", "") + " " + text;
                    }
                }
            }
            if (around != null) text = around.replaceAll("[\\s\u3000\u00a0]+", " ");
        }
        l.text = text;
        l.strong = Texts.isChapterTitle(text);
        l.weak = !l.strong && Texts.isWeakChapterTitle(text);
        l.num = l.strong || l.weak ? Texts.chapterNumber(text) : -1;
        l.urlNum = Urls.lastNumber(href);
        l.shape = Urls.shape(href);
        l.dir = Urls.dirOf(href);
        out.add(l);
    }

    private static List<Link> under(List<Link> links, Element container) {
        List<Link> out = new ArrayList<>();
        for (Link l : links) {
            for (Element p = l.a.parent(); p != null; p = p.parent()) {
                if (p == container) {
                    out.add(l);
                    break;
                }
            }
        }
        return out;
    }

    /** Decides whether a group of links is one book's chapter list; returns it cleaned and ordered. */
    private Toc evaluate(List<Link> group, String pageUrl, boolean shapeOnly) {
        Map<String, Integer> shapes = new HashMap<>();
        for (Link l : group) {
            if (shapeOnly || l.strong || l.weak) {
                Integer c = shapes.get(l.shape);
                shapes.put(l.shape, c == null ? 1 : c + 1);
            }
        }
        String dominant = null;
        int max = 0;
        for (Map.Entry<String, Integer> e : shapes.entrySet()) {
            if (e.getValue() > max) {
                max = e.getValue();
                dominant = e.getKey();
            }
        }
        if (dominant == null) return null;
        if (!shapeOnly && max < 3) {
            // Alphabetic slugs have no common numeric URL shape. Require a consecutive
            // run of numbered chapter titles in one same-site directory instead.
            List<Link> run = new ArrayList<>(), longest = new ArrayList<>();
            for (Link l : group) {
                if (!run.isEmpty()) {
                    Link prev = run.get(run.size() - 1);
                    int step = Integer.compare(l.num, prev.num);
                    if (!prev.dir.equals(l.dir) || step == 0 || Math.abs((long) l.num - prev.num) > 3
                            || (run.size() > 1 && step != Integer.compare(prev.num, run.get(run.size() - 2).num)))
                        run = new ArrayList<>();
                }
                if (l.strong && l.num >= 0 && Urls.sameSite(pageUrl, l.url)) {
                    run.add(l);
                    if (run.size() > longest.size()) longest = run;
                } else run = new ArrayList<>();
            }
            if (longest.size() >= 4) {
                Toc t = new Toc();
                t.links = orient(dedupe(longest));
                if (t.links.size() >= 4) return t;
            }
        }
        List<Link> chosen = new ArrayList<>();
        int strong = 0, textLen = 0, numeric = 0;
        for (Link l : group) {
            if (!l.shape.equals(dominant)) continue;
            chosen.add(l);
            if (l.strong) strong++;
            textLen += l.text.length();
            if (l.text.matches("[\\d\\s.]+")) numeric++;
        }
        chosen = dedupe(chosen);
        int n = chosen.size();
        if (n < 3) return null;
        if (shapeOnly && (n < 8 || n < group.size() * 0.7 || numeric > n / 4
                || textLen / n < 2 || !Urls.sameSite(pageUrl, chosen.get(0).url))) return null;

        int asc = 0, desc = 0, pairs = 0, up = 0, down = 0;
        Set<String> dirs = new HashSet<>();
        for (int i = 0; i < n; i++) {
            Link b = chosen.get(i);
            dirs.add(b.dir);
            if (i == 0) continue;
            Link a = chosen.get(i - 1);
            if (a.num >= 0 && b.num >= 0) {
                pairs++;
                if (b.num == a.num + 1) asc++;
                else if (b.num == a.num - 1) desc++;
            }
            if (a.urlNum >= 0 && b.urlNum >= 0) {
                if (b.urlNum > a.urlNum) up++;
                else if (b.urlNum < a.urlNum) down++;
            }
        }
        double seq = pairs >= 2 ? Math.max(asc, desc) / (double) pairs : 0;
        double mono = Math.max(up, down) / (double) (n - 1);
        boolean ordered = mono >= 0.8 && dirs.size() <= 2;
        boolean ok;
        if (shapeOnly) ok = mono >= 0.85 && dirs.size() <= 2;
        else if (strong >= 3) ok = seq >= 0.4 || ordered;
        else ok = seq >= 0.4 && mono >= 0.7 && dirs.size() <= 2;
        if (!ok) return null;

        Toc t = new Toc();
        t.links = orient(chosen);
        t.weak = shapeOnly;
        return t;
    }

    /** Newest-first lists are flipped so chapter 1 comes first. */
    private static List<Link> orient(List<Link> list) {
        int asc = 0, desc = 0, up = 0, down = 0;
        for (int i = 1; i < list.size(); i++) {
            Link a = list.get(i - 1), b = list.get(i);
            if (a.num >= 0 && b.num >= 0) {
                if (b.num > a.num) asc++;
                else if (b.num < a.num) desc++;
            }
            if (a.urlNum >= 0 && b.urlNum >= 0) {
                if (b.urlNum > a.urlNum) up++;
                else if (b.urlNum < a.urlNum) down++;
            }
        }
        boolean reversed = asc + desc >= 2 ? desc > asc * 2 : down > up * 2 && down >= 3;
        if (reversed) {
            list = new ArrayList<>(list);
            Collections.reverse(list);
        }
        return list;
    }

    /**
     * Removes repeated URLs. Templates often show a "latest chapters" block before the full list;
     * whichever of keep-first / keep-last yields the better ordered list is used.
     */
    private static List<Link> dedupe(List<Link> in) {
        Set<String> seen = new HashSet<>();
        boolean dup = false;
        for (Link l : in) if (!seen.add(Urls.normalize(l.url))) dup = true;
        if (!dup) return in;
        List<Link> first = new ArrayList<>();
        seen.clear();
        for (Link l : in) if (seen.add(Urls.normalize(l.url))) first.add(l);
        List<Link> last = new ArrayList<>();
        seen.clear();
        for (int i = in.size() - 1; i >= 0; i--) if (seen.add(Urls.normalize(in.get(i).url))) last.add(in.get(i));
        Collections.reverse(last);
        return order(last) >= order(first) ? last : first;
    }

    private static int order(List<Link> list) {
        int s = 0;
        for (int i = 1; i < list.size(); i++) {
            Link a = list.get(i - 1), b = list.get(i);
            if (a.num >= 0 && b.num >= 0) {
                if (b.num == a.num + 1) s++;
            } else if (a.urlNum >= 0 && b.urlNum > a.urlNum) s++;
        }
        return s;
    }

    /** Page URLs offered by a "jump to page" selector on paginated chapter lists. */
    private static List<String> tocPages(Document doc, String url, PageResult result) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String cur = Urls.normalize(url);
        for (Element sel : doc.select("select")) {
            LinkedHashSet<String> pages = new LinkedHashSet<>();
            int index = 0;
            for (Element o : sel.select("option[value]")) {
                String v = o.attr("value").trim();
                if (!(v.startsWith("/") || v.startsWith("http") || v.matches(".*\\.(html?|php|aspx?)([?#].*)?$") || v.startsWith("?"))) continue;
                String u = Urls.resolve(url, v);
                if (u == null || !Urls.sameSite(u, url)) continue;
                if (Urls.normalize(u).equals(cur)) index = pages.size();
                else pages.add(u);
            }
            if (pages.size() >= 1 && pages.size() > out.size()) {
                out.clear();
                out.addAll(pages);
                result.tocPageIndex = index;
            }
        }
        return new ArrayList<>(out);
    }

    /** Link to the full chapter list when this page shows none or only the latest few. */
    private static String moreToc(Document doc, String url, Toc toc, Map<String, String> meta) {
        String cur = Urls.normalize(url);
        Set<String> inToc = new HashSet<>();
        if (toc != null) for (Link l : toc.links) inToc.add(Urls.normalize(l.url));
        for (Element a : doc.select("[href]")) {
            String t = navText(a.text());
            if (t.isEmpty() || t.length() > 24 || !MORE_TOC.matcher(t).matches()) continue;
            String href = abs(a, url);
            if (href == null || !Urls.sameSite(href, url)) continue;
            String k = Urls.normalize(href);
            if (k.equals(cur) || inToc.contains(k) || Urls.path(href).replace("/", "").isEmpty()) continue;
            return href;
        }
        String read = meta.get("og:novel:read_url");
        if (read != null) {
            String u = Urls.resolve(url, read);
            if (u != null && !Urls.normalize(u).equals(cur)) return u;
        }
        return null;
    }
}
