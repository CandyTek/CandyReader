package com.rc.novelreader.browser;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.util.AttributeSet;
import android.widget.GridLayout;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;

/** The same four destinations appear on the start page and in the library. */
public final class LibrarySections extends GridLayout {
    private static final int[] TITLES = {R.string.bookmarks, R.string.history, R.string.downloads, R.string.offline_pages};
    private static final int[] ICONS = {R.drawable.ic_star, R.drawable.ic_history, R.drawable.ic_download, R.drawable.ic_local_page};
    private static final int[] COLORS = {R.color.home_bookmarks, R.color.brand, R.color.home_downloads, R.color.home_offline};
    static final int COUNT = TITLES.length;
    private int fourAcross;
    private TextView[] links;

    public LibrarySections(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    static int title(int section) {
        return TITLES[section];
    }

    static Drawable icon(Context context, int section) {
        int ink = context.getColor(COLORS[section]);
        Drawable plate = context.getDrawable(R.drawable.tile_bg).mutate();
        plate.setTint((ink & 0xFFFFFF) | 0x1B000000);
        Drawable glyph = context.getDrawable(ICONS[section]).mutate();
        glyph.setTint(ink);
        LayerDrawable image = new LayerDrawable(new Drawable[]{plate, glyph});
        int inset = App.dp(11);
        image.setLayerInset(1, inset, inset, inset, inset);
        image.setBounds(0, 0, App.dp(46), App.dp(46));
        return image;
    }

    /** Fall back to two rows when the translated labels or scaled text need more space. */
    void bind(TextView[] links) {
        this.links = links;
        float widest = App.dp(46);
        for (int i = 0; i < links.length; i++) {
            TextView link = links[i];
            LayoutParams lp = new LayoutParams();
            lp.width = 0;
            link.setLayoutParams(lp);
            link.setText(TITLES[i] == R.string.offline_pages ? R.string.home_offline : TITLES[i]);
            link.setContentDescription(link.getContext().getString(TITLES[i]));
            widest = Math.max(widest, link.getPaint().measureText(link.getText().toString())
                    + link.getPaddingLeft() + link.getPaddingRight());
        }
        fourAcross = ((int) Math.ceil(widest) + App.dp(4)) * COUNT;
        removeAllViews();
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        int columns = width >= fourAcross ? COUNT : 2;
        // Both parents use wrap_content for the grid. Its rows must exist before measuring height.
        if (links != null && (getChildCount() == 0 || getColumnCount() != columns)) {
            removeAllViews();
            setColumnCount(columns);
            for (int i = 0; i < links.length; i++) {
                LayoutParams lp = (LayoutParams) links[i].getLayoutParams();
                lp.rowSpec = spec(i / columns);
                lp.columnSpec = spec(i % columns, 1f);
                addView(links[i], lp);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
