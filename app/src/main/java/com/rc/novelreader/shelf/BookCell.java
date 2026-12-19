package com.rc.novelreader.shelf;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;

/** Keep the chapter count directly beneath the title, even when other titles use two lines. */
public final class BookCell extends LinearLayout {
    private TextView title, sub, category, badge;
    private float progressWidth;

    public BookCell(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClipChildren(false);
    }

    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        title = findViewById(R.id.title);
        sub = findViewById(R.id.sub);
        category = findViewById(R.id.bookCategory);
        badge = findViewById(R.id.badge);
        // Every book in a row needs the same line budget. Use a two-digit count in this locale.
        String count = getResources().getQuantityString(R.plurals.chapters_count, 10, 10);
        progressWidth = sub.getPaint().measureText(getResources().getString(R.string.shelf_unread, count));
    }

    void bind(Book b, String description) {
        setTag(b);
        title.setText(b.title);
        findViewById(R.id.pinned).setVisibility(b.pinned ? VISIBLE : GONE);
        bindProgress(b);
        category.setText(description);
        category.setVisibility(description.isEmpty() ? INVISIBLE : VISIBLE);
        badge.setVisibility(b.newCount > 0 ? VISIBLE : GONE);
        if (b.newCount > 0) badge.setText(getResources().getString(R.string.new_badge, b.newCount));
        Covers.load(findViewById(R.id.cover), b);
    }

    private void bindProgress(Book b) {
        if (b.chapterCount == 0) sub.setText(R.string.chapters_loading);
        else if (b.curIdx == 0 && b.curOffset == 0) {
            String count = getResources().getQuantityString(R.plurals.chapters_count, b.chapterCount, b.chapterCount);
            int format = sub.getMaxLines() == 2 ? R.string.shelf_unread_stacked : R.string.shelf_unread;
            sub.setText(b.finished ? count : getResources().getString(format, count));
        } else {
            sub.setText(getResources().getString(R.string.shelf_chapter, Math.min(b.curIdx + 1, b.chapterCount), b.chapterCount));
        }
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int lines = MeasureSpec.getSize(widthSpec) < progressWidth ? 2 : 1;
        if (sub.getMaxLines() != lines) {
            sub.setMaxLines(lines);
            if (getTag() instanceof Book) bindProgress((Book) getTag());
        }
        super.onMeasure(widthSpec, heightSpec);
        // GridView takes the last cell as the row height. Reserve unused lines below the
        // metadata so short and long titles have the same scroll and touch bounds.
        if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) {
            int extra = title.getLineCount() == 1 ? title.getLineHeight() : 0;
            if (lines == 2 && sub.getLineCount() == 1) extra += sub.getLineHeight();
            setMeasuredDimension(getMeasuredWidth(), getMeasuredHeight() + extra);
        }
    }
}
