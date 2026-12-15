package com.rc.updater;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Numeric releases, with optional alpha/beta/rc sequence. Reject unrelated tags and malformed suffixes. */
final class ReleaseVersion implements Comparable<ReleaseVersion> {
    private static final Pattern FORMAT = Pattern.compile(
            "[vV]?([0-9]{1,9}(?:\\.[0-9]{1,9}){1,3})(?:-(alpha|beta|rc)(?:[.-]?([0-9]{1,9}))?)?");
    private final String base;
    final String stage;
    private final int sequence;

    private ReleaseVersion(Matcher m) {
        base = m.group(1);
        stage = m.group(2);
        sequence = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
    }

    static ReleaseVersion parse(String tag) {
        Matcher m = FORMAT.matcher(tag == null ? "" : tag);
        return m.matches() ? new ReleaseVersion(m) : null;
    }

    @Override public int compareTo(ReleaseVersion other) {
        int n = Versions.compare(base, other.base);
        if (n != 0) return n;
        if (stage == null) return other.stage == null ? 0 : 1;
        if (other.stage == null) return -1;
        n = stage.compareTo(other.stage); // alpha, beta, rc
        return n != 0 ? n : Integer.compare(sequence, other.sequence);
    }
}
