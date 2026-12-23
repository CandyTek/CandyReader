package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.util.Texts;
import com.rc.novelreader.util.Urls;

/** Retain the draft across rotation. The callback receives the new host and captures only the input data. */
public final class BookTitleDialog extends Fragment {
    private static final String TAG = "bookInput";
    interface Save { void accept(Activity host, String name); }

    private int heading, start = -1, end;
    private String draft;
    private boolean link;
    private Save save;
    private AlertDialog dialog;
    private EditText input;

    static void show(Activity activity, int heading, String initial, Save save) {
        if (activity.getFragmentManager().findFragmentByTag(TAG) != null) return;
        BookTitleDialog prompt = new BookTitleDialog();
        prompt.heading = heading;
        prompt.link = heading == R.string.sh_import_link;
        prompt.draft = initial;
        prompt.save = save;
        activity.getFragmentManager().beginTransaction().add(prompt, TAG).commit();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setRetainInstance(true);
    }

    @Override public void onResume() {
        super.onResume();
        // The clipboard or page body is deliberately never serialized for process recreation.
        if (save == null) { finish(); return; }
        Activity host = getActivity();
        input = new EditText(host);
        if (link) input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine();
        input.setHint(link ? R.string.sh_link_hint : R.string.sh_book_name);
        input.setText(draft);
        input.setSelectAllOnFocus(!link && start < 0);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        App.numpadEnter(input);
        FrameLayout field = new FrameLayout(host);
        field.setPadding(App.dp(20), App.dp(8), App.dp(20), 0);
        field.addView(input, -1, -2);
        AlertDialog.Builder builder = new AlertDialog.Builder(host).setTitle(heading).setView(field)
                .setNegativeButton(R.string.cancel, (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .setPositiveButton(link ? R.string.sh_import_now : R.string.save, null);
        if (link) builder.setMessage(R.string.sh_link_explain);
        dialog = builder.create();
        if (!link || Texts.empty(draft)) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> submit());
        input.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE && (event == null || event.getKeyCode() != KeyEvent.KEYCODE_ENTER))
                return false;
            if (event == null || event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) submit();
            return true;
        });
        input.requestFocus();
        if (start >= 0 && end >= 0) input.setSelection(start, end);
    }

    private void submit() {
        if (input == null || save == null) return;
        String name = Texts.trim(input.getText().toString());
        if (link) name = Urls.bookAddress(name);
        if (Texts.empty(name)) {
            input.setError(getString(link ? R.string.js_bad_url : R.string.sh_book_name_required));
            return;
        }
        Activity host = getActivity();
        Save action = save;
        finish();
        action.accept(host, name);
    }

    @Override public void onPause() {
        if (input != null) {
            draft = input.getText().toString();
            start = input.getSelectionStart();
            end = input.getSelectionEnd();
            dialog.dismiss();
            dialog = null;
            input = null;
        }
        super.onPause();
    }

    private void finish() {
        save = null;
        if (dialog != null) dialog.dismiss();
        getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
    }
}
