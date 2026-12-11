package com.rc.novelreader.sniff;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ErrorCollector;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.hamcrest.CoreMatchers.equalTo;
import static org.junit.Assert.*;

/** Replays real pages through the production Sniffer. All expected values come from local fixtures. */
@RunWith(Parameterized.class)
public class VerifiedSitesTest {
    private static final Path ROOT = Paths.get("../test-data/verified-sites");
    private final Path folder;
    private final JSONObject page;
    private final String bookTitle;
    private final String input;
    private PageResult result;

    @Rule public final ErrorCollector errors = new ErrorCollector();

    public VerifiedSitesTest(String name, Path folder, JSONObject page, String bookTitle, String input) {
        this.folder = folder;
        this.page = page;
        this.bookTitle = bookTitle;
        this.input = input;
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    @Parameterized.Parameters(name = "{0}")
    public static Collection<Object[]> captures() throws Exception {
        if (Files.notExists(ROOT)) {
            return Collections.singletonList(new Object[]{"local corpus unavailable", null, null, null, null});
        }
        JSONArray sites = new JSONArray(read(ROOT.resolve("sites.json")));
        List<Object[]> cases = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < sites.length(); i++) {
            String site = sites.getJSONObject(i).getString("site");
            assertTrue("Duplicate site: " + site, seen.add(site));
            Path folder = ROOT.resolve(site);
            JSONObject book = new JSONObject(read(folder.resolve("case.json")));
            String title = book.getString("bookTitle");
            assertFalse(site, title.trim().isEmpty());
            JSONArray pages = book.getJSONArray("pages");
            assertTrue("No captures for " + site, pages.length() > 0);
            for (int j = 0; j < pages.length(); j++) {
                JSONObject page = pages.getJSONObject(j);
                String forward = page.isNull("nextPage") ? page.optString("nextChapter", null) : page.getString("nextPage");
                if (page.has("afterScroll")) {
                    assertTrue("Scroll-only navigation also declares a static link in " + site,
                            page.isNull("nextPage") && page.isNull("nextChapter"));
                    forward = page.getJSONObject("afterScroll").getString("nextChapter");
                    assertTrue("Missing scroll destination in " + site, !forward.isEmpty());
                    assertNotEquals(page.getString("url"), forward);
                }
                if (j + 1 < pages.length()) {
                    JSONObject following = pages.getJSONObject(j + 1);
                    if (!following.optBoolean("separateSample")) {
                        assertEquals("Broken reference chain in " + site, following.getString("url"), forward);
                    }
                }
                JSONArray inputs = page.getJSONArray("inputs");
                assertTrue("No HTML for " + site, inputs.length() > 0);
                for (int k = 0; k < inputs.length(); k++) {
                    String input = inputs.getString(k);
                    cases.add(new Object[]{site + "/" + input, folder, page, title, input});
                }
            }
        }
        assertFalse("Empty verified-site corpus", cases.isEmpty());
        try (Stream<Path> entries = Files.list(ROOT)) {
            Set<String> folders = entries.filter(Files::isDirectory).map(path -> path.getFileName().toString())
                    .collect(Collectors.toSet());
            assertEquals("Manifest and capture folders disagree", seen, folders);
        }
        return cases;
    }

    private Sniffer sniffer() throws Exception {
        Sniffer sniffer = new Sniffer();
        sniffer.rules.setBuiltin(SiteRule.parseList(read(Paths.get("src/main/assets/rules.json")), SiteRule.BUILTIN));
        return sniffer;
    }

    private PageResult analyze(String url, String file) throws Exception {
        return sniffer().analyze(url, read(folder.resolve(file)));
    }

    @Before
    public void replay() throws Exception {
        Assume.assumeTrue("No local verified-site captures", folder != null);
        result = analyze(page.getString("url"), input);
    }

    @Test
    public void recognizesExpectedPage() throws Exception {
        assertEquals(result.url, PageResult.Type.CHAPTER, result.type);
        assertFalse(chapter().errorPage);
        if (page.has("rejectedResponse")) {
            JSONObject blocked = page.getJSONObject("rejectedResponse");
            assertEquals("HTTP " + blocked.getInt("httpStatus") + " at " + result.url, PageResult.Type.NONE,
                    analyze(result.url, blocked.getString("input")).type);
        }
        if (page.has("requiresRendering")) {
            assertNotEquals("The initial HTML has no readable chapter", PageResult.Type.CHAPTER,
                    analyze(result.url, page.getString("requiresRendering")).type);
        }
    }

    private PageResult.ChapterContent chapter() {
        assertNotNull("No chapter extracted from " + result.url, result.chapter);
        return result.chapter;
    }

    @Test
    public void matchesBookTitle() {
        assertEquals(compact(bookTitle), compact(chapter().bookTitle));
    }

