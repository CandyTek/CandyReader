package com.rc.novelreader.reader;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;

import java.util.ArrayList;
import java.util.List;

/** The book reader and temporary web reader share display preferences and their live preview. */
public final class ReaderDisplayPanel extends ScrollView {
    private List<ReaderPrefs.Theme> themeList = new ArrayList<>();
    private Runnable changed;
    interface ThemeEditor { void edit(ReaderPrefs.Theme theme); }
    private ThemeEditor editor;

    public ReaderDisplayPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private void fitDisplayRows() {
        LinearLayout[] rows = {findViewById(R.id.brightRow), findViewById(R.id.sizeRow), findViewById(R.id.spacingRow)};
        int width = App.dp(72);
        for (LinearLayout row : rows) {
            TextView label = (TextView) row.getChildAt(0);
            width = Math.max(width, (int) Math.ceil(label.getPaint().measureText(label.getText().toString())) + App.dp(6));
        }
        for (LinearLayout row : rows) row.getChildAt(0).getLayoutParams().width = width;
        // Move labels above their controls together before the brightness slider becomes too short.
        TextView system = findViewById(R.id.brightSystem);
        int minWidth = width + (int) Math.ceil(system.getPaint().measureText(system.getText().toString()))
                + system.getPaddingLeft() + system.getPaddingRight() + App.dp(120);
        addOnLayoutChangeListener((panel, l, t, r, b, ol, ot, or, ob) -> {
            boolean stack = r - l - panel.getPaddingLeft() - panel.getPaddingRight() < minWidth;
            for (LinearLayout row : rows) row.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        });
    }

