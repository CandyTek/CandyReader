package com.rc.novelreader.browser;

import com.rc.novelreader.BuildConfig;

/** Only AdFilterLists publishes handles. Request threads always finish with the old handle before it is freed. */
final class FilterEngine {
    static { if (BuildConfig.ADBLOCK) System.loadLibrary("candy_adblock"); }

    private static long active;
    static native long build(byte[][] lists, byte[] resources, int[] counts);
    static native void free(long handle);
    private static native String check(long handle, String url, String source, String type, String method);
    private static native String cosmetics(long handle, String url);

    static synchronized void publish(long next) {
        long old = active;
        active = next;
        free(old);
    }

    static synchronized String match(String url, String source, String type, String method) {
        return active == 0 ? null : check(active, url, source, type, method);
    }

    static synchronized String pageRules(String url) {
        return active == 0 ? null : cosmetics(active, url);
    }

    private FilterEngine() {}
}
