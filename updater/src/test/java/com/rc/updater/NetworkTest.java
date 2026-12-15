package com.rc.updater;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class NetworkTest {
    @Rule public TemporaryFolder dir = new TemporaryFolder();

    private final Release.Apk apk = new Release.Apk("1.1", "lite", "universal", "app.apk", "https://test.invalid",
            "bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721", 6);

    static HttpURLConnection reply(int status, String range, String body) throws IOException {
        return new HttpURLConnection(new URL("https://test.invalid")) {
            @Override public int getResponseCode() { return status; }
            @Override public String getHeaderField(String name) {
                if ("Retry-After".equals(name)) return "120";
                if ("Content-Range".equals(name)) return range;
                return null;
            }
            @Override public InputStream getInputStream() {
                return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
            }
            @Override public boolean usingProxy() { return false; }
            @Override public void connect() {}
            @Override public void disconnect() {}
        };
    }

    private File fetch(UpdateHttp.Source http) throws IOException {
        return new Transfer().download(apk, dir.getRoot(), http, pc -> {});
    }

    private void interrupt() {
        assertThrows(IOException.class, () -> fetch((url, pos) -> reply(200, null, "abc")));
    }

    @Test public void resumesAndRechecksCacheWithoutAnotherRequest() throws Exception {
        interrupt();
        File file = fetch((url, pos) -> {
            assertEquals(3, pos);
            return reply(206, "bytes 3-5/6", "def");
        });
        assertArrayEquals("abcdef".getBytes(), Files.readAllBytes(file.toPath()));
        assertEquals(file, fetch((url, pos) -> { throw new AssertionError(); }));
        Files.write(file.toPath(), "abcdef".toUpperCase().getBytes());
        assertThrows(Transfer.Corrupt.class, () -> fetch((url, pos) -> { throw new AssertionError(); }));
        assertFalse(file.exists());
    }

    @Test public void fullResponseReplacesPartial() throws Exception {
        interrupt();
        assertEquals(6, fetch((url, pos) -> reply(200, null, "abcdef")).length());
    }

    @Test public void wrongOffsetOrSizeNeverAppends() throws Exception {
        interrupt();
        assertThrows(Transfer.Corrupt.class, () -> fetch((url, pos) -> reply(206, "bytes 2-5/6", "cdef")));
        assertThrows(Transfer.Corrupt.class, () -> fetch((url, pos) -> reply(200, null, "abcdefg")));
        assertThrows(Transfer.Corrupt.class, () -> fetch((url, pos) -> reply(200, null, "abcdeg")));
        assertThrows(IOException.class, () -> fetch((url, pos) -> reply(404, null, "abcdef")));
        assertEquals(0, dir.getRoot().list().length);
    }

    @Test public void cancellationStopsBeforeNetwork() {
        Transfer t = new Transfer();
        t.cancel();
        assertThrows(InterruptedIOException.class, () -> t.download(apk, dir.getRoot(),
                (url, pos) -> { throw new AssertionError(); }, pc -> {}));
    }

    @Test public void interruptedDownloadCannotBeReusedForDifferentHash() throws Exception {
        interrupt();
        Release.Apk other = new Release.Apk("1.2", "lite", "universal", "app.apk", "https://test.invalid",
                ReleaseTest.HASH, 6);
        List<Long> offsets = new ArrayList<>();
        assertThrows(Transfer.Corrupt.class, () -> new Transfer().download(other, dir.getRoot(), (url, pos) -> {
            offsets.add(pos);
            return reply(200, null, "abcdef");
        }, pc -> {}));
        assertEquals(Long.valueOf(0), offsets.get(0));
        assertEquals(0, dir.getRoot().list().length);
    }

    @Test public void rangeRejectedThenManualRetryStartsClean() throws Exception {
        interrupt();
        assertThrows(UpdateHttp.Status.class, () -> fetch((url, pos) -> reply(416, null, "")));
        assertEquals(6, fetch((url, pos) -> {
            assertEquals(0, pos);
            return reply(200, null, "abcdef");
        }).length());
    }

    @Test public void rejectsCleartextAndCredentialsBeforeNetwork() {
        assertThrows(IOException.class, () -> UpdateHttp.open("http://test.invalid/file", 0));
        assertThrows(IOException.class, () -> UpdateHttp.open("https://user@test.invalid/file", 0));
    }

    @Test public void automaticIndexOnlyWhenEnabledAndRespectsRetryAfter() throws Exception {
        String json = ReleaseTest.release(ReleaseTest.LITE).toString();
        List<String> calls = new ArrayList<>();
        ReleaseSource source = new ReleaseSource(ReleaseTest.REPO, "candyreader", ReleaseTest.ABIS, (url, pos) -> {
            calls.add(url);
            return url.endsWith("updates.json") ? reply(200, null, json)
                    : reply(429, null, "");
        });
        long now = System.currentTimeMillis();
        assertThrows(UpdateHttp.Status.class, () -> source.check(false, false, 0));
        assertEquals(1, calls.size());
        assertTrue(source.retryAt >= now + 120000);
        assertThrows(ReleaseSource.Unavailable.class, () -> source.check(false, false, source.retryAt));
        assertEquals(1, calls.size());
        assertNotNull(source.check(false, true, source.retryAt).find("lite"));
        assertEquals(2, calls.size());
        assertTrue(calls.get(1).endsWith("/latest/download/updates.json"));
        assertNotNull(source.check(true, true, 0));
        assertEquals(4, calls.size());
        assertTrue(calls.get(2).endsWith("?per_page=20"));
    }

    @Test public void missingEditionDoesNotFetchOtherSources() throws Exception {
        String json = ReleaseTest.release(ReleaseTest.AD).toString();
        List<String> calls = new ArrayList<>();
        ReleaseSource source = new ReleaseSource(ReleaseTest.REPO, "candyreader", ReleaseTest.ABIS, (url, pos) -> {
            calls.add(url);
            return reply(200, null, json);
        });
        assertNull(source.check(false, true, 0).find("lite"));
        assertEquals(1, calls.size());
        assertTrue(calls.get(0).endsWith("/releases/latest"));
    }
}
