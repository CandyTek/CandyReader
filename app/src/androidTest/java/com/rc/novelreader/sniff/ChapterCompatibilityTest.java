package com.rc.novelreader.sniff;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Exercise jsoup and the platform regex engine together on older Android versions. */
public class ChapterCompatibilityTest {
    @Test public void parsesAndCleansAChapterWithTheDeviceRuntime() {
        String paragraph = "小船靠岸时天还没亮。他把桨放在船边\uFF0C拎起箱子走上石阶。灯塔里的老人正在给钟表上弦。";
        String html = "<h1>第二章 灯塔</h1><article><p>" + paragraph + "</p><p>「到了。\u0411a\uFF43@post.test」</p>"
                + "<p>" + paragraph + "</p></article><a href='3'>下一章</a>";
        PageResult page = new Sniffer().analyze("https://paper.example/letters/2", html);
        assertEquals(PageResult.Type.CHAPTER, page.type);
        assertTrue(page.chapter.text.contains("「到了。」"));
        assertEquals("https://paper.example/letters/3", page.chapter.nextUrl);
    }
}
