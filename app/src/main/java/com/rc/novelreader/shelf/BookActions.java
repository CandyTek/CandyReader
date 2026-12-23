package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.BottomSheet;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Library;

import static com.rc.novelreader.App.dp;

/** Long-press actions. Ratings update in place so the next action can use the new value. */
final class BookActions {
    interface Rating { void set(int stars); }

    private final Activity activity;
    private final Dialog dialog;
    private final LinearLayout panel, grid;
    private final int columns, ripple;
    private LinearLayout row;

    BookActions(Activity a, Book book, Rating rating) {
        this(a, book.title, book.local() ? 3 : 4, book);
        addRating(a, book, rating);
    }

    BookActions(Activity a, String bookTitle, int columns) {
        this(a, bookTitle, columns, null);
    }

    private BookActions(Activity a, String bookTitle, int columns, Book book) {
        activity = a;
        this.columns = columns;
        TypedValue value = new TypedValue();
        a.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
        ripple = value.resourceId;
        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(16), dp(14), dp(12));
        dialog = BottomSheet.create(a, panel);
        TextView title = new TextView(a);
        title.setText(bookTitle);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER);
        LinearLayout heading = new LinearLayout(a);
        heading.setGravity(Gravity.CENTER);
        heading.addView(title, new LinearLayout.LayoutParams(-2, -2, 1));
        if (book != null) {
            ImageButton edit = new ImageButton(a);
            edit.setImageResource(R.drawable.ic_note);
            edit.setColorFilter(a.getColor(R.color.brand));
            edit.setBackgroundResource(ripple);
            edit.setPadding(dp(11), dp(11), dp(11), dp(11));
            edit.setContentDescription(a.getString(R.string.sh_rename_book));
            edit.setOnClickListener(v -> run(() -> BookTitleDialog.show(a, R.string.sh_rename_book,
                    book.title, (host, name) -> Library.renameBook(book.id, name))));
            heading.addView(edit, dp(42), dp(42));
        }
        LinearLayout.LayoutParams header = new LinearLayout.LayoutParams(-2, -2);
        header.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(heading, header);
        ScrollView scroll = new ScrollView(a);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(grid);
    }

    private void addRating(Activity a, Book book, Rating rating) {
        LinearLayout stars = new LinearLayout(a);
        stars.setGravity(Gravity.CENTER);
        stars.setPadding(0, dp(6), 0, dp(6));
        grid.addView(stars);
        ImageButton[] buttons = new ImageButton[5];
        Runnable refresh = () -> {
            for (int i = 0; i < buttons.length; i++) {
                boolean on = i < book.rating;
                ImageButton star = buttons[i];
                star.setSelected(on);
                star.setImageResource(on ? R.drawable.ic_star : R.drawable.ic_star_border);
                star.setColorFilter(on ? 0xFFDB901A : a.getColor(R.color.text_secondary));
                star.setContentDescription(book.rating == i + 1 ? a.getString(R.string.sh_clear_rating)
                        : a.getString(R.string.sh_stars, i + 1));
            }
        };
        for (int i = 0; i < buttons.length; i++) {
            int score = i + 1;
            ImageButton star = buttons[i] = new ImageButton(a);
            star.setBackgroundResource(ripple);
            star.setOnClickListener(v -> {
                rating.set(book.rating == score ? 0 : score);
                refresh.run();
            });
            stars.addView(star, dp(48), dp(48));
        }
        refresh.run();
        View divider = new View(a);
        divider.setBackgroundColor(a.getColor(R.color.divider));
        grid.addView(divider, -1, dp(1));
    }

    void add(int icon, int label, Runnable action) {
        if (row == null || row.getChildCount() == columns) {
            row = new LinearLayout(activity);
            row.setBaselineAligned(false);
            row.setWeightSum(columns);
            grid.addView(row);
        }
        TextView tile = new TextView(activity);
        tile.setText(label);
        tile.setTextSize(12);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(2), dp(14), dp(2), dp(10));
        tile.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        tile.setCompoundDrawableTintList(ColorStateList.valueOf(activity.getColor(R.color.brand)));
        tile.setCompoundDrawablePadding(dp(6));
        tile.setBackgroundResource(ripple);
        tile.setOnClickListener(v -> run(action));
        row.addView(tile, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void run(Runnable action) {
        dialog.dismiss();
        action.run();
    }

    void show() {
        dialog.show();
    }

    void show(Runnable remove) {
        TextView button = new TextView(activity);
        button.setText(R.string.remove_book);
        button.setTextColor(0xFFB33737);
        button.setTextSize(15);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(0, dp(8), 0, dp(8));
        GradientDrawable pink = new GradientDrawable();
        pink.setCornerRadius(dp(14));
        pink.setColor(0xFFFFEAEA);
        button.setBackground(pink);
        button.setForeground(activity.getDrawable(ripple));
        button.setOnClickListener(v -> run(remove));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        panel.addView(button, lp);
        dialog.show();
    }
}
