package com.rc.novelreader.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;

import com.rc.novelreader.App;
import com.rc.novelreader.R;

/** The tools panel and Settings edit the same integer WebView text zoom. */
public final class WebTextSize {
    private static final int MIN = 50, MAX = 200, DEFAULT = 100;

    private WebTextSize() {}

    public interface Preview {
        void apply(int zoom);
    }

    public static int percent() {
        return Math.max(MIN, Math.min(MAX, App.prefs().getInt("text_zoom", DEFAULT)));
    }

    private static int parse(EditText input) {
        try {
            int zoom = Integer.parseInt(input.getText().toString());
            if (zoom >= MIN && zoom <= MAX) return zoom;
        } catch (NumberFormatException ignored) {}
        return -1;
    }

    public static void show(Activity activity, Preview preview) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(App.dp(20), App.dp(8), App.dp(20), App.dp(8));
        EditText number = new EditText(activity);
        number.setInputType(InputType.TYPE_CLASS_NUMBER);
        number.setImeOptions(EditorInfo.IME_ACTION_DONE);
        number.setGravity(Gravity.CENTER);
        number.setSelectAllOnFocus(true);
        number.setText(String.valueOf(percent()));
        number.setContentDescription(activity.getString(R.string.web_font_size));
        box.addView(number);
        SeekBar bar = new SeekBar(activity);
        bar.setMax(MAX - MIN);
        bar.setProgress(percent() - MIN);
        box.addView(bar, new LinearLayout.LayoutParams(-1, App.dp(48)));
        String range = activity.getString(R.string.web_font_size_range, MIN, MAX);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.web_font_size)
                .setMessage(range).setView(box)
                .setPositiveButton(R.string.ok, null)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(activity.getString(R.string.web_font_percent, DEFAULT),
                        (d, w) -> App.prefs().edit().putInt("text_zoom", DEFAULT).apply())
                .create();
        // Back, Cancel and tapping outside restore the saved value after a live preview.
        dialog.setOnDismissListener(d -> preview.apply(percent()));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int zoom = parse(number);
            if (zoom < 0) {
                number.setError(range);
                number.requestFocus();
                return;
            }
            App.prefs().edit().putInt("text_zoom", zoom).apply();
            dialog.dismiss();
        });
        number.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
        number.addTextChangedListener(new TextWatcher() {
            @Override public void afterTextChanged(Editable s) {
                int zoom = parse(number);
                if (zoom < 0) return;
                bar.setProgress(zoom - MIN);
                preview.apply(zoom);
            }
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int progress, boolean fromUser) {
                if (!fromUser) return;
                number.setText(String.valueOf(MIN + progress));
                number.setSelection(number.length());
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
    }
}
