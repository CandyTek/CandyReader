package com.rc.novelreader.shelf;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

/** ImageView with a fixed 3:4 book-cover shape and slightly rounded corners. */
public class CoverView extends ImageView {
    private final Path corners = new Path();
    private final float radius;

    public CoverView(Context c, AttributeSet a) {
        super(c, a);
        radius = 6 * getResources().getDisplayMetrics().density;
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        setClipToOutline(true);
        setElevation(2 * getResources().getDisplayMetrics().density);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        corners.rewind();
        corners.addRoundRect(0, 0, w, h, radius, radius, Path.Direction.CW);
    }

    @Override public void draw(Canvas canvas) {
        if (canvas.isHardwareAccelerated()) {
            super.draw(canvas);
            return;
        }
        // A bitmap snapshot has no RenderNode outline. The parent allows shadows outside
        // the cell, so without this clip CENTER_CROP can also paint across adjacent books.
        int save = canvas.save();
        canvas.clipPath(corners);
        super.draw(canvas);
        canvas.restoreToCount(save);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(w, w * 4 / 3);
    }
}
