package com.rc.novelreader.sniff;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FillerFilterTest {
    private static String story(int n) {
        return story(n, "河岸");
    }

    private static String story(int n, String place) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append('\n');
            sb.append("夜色如墨。他沿着" + place + "走了很久。第").append(i).append("盏灯在远处亮起。风里有潮湿的气味。");
        }
        return sb.toString();
    }

    @Test
    public void notesAndBeggingAtTheEndAreRemoved() {
        String text = story(12) + "\n（本章完）\nPS：今天两更，求月票求推荐票！\n感谢书友青山的打赏，加更明天补上。";
        assertEquals(story(12), FillerFilter.strip(text));
    }

    @Test
    public void authorNoteRunsToTheEnd() {
        String text = story(14) + "\n作者的话：\n这一章写了很久。\n主角的身世后面会交代。";
        assertEquals(story(14), FillerFilter.strip(text));
    }

    @Test
    public void noteAtTheStartIsRemoved() {
        String text = "ps: 新书求收藏，拜谢各位。\n" + story(12);
        assertEquals(story(12), FillerFilter.strip(text));
    }

    /** A vote mentioned inside the story, or a long last paragraph, is not filler. */
    @Test
    public void storyTextIsKept() {
        String middle = story(6) + "\n他把那张月票夹进了车窗的缝里。\n" + story(6);
        assertEquals(middle, FillerFilter.strip(middle));
        String tail = story(10) + "\n“订阅的报纸今天没有送来。”她说完这句话就挂了电话，屋子里只剩下钟摆的声音，一下，又一下，"
                + "像是在数着什么。他站了很久，直到窗外的天色一点一点暗下去，才想起来自己连灯都没有开。";
        assertEquals(tail, FillerFilter.strip(tail));
    }

    /** A line that closes several chapters of one book is the site's or the author's boilerplate. */
    @Test
    public void lineRepeatedAcrossChaptersIsLearned() {
        FillerFilter f = new FillerFilter();
        String slogan = "灯下书屋与你一起守候每一个故事";
        String first = f.strip(1, story(10, "城墙") + "\n" + slogan);
        assertTrue(first.endsWith(slogan));
        f.strip(2, story(11, "山路") + "\n" + slogan);
        String third = f.strip(3, story(12) + "\n" + slogan);
        assertFalse(third.contains(slogan));
        assertEquals(story(12), third);
        assertEquals(first, f.strip(1, story(10, "城墙") + "\n" + slogan));
        assertEquals(story(11, "山路") + "\n" + slogan, f.strip(2, story(11, "山路") + "\n" + slogan));
    }

    @Test
    public void shortNarrationAndDialogueAreNotRequestsToReaders() {
        for (String line : new String[]{
                "今天的车票都卖光了。", "他把请假条交给了班长。", "大家加入群聊后才知道消息。",
                "第一更的梆子已经响了。", "谢谢大家送给我的礼物。", "她拿出手机给了他一个微信号。",
                "写在最后一页的字迹已经模糊了。", "作者的话让他沉默了很久。",
                "谢谢你替我买了月票。", "今晚三更\uFF0C城门口见。", "P.S.\uFF1A等我回来。", "PS: Meet me at dawn.",
                "“求月票\uFF01”他对着镜头开起了玩笑。", "“我想推荐一本书。”",
                "Please leave a light on for me.", "The power stones shone in the dark.",
                "Please review the evidence.", "Please vote for your next president.",
                "Discord spread through the hall.", "The guard asked for support from the patrons.",
                "Author's notebook lay open on the table."}) {
            String text = line + "\n" + story(12) + "\n" + line;
            assertEquals(line, text, FillerFilter.strip(text));
        }
    }

    @Test
    public void aPossibleNoteMustNotSwallowTheFollowingStory() {
        String body = story(30) + "\nP.S.\uFF1A等我回来。\n她放下信纸。\n窗外又下起了雨。";
        assertEquals(body, FillerFilter.strip(body + "\n\uFF08本章完\uFF09"));
        String letter = story(25) + "\n作者的话\uFF1A\n“这是我们最后的机会。”\n他合上了书。";
        assertEquals(letter, FillerFilter.strip(letter));
    }

    @Test
    public void repeatingDialogueAndRefrainsAreStillPartOfTheStory() {
        FillerFilter f = new FillerFilter();
        for (int i = 1; i <= 6; i++) {
            String text = "那天夜里又下起了雨。\n他又一次走进那间书屋。\n" + story(10)
                    + "\n“我们会在黎明前重逢。”\n请记住我们今天的约定。";
            assertEquals(text, f.strip(i, text));
        }
    }

    @Test
    public void clearPromotionsStillComeOffIndependentlyOfTheStory() {
        for (String line : new String[]{"求月票\uFF01", "感谢书友小林的打赏。", "书友群\uFF1A12345678",
                "第三更送到\uFF01", "请大家多多支持正版阅读。", "Thanks for reading!",
                "谢谢读者青山投的月票。", "Please rate this book!", "P.S.: Please leave a review!",
                "Join our Discord server!", "Support me on Patreon for more chapters."}) {
            assertEquals(line, story(15), FillerFilter.strip(line + "\n" + story(15) + "\n" + line));
        }
    }

    @Test
    public void englishNotes() {
        String body = "The rain had stopped by the time she reached the harbour. Nobody was waiting.";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) sb.append(body).append(' ').append(i).append('\n');
        String text = sb + "Author's note: thanks for reading!\nSupport me on Patreon for advance chapters.";
        assertEquals(sb.toString().trim(), FillerFilter.strip(text));
    }
}
