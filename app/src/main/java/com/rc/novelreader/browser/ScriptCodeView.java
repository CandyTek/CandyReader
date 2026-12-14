package com.rc.novelreader.browser;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.rc.novelreader.App;
import com.rc.novelreader.R;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keep source lines intact and bound the cost of painting large scripts. */
final class ScriptCodeView extends EditText {
    private final Paint numbers = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int gutter = App.dp(50);
    private final Runnable paintCode = this::highlight;
    private static final Pattern TOKENS = Pattern.compile(
            "(//[^\\n]*|/\\*[\\s\\S]*?\\*/)|(\"[^\"\\n]*\"|'[^'\\n]*'|\\x60[^\\x60]*\\x60)"
            + "|\\b(?:function|return|var|let|const|class|new|if|else|for|of|while|break|continue|async|await|throw|try|catch|true|false|null|undefined|this|typeof|switch|case|default|import|export)\\b");
    private static class Color extends ForegroundColorSpan {
        Color(int color) { super(color); }
    }

    ScriptCodeView(Context c, String source) {
        super(c);
        setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        setHorizontallyScrolling(true);
        setTypeface(Typeface.MONOSPACE);
        setGravity(Gravity.TOP | Gravity.START);
        setTextDirection(TEXT_DIRECTION_LTR);
        setTextSize(14);
        setTextColor(c.getColor(R.color.text_primary));
        setBackgroundColor(c.getColor(R.color.surface));
        setPadding(gutter + App.dp(6), App.dp(8), App.dp(8), App.dp(16));
        setHint(R.string.script_return_hint);
        numbers.setTextSize(getTextSize() * .8f);
        numbers.setTextAlign(Paint.Align.RIGHT);
        numbers.setTypeface(Typeface.MONOSPACE);
        setText(source);
        setSelection(0);
        addTextChangedListener(new ScriptEditor.Watcher() {
            int pos;
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                pos = count == 1 && s.charAt(start) == '\n' ? start : -1;
            }
            @Override public void afterTextChanged(Editable s) {
                int at = pos;
                pos = -1;
                if (at > 0) {
                    int from = at;
                    while (from > 0 && s.charAt(from - 1) != '\n') from--;
                    int end = from;
                    while (end < at && (s.charAt(end) == ' ' || s.charAt(end) == '\t')) end++;
                    String pad = s.subSequence(from, end).toString() + (s.charAt(at - 1) == '{' ? "  " : "");
                    if (!pad.isEmpty()) s.insert(at + 1, pad);
                }
                repaint();
            }
        });
        post(paintCode);
    }

    private void repaint() {
        removeCallbacks(paintCode);
        postDelayed(paintCode, 140);
    }

    @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
        super.onScrollChanged(x, y, oldX, oldY);
        if (paintCode != null && y != oldY) repaint();
    }

    private void highlight() {
        Layout l = getLayout();
        if (l == null) return;
        Editable s = getText();
        int start = Math.max(0, l.getLineStart(l.getLineForVertical(getScrollY())) - 1024);
        int end = Math.min(s.length(), start + 24000);
        for (Color span : s.getSpans(0, s.length(), Color.class)) s.removeSpan(span);
        Matcher m = TOKENS.matcher(s.subSequence(start, end).toString());
        for (int n = 0; n < 1500 && m.find(); n++) {
            int color = m.group(1) != null ? 0xff718175 : m.group(2) != null ? 0xffa04622 : 0xff3158b5;
            s.setSpan(new Color(color), start + m.start(), start + m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        Layout l = getLayout();
        if (l == null) return;
        int x = getScrollX(), y = getScrollY();
        numbers.setColor(getContext().getColor(R.color.field_bg));
        c.drawRect(x, y, x + gutter, y + getHeight(), numbers);
        numbers.setColor(getContext().getColor(R.color.text_secondary));
        for (int i = l.getLineForVertical(y); i <= l.getLineForVertical(y + getHeight()); i++)
            c.drawText(Integer.toString(i + 1), x + gutter - App.dp(6), getTotalPaddingTop() + l.getLineBaseline(i), numbers);
    }

    void insert(String text) {
        requestFocus();
        int a = getSelectionStart(), b = getSelectionEnd();
        getText().replace(Math.min(a,b), Math.max(a,b), text);
    }

    void jump() {
        EditText n = new EditText(getContext());
        n.setInputType(InputType.TYPE_CLASS_NUMBER);
        new AlertDialog.Builder(getContext()).setTitle(R.string.js_jump).setView(n)
                .setPositiveButton(R.string.ok, (d,w) -> {
                    try {
                        int i = Integer.parseInt(n.getText().toString());
                        requestFocus();
                        setSelection(getLayout().getLineStart(Math.max(0, Math.min(getLineCount(), i) - 1)));
                    } catch (NumberFormatException ignored) {}
                }).setNegativeButton(R.string.cancel, null).show();
    }

    void find() {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        EditText needle = new EditText(getContext()), replacement = new EditText(getContext());
        needle.setHint(R.string.search);
        replacement.setHint(R.string.rd_replace);
        box.addView(needle);
        box.addView(replacement);
        new AlertDialog.Builder(getContext()).setTitle(R.string.js_find).setView(box)
                .setPositiveButton(R.string.js_next, (d,w) -> locate(needle, null))
                .setNeutralButton(R.string.js_replace_all, (d,w) -> locate(needle, replacement))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void locate(EditText needle, EditText replacement) {
        String key = needle.getText().toString(), source = getText().toString();
        if (key.isEmpty()) return;
        int at = source.indexOf(key, getSelectionEnd());
        if (at < 0) at = source.indexOf(key);
        if (at < 0) { App.toast(getContext().getString(R.string.js_no_match)); return; }
        requestFocus();
        if (replacement == null) setSelection(at, at + key.length());
        else {
            String value = replacement.getText().toString();
            if (value.length() > key.length()) {
                long size = source.length();
                for (int i = source.indexOf(key); i >= 0; i = source.indexOf(key, i + key.length()))
                    if ((size += value.length() - key.length()) > 1024 * 1024) {
                        App.toast(getContext().getString(R.string.script_file_limit)); return;
                    }
            }
            getText().replace(0, length(), source.replace(key, value));
        }
    }
}
