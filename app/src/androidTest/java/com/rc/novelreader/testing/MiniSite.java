package com.rc.novelreader.testing;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An invented novel site served from inside the test process on 127.0.0.1, so the tests need no network and
 * no PC. Every request is counted (the app has a request budget, and the tests check it).
 *
 * <pre>
 * /b/              contents of a book with {@link #chapters} chapters; /b/N.html chapter N
 *                  (chapters in {@link #broken} answer 404, chapters in {@link #soft} an error page with 200)
 * /solo/N.html     a book without a contents page, {@link #soloChapters} chapters chained by "next" links
 * /gbk/1.html      a chapter in GBK
 * /wide/           contents with 3000 chapters; /wide/N.html
 * /big.html        a chapter of 4000 paragraphs      /para.html  a chapter that is one paragraph of 200 000 characters
 * /deep.html       a chapter under 4000 nested elements
 * /redir           302 to /b/1.html                  /loop       302 to itself
 * /huge            8 MB of text                      /cut.html   announces more bytes than it sends
 * /slow.html       a chapter after 3 seconds         /empty.html nothing     /junk.html  random bytes
 * /check.html      403 and a human check             /portal/    a page of links that is no novel
 * </pre>
 */
public final class MiniSite implements Closeable {
    private static final String[] SENT = {
            "夜色如墨，山风从谷口灌进来，吹得篝火忽明忽暗。", "少年把最后一根枯枝丢进火堆，抬头望向远处连绵的群山。",
            "老者捋着胡须说道，明日过了青石渡，便是剑阁的地界了。", "他没有回答，只是把膝上的旧剑又擦了一遍。",
            "远处传来几声狼嚎，林间的雾气渐渐浓了起来。", "这一路走来，同行的人越来越少，脚下的路却越来越宽。",
            "他忽然想起离家那天，母亲站在村口的老槐树下，一句话也没有说。", "剑身映着火光，像一泓流动的秋水。",
            "天边泛起鱼肚白的时候，他们终于看见了那座传说中的城。"};

    public volatile int chapters = 12;
    public volatile int longChapter;
    public volatile int soloChapters = 4;
    public volatile boolean nextLoopsBack;
    public volatile boolean nextButtonStalls;
    public final Set<Integer> broken = Collections.synchronizedSet(new HashSet<Integer>());
    public final Set<Integer> soft = Collections.synchronizedSet(new HashSet<Integer>());
    private final Map<String, Integer> hits = new ConcurrentHashMap<>();
    private final ServerSocket server;
    private volatile boolean closed;

    public MiniSite() throws Exception {
        this(1);
    }

    /** PageFetcher learns rendering requirements by host, so a different port cannot isolate them. */
    public MiniSite(int loopback) throws Exception {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0." + loopback));
        Thread t = new Thread(() -> {
            while (!closed) {
                try {
                    final Socket s = server.accept();
                    new Thread(() -> serve(s), "minisite").start();
                } catch (Exception e) {
                    if (closed) return;
                }
            }
        }, "minisite-accept");
        t.setDaemon(true);
        t.start();
    }

    public String url(String path) {
        return "http://" + server.getInetAddress().getHostAddress() + ":" + server.getLocalPort() + path;
    }

    /** Requests seen for exactly this path. */
    public int hits(String path) {
        Integer n = hits.get(path);
        return n == null ? 0 : n;
    }

    public int totalHits() {
        int n = 0;
        for (Integer v : hits.values()) n += v;
        return n;
    }

    public void resetHits() {
        hits.clear();
    }

    @Override
    public void close() {
        closed = true;
        try {
            server.close();
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ text

    public static String paragraph(int seed) {
        Random r = new Random(seed);
        StringBuilder sb = new StringBuilder();
        for (int i = 0, n = 2 + r.nextInt(3); i < n; i++) sb.append(SENT[r.nextInt(SENT.length)]);
        return sb.toString();
    }

    public static List<String> paragraphs(int seed, int n) {
        List<String> ps = new ArrayList<>();
        for (int i = 0; i < n; i++) ps.add(paragraph(seed * 1000 + i));
        return ps;
    }

    public static String title(int n) {
        return "第" + n + "章 山门" + n;
    }

    private static String head(String title, String charset) {
        return "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=" + charset + "\" />"
                + "<title>" + title + "</title></head><body>"
                + "<div class=\"header\"><a href=\"/\">首页</a> <a href=\"/xuanhuan/\">玄幻小说</a> <a href=\"/top/\">排行榜</a></div>";
    }

    private static String chapterPage(String dir, String book, int n, int count, List<String> ps, String charset, boolean toc) {
        String prev = n > 1 ? dir + (n - 1) + ".html" : (toc ? dir : dir + "1.html");
        StringBuilder nav = new StringBuilder();
        if (n > 1) nav.append("<a href=\"").append(prev).append("\">上一章</a> ");
        if (toc) nav.append("<a href=\"").append(dir).append("\">章节目录</a> ");
        if (n < count) nav.append("<a href=\"").append(dir).append(n + 1).append(".html\">下一章</a>");
        StringBuilder sb = new StringBuilder(head(title(n) + "_" + book + "_某某书屋", charset));
        sb.append("<div class=\"box_con\"><div class=\"bookname\"><h1>").append(title(n)).append("</h1><div class=\"bottem1\">")
                .append(nav).append("</div></div><div id=\"content\">");
        for (String p : ps) sb.append("&nbsp;&nbsp;&nbsp;&nbsp;").append(p).append("<br/><br/>\n");
        sb.append("</div><div class=\"bottem2\">").append(nav).append("</div></div>")
                .append("<div class=\"footer\">小说").append(book).append("由网友上传</div></body></html>");
        return sb.toString();
    }

    private static String contents(String dir, String book, int count) {
        return contents(dir, book, 1, count);
    }

    private static String contents(String dir, String book, int first, int last) {
        StringBuilder sb = new StringBuilder(head(book + "最新章节_" + book + "全文阅读_某某书屋", "utf-8"));
        sb.append("<div id=\"maininfo\"><div id=\"info\"><h1>").append(book).append("</h1><p>作者:青山客</p></div>")
                .append("<div id=\"intro\"><p>少年自山中来，一剑开天门。十年磨一剑，霜刃未曾试。</p></div></div><div id=\"list\"><dl><dt>")
                .append(book).append("正文</dt>");
        for (int i = first; i <= last; i++) {
            sb.append("<dd><a href=\"").append(dir).append(i).append(".html\">").append(title(i)).append("</a></dd>\n");
        }
        return sb.append("</dl></div><div class=\"footer\">本站所有小说为转载作品</div></body></html>").toString();
    }

    private static String errorPage() {
        return head("出错了_某某书屋", "utf-8") + "<div class=\"box_con\"><div class=\"bookname\"><h1>章节不存在</h1></div>"
                + "<div id=\"content\">抱歉，您访问的章节不存在或已被删除，请稍后再试。</div></div></body></html>";
    }

    // ------------------------------------------------------------------ serving

    private static final class Answer {
        int code = 200;
        String type = "text/html; charset=utf-8";
        byte[] body = new byte[0];
        String location;
        long delay;
        /** Bytes announced beyond the ones sent. */
        int missing;
    }

    private static Answer html(String s) {
        Answer a = new Answer();
        a.body = s.getBytes(StandardCharsets.UTF_8);
        return a;
    }

    private static int number(String path) {
        try {
            return Integer.parseInt(path.substring(path.lastIndexOf('/') + 1).replace(".html", ""));
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private Answer answer(String path) {
        if (path.equals("/test.user.js")) return html("// ==UserScript==\n// @name Test script\n// @version 1.1\n"
                + "// @match " + url("/links/*") + "\n// @require " + url("/script-lib.js") + "\n"
                + "// @resource sample " + url("/script-text") + "\n// @grant GM_getResourceText\n"
                + "// @grant GM_getValue\n// @grant GM_setValue\n// @grant GM_addStyle\n// @grant GM_registerMenuCommand\n"
                + "// ==/UserScript==\nGM_addStyle('body{color:blue}');GM_setValue('k',42);"
                + "GM_registerMenuCommand('Example',function(){return 9});"
                + "return lib + GM_getResourceText('sample') + GM_getValue('k');");
        if (path.equals("/script-lib.js")) return html("var lib='dependency ';");
        if (path.equals("/script-text")) return html("resource ");
        Answer a;
        int n = number(path);
        if (path.equals("/hosts.txt")) {
            a = html("0.0.0.0 track.fiction.invalid\n||media.story.invalid^$third-party\n"
                    + "@@||safe.track.fiction.invalid^\n127.0.0.1##.candy-hidden\n127.0.0.1#@#.candy-visible\n");
            a.type = "text/plain";
            return a;
        }
        if (path.equals("/lite-demo/")) return html("<title>Lite fixture</title>"
                + "<script src='/ads/banner.js'></script><script src='/candy-filter-allowed.js'></script>"
                + "<div class='ad-banner'>Ad</div><p class='candy-hidden'>Banner</p><p class='candy-visible'>Chapter</p>");
        if (path.equals("/ads/banner.js")) {
            a = html("window.bannerLoaded=true");
            a.type = "application/javascript";
            return a;
        }
        if (path.equals("/filters.txt")) {
            a = html("[Adblock Plus 2.0]\n/candy-filter-$script,domain=127.0.0.1\n"
                    + "@@/candy-filter-allowed.js$script\n127.0.0.1##.candy-hidden\n127.0.0.1##.candy-visible\n"
                    + "127.0.0.1#@#.candy-visible\n127.0.0.1##+js(set, candyFiltered, true)\n"
                    + "/candy-replace.js$script,redirect=noopjs\n/popup-fixture$popup\n"
                    + "@@||exempt.invalid^$document\n");
            a.type = "text/plain";
            return a;
        }
        if (path.equals("/filter-demo/")) return html("<title>Filter fixture</title>"
                + "<script src='/candy-filter-blocked.js'></script><script src='/candy-filter-allowed.js'></script>"
                + "<script src='/candy-replace.js'></script><p class='candy-hidden'>Banner</p><p class='candy-visible'>Story</p>");
        if (path.startsWith("/candy-filter-")) {
            a = html("window.fixtureLoaded=true");
            a.type = "application/javascript";
            return a;
        }
        if (path.equals("/cacheable/")) return html("<title>Saved locally</title><p>Cache fixture</p>");
        if (path.equals("/no-store/")) return html("<title>Online only</title><h1>Preview this page</h1>");
        if (path.equals("/with-icon/"))
            return html("<title>Icon fixture</title><link rel='icon' href='/covers/jacket.png'><p>Page with an icon</p>");
        if (path.equals("/serial/first") || path.equals("/serial/rest")) {
            boolean first = path.endsWith("/first");
            String page = chapterPage("/serial/", "山风", 1, 2, paragraphs(first ? 810 : 820, 8), "utf-8", false);
            if (first) page = page.replace("</body>", "<a href='/serial/rest'>下一页</a></body>");
            return html(page);
        }
        if (path.equals("/rendered-entry")) return html(head("Harbor", "utf-8")
                + "<main></main><script>setTimeout(function(){document.querySelector('main').innerHTML="
                + "'<h1>第1章 归航</h1><article><p>'+new Array(18).join('" + paragraph(42)
                + "')+'</p></article><a href=\"/rendered-entry-2\">下一章</a>'},200)</script></body></html>");
        if (path.equals("/profile/river")) return html("<meta property='og:novel:book_name' content='渡河记'>"
                + "<meta property='og:image' content='/river-cover.jpg'><h1>渡河记</h1><p>作者:江客</p>"
                + "<div class='intro'>" + paragraph(12) + "</div><a href='/b/'>全部章节</a><a href='/b/1.html'>开始阅读</a>");
        if (path.startsWith("/parts/") && n >= 1 && n <= 3) {
            String nav = (n > 1 ? "<a href='" + (n - 1) + ".html'>上一页</a>" : "")
                    + (n < 3 ? "<a href='" + (n + 1) + ".html'>下一页</a>" : "");
            return html(contents("/b/", "万古剑神", 4 * n - 3, 4 * n).replace("</body>", nav + "</body>"));
        }
        if (path.equals("/works/71")) return html(contents("/shared/", "山间来信", 12));
        if (path.startsWith("/return/") && n >= 1 && n <= 3) {
            String page = chapterPage("/return/", "归舟", n, 3, paragraphs(n, 14), "utf-8", n != 3)
                    .replace("href=\"/return/\"", "href=\"/list/32/\"");
            if (n == 3) page = page.replace("</body>", "<a href='/list/32/index.html#end'>下一章</a></body>");
            return html(page);
        }
        if (path.equals("/final/2.html")) {
            return html(chapterPage("/final/", "冬雪", 2, 2, paragraphs(2, 14), "utf-8", true)
                    .replace("</body>", "<a href='/final/'>下一章</a></body>"));
        }
        if (path.equals("/bounce/1.html")) {
            return html(chapterPage("/bounce/", "星野", 1, 2, paragraphs(3, 14), "utf-8", true));
        }
        if (path.equals("/bounce/2.html")) {
            a = new Answer();
            a.code = 302;
            a.location = "/bounce/index.html#list";
            return a;
        }
        if (path.startsWith("/shared/") && n >= 1 && n <= 12) {
            return html(chapterPage("/shared/", "山间来信", n, 12, paragraphs(n, 12), "utf-8", true)
                    .replace("href=\"/shared/\"", "href=\"/works/71\""));
        }
        if (path.equals("/b/")) return html(contents("/b/", "万古剑神", chapters).replace("</body>",
                "<a href='/b/1.html'>开始阅读</a></body>"));
        if (path.startsWith("/b/") && n >= 1 && n <= chapters) {
            if (broken.contains(n)) {
                a = html(errorPage());
                a.code = 404;
                return a;
            }
            if (soft.contains(n)) return html(errorPage());
            return html(chapterPage("/b/", "万古剑神", n, chapters, paragraphs(n, n == longChapter ? 160 : 16), "utf-8", true));
        }
        if (path.startsWith("/solo/") && n >= 1 && n <= soloChapters) {
            return html(chapterPage("/solo/", "长安行", n, soloChapters, paragraphs(100 + n, 14), "utf-8", false));
        }
        if (path.startsWith("/turn/") && n >= 1 && n <= 4) {
            String page = chapterPage("/turn/", "江岸", n, n == 1 ? 4 : n, paragraphs(300 + n, 14), "utf-8", false);
            if (n == 2 && nextLoopsBack)
                return html(page.replace("</body>", "<a href='1.html'>下一章</a></body>"));
            if (n == 2 && nextButtonStalls)
                return html(page.replace("</body>", "<button onclick='void(0)'>下一章</button></body>"));
            if (n == 2 || n == 3) {
                String control = n == 2 ? "var el=document.createElement('button');"
                        + "el.onclick=function(){history.pushState(null,'','3.html')};"
                        : "var el=document.createElement('a');el.href='4.html';";
                page = page.replace("</body>", "<script>window.addEventListener('scroll',function(){"
                        + control + "el.textContent='下一章';document.body.appendChild(el)},{once:true});</script></body>");
            }
            if (n == 4) page = page.replace("</body>", "<div><button disabled>下一章</button></div><span>下一章</span></body>");
            return html(page);
        }
        if (path.equals("/pull/37.html")) {
            String page = chapterPage("/pull/", "潮声", 1, 1, paragraphs(41, 20), "utf-8", false);
            return html(page.replace("</body>", "<div style='height:150vh'></div><script>"
                    + "var startY;document.addEventListener('touchstart',function(e){startY=e.touches[0].clientY});"
                    + "document.addEventListener('touchend',function(e){"
                    + "var height=Math.max(document.documentElement.scrollHeight,document.body.scrollHeight);"
                    + "if(startY-e.changedTouches[0].clientY>40 && window.scrollY+innerHeight>=height-2)"
                    + "history.replaceState(null,'','/pull/913.html');});</script></body>"));
        }
        if (path.equals("/paper/links")) return html("<meta charset=utf-8><title>Loose leaves</title>"
                + "<nav><a href='/paper/a'>Return to the quay</a></nav>"
                + "<article>Read the <a href='/paper/b'><b>lighthouse</b> letter</a> or "
                + "<a href='/paper/a'>the first log</a>.</article>"
                + "<button onclick=\"document.title='Below deck';document.querySelector('article').textContent='Stairs'\">"
                + "Open hatch</button><a href='/paper/a'><img alt='Port map' width=12 height=12></a>"
                + "<span role='link' data-href='/paper/b'>Travel east</span>"
                + "<select onchange=\"document.title=this.value;document.querySelector('article').textContent=this.value\">"
                + "<option>Choose</option><option value='Sailing'>Volume forty</option></select>"
                + "<a href='/paper/unwanted' hidden>Hidden</a><a style='display:none' href='/paper/unwanted'>Invisible</a>"
                + "<button disabled>Disabled</button><a href='file:///private'>Local file</a>"
                + "<form action='/paper/unwanted'><button>Submit</button></form>");
        if (path.equals("/paper/icons")) return html("<title>Signs</title>"
                + "<a href='/paper/a'><img alt='Opening letter' width=40 height=40></a>"
                + "<a href='/paper/b' aria-label='Second sign'><img width=40 height=40></a>");
        if (path.equals("/paper/expand")) return html("<title>Folded contents</title>"
                + "<article>Read alongside this directory.</article>"
                + "<button onclick=\"document.querySelector('nav').hidden=false\">Show volumes</button>"
                + "<nav hidden><a href='/paper/unwanted'>Volume one</a><a href='"
                + url("/paper/anchors#landing").replace("127.0.0.1", "localhost") + "'>Volume two</a></nav>");
        if (path.equals("/paper/script-links")) return html("<title>Shipping lanes</title>"
                + "<article>Choose a route.</article>"
                + "<span data-target-url='a'>By land</span>"
                + "<a href=\"javascript:window.open('b', '_blank')\">By sea</a>"
                + "<button onclick=\"location.href='/paper/anchors#landing'; return false;\">By air</button>"
                + "<button onclick=\"window.open('" + url("/portal/").replace("127.0.0.1", "localhost")
                + "')\">External route</button>"
                + "<select><option>Choose</option><option style='display:none' value='/paper/unwanted'>Hidden</option></select>");
        if (path.equals("/paper/delegated")) return html("<title>Unusual controls</title>"
                + "<article>A quiet beach.</article>"
                + "<span style='cursor:pointer'>Take the ship</span>"
                + "<button onclick=\"var dest='" + url("/portal/").replace("127.0.0.1", "localhost")
                + "';location.assign(dest)\">Leave the site</button>"
                + "<script>document.querySelector('span').addEventListener('click',function(){"
                + "document.title='On board';document.querySelector('article').innerText='At sea.'});</script>");
        if (path.equals("/paper/anchors")) {
            StringBuilder body = new StringBuilder("<title>Anchored</title><article><a href='#landing'>Jump to landing</a>");
            for (int i = 0; i < 60; i++) body.append("<p>").append(paragraph(i)).append("</p>");
            return html(body.append("<h2 id='landing'>Landing on the moon</h2><p>The end</p></article>").toString());
        }
        if (path.equals("/paper/toc")) {
            StringBuilder body = new StringBuilder("<title>Long directory</title><article>Choose a part here.</article>");
            for (int i = 1; i <= 3000; i++)
                body.append("<a href='/paper/").append(i == 2999 ? "b" : "unwanted")
                        .append("'>Open entry ").append(i).append("</a><br>");
            return html(body.toString());
        }
        if (path.equals("/paper/split")) return html(head("Split letter", "utf-8")
                + "<article>A chapter split into pages.</article>"
                + "<a href='/paper/unwanted' hidden>上一页</a><a href='/paper/a'>上 一 頁 (1/3)</a>"
                + "<a href='/paper/unwanted' aria-disabled='true'>下一章</a>"
                + "<span onclick=\"document.title='New page';document.querySelector('article').textContent='More.'\">下一页</span>"
                + "<button aria-label='Previous chapter' onclick=\"document.title='Previous chapter';"
                + "document.querySelector('article').textContent='Before.'\">&lt;</button>"
                + "<button title='继续阅读下一章\uFF1A海边' onclick=\"document.title='New chapter';"
                + "document.querySelector('article').textContent='After.'\">&gt;</button></body></html>");
        if (path.equals("/paper/refresh")) {
            int revision = hits(path);
            StringBuilder body = new StringBuilder(head("Revision " + revision, "utf-8")).append("<article>");
            for (int i = 0; i < 60; i++) body.append("<p>").append(paragraph(i)).append("</p>");
            a = html(body.append("</article><a href='/paper/b'>Next page</a></body></html>").toString());
            if (revision == 2) a.code = 503;
            if (revision > 1) a.delay = 350;
            return a;
        }
        if (path.equals("/paper/a")) return html(head("First letter", "utf-8")
                + "<article>A visitor on the shore.</article><button disabled>Previous page</button>"
                + "<a rel='next' href='/paper/b'>Next page</a></body></html>");
        if (path.equals("/paper/b")) return html(head("Second letter", "utf-8")
                + "<article>A second visitor.</article><a href='/paper/a'>上一页</a>"
                + "<button onclick=\"setTimeout(function(){document.title='Last letter';"
                + "document.querySelector('article').textContent='A final visitor.';"
                + "document.querySelector('button').disabled=true},400)\">下一页</button></body></html>");
        if (path.equals("/client-directory")) {
            return html(head("港口来信", "utf-8") + "<div id='app'><article></article><button>下一章</button></div><script>"
                    + "var rows=[{chapterId:37,title:'第一章 岸'},{chapterId:651,title:'第二章 船'},{chapterId:83,title:'第三章 帆'}];"
                    + "document.getElementById('app').__vue__={$store:{state:{reader:{chapters:rows}}}};"
                    + "function show(i){document.querySelector('article').innerHTML='<h1>'+rows[i].title+'</h1><p>' + "
                    + "(i===0?'" + paragraph(210) + "':'" + paragraph(220) + "')+'</p>';}show(0);"
                    + "document.querySelector('button').onclick=function(){show(1)};</script></body></html>");
        }
        if (path.equals("/frame/1.html")) {
            return html(head("第一章 山路_山中来信", "utf-8") + "<iframe width='300' height='400' srcdoc='<h1>第一章 山路</h1><div><p>"
                    + paragraph(8400) + "</p><p>" + paragraph(8401) + "</p></div>'></iframe>"
                    + "<a href='/frame/2.html'>下一章</a></body></html>");
        }
        if (path.equals("/layout/41801")) {
            String glyph = "<img class='tile' src='/covers/jacket.png'>";
            return html(head("第一章 海岸_潮声", "utf-8") + "<style>img.tile{height:20px;vertical-align:middle}"
                    + ".discard{display:none}</style><h1>第一章 海岸\uFF08第1页\uFF09</h1><section><div id='rows'>"
                    + "<div class='line'><p>" + paragraph(8302) + glyph + "</p></div>"
                    + "<div class='discard'><p>隐藏的副本" + glyph + "</p></div>"
                    + "<div class='line'><p>" + paragraph(8303) + glyph + "</p></div>"
                    + "<div class='line'><p>" + paragraph(8301) + glyph + "</p></div>"
                    + "</div><script src='/layout/order.js'></script></section>"
                    + "<span onclick='turn()'>下一章</span><script>var destination='/layout/41801_1.html';"
                    + "function turn(){location=destination;}</script></body></html>");
        }
        if (path.equals("/layout/order.js")) {
            Answer script = html("var rows=document.getElementById('rows');rows.insertBefore(rows.lastElementChild,rows.firstElementChild);");
            script.type = "application/javascript";
            return script;
        }
        if (path.equals("/inline/1.html")) {
            String glyph = "<img src='/glyphs/cloud.png'>";
            return html(head("第一章 山门_云游", "utf-8") + "<h1>第一章 山门</h1><article><p>东"
                    + glyph + "西" + glyph + "。</p><p>" + paragraph(801) + paragraph(802)
                    + "</p></article><a href='/inline/2.html'>下一章</a></body></html>");
        }
        if (path.equals("/glyphs/cloud.png") || path.equals("/covers/jacket.png")) {
            Answer answer = new Answer();
            answer.type = "image/png";
            int width = path.startsWith("/covers/") ? 96 : 8;
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(width, width, android.graphics.Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(android.graphics.Color.MAGENTA);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes);
            answer.body = bytes.toByteArray();
            return answer;
        }
        if (path.equals("/gbk/1.html")) {
            a = new Answer();
            a.type = "text/html";
            a.body = chapterPage("/gbk/", "寒江雪", 1, 3, paragraphs(7, 16), "gbk", false).getBytes(Charset.forName("GBK"));
            return a;
        }
        if (path.equals("/wide/")) return html(contents("/wide/", "三千里", 3000));
        if (path.startsWith("/wide/") && n >= 1 && n <= 3000) {
            return html(chapterPage("/wide/", "三千里", n, 3000, paragraphs(n, 12), "utf-8", true));
        }
        if (path.equals("/big.html")) return html(chapterPage("/x/", "大章", 1, 1, paragraphs(3, 4000), "utf-8", false));
        if (path.equals("/para.html")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; sb.length() < 200000; i++) sb.append(paragraph(i));
            return html(chapterPage("/x/", "长段", 1, 1, Collections.singletonList(sb.toString()), "utf-8", false));
        }
        if (path.equals("/deep.html")) {
            StringBuilder sb = new StringBuilder(head(title(1) + "_深渊_某某书屋", "utf-8"));
            for (int i = 0; i < 4000; i++) sb.append("<div>");
            sb.append("<h1>").append(title(1)).append("</h1><div id=\"content\">");
            for (String p : paragraphs(9, 16)) sb.append(p).append("<br/><br/>");
            sb.append("</div>");
            for (int i = 0; i < 4000; i++) sb.append("</div>");
            return html(sb.append("</body></html>").toString());
        }
        if (path.equals("/strict-navigation/")) {
            return html("<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<a style='display:block;height:70vh' href='/links/'>Next</a>"
                    + "<img src='/slow.html'><form method='post' action='/portal/'></form>"
                    + "<script>setTimeout(function(){document.title=document.readyState;"
                    + "location.replace('/b/2.html')},1000)</script>");
        }
        if (path.equals("/jump/chapter") || path.equals("/jump/plain")) {
            String target = url("/portal/").replace("127.0.0.1", "localhost");
            String page = path.endsWith("/chapter")
                    ? chapterPage("/b/", "山风", 1, 3, paragraphs(10, 16), "utf-8", true)
                    : "<html><body>Continue</body></html>";
            return html(page.replace("</body>", "<script>onload=function(){setTimeout(function(){location.href='"
                    + target + "'},100)}</script></body>"));
        }
        if (path.equals("/strict-click/") || path.equals("/strict-redirect")) {
            String external = url("/portal/").replace("127.0.0.1", "localhost");
            if (path.equals("/strict-redirect")) {
                a = new Answer();
                a.code = 302;
                a.location = external;
                return a;
            }
            return html("<meta name='viewport' content='width=device-width,initial-scale=1'><title>Clicks</title>"
                    + "<style>body{margin:0}a{display:block;height:20vh}</style>"
                    + "<a href='" + external + "'>External</a><a target='_blank' href='" + external + "'>Popup</a>"
                    + "<a href='/strict-redirect'>Redirect</a><a href='/links/'>Internal</a>"
                    + "<form method='post' action='" + external + "'><button style='width:100%;height:20vh'>Send</button></form>");
        }
        if (path.equals("/speech/")) {
            return html("<html lang='zh-CN'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>Speech</title><article><p>窗外的雨停了。清晨的阳光照在门口的石阶上。"
                    + "他站起身来慢慢走到窗前看着远处的山林。</p>"
                    + "<p style='margin-top:160vh'>第二段<em>有不同</em>的文字。</p><p>结束。</p></article></html>");
        }
        if (path.equals("/links/")) {
            return html("<html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>Links</title><style>body{margin:0}a{display:block;height:25vh}</style></head><body>"
                    + "<a href='/redir'>Follow redirect</a><a target='_blank' href='/b/2.html'>New window</a>"
                    + "<a href='#here'>Same page</a><p id='here'>Here</p></body></html>");
        }
        if (path.equals("/redir") || path.equals("/loop")) {
            a = new Answer();
            a.code = 302;
            a.location = path.equals("/loop") ? "/loop" : "/b/1.html";
            return a;
        }
        if (path.equals("/huge")) {
            a = new Answer();
            a.type = "text/plain; charset=utf-8";
            a.body = new byte[8 * 1024 * 1024];
            java.util.Arrays.fill(a.body, (byte) 'a');
            return a;
        }
        if (path.equals("/cut.html")) {
            a = html(chapterPage("/x/", "断章", 1, 1, paragraphs(5, 16), "utf-8", false));
            a.missing = 50000;
            return a;
        }
        if (path.equals("/slow.html")) {
            a = html(chapterPage("/x/", "慢章", 1, 1, paragraphs(6, 16), "utf-8", false));
            a.delay = 3000;
            return a;
        }
        if (path.equals("/empty.html")) return html("");
        if (path.equals("/junk.html")) {
            a = new Answer();
            a.body = new byte[60000];
            new Random(1).nextBytes(a.body);
            return a;
        }
        if (path.equals("/check.html")) {
            a = html("<html><head><title>Just a moment...</title></head><body><h1>Security check</h1>"
                    + "<p>Please verify that you are human to continue.</p><div class=\"captcha-box\"></div></body></html>");
            a.code = 403;
            return a;
        }
        if (path.equals("/portal/") || path.equals("/")) {
            StringBuilder sb = new StringBuilder(head("某某书屋_好看的小说", "utf-8"));
            String[] one = {"斗破", "大道", "长安", "万古", "寒江", "青山", "星河", "剑阁", "雪夜", "归途"}, two = {"星河", "朝天", "行", "剑神", "雪"};
            sb.append("<h2>热门推荐</h2>");
            for (int i = 0; i < 30; i++) {
                sb.append("<p>[").append(i % 2 == 0 ? "玄幻" : "都市").append("] <a href=\"/book/").append(i * 37 % 911 + 3).append("/\">")
                        .append(one[i % 10]).append(two[i % 5]).append("</a> ").append(two[(i + 2) % 5]).append("客</p>");
            }
            return html(sb.append("</body></html>").toString());
        }
        a = html(errorPage());
        a.code = 404;
        return a;
    }

    private void serve(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(15000);
            InputStream in = sock.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int state = 0;
            for (int c; state < 4 && (c = in.read()) >= 0; ) {
                head.write(c);
                state = (c == '\r' && (state == 0 || state == 2)) || (c == '\n' && (state == 1 || state == 3)) ? state + 1 : (c == '\r' ? 1 : 0);
            }
            String first = head.toString("ISO-8859-1");
            String[] parts = first.split(" ");
            if (parts.length < 2) return;
            String path = parts[1];
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            synchronized (hits) {
                Integer seen = hits.get(path);
                hits.put(path, seen == null ? 1 : seen + 1);
            }
            Answer a = answer(path);
            if (a.delay > 0) Thread.sleep(a.delay);
            StringBuilder h = new StringBuilder("HTTP/1.1 ").append(a.code).append(a.code == 200 ? " OK" : " X").append("\r\n")
                    .append("Content-Type: ").append(a.type).append("\r\n")
                    .append("Content-Length: ").append(a.body.length + a.missing).append("\r\n")
                    .append("Connection: close\r\n");
            if (a.location != null) h.append("Location: ").append(a.location).append("\r\n");
            if (path.equals("/cacheable/")) h.append("Cache-Control: public, max-age=3600\r\n");
            if (path.equals("/no-store/")) h.append("Cache-Control: no-store\r\n");
            OutputStream out = sock.getOutputStream();
            out.write(h.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
            if (!parts[0].equals("HEAD")) out.write(a.body);
            out.flush();
        } catch (Exception ignored) {
        }
    }
}
