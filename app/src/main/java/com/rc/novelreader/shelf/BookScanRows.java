package com.rc.novelreader.shelf;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.BookFiles.Entry;

import java.text.DateFormat;
import java.text.NumberFormat;
import java.util.Date;

/** File metadata only. Use the same binary units for display and the minimum size filter. */
final class BookScanRows extends BaseAdapter {
    private final Context context;
    private final BookScan scan;
    private final String[] types;
    private final DateFormat dates = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
    private final NumberFormat sizes = NumberFormat.getNumberInstance();

    BookScanRows(Context context, BookScan scan, String[] types) {
        this.context = context;
        this.scan = scan;
        this.types = types;
        sizes.setMaximumFractionDigits(2);
    }

    @Override public int getCount() { return scan.visible.size(); }
    @Override public Entry getItem(int position) { return scan.visible.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override public View getView(int position, View recycled, ViewGroup parent) {
        Row row = recycled == null ? new Row() : (Row) recycled;
        row.bind(getItem(position));
        return row;
    }

    private String size(long bytes) {
        if (bytes < 1024) return context.getString(R.string.sh_scan_bytes, bytes);
        boolean mb = bytes >= 1024 * 1024;
        return sizes.format(bytes / (mb ? 1048576d : 1024d)) + " "
                + context.getString(mb ? R.string.sh_scan_mb : R.string.sh_scan_kb);
    }

    private final class Row extends LinearLayout {
        private final TextView icon = new TextView(context);
        private final TextView name = new TextView(context);
        private final TextView info = new TextView(context);
        private final TextView folder = new TextView(context);
        private final CheckBox check = new CheckBox(context);
        private Entry entry;

        Row() {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(App.dp(14), App.dp(10), App.dp(10), App.dp(10));
            icon.setBackgroundResource(R.drawable.ic_scan_file);
            icon.setGravity(Gravity.CENTER);
            icon.setPadding(0, App.dp(9), 0, 0);
            icon.setTextColor(context.getColor(R.color.surface));
            icon.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 10);
            icon.setTypeface(Typeface.DEFAULT_BOLD);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, App.dp(44), App.dp(46));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(VERTICAL);
            labels.setPadding(App.dp(12), 0, App.dp(6), 0);
            name.setTextColor(context.getColor(R.color.text_primary));
            name.setTextSize(16);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(name, -1, -2);
            info.setTextSize(13);
            info.setTextColor(context.getColor(R.color.text_secondary));
            info.setPadding(0, App.dp(3), 0, App.dp(1));
            labels.addView(info, -1, -2);
            folder.setTextSize(12);
            folder.setTextColor(context.getColor(R.color.text_secondary));
            folder.setSingleLine();
            folder.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            labels.addView(folder, -1, -2);
            addView(labels, new LayoutParams(0, -2, 1));
            check.setFocusable(false);
            check.setClickable(false);
            addView(check);
        }

        void bind(Entry book) {
            if (entry != book) {
                entry = book;
                int color;
                switch (book.format) {
                    case TXT: color = R.color.brand; break;
                    case EPUB: color = R.color.home_offline; break;
                    case DOCX: color = R.color.home_downloads; break;
                    default: color = R.color.badge;
                }
                icon.setBackgroundTintList(ColorStateList.valueOf(context.getColor(color)));
                icon.setText(types[book.format.ordinal()]);
                name.setText(book.file.getName());
                String date = book.modified > 0 ? dates.format(new Date(book.modified))
                        : context.getString(R.string.sh_scan_unknown_date);
                info.setText(context.getString(R.string.sh_scan_size_date, size(book.size), date));
                folder.setText(book.file.getParent());
            }
            check.setChecked(scan.selected.contains(book));
        }
    }
}
