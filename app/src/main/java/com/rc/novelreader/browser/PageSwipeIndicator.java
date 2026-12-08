package com.rc.novelreader.browser;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.rc.novelreader.R;

public final class PageSwipeIndicator extends View {
    enum Action {
        BACK(R.drawable.ic_back, 64), FORWARD(R.drawable.ic_forward, 64), REFRESH(R.drawable.ic_refresh, 136);

        final int icon, thresholdDp;

        Action(int icon, int thresholdDp) {
            this.icon = icon;
            this.thresholdDp = thresholdDp;
        }

        float distance(float dx, float dy) {
            switch (this) {
                case BACK: return dx;
                case FORWARD: return -dx;
                default: return dy;
            }
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ring = new RectF();
    private final Drawable[] icons = new Drawable[Action.values().length];
    private final ColorStateList brand, surface;
    private Action action;
    private ValueAnimator animation;
    private float anchorY, progress, exit;
    private boolean ready, committed;

    public PageSwipeIndicator(Context context, AttributeSet attrs) {
        super(context, attrs);
        brand = ColorStateList.valueOf(context.getColor(R.color.brand));
        surface = ColorStateList.valueOf(context.getColor(R.color.surface));
        for (Action item : Action.values()) icons[item.ordinal()] = context.getDrawable(item.icon).mutate();
    }

    void track(Action action, float anchorY, float progress) {
        this.action = action;
        this.anchorY = anchorY;
        this.progress = Math.max(0f, Math.min(1.25f, progress));
        boolean armed = this.progress >= 1f;
        if (armed && !ready) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        ready = armed;
        setVisibility(VISIBLE);
        invalidate();
    }

    void settle(boolean commit) {
        if (action == null) return;
        committed = commit;
        animation = ValueAnimator.ofFloat(0f, 1f);
        animation.setDuration(commit ? 260 : 180);
        animation.setInterpolator(new DecelerateInterpolator());
        animation.addUpdateListener(frame -> {
            exit = frame.getAnimatedFraction();
            if (exit >= 1f) {
                animation = null;
                reset();
            } else invalidate();
        });
        animation.start();
    }

    void reset() {
        if (action == null) return;
        if (animation != null) {
            animation.cancel();
            animation = null;
        }
        action = null;
        exit = 0f;
        ready = committed = false;
        setVisibility(INVISIBLE);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (action == null) return;
        float density = getResources().getDisplayMetrics().density;
        float radius = 21f * density;
        // The badge follows the pull, then offers more resistance beyond the release threshold.
        float fraction = Math.min(progress, 1f);
        float inset = (8f + 27f * fraction + 16f * (progress - fraction)) * density;
        if (!committed) inset -= (inset + radius) * exit;
        float minimumY = radius + 4f * density;
        float x = action == Action.REFRESH ? getWidth() * 0.5f
                : action == Action.BACK ? inset : getWidth() - inset;
        float y = action == Action.REFRESH ? inset
                : Math.max(minimumY, Math.min(getHeight() - minimumY, anchorY));
        float opacity = (0.7f + 0.3f * fraction) * (1f - exit);
        int alpha = Math.round(opacity * 255);
        canvas.save();
        canvas.translate(x, y);
        float scale = 0.8f + 0.2f * fraction;
        if (committed && action != Action.REFRESH) scale += 0.18f * (float) Math.sin(Math.PI * exit);
        canvas.scale(scale, scale);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff000000);
        paint.setAlpha(Math.round(opacity * 42));
        canvas.drawCircle(0, 2f * density, radius + density, paint);
        paint.setColor((ready ? brand : surface).getDefaultColor());
        paint.setAlpha(alpha);
        canvas.drawCircle(0, 0, radius, paint);

        if (!ready) {
            float r = radius - 2.5f * density;
            ring.set(-r, -r, r, r);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(brand.getDefaultColor());
            paint.setAlpha(Math.round(opacity * 46));
            canvas.drawCircle(0, 0, r, paint);
            paint.setAlpha(alpha);
            canvas.drawArc(ring, -90, 360 * fraction, false, paint);
        }

        if (action == Action.REFRESH) canvas.rotate(130 * fraction + (committed ? 230 * exit : 0));
        Drawable icon = icons[action.ordinal()];
        int half = Math.round(11f * density);
        icon.setBounds(-half, -half, half, half);
        icon.setTintList(ready ? surface : brand);
        icon.setAlpha(alpha);
        icon.draw(canvas);
        canvas.restore();
    }
}