    @Test
    public void matchesChapterTitle() throws Exception {
        assertEquals(compact(page.getString("chapterTitle")), compact(chapter().title));
    }

    @Test
    public void matchesCompleteText() throws Exception {
        String expected = compact(read(folder.resolve(page.getString("body"))));
        assertFalse("Empty reference text for " + result.url, expected.isEmpty());
        String actual = chapter().text;
        if (page.has("glyphReference")) {
            JSONObject reference = new JSONObject(read(folder.resolve(page.getString("glyphReference"))));
            StringBuilder visible = new StringBuilder();
            int count = 0;
            for (int i = 0; i < actual.length(); i++) {
                if (actual.charAt(i) != '\uFFFC') { visible.append(actual.charAt(i)); continue; }
                int index = actual.charAt(++i) - 0xE000;
                JSONObject glyph = reference.getJSONObject(chapter().glyphs.get(index));
                byte[] image = Files.readAllBytes(folder.resolve(glyph.getString("file")));
                byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(image);
                assertEquals("Original glyph image", glyph.getString("sha256"),
                        String.format("%064x", new java.math.BigInteger(1, digest)));
                visible.append(glyph.getString("character"));
                count++;
            }
            assertEquals("Character images retained in the chapter", page.getInt("glyphCount"), count);
            actual = visible.toString();
        }
        checkText(expected, compact(actual));
    }

    @Test
    public void matchesNavigation() throws Exception {
        PageResult.ChapterContent chapter = chapter();
        errors.checkThat("hijacked navigation", chapter.nextHijacked, equalTo(false));
        String nextPage = nullableUrl("nextPage");
        String nextChapter = nullableUrl("nextChapter");
        assertFalse("A single forward step cannot have both destinations", nextPage != null && nextChapter != null);
        errors.checkThat("continuation of this chapter", chapter.nextInChapter, equalTo(nextPage != null));
        errors.checkThat("next page", chapter.nextInChapter ? chapter.nextUrl : null, equalTo(nextPage));
        errors.checkThat("next chapter", chapter.nextInChapter ? null : chapter.nextUrl, equalTo(nextChapter));
        if (page.has("previous")) {
            errors.checkThat("previous page or chapter", chapter.prevUrl, equalTo(page.getString("previous")));
        }
        if (page.has("contents")) checkContents(page.getJSONObject("contents"));
    }

    private void checkContents(JSONObject contents) throws Exception {
        PageResult detail = analyze(contents.getString("url"), contents.getString("input"));
        errors.checkThat("contents page", detail.type, equalTo(PageResult.Type.DETAIL));
        errors.checkThat("book title in contents", compact(detail.book.title), equalTo(compact(bookTitle)));
        if (contents.has("entryUrl")) {
            PageResult browser = sniffer().analyzeReadingPage(detail.url, read(folder.resolve(contents.getString("input"))));
            errors.checkThat("browser reading entry", browser.bookEntryUrls,
                    equalTo(Collections.singletonList(contents.getString("entryUrl"))));
        }
        if (contents.has("count"))
            errors.checkThat("number of chapters in contents", detail.toc.size(), equalTo(contents.getInt("count")));
        for (int i = 0; i + 1 < detail.toc.size(); i++) {
            PageResult.ChapterRef current = detail.toc.get(i);
            if (!current.url.equals(contents.getString("currentUrl"))) continue;
            PageResult.ChapterRef next = detail.toc.get(i + 1);
            errors.checkThat("current chapter in contents", compact(current.title), equalTo(compact(contents.getString("currentTitle"))));
            errors.checkThat("next chapter in contents", next.url, equalTo(contents.getString("nextUrl")));
            errors.checkThat("next title in contents", compact(next.title), equalTo(compact(contents.getString("nextTitle"))));
            return;
        }
        errors.addError(new AssertionError("Missing chapter pair in " + detail.url));
    }

    private String nullableUrl(String key) throws Exception {
        Object value = page.get(key); // Missing expectations fail, explicit null means no such link.
        return value == JSONObject.NULL ? null : page.getString(key);
    }

    private static String compact(String text) {
        return text.replaceAll("(?U)\\s+", "");
    }

    private void checkText(String expected, String actual) {
        if (expected.equals(actual)) return;
        int at = 0;
        while (at < Math.min(expected.length(), actual.length()) && expected.charAt(at) == actual.charAt(at)) at++;
        errors.addError(new AssertionError("body differs at character " + at + " (expected length "
                + expected.length() + ", actual " + actual.length() + "). Expected <" + excerpt(expected, at)
                + ">, got <" + excerpt(actual, at) + ">"));
    }

    private static String excerpt(String text, int at) {
        return text.substring(at, Math.min(text.length(), at + 20));
    }
}
