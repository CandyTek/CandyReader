package com.rc.novelreader.reader;

/** One drag, in pixels. The first movement outside touch slop decides who owns the whole gesture. */
final class TocSwipe {
    private final float density;
    private final int slop;
    private float startX, startY;
    private boolean opening, tracking;

    TocSwipe(float density, int slop) {
        this.density = density;
        this.slop = slop;
    }

    boolean start(float x, float y, boolean open, int backInset, boolean enabled) {
        startX = x;
        startY = y;
        opening = !open;
        // Leave an accessible strip inside Android's Back gesture without excluding system gestures.
        tracking = open || (enabled && x < backInset + 24 * density);
        return tracking;
    }

    boolean claim(float x, float y) {
        if (!tracking) return false;
        float dx = distance(x), dy = Math.abs(y - startY);
        if (Math.max(Math.abs(dx), dy) <= slop) return false;
        tracking = false;
        // Match PageView's horizontal test on the edge. In the list give scrolling more leeway.
        return opening ? dx > dy : dx > dy * 1.3f;
    }

    void cancel() {
        tracking = false;
    }

    private float distance(float x) {
        return opening ? x - startX : startX - x;
    }

    float fraction(float x, int width) {
        float moved = Math.max(0, Math.min(1, distance(x) / Math.max(1, width)));
        return opening ? moved : 1 - moved;
    }

    boolean shouldOpen(float x, int width, float velocityX) {
        float dx = distance(x), speed = opening ? velocityX : -velocityX;
        boolean commit = speed > -600 * density && (dx >= Math.min(width * 0.3f, 80 * density)
                || (dx >= 32 * density && speed > 600 * density));
        return opening ? commit : !commit;
    }
}
