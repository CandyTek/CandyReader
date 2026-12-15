package com.rc.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VersionsTest {
    @Test
    public void versionsCompareByNumber() {
        assertTrue(Versions.newer("1.1", "1.0"));
        assertTrue(Versions.newer("v1.10", "1.9"));
        assertTrue(Versions.newer("1.0.1", "1.0"));
        assertTrue(Versions.newer("2.0", "1.9.9"));
        assertFalse(Versions.newer("1.0", "1.0"));
        assertFalse(Versions.newer("1.0.0", "1.0"));
        assertFalse(Versions.newer("v1.0", "1.0"));
        assertFalse(Versions.newer("0.9", "1.0"));
        assertFalse(Versions.newer("", "1.0"));
        assertFalse(Versions.newer("latest", "1.0"));
        assertEquals(0, Versions.compare("release-1.2", "1.2-debug"));
    }

}
