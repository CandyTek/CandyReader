package com.rc.novelreader.browser;

import com.rc.novelreader.App;

import java.io.IOException;

/** Only AdFilterLists publishes handles. Request threads always finish with the old handle before it is freed. */
final class FilterEngine implements AutoCloseable {
    static { System.loadLibrary("candy_adblock"); }

    private static long active;
    private long pending;
    private static native long build(byte[][] lists, byte[] resources, int[] counts);
    private static native void free(long handle);
    private static native String check(long handle, String url, String source, String type, String method);
    private static native String cosmetics(long handle, String url);

    FilterEngine(byte[][] lists, int[] counts) throws IOException {
        pending = build(lists, AdFilterLists.read(App.I.getAssets().open("adblock/resources.json")), counts);
        if (pending == 0) throw new IOException("Filter compilation failed");
    }

    void publish() {
        synchronized (FilterEngine.class) {
            long old = active;
            active = pending;
            pending = 0;
            free(old);
        }
    }

    @Override public void close() {
        if (pending != 0) free(pending);
        pending = 0;
    }

    static synchronized String match(String url, String source, String type, String method) {
        return active == 0 ? null : check(active, url, source, type, method);
    }

    static synchronized String pageRules(String url) {
        return active == 0 ? null : cosmetics(active, url);
    }
}
