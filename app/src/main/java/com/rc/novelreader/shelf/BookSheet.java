package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.data.Library;
import com.rc.novelreader.reader.ReaderActivity;
import com.rc.novelreader.util.Urls;

/** Bottom sheet with a book's details and the main actions: read, add to shelf, cache. */
public final class BookSheet {
    private BookSheet() {}

    public interface PagePicker {
        void start(boolean cover);
    }

    public static void show(final Activity a, final long bookId) {
        show(a, bookId, null);
    }

    public static void show(final Activity a, final long bookId, final PagePicker picker) {
        final Book first = Db.book(bookId);
        if (first == null || a.isFinishing()) return;
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        android.widget.ScrollView content = new android.widget.ScrollView(a);
        a.getLayoutInflater().inflate(R.layout.dialog_book, content, true);
        d.setContentView(content);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(a.getResources().getDisplayMetrics().widthPixels, App.dp(520)), WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.getAttributes().windowAnimations = android.R.style.Animation_InputMethod;
        }
        final TextView title = d.findViewById(R.id.title), author = d.findViewById(R.id.author),
                chapters = d.findViewById(R.id.chapters), source = d.findViewById(R.id.source),
                intro = d.findViewById(R.id.intro), btnShelf = d.findViewById(R.id.btnShelf),
                btnRead = d.findViewById(R.id.btnRead), btnCache = d.findViewById(R.id.btnCache);
        final ImageView cover = d.findViewById(R.id.cover);
        d.findViewById(R.id.bookQr).setOnClickListener(v -> showQr(a, first));
        btnCache.setVisibility(first.local() ? View.GONE : View.VISIBLE);
        if (picker != null) {
            cover.setContentDescription(a.getString(R.string.pick_cover));
            cover.setOnClickListener(v -> { d.dismiss(); picker.start(true); });
            title.setOnClickListener(v -> { d.dismiss(); picker.start(false); });
        }

        final Runnable bind = () -> {
            Book b = Db.book(bookId);
            if (b == null) return;
            title.setText(b.title);
            author.setText(b.author.isEmpty() ? a.getString(R.string.unknown_author) : a.getString(R.string.author_label, b.author));
            int cached = Db.cachedCount(bookId);
            chapters.setText(b.chapterCount == 0 ? a.getString(R.string.chapters_loading)
                    : a.getString(R.string.cached_info, b.chapterCount, cached));
            source.setText(b.local() ? a.getString(R.string.local_book) : a.getString(R.string.source_label, Urls.host(b.detailUrl)));
            ((TextView) d.findViewById(R.id.bookStatus)).setText(a.getString(b.finished ? R.string.sh_finished : R.string.sh_unfinished)
                    + " · " + (b.rating == 0 ? a.getString(R.string.sh_unrated) : a.getString(R.string.sh_stars, b.rating)));
            intro.setText(b.intro);
            intro.setVisibility(b.intro.isEmpty() ? View.GONE : View.VISIBLE);
            btnShelf.setText(b.inShelf ? R.string.checked_discovery : R.string.add_to_shelf);
            btnShelf.setAlpha(b.inShelf ? 0.5f : 1f);
            boolean started = b.curIdx > 0 || b.curOffset > 0;
            btnRead.setText(started ? R.string.continue_reading : R.string.start_reading);
            Covers.load(cover, b);
        };
        bind.run();

        final Events.Listener listener = (type, id) -> {
            if (id == bookId || id == 0) bind.run();
        };
        Events.add(listener);
        d.setOnDismissListener(x -> Events.remove(listener));

        btnShelf.setOnClickListener(v -> {
            Book b = Db.book(bookId);
            if (b == null || b.inShelf) return;
            Library.setShelf(bookId, true);
            App.toast(a.getString(R.string.added_to_shelf));
            bind.run();
        });
        btnRead.setOnClickListener(v -> {
            if (a instanceof ShelfActivity) ReaderActivity.startFromShelf(a, bookId, cover);
            else ReaderActivity.start(a, bookId, -1);
            d.dismiss();
        });
        btnCache.setOnClickListener(v -> {
            Book b = Db.book(bookId);
            if (b == null) return;
            DownloadService.choose(a, b, 0, -1);
        });
        d.show();
    }

    private static void showQr(Activity a, Book book) {
        String value = book.local() ? book.title : Library.originalPage(book.id);
        if (value.isEmpty()) value = book.title;
        try {
            com.google.zxing.common.BitMatrix matrix = new com.google.zxing.qrcode.QRCodeWriter().encode(value,
                    com.google.zxing.BarcodeFormat.QR_CODE, 512, 512, java.util.Collections.singletonMap(
                            com.google.zxing.EncodeHintType.CHARACTER_SET, "UTF-8"));
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(512, 512, android.graphics.Bitmap.Config.ARGB_8888);
            int[] row = new int[512];
            for (int y = 0; y < 512; y++) {
                for (int x = 0; x < 512; x++) row[x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                bitmap.setPixels(row, 0, 512, 0, y, 512, 1);
            }
            ImageView image = new ImageView(a);
            image.setImageBitmap(bitmap);
            image.setAdjustViewBounds(true);
            image.setMaxHeight(Math.min(App.dp(300), a.getResources().getDisplayMetrics().heightPixels / 2));
            image.setContentDescription(value);
            new android.app.AlertDialog.Builder(a).setTitle(R.string.book_qr).setView(image)
                    .setMessage(value).setPositiveButton(R.string.ok, null).show();
        } catch (com.google.zxing.WriterException | IllegalArgumentException e) {
            App.toast(a.getString(R.string.open_failed, e.getMessage()));
        }
    }
}
