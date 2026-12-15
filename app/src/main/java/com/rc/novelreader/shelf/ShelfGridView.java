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
            View first = getChildAt(0), last = getChildAt(getChildCount() - 1);
            // With clipToPadding=false the edge row is fully visible before canScrollList
            // reaches its limit. Stop the last fling frame from undoing a new inward drag.
            if ((getFirstVisiblePosition() == 0 && first.getTop() >= 0)
                    || (getLastVisiblePosition() == getCount() - 1 && last.getBottom() <= getHeight())) {
                smoothScrollBy(0, 0);
            }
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
