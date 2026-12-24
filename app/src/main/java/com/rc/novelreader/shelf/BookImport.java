package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.app.FragmentManager;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.data.LocalBooks.PdfMode;
import com.rc.novelreader.data.PdfText;
import com.rc.novelreader.reader.ReaderActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Imports one file at a time. Keep even large scan queues inside their host, out of Intent extras. */
public final class BookImport extends Fragment {
    interface Host {
        void showImportProgress(String message);
        default void importFinished() {}
    }

    private static final String TAG = "bookImport";
    // Scans can select thousands of files. Leave room for other windows and fragments in saved state.
    private static final int MAX_SAVED_CHARS = 64000;
    private ArrayList<Uri> files;
    private final ArrayList<String> failures = new ArrayList<>();
    private int index, skipped;
    private PdfMode mode = PdfMode.ASK, batchPdfMode = PdfMode.ASK;
    private String batchId, name = "", error;
    private long result;
    private boolean running, interrupted;
    private AlertDialog dialog;

    static <T extends Activity & Host> void start(T activity, List<Uri> selected) {
        FragmentManager manager = activity.getFragmentManager();
        manager.executePendingTransactions();
        BookImport task = (BookImport) manager.findFragmentByTag(TAG);
        if (task != null && task.index < task.files.size()) {
            task.files.addAll(selected);
            return;
        }
        BookImport next = new BookImport();
        next.files = new ArrayList<>(selected);
        manager.beginTransaction().add(next, TAG).commit();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setRetainInstance(true);
        if (files == null) {
            // Process recreation, including upgrades from the old picker arguments.
            Bundle src = state != null && state.containsKey("files") ? state : getArguments();
            ArrayList<Uri> restored = src == null ? null : src.getParcelableArrayList("files");
            files = restored == null ? new ArrayList<>() : new ArrayList<>(restored);
            if (files.isEmpty() && src != null && src.containsKey("uri")) files.add(src.getParcelable("uri"));
            if (files.isEmpty()) {
                interrupted = true;
                return;
            }
            if (getArguments() != null) batchId = getArguments().getString("batch");
        }
        if (state != null) {
            batchId = state.getString("batch", batchId);
            index = state.getInt("index");
            skipped = state.getInt("skipped");
            mode = PdfMode.valueOf(state.getString("mode", "ASK"));
            batchPdfMode = PdfMode.valueOf(state.getString("batchMode", "ASK"));
            result = state.getLong("result");
            name = state.getString("name", "");
            error = state.getString("error");
            if (state.containsKey("failures")) failures.addAll(state.getStringArrayList("failures"));
        }
        if (batchId == null) batchId = UUID.randomUUID().toString();
        if (index < files.size() && result == 0 && error == null) load(mode);
    }

