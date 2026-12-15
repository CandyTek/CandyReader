package com.rc.updater;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class ReleaseTest {
    static final String REPO = "team/reader";
    static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    static final String[] ABIS = {"arm64-v8a", "armeabi-v7a"};
    static final String LITE = "candyreader.apk";
    static final String AD = "candyreader_adblock_arm64.apk";
    static final String ALL = "candyreader_all_arm64.apk";

    static JSONObject asset(String name) throws Exception {
        return new JSONObject().put("name", name).put("size", 1234567).put("digest", "sha256:" + HASH)
                .put("browser_download_url", "https://github.com/" + REPO + "/releases/download/v1.0.1/" + name);
    }

    static JSONObject release(String... names) throws Exception {
        JSONArray files = new JSONArray();
        for (String name : names) files.put(asset(name));
        return new JSONObject().put("tag_name", "v1.0.1").put("assets", files).put("body", "Fixes\n- one");
    }

    static Release parse(Object o) {
        return Release.parse(o.toString(), REPO, "candyreader", false, ABIS);
    }

    @Test public void threeEditionsInEveryOrder() throws Exception {
        String[] files = {LITE, AD, ALL};
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) if (i != j) {
            Release r = parse(release(files[i], "notes.txt", files[j], files[3-i-j]));
            assertEquals(LITE, r.find("lite").name);
            assertEquals(ALL, r.find("all").name);
            assertEquals(AD, r.find("adblock").name);
            assertEquals(3, r.packages.size());
            assertEquals("https://github.com/team/reader/releases/tag/v1.0.1", r.page);
            assertEquals("Fixes\n- one", r.notes);
            assertEquals(1234567, r.find("lite").size);
            assertEquals(HASH, r.find("lite").sha256);
        }
    }

    @Test public void preferDeviceOrderThenUniversalNeverAnotherEdition() throws Exception {
        String universal = "candyreader_all.apk";
        String arm32 = "candyreader_all_arm32.apk";
        String x86 = "candyreader_all_x86_64.apk";
        JSONObject r = release(universal, arm32, ALL, x86);
        assertEquals(ALL, parse(r).find("all").name);
        assertNull(parse(r).find("lite"));
        assertEquals(arm32, parse(release(arm32, LITE)).find("all").name);
        assertEquals(universal, parse(release(universal, x86)).find("all").name);
        assertNull(parse(release(LITE, AD, x86)).find("all"));
        assertEquals(x86, Release.parse(r.toString(), REPO, "candyreader", false,
                new String[]{"x86_64", "arm64-v8a"}).find("all").name);
        assertNull(parse(release(AD, LITE, "other_all_arm64.apk")).find("all"));
        assertNull(parse(release("candyreader_all_debug.apk")).find("all"));
    }

    @Test public void invalidOrAmbiguousFilesAreNotOffers() throws Exception {
        assertTrue(parse(release(ALL, ALL)).packages.isEmpty());
        for (JSONObject a : new JSONObject[]{asset(ALL).put("digest", "bad"), asset(ALL).put("digest", JSONObject.NULL),
                asset(ALL).put("size", -1), asset(ALL).put("size", 3_000_000_000L), asset(ALL).put("state", "open"),
                asset(ALL).put("browser_download_url", "http://insecure.example/file.apk"),
                asset(ALL).put("browser_download_url", "https://example.org/file.apk"),
                asset(ALL).put("browser_download_url", asset(LITE).getString("browser_download_url"))}) {
            assertTrue(parse(release().put("assets", new JSONArray().put(a))).packages.isEmpty());
        }
        assertEquals("", parse(release().put("body", JSONObject.NULL)).notes);
    }

    @Test public void rejectsInvalidOrUnpublishedAnswers() throws Exception {
        assertNull(parse("<html>error</html>"));
        assertNull(parse(new JSONObject().put("message","not found")));
        assertNull(parse(release().put("draft", true)));
        assertNull(parse(release().put("prerelease", true)));
        assertNull(parse(release().put("tag_name", "v2.0.0-rc1")));
        assertNull(parse(release().put("tag_name", "other-app-8")));
        assertNull(parse(release().put("tag_name", "v1.0.1/extra")));
    }

    @Test public void channelsAndSemanticOrder() throws Exception {
        JSONArray list = new JSONArray().put(release().put("tag_name", "2.0.0-beta.10").put("prerelease", true))
                .put(release()).put(release().put("tag_name", "2.0.0-beta.2").put("prerelease", true))
                .put(release().put("tag_name", "3.0").put("draft",true));
        Release stable = parse(list);
        assertEquals("v1.0.1", stable.tag);
        assertTrue(stable.compare("1.0.0") > 0);
        assertTrue(stable.compare("1.0.1-rc9") > 0);
        assertEquals(0, stable.compare("1.0.1"));
        assertTrue(stable.compare("1.0.10") < 0);
        Release preview = Release.parse(list.toString(), REPO, "candyreader", true, ABIS);
        assertEquals("2.0.0-beta.10", preview.tag);
        assertTrue(preview.compare("2.0.0-rc1") < 0);
        assertTrue(preview.compare("2.0.0-alpha42") > 0);
    }
}
