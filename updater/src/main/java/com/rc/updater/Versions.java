package com.rc.updater;

/** Loose numeric comparison retained for userscript headers. Release tags use ReleaseVersion. */
public final class Versions {
    private Versions() {}

    /**
     * Compares the numbers in two versions part by part ("v1.10" is newer than "1.9", "1.0" equals "1.0.0").
     * Anything that is not a digit only separates the parts.
     */
    public static int compare(String a, String b) {
        String[] x = parts(a), y = parts(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    public static boolean newer(String candidate, String installed) {
        return compare(candidate, installed) > 0;
    }

    private static String[] parts(String v) {
        String s = v == null ? "" : v.replaceAll("^[^0-9]+", "");
        return s.isEmpty() ? new String[0] : s.split("[^0-9]+");
    }

    private static long num(String s) {
        try {
            return Long.parseLong(s.length() > 15 ? s.substring(0, 15) : s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