    @Override public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        // Rotation retains this instance. For very large queues, only a killed process interrupts the
        // import. Never replay the whole queue or crash when Android parcels the activity state.
        int budget = MAX_SAVED_CHARS;
        for (Uri file : files) if ((budget -= file.toString().length() + 32) < 0) return;
        for (String failure : failures) if ((budget -= failure.length() + 8) < 0) return;
        out.putParcelableArrayList("files", new ArrayList<>(files));
        out.putString("batch", batchId);
        out.putInt("index", index);
        out.putInt("skipped", skipped);
        out.putStringArrayList("failures", new ArrayList<>(failures));
        out.putString("mode", mode.name());
        out.putString("batchMode", batchPdfMode.name());
        out.putLong("result", result);
        out.putString("name", name);
        out.putString("error", error);
    }

    @Override public void onResume() {
        super.onResume();
        if (interrupted) {
            App.toast(getString(R.string.sh_import_interrupted));
            finish();
            return;
        }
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
        Uri uri = files.get(index);
        String importId = batchId + ":" + index;
        progress(null);
        App.IO.execute(() -> {
            String filename = LocalBooks.displayName(App.I, uri);
            App.MAIN.post(() -> {
                name = filename;
                progress(null);
            });
            try {
                long id = LocalBooks.importFile(App.I, uri, filename, importId, selected, (page, total) ->
                        App.MAIN.post(() -> progress(App.I.getString(R.string.pdf_converting_page, page, total))));
                App.MAIN.post(() -> complete(id, null));
            } catch (Exception | OutOfMemoryError e) {
                String message = e.getMessage() == null ? e.toString() : e.getMessage();
                App.MAIN.post(() -> complete(-1, message));
            }
        });
    }

    private void progress(String page) {
        if (!isResumed() || !running) return;
        String text = files.size() > 1 ? getString(R.string.sh_import_progress, index + 1, files.size())
                : getString(R.string.sh_importing);
        if (!name.isEmpty()) text += " · " + name;
        ((Host) getActivity()).showImportProgress(page == null ? text : text + "\n" + page);
    }

    private void complete(long id, String message) {
        running = false;
        result = id;
        error = message;
        if (isResumed()) update();
    }

    private void update() {
        if (running) {
            progress(null);
            return;
        }
        Activity activity = getActivity();
        ((Host) activity).showImportProgress(null);
        if (index == files.size()) {
            String summary = getString(R.string.sh_import_summary, index - skipped - failures.size(), failures.size(), skipped);
            if (failures.isEmpty()) {
                App.toast(summary);
                finish();
            } else {
                dialog = new AlertDialog.Builder(activity).setTitle(summary).setMessage(TextUtils.join("\n\n", failures))
                        .setPositiveButton(R.string.ok, (d, w) -> finish()).setOnCancelListener(d -> finish()).show();
            }
        } else if (result == LocalBooks.CHOOSE_PDF_MODE && batchPdfMode != PdfMode.ASK) {
            load(batchPdfMode);
        } else if (result == LocalBooks.CHOOSE_PDF_MODE || (error != null && mode == PdfMode.TEXT)) {
            choosePdfMode(activity);
        } else if (files.size() == 1) {
            if (error == null) ReaderActivity.start(activity, result, -1);
            else App.toast(getString(R.string.sh_import_failed, error));
            finish();
        } else advance();
    }

    private void choosePdfMode(Activity activity) {
        boolean batch = files.size() > 1;
        AlertDialog.Builder choice = new AlertDialog.Builder(activity)
                .setTitle(error == null && batch ? R.string.sh_batch_pdf_mode : R.string.pdf_import_mode)
                .setNegativeButton(batch ? R.string.sh_skip_file : R.string.cancel, (d, w) -> skip())
                .setOnCancelListener(d -> skip());
        if (error != null || !PdfText.supported()) {
            String reason = error == null ? getString(R.string.pdf_text_unavailable) : getString(R.string.sh_import_failed, error);
            choice.setMessage(name + "\n" + reason)
                    .setPositiveButton(R.string.pdf_import_original, (d, w) -> choose(PdfMode.ORIGINAL));
        } else {
            String[] items = {getString(R.string.pdf_import_original), getString(R.string.pdf_import_text)};
            choice.setItems(items, (d, w) -> choose(w == 0 ? PdfMode.ORIGINAL : PdfMode.TEXT));
        }
        dialog = choice.show();
    }

    private void choose(PdfMode choice) {
        if (files.size() > 1 && error == null) batchPdfMode = choice;
        load(choice);
    }

    private void skip() {
        if (files.size() == 1) finish();
        else {
            if (error == null) skipped++;
            advance();
        }
    }

    private void advance() {
        if (error != null) failures.add(name + "\n" + error);
        index++;
        name = "";
        if (index < files.size()) load(PdfMode.ASK);
        else update();
    }

    private void finish() {
        getFragmentManager().beginTransaction().remove(this).commit();
        ((Host) getActivity()).importFinished();
    }
}
