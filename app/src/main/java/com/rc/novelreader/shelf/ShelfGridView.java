package com.rc.novelreader.shelf;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.GridView;

/** Let a drag begin in the shelf's edge padding as well as on a book. */
public final class ShelfGridView extends GridView {
    public ShelfGridView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && getChildCount() > 0
                && (canScrollList(-1) || canScrollList(1))) {
            // A fling can still own the next frame after hitting its limit. End it before
            // GridView assigns the new touch, otherwise a short inward drag can be swallowed.
            if (!canScrollList(-1) || !canScrollList(1)) smoothScrollBy(0, 0);
            View first = getChildAt(0), last = getChildAt(getChildCount() - 1);
            float y = event.getY();
            View edge = y < first.getTop() ? first : y >= last.getBottom() ? last : null;
            if (edge != null) {
                // GridView looks for a row on DOWN to arm scrolling. Supply one for
                // interception only. The actual touch, hit test and fling keep their
                // original coordinates, so an empty-space tap cannot select a book.
                MotionEvent down = MotionEvent.obtain(event);
                down.setLocation(edge.getLeft() + edge.getWidth() / 2f,
                        y < first.getTop() ? edge.getTop() : edge.getBottom() - 1);
                try {
                    return super.onInterceptTouchEvent(down);
                } finally {
                    down.recycle();
                }
            }
        }
        return super.onInterceptTouchEvent(event);
    }
}
