package com.rc.novelreader.shelf;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;

/** The live browser and its return snapshot should move at the same speed as the window animations.
 * Drive both layers from one frame clock so Animator duration scale never applies a second factor. */
public final class BrowserSlide implements ViewTreeObserver.OnPreDrawListener, Choreographer.FrameCallback {
    private static final int DIM = 38;
    private static final int DURATION_MS = 300;

    public static long duration(Context context) {
        float scale = Settings.Global.getFloat(context.getContentResolver(),
                Settings.Global.TRANSITION_ANIMATION_SCALE, 1f);
        return Math.max(0, Math.round(DURATION_MS * scale));
    }

    private View card;
    private Drawable background;
    private Runnable cleanup;
    private Interpolator curve;
    private boolean entering;
    private long start, durationNanos;

    public void start(View card, Drawable background, boolean entering, long durationMs, Runnable cleanup) {
        this.card = card;
        this.entering = entering;
        this.background = background;
        this.cleanup = cleanup;
        curve = AnimationUtils.loadInterpolator(card.getContext(), android.R.interpolator.fast_out_slow_in);
        start = -1;
        durationNanos = durationMs * 1_000_000L;
        // A reordered window can stay hidden for several frames. Start with its first draw.
        card.getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override public boolean onPreDraw() {
        if (card == null) return true;
        card.getViewTreeObserver().removeOnPreDrawListener(this);
        draw(0);
        Choreographer.getInstance().postFrameCallback(this);
        return true;
    }

    @Override public void doFrame(long now) {
        if (card == null) return;
        if (start < 0) start = now;
        if (now - start >= durationNanos) {
            finish();
            return;
        }
        draw(curve.getInterpolation((float) (now - start) / durationNanos));
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void draw(float progress) {
        float covered = entering ? progress : 1 - progress;
        card.setTranslationX(card.getWidth() * (1 - covered));
        // Entry dims the shelf bitmap over black. Exit fades a black scrim above the live shelf.
        int dim = Math.round(DIM * covered);
        background.setAlpha(entering ? 255 - dim : dim);
    }

    public void finish() {
        if (card == null) return;
        card.getViewTreeObserver().removeOnPreDrawListener(this);
        Choreographer.getInstance().removeFrameCallback(this);
        card.setTranslationX(0);
        card = null;
        background = null;
        cleanup.run();
        cleanup = null;
    }
}
