package com.rc.novelreader.reader;

import android.content.Context;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rc.novelreader.App;

/** Keep a row of weighted actions at one type size, even with long labels at large font scales. */
public final class ReaderButtonRow extends LinearLayout {
    private final TextPaint measure = new TextPaint();
    private float preferred;

    public ReaderButtonRow(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (getChildCount() > 0 && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
            if (preferred == 0) preferred = ((TextView) getChildAt(0)).getTextSize();
            int space = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            float needed = 0;
            for (int i = 0; i < getChildCount(); i++) {
                TextView button = (TextView) getChildAt(i);
                if (button.getVisibility() == GONE) continue;
                LayoutParams lp = (LayoutParams) button.getLayoutParams();
                int padding = button.getPaddingLeft() + button.getPaddingRight();
                space -= lp.leftMargin + lp.rightMargin + Math.max(App.dp(10), padding + App.dp(2));
                measure.set(button.getPaint());
                measure.setTextSize(preferred);
                needed += measure.measureText(button.getText().toString());
            }
            // Leave the requested size alone whenever it fits. On rotation, restore it from preferred.
            float size = preferred;
            if (needed > space && needed > 0) {
                float fitted = (float) Math.floor(preferred * space / needed);
                size = Math.min(preferred, Math.max(App.dp(11), fitted));
            }
            for (int i = 0; i < getChildCount(); i++) {
                TextView button = (TextView) getChildAt(i);
                if (button.getTextSize() != size) button.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
