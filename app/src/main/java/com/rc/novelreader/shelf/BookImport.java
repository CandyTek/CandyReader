package com.rc.novelreader.shelf;

import android.app.AlertDialog;
import android.app.Fragment;
import android.net.Uri;
import android.os.Bundle;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.data.LocalBooks.PdfMode;
import com.rc.novelreader.data.PdfText;
import com.rc.novelreader.reader.ReaderActivity;

/** Keeps the import and its pending mode choice across shelf rotations. */
public final class BookImport extends Fragment {
    private PdfMode mode;
    private long result;
    private String error;
    private boolean running;
    private AlertDialog dialog;

    static void start(ShelfActivity shelf, Uri uri) {
        BookImport task = new BookImport();
        Bundle args = new Bundle();
        args.putParcelable("uri", uri);
        task.setArguments(args);
        shelf.getFragmentManager().beginTransaction().add(task, null).commit();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setRetainInstance(true);
        mode = state == null ? PdfMode.ASK : PdfMode.valueOf(state.getString("mode"));
        if (state != null) {
            result = state.getLong("result");
            error = state.getString("error");
        }
        if (result == 0 && error == null) load(mode);
    }

    @Override public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("mode", mode.name());
        out.putLong("result", result);
        out.putString("error", error);
    }

    @Override public void onResume() {
        super.onResume();
        update();
    }

    @Override public void onPause() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
        super.onPause();
    }

    private void load(PdfMode selected) {
        mode = selected;
        running = true;
        error = null;
        result = 0;
        Uri uri = getArguments().getParcelable("uri");
        if (isResumed()) ((ShelfActivity) getActivity()).showImportProgress(true);
        App.IO.execute(() -> {
            try {
                long id = LocalBooks.importFile(App.I, uri, selected, (page, total) ->
                        App.MAIN.post(() -> {
                            if (running && isResumed()) ((ShelfActivity) getActivity()).showImportPage(page, total);
                        }));
                App.MAIN.post(() -> complete(id, null));
            } catch (Exception | OutOfMemoryError e) {
                String message = e.getMessage() == null ? e.toString() : e.getMessage();
                App.MAIN.post(() -> complete(-1, message));
            }
        });
    }

    private void complete(long id, String message) {
        running = false;
        result = id;
        error = message;
        if (isResumed()) update();
    }

    private void update() {
        ShelfActivity shelf = (ShelfActivity) getActivity();
        shelf.showImportProgress(running);
        if (running) return;
        if (result == LocalBooks.CHOOSE_PDF_MODE || (error != null && mode == PdfMode.TEXT)) {
            AlertDialog.Builder choice = new AlertDialog.Builder(shelf).setTitle(R.string.pdf_import_mode)
                    .setNegativeButton(R.string.cancel, (d, w) -> finish())
                    .setOnCancelListener(d -> finish());
            if (error != null || !PdfText.supported()) {
                choice.setMessage(error != null ? getString(R.string.sh_import_failed, error)
                        : getString(R.string.pdf_text_unavailable))
                        .setPositiveButton(R.string.pdf_import_original, (d, w) -> load(PdfMode.ORIGINAL));
            } else {
                String[] items = {getString(R.string.pdf_import_original), getString(R.string.pdf_import_text)};
                choice.setItems(items, (d, w) -> load(w == 0 ? PdfMode.ORIGINAL : PdfMode.TEXT));
            }
            dialog = choice.show();
            return;
        }
        finish();
        if (error == null) ReaderActivity.start(shelf, result, -1);
        else App.toast(getString(R.string.sh_import_failed, error));
    }

    private void finish() {
        getFragmentManager().beginTransaction().remove(this).commit();
    }
}
