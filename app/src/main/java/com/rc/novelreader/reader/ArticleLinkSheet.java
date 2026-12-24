package com.rc.novelreader.reader;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.BottomSheet;
import com.rc.novelreader.R;
import com.rc.novelreader.reader.ArticleLinks.Link;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The full document can contain thousands of chapter links, including controls outside the article. */
final class ArticleLinkSheet extends BaseAdapter {
    final Dialog dialog;
    private final Activity activity;
    private final List<Link> all;
    private final List<Link> rows = new ArrayList<>();
    private final TextView title;

    ArticleLinkSheet(Activity activity, ArticleLinks links, ArticleLinks.Listener listener) {
        this.activity = activity;
        all = links.all;
        LinearLayout panel = column();
        dialog = BottomSheet.create(activity, panel);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        panel.setBackgroundResource(R.drawable.reader_sheet_bg);
        panel.setPadding(0, App.dp(6), 0, App.dp(8));
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        title = label(17, R.color.reader_panel_text);
        title.setPadding(App.dp(20), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton close = new ImageButton(activity);
        close.setImageResource(R.drawable.ic_close);
        close.setContentDescription(activity.getString(R.string.verify_close));
        close.setImageTintList(ColorStateList.valueOf(activity.getColor(R.color.reader_panel_dim)));
        close.setBackgroundColor(0);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, App.dp(52), App.dp(48));
        panel.addView(header);

        EditText search = new EditText(activity);
        search.setHint(R.string.article_search_links);
        search.setSingleLine();
        search.setTextSize(15);
        search.setTextColor(activity.getColor(R.color.reader_panel_text));
        search.setHintTextColor(activity.getColor(R.color.reader_panel_dim));
        search.setBackgroundResource(R.drawable.chip_bg);
        search.setPadding(App.dp(16), 0, App.dp(16), 0);
        search.setImeOptions(EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams field = new LinearLayout.LayoutParams(-1, App.dp(44));
        field.setMargins(App.dp(14), 0, App.dp(14), App.dp(8));
        panel.addView(search, field);

        ListView list = new ListView(activity) {
            @Override protected void onMeasure(int width, int height) {
                int max = getResources().getDisplayMetrics().heightPixels * 3 / 5;
                if (MeasureSpec.getMode(height) != MeasureSpec.UNSPECIFIED)
                    max = Math.min(max, MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        list.setAdapter(this);
        list.setOnItemClickListener((p, v, position, id) -> {
            Link link = getItem(position);
            dialog.dismiss();
            listener.follow(link);
        });
        list.setOnItemLongClickListener((p, v, position, id) -> {
            String url = getItem(position).url;
            if (url.isEmpty()) return false;
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.copy_link), url));
            App.toast(activity.getString(R.string.link_copied));
            return true;
        });
        panel.addView(list, new LinearLayout.LayoutParams(-1, -2, 1));
        TextView empty = label(14, R.color.reader_panel_dim);
        empty.setText(R.string.js_no_match);
        empty.setGravity(Gravity.CENTER);
        panel.addView(empty, -1, App.dp(64));
        list.setEmptyView(empty);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                filter(s.toString().trim().toLowerCase(Locale.ROOT));
                list.setSelection(0);
            }
        });
        filter("");
    }

    private void filter(String query) {
        rows.clear();
        for (Link link : all) {
            if (query.isEmpty() || link.label.toLowerCase(Locale.ROOT).contains(query)
                    || link.url.toLowerCase(Locale.ROOT).contains(query)) rows.add(link);
        }
        title.setText(activity.getString(R.string.article_link_count, rows.size()));
        notifyDataSetChanged();
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView label(int size, int color) {
        TextView label = new TextView(activity);
        label.setTextSize(size);
        label.setTextColor(activity.getColor(color));
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        return label;
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Link getItem(int position) { return rows.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override public View getView(int position, View view, ViewGroup parent) {
        LinearLayout row = (LinearLayout) view;
        if (row == null) {
            row = column();
            row.setPadding(App.dp(20), App.dp(10), App.dp(20), App.dp(10));
            row.setMinimumHeight(App.dp(56));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(label(16, R.color.reader_panel_text));
            row.addView(label(12, R.color.reader_accent));
        }
        Link link = getItem(position);
        TextView name = (TextView) row.getChildAt(0), target = (TextView) row.getChildAt(1);
        if (!link.label.isEmpty()) name.setText(link.label);
        else if (!link.url.isEmpty()) name.setText(link.url);
        else name.setText(activity.getString(R.string.article_control_number, position + 1));
        if (link.jump >= 0) target.setText(R.string.article_in_page);
        else if (link.url.isEmpty()) target.setText(R.string.article_web_control);
        else target.setText(link.url);
        target.setVisibility(link.label.isEmpty() && !link.url.isEmpty() ? View.GONE : View.VISIBLE);
        return row;
    }
}