    void setup(Runnable changed, Runnable applyWindowPrefs) {
        this.changed = changed;
        setClipToOutline(true);
        fitDisplayRows();
        SeekBar bright = findViewById(R.id.brightSeek);
        bright.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (!fromUser) return;
                ReaderPrefs.brightness = Math.max(1, progress);
                applyWindowPrefs.run();
                findViewById(R.id.brightSystem).setSelected(false);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                ReaderPrefs.save();
            }
        });
        findViewById(R.id.brightSystem).setOnClickListener(v -> {
            ReaderPrefs.brightness = ReaderPrefs.brightness < 0 ? 50 : -1;
            changed.run();
        });
        click(R.id.fontMinus, () -> ReaderPrefs.textSp = Math.max(12, ReaderPrefs.textSp - 1));
        click(R.id.fontPlus, () -> ReaderPrefs.textSp = Math.min(40, ReaderPrefs.textSp + 1));
        click(R.id.lineMinus, () -> ReaderPrefs.linePct = Math.max(110, ReaderPrefs.linePct - 10));
        click(R.id.linePlus, () -> ReaderPrefs.linePct = Math.min(250, ReaderPrefs.linePct + 10));
        click(R.id.modeCover, () -> ReaderPrefs.mode = PageView.COVER);
        click(R.id.modeSlide, () -> ReaderPrefs.mode = PageView.SLIDE);
        click(R.id.modeNone, () -> ReaderPrefs.mode = PageView.NONE);
        click(R.id.modeScroll, () -> ReaderPrefs.mode = PageView.SCROLL);
        click(R.id.modeCurl, () -> ReaderPrefs.mode = PageView.CURL);
        click(R.id.optVolume, () -> ReaderPrefs.volumeKeys = !ReaderPrefs.volumeKeys);
        findViewById(R.id.optFont).setVisibility(GONE);
        findViewById(R.id.optLayout).setVisibility(GONE);
        App.IO.execute(Backgrounds::papers);
    }

    void enableEditing(Runnable fonts, Runnable layout, ThemeEditor editor) {
        this.editor = editor;
        findViewById(R.id.optFont).setVisibility(VISIBLE);
        findViewById(R.id.optLayout).setVisibility(VISIBLE);
        findViewById(R.id.optFont).setOnClickListener(v -> fonts.run());
        findViewById(R.id.optLayout).setOnClickListener(v -> layout.run());
    }

    /** One dot per theme; the user's own can be edited with a long press, "+" makes a new one. */
    void rebuildThemes() {
        LinearLayout row = findViewById(R.id.themeRow);
        row.removeAllViews();
        themeList = ReaderPrefs.themes();
        for (final ReaderPrefs.Theme t : themeList) {
            ImageView dot = new ImageView(getContext());
            dot.setScaleType(ImageView.ScaleType.CENTER);
            dot.setContentDescription(t.name.isEmpty() ? getContext().getString(R.string.reader_theme_number, row.getChildCount() + 1) : t.name);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(App.dp(46), App.dp(34));
            lp.setMargins(App.dp(5), 0, App.dp(5), 0);
            row.addView(dot, lp);
            dot.setOnClickListener(v -> {
                ReaderPrefs.select(t);
                changed.run();
            });
            if (editor != null) dot.setOnLongClickListener(v -> {
                if (!t.custom()) return false;
                editor.edit(t);
                return true;
            });
        }
        if (editor == null) return;
        TextView plus = new TextView(getContext());
        plus.setText(R.string.rd_plus);
        plus.setContentDescription(getContext().getString(R.string.rd_new_theme));
        plus.setGravity(android.view.Gravity.CENTER);
        plus.setTextColor(0xFFE8ECE9);
        plus.setTextSize(18);
        plus.setBackgroundResource(R.drawable.chip_bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(App.dp(46), App.dp(34));
        lp.setMargins(App.dp(5), 0, App.dp(5), 0);
        row.addView(plus, lp);
        plus.setOnClickListener(v -> editor.edit(null));
    }

    private void click(int id, final Runnable change) {
        findViewById(id).setOnClickListener(v -> {
            change.run();
            changed.run();
        });
    }

    void bindValues() {
        if (themeList.isEmpty()) rebuildThemes();
        ((TextView) findViewById(R.id.fontValue)).setText(String.valueOf(ReaderPrefs.textSp));
        ((TextView) findViewById(R.id.lineValue)).setText(String.format(java.util.Locale.US, "%.1f", ReaderPrefs.linePct / 100f));
        findViewById(R.id.modeCover).setSelected(ReaderPrefs.mode == PageView.COVER);
        findViewById(R.id.modeSlide).setSelected(ReaderPrefs.mode == PageView.SLIDE);
        findViewById(R.id.modeNone).setSelected(ReaderPrefs.mode == PageView.NONE);
        findViewById(R.id.modeScroll).setSelected(ReaderPrefs.mode == PageView.SCROLL);
        findViewById(R.id.modeCurl).setSelected(ReaderPrefs.mode == PageView.CURL);
        findViewById(R.id.optVolume).setSelected(ReaderPrefs.volumeKeys);
        findViewById(R.id.brightSystem).setSelected(ReaderPrefs.brightness < 0);
        ((SeekBar) findViewById(R.id.brightSeek)).setProgress(ReaderPrefs.brightness < 0 ? 50 : ReaderPrefs.brightness);
        LinearLayout row = findViewById(R.id.themeRow);
        for (int i = 0; i < themeList.size() && i < row.getChildCount(); i++) {
            ReaderPrefs.Theme t = themeList.get(i);
            boolean on = t.key.equals(ReaderPrefs.themeKey);
            ImageView dot = (ImageView) row.getChildAt(i);
            if (dot.getBackground() != null && dot.isSelected() == on) continue;
            dot.setSelected(on);
            dot.setImageResource(on ? R.drawable.ic_theme_check : 0);
            dot.setColorFilter(t.fg);
            GradientDrawable d = new GradientDrawable();
            d.setCornerRadius(App.dp(17));
            // a texture or picture shows as a shaded dot
            if (!t.paper.isEmpty() || !t.image.isEmpty()) {
                d.setOrientation(GradientDrawable.Orientation.TL_BR);
                d.setColors(new int[]{t.bg, android.graphics.Color.rgb(android.graphics.Color.red(t.bg) * 5 / 6,
                        android.graphics.Color.green(t.bg) * 5 / 6, android.graphics.Color.blue(t.bg) * 4 / 5)});
            } else d.setColor(t.bg);
            d.setStroke(App.dp(on ? 2 : 1), on ? getContext().getColor(R.color.reader_accent) : 0x55FFFFFF);
            dot.setBackground(d);
        }
    }
}
