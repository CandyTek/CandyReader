package com.rc.novelreader.reader;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Chapter;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.LocalBooks;
import com.rc.novelreader.data.PrivateFolder;
import com.rc.novelreader.data.ReadingPlaces;
import com.rc.novelreader.shelf.BookOpening;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Keep PDF pages in their original layout, including scans and embedded fonts. */
public final class PdfBookActivity extends Activity {
    private static java.lang.ref.WeakReference<PdfBookActivity> live;

    static boolean bringToFront(android.content.Context context, long id) {
        PdfBookActivity a = live == null ? null : live.get();
        if (a == null || a.isFinishing() || a.isDestroyed() || a.book == null || a.book.id != id) return false;
        context.startActivity(new android.content.Intent(context, PdfBookActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        return true;
    }

    private Book book;
    private List<Chapter> pages;
    private int index, displayed = -1, offset;
    private volatile int sequence;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ScrollView scroll;
    private android.widget.HorizontalScrollView horizontal;
    private boolean enlarged;
    private ImageView image;
    private Button previous, next;
    private TextView label;
    private SeekBar slider;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        book = Db.book(getIntent().getLongExtra("book", -1));
        if (book == null || !book.pdf() || PrivateFolder.locked(book)) { finish(); return; }
        pages = Db.chapters(book.id);
        if (pages.isEmpty()) { finish(); return; }
        int asked = getIntent().getIntExtra("chapter", -1);
        index = Math.max(0, Math.min(pages.size() - 1, state != null ? state.getInt("page") : asked < 0 ? book.curIdx : asked));
        offset = state != null ? state.getInt("offset") : getIntent().getIntExtra("offset", asked < 0 ? book.curOffset : 0);
        setTitle(book.title);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
            getActionBar().setSubtitle(R.string.pdf_zoom);
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(this);
        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        horizontal = new android.widget.HorizontalScrollView(this);
        horizontal.addView(image);
        scroll.addView(horizontal);
        enlarged = state != null && state.getBoolean("zoom");
        image.setContentDescription(getString(R.string.pdf_zoom));
        image.setOnClickListener(v -> {
            enlarged = !enlarged;
            offset = enlarged ? scroll.getScrollY() * 2 : scroll.getScrollY() / 2;
            if (!enlarged) horizontal.scrollTo(0, 0);
            render();
        });
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        slider = new SeekBar(this);
        slider.setMax(pages.size() - 1);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) label.setText(getString(R.string.pdf_page, p + 1, pages.size()));
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { go(s.getProgress()); }
        });
        root.addView(slider);
        LinearLayout bar = new LinearLayout(this);
        previous = new Button(this);
        previous.setText(R.string.pdf_previous);
        previous.setOnClickListener(v -> go(index - 1));
        bar.addView(previous);
        label = new TextView(this);
        label.setGravity(Gravity.CENTER);
        bar.addView(label, new LinearLayout.LayoutParams(0, -1, 1));
        next = new Button(this);
        next.setText(R.string.pdf_next);
        next.setOnClickListener(v -> go(index + 1));
        bar.addView(next);
        root.addView(bar);
        setContentView(root);
        if (state == null) BookOpening.show(this, book);
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r - l > 0 && r - l != or - ol) render();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        if (book == null || isFinishing()) return;
        if (!PrivateFolder.unlocked() && PrivateFolder.locked(Db.book(book.id))) { finish(); return; }
        live = new java.lang.ref.WeakReference<>(this);
        App.prefs().edit().putLong("reader_last", book.id).putLong("reader_front", book.id).apply();
    }

    private void go(int page) {
        if (page < 0 || page >= pages.size() || page == index) return;
        index = page;
        offset = 0;
        horizontal.scrollTo(0, 0);
        render();
    }

    private void render() {
        int seq = ++sequence, page = index, width = scroll.getWidth() * (enlarged ? 2 : 1);
        previous.setEnabled(page > 0);
        next.setEnabled(page + 1 < pages.size());
        slider.setProgress(page);
        label.setText(getString(R.string.pdf_page, page + 1, pages.size()));
        worker.execute(() -> {
            if (seq != sequence) return;
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(LocalBooks.pdfFile(book.id), ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer pdf = new PdfRenderer(fd); PdfRenderer.Page source = pdf.openPage(page)) {
                double ratio = source.getHeight() / (double) source.getWidth();
                int w = Math.max(1, (int) Math.min(Math.min(width, 2048), Math.min(4096 / ratio, Math.sqrt(3000000 / ratio))));
                Bitmap bitmap = Bitmap.createBitmap(w, Math.max(1, (int) (w * ratio)), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                source.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                App.MAIN.post(() -> {
                    if (seq != sequence || isDestroyed()) { bitmap.recycle(); return; }
                    image.getLayoutParams().width = width;
                    image.getLayoutParams().height = Math.max(1, (int) Math.min(100000, width * ratio));
                    image.setImageBitmap(bitmap);
                    image.requestLayout();
                    displayed = page;
                    final int target = offset;
                    scroll.post(() -> { if (seq == sequence) scroll.scrollTo(0, target); });
                    ReadingPlaces.saveProgress(pages.get(page), enlarged ? target / 2 : target);
                });
            } catch (Exception | OutOfMemoryError ex) {
                App.MAIN.post(() -> {
                    if (seq == sequence && !isDestroyed()) {
                        displayed = -1;
                        image.setImageDrawable(null);
                        label.setText(R.string.pdf_failed);
                    }
                });
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("zoom", enlarged);
        out.putInt("page", index);
        out.putInt("offset", displayed == index ? scroll.getScrollY() : offset);
    }
    @Override protected void onPause() {
        App.prefs().edit().remove("reader_front").apply();
        if (displayed >= 0) {
            Chapter page = pages.get(displayed);
            int bookmarkOffset = enlarged ? scroll.getScrollY() / 2 : scroll.getScrollY();
            ReadingPlaces.saveProgress(page, bookmarkOffset);
            if (isFinishing()) ReadingPlaces.add(page, bookmarkOffset, ReadingPlaces.CLOSED, "");
        }
        super.onPause();
    }
    @Override protected void onDestroy() { sequence++; worker.shutdownNow(); super.onDestroy(); }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }
}
