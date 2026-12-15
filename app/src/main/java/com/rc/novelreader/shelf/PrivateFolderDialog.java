package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.PrivateFolder;

import java.security.GeneralSecurityException;

public final class PrivateFolderDialog {
    private PrivateFolderDialog() {}

    public static void open(Activity a, Runnable after) {
        if (PrivateFolder.unlocked()) after.run();
        else prompt(a, false, after);
    }

    static void changePassword(Activity a) {
        prompt(a, true, () -> App.toast(a.getString(R.string.sh_password_saved)));
    }

    private static void prompt(Activity a, boolean change, Runnable after) {
        PrivateFolder attempt = new PrivateFolder();
        boolean setup = !attempt.configured();
        ScrollView scroll = new ScrollView(a);
        LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(App.dp(22), App.dp(8), App.dp(22), 0);
        scroll.addView(form);
        EditText current = setup ? null : field(form, change ? R.string.sh_current_password : R.string.password);
        EditText next = setup || change ? field(form, R.string.sh_new_password) : null;
        EditText confirm = next == null ? null : field(form, R.string.sh_confirm_password);
        ProgressBar progress = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        form.addView(progress);
        AlertDialog.Builder builder = new AlertDialog.Builder(a).setView(scroll)
                .setTitle(setup ? R.string.sh_set_password : change ? R.string.sh_change_password : R.string.sh_private)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(next == null ? R.string.sh_unlock : R.string.save, null);
        if (setup) builder.setMessage(R.string.sh_private_hint);
        AlertDialog dialog = builder.show();
        View submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        EditText[] fields = {current, next, confirm};
        submit.setOnClickListener(v -> {
            if (current != null && empty(current)) return;
            if (next != null) {
                if (empty(next)) return;
                if (!TextUtils.equals(next.getText(), confirm.getText())) {
                    confirm.requestFocus();
                    confirm.setError(a.getString(R.string.sh_password_mismatch));
                    return;
                }
            }
            char[] password = read(current), replacement = read(next);
            submit.setEnabled(false);
            progress.setVisibility(View.VISIBLE);
            for (EditText field : fields) if (field != null) field.setEnabled(false);
            App.IO.execute(() -> {
                int error = 0;
                try {
                    if (!attempt.verify(password, replacement)) error = R.string.sh_password_wrong;
                } catch (GeneralSecurityException e) {
                    error = R.string.sh_password_failed;
                }
                final int result = error;
                App.MAIN.post(() -> {
                    if (a.isDestroyed() || a.isFinishing() || !dialog.isShowing()) return;
                    if (result == R.string.sh_password_wrong && current != null) {
                        submit.setEnabled(true);
                        progress.setVisibility(View.GONE);
                        for (EditText field : fields) if (field != null) field.setEnabled(true);
                        current.requestFocus();
                        current.selectAll();
                        current.setError(a.getString(result));
                        return;
                    }
                    dialog.dismiss();
                    if (result == 0 && attempt.unlock()) after.run();
                    else App.toast(a.getString(R.string.sh_password_failed));
                });
            });
        });
    }

    private static EditText field(LinearLayout form, int hint) {
        EditText field = new EditText(form.getContext());
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setSaveEnabled(false);
        field.setHint(hint);
        form.addView(field);
        return field;
    }

    private static boolean empty(EditText field) {
        if (TextUtils.getTrimmedLength(field.getText()) > 0) return false;
        field.requestFocus();
        field.setError(field.getContext().getString(R.string.sh_password_empty));
        return true;
    }

    private static char[] read(EditText field) {
        if (field == null) return null;
        char[] chars = new char[field.length()];
        field.getText().getChars(0, chars.length, chars, 0);
        return chars;
    }
}
