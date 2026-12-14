package com.rc.novelreader.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TocSwipeTest {
    private final TocSwipe swipe = new TocSwipe(2, 16);

    @Test public void startsOnlyAtTheLeftEdgeIncludingTheBandInsideSystemBack() {
        swipe.start(60, 100, false, 0, true);
        assertFalse(swipe.claim(200, 100));
        swipe.start(60, 100, false, 32, true);
        assertTrue(swipe.claim(200, 100));
        swipe.start(10, 100, false, 32, false);
        assertFalse(swipe.claim(200, 100));
    }

    @Test public void leavesTapsBrightnessScrollingAndPageTurnsAlone() {
        swipe.start(10, 100, false, 0, true);
        assertFalse(swipe.claim(23, 110));
        assertTrue(swipe.claim(40, 110));
        swipe.start(10, 100, false, 0, true);
        assertFalse(swipe.claim(18, 65));
        assertFalse(swipe.claim(200, 64));
        swipe.start(44, 100, false, 0, true);
        assertFalse(swipe.claim(20, 100));
        assertFalse(swipe.claim(180, 100));
        swipe.start(10, 100, false, 0, true);
        swipe.cancel();
        assertFalse(swipe.claim(210, 100));
    }

    @Test public void followsTheFingerAndCanBeDrawnBackAfterCrossingTheThreshold() {
        swipe.start(10, 100, false, 0, true);
        assertTrue(swipe.claim(50, 100));
        assertEquals(0.5f, swipe.fraction(310, 600), 0);
        assertEquals(1, swipe.fraction(910, 600), 0);
        assertEquals(0, swipe.fraction(0, 600), 0);
        assertTrue(swipe.shouldOpen(170, 600, 0));
        assertFalse(swipe.shouldOpen(100, 600, 0));
        assertFalse(swipe.shouldOpen(310, 600, -1600));
    }

    @Test public void flickNeedsSomeTravelAndShortWindowsNeedLess() {
        swipe.start(0, 100, false, 0, true);
        assertTrue(swipe.claim(32, 100));
        assertFalse(swipe.shouldOpen(32, 600, 2000));
        assertTrue(swipe.shouldOpen(70, 600, 2000));
        assertTrue(swipe.shouldOpen(125, 400, 0));
        assertTrue(swipe.shouldOpen(165, 1040, 0));
    }

    @Test public void closesFromAnywhereButKeepsVerticalListScrolling() {
        swipe.start(500, 100, true, 0, false);
        assertFalse(swipe.claim(490, 150));
        assertFalse(swipe.claim(190, 150));
        swipe.start(500, 100, true, 0, false);
        assertTrue(swipe.claim(440, 100));
        assertEquals(0.75f, swipe.fraction(350, 600), 0);
        assertTrue(swipe.shouldOpen(400, 600, 0));
        assertFalse(swipe.shouldOpen(300, 600, 0));
        assertFalse(swipe.shouldOpen(400, 600, -1800));
        assertTrue(swipe.shouldOpen(300, 600, 1800));
    }
}
