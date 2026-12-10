package com.rc.novelreader.shelf;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Book;
import com.rc.novelreader.data.Chapter;
import com.rc.novelreader.data.Db;
import com.rc.novelreader.data.Events;
import com.rc.novelreader.data.Library;

import com.rc.novelreader.net.FetchError;
import com.rc.novelreader.net.RequestPace;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Foreground service that caches chapters of one or more books in the background. */
public class DownloadService extends Service {
    private static final String ACTION_STOP = "stop", CHANNEL = "download";
    private static final int NOTIFY_ID = 7;

    /** Progress of a running job, readable from the UI. */
    public static final class Job {
        public long bookId;
        public String title = "";
        public final AtomicInteger done = new AtomicInteger(), failed = new AtomicInteger();
        public volatile int total;
        int interval;
        String result;
        long lastRequest;

        synchronized void cancel() {
            cancelled = true;
            notifyAll();
        }

        synchronized void awaitRequest() throws java.io.IOException {
            awaitSlot();
            lastRequest = android.os.SystemClock.elapsedRealtime();
        }

        synchronized void awaitSlot() throws java.io.IOException {
            while (!cancelled) {
                long now = android.os.SystemClock.elapsedRealtime();
                long remaining = lastRequest + interval * 1000L - now;
                if (lastRequest == 0 || remaining <= 0) return;
                try { wait(remaining); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            throw new java.io.InterruptedIOException();
        }
        volatile boolean cancelled;
        /** The site turned us away (verification, "too many requests"). */
        volatile boolean blocked;
    }

    private static final ConcurrentHashMap<Long, Job> JOBS = new ConcurrentHashMap<>();

    private static final java.util.LinkedHashMap<Long, Job> recent = new java.util.LinkedHashMap<>();

    public static Job job(long bookId) {
        return JOBS.get(bookId);
    }

    public static void cancel(long bookId) {
        Job job = JOBS.get(bookId);
        if (job != null) job.cancel();
    }

    static List<Job> active() {
        List<Job> list = new ArrayList<>(JOBS.values());
        java.util.Collections.sort(list, (a, b) -> Long.compare(a.bookId, b.bookId));
        list.addAll(recent.values());
        return list;
    }

    public static void choose(android.app.Activity a, Book book, int from, int count) {
        new android.app.AlertDialog.Builder(a).setTitle(R.string.cache)
                .setItems(new String[]{a.getString(R.string.normal_cache), a.getString(R.string.slow_cache)}, (d, which) -> {
                    if (which == 0) startChosen(a, book, from, count, 0);
                    else chooseInterval(a, book, from, count);
                }).show();
    }

    private static void chooseInterval(android.app.Activity a, Book book, int from, int count) {
        android.widget.EditText input = new android.widget.EditText(a);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(String.valueOf(App.prefs().getInt("cache_seconds", 5)));
        input.selectAll();
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(a).setTitle(R.string.cache_interval)
                .setView(input).setPositiveButton(R.string.ok, null).setNegativeButton(R.string.cancel, null).create();
        dialog.setOnShowListener(d -> dialog.getButton(-1).setOnClickListener(v -> {
            int seconds;
            try { seconds = Integer.parseInt(input.getText().toString()); }
            catch (NumberFormatException e) { seconds = 0; }
            if (seconds < 1 || seconds > 3600) { input.setError(a.getString(R.string.cache_interval)); return; }
            App.prefs().edit().putInt("cache_seconds", seconds).apply();
            startChosen(a, book, from, count, seconds);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private static void startChosen(Context c, Book book, int from, int count, int seconds) {
        if (book.local()) return;
        if (!book.inShelf) {
            Library.setShelf(book.id, true);
            book.inShelf = true;
        }
        start(c, book.id, from, count, seconds);
    }

    /** @param count number of chapters starting at index from, or -1 for all remaining. */
    public static void start(Context c, long bookId, int from, int count) {
        start(c, bookId, from, count, 0);
    }

    private static void start(Context c, long bookId, int from, int count, int seconds) {
        Intent i = new Intent(c, DownloadService.class).putExtra("interval", seconds).putExtra("book", bookId).putExtra("from", from).putExtra("count", count);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    private final ExecutorService jobs = Executors.newSingleThreadExecutor();
    private final AtomicInteger pending = new AtomicInteger();
    private NotificationManager nm;
    private long lastNotify;

    @Override
    public void onCreate() {
        super.onCreate();
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.channel_download),
                    NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = build(getString(R.string.app_name), getString(R.string.loading), 0, 0, true);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIFY_ID, n);
        if (intent == null) {
            if (pending.get() == 0) stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP.equals(intent.getAction())) {
            for (Job j : JOBS.values()) j.cancel();
            if (pending.get() == 0) stopSelf();
            return START_NOT_STICKY;
        }
        final long bookId = intent.getLongExtra("book", -1);
        final int from = intent.getIntExtra("from", 0), count = intent.getIntExtra("count", -1);
        Book book = Db.book(bookId);
        if (book == null || book.local() || JOBS.containsKey(bookId)) {
            if (pending.get() == 0) stopSelf();
            return START_NOT_STICKY;
        }
        final Job job = new Job();
        job.bookId = bookId;
        job.title = book.title;
        job.interval = Math.max(0, Math.min(3600, intent.getIntExtra("interval", 0)));
        recent.remove(bookId);
        JOBS.put(bookId, job);
        Events.post(Events.CACHE, bookId);
        pending.incrementAndGet();
        jobs.execute(() -> {
            try {
                RequestPace.install(job::awaitRequest);
                if (!job.cancelled) run(book, job, from, count);
            } catch (Throwable t) {
                android.util.Log.e("Download", "job", t);
            } finally {
                RequestPace.clear();
                App.MAIN.post(() -> {
                    JOBS.remove(bookId, job);
                    if (job.result == null) job.result = getString(R.string.cache_stopped);
                    recent.put(bookId, job);
                    if (recent.size() > 12) recent.remove(recent.keySet().iterator().next());
                    Events.post(Events.CACHE, bookId);
                    if (pending.decrementAndGet() == 0) {
                        stopForeground(true);
                        stopSelf();
                    }
                });
            }
        });
        return START_NOT_STICKY;
    }

    private void run(Book book, Job job, int from, int count) throws InterruptedException {
        int index = Math.max(0, from);
        long end = count < 0 ? Long.MAX_VALUE : (long) index + count;
        Chapter pendingText = null;
        try {
            // An existing chapter can lead to its successor even when the contents page is unavailable.
            if (Db.chapterAt(book.id, 0) == null) {
                Library.refreshToc(book);
                if (Db.chapterAt(book.id, 0) == null) throw new IOException(getString(R.string.cache_incomplete_list));
            }
            List<Chapter> known = Db.chapters(book.id);
            int knownEnd = known.size();
            for (int i = index; i < known.size() && i < end; i++) {
                if (!known.get(i).cached) job.total++;
            }
            notifyProgress(job, true);
            while (!job.cancelled && index < end) {
                Chapter chapter = Db.chapterAt(book.id, index);
                if (chapter == null) {
                    // The cache menu can also be opened on the reader's virtual end page.
                    Chapter last = Db.chapterAt(book.id, index - 1);
                    if (last == null) throw new IOException(getString(R.string.cache_incomplete_list));
                    if (!Library.cacheTail(book, last)) {
                        job.result = getString(R.string.cache_reached_end, last.idx + 1);
                        break;
                    }
                    chapter = Db.chapterAt(book.id, index);
                    if (chapter == null) throw new IOException(getString(R.string.cache_incomplete_list));
                }
                boolean seekNext = index + 1L < end && Db.chapterAt(book.id, index + 1) == null;
                boolean needsText = !chapter.cached;
                pendingText = needsText ? chapter : null;
                if (needsText && index >= knownEnd) job.total++;
                if (needsText || seekNext) {
                    job.awaitSlot();
                    boolean more = true;
                    if (seekNext) more = Library.cacheTail(book, chapter);
                    else Library.loadChapter(book, chapter, false);
                    if (needsText) job.done.incrementAndGet();
                    pendingText = null;
                    notifyProgress(job, false);
                    if (!more) {
                        job.result = getString(R.string.cache_reached_end, index + 1);
                        break;
                    }
                    if (job.interval == 0) Thread.sleep(120);
                }
                index++;
            }
        } catch (IOException e) {
            // The text can already be on disk when only the search for its successor failed.
            if (pendingText != null) {
                Chapter saved = Db.chapter(pendingText.id);
                if (saved != null && saved.cached) job.done.incrementAndGet();
            }
            if (!job.cancelled) {
                job.failed.incrementAndGet();
                job.blocked = e instanceof FetchError && ((FetchError) e).blocked();
                job.result = getString(R.string.cache_interrupted, index + 1, job.done.get(), e.getLocalizedMessage());
            }
        }
        if (job.blocked) job.result = getString(R.string.dl_blocked, job.title, job.done.get());
        else if (job.cancelled) job.result = getString(R.string.cache_stopped) + " · " + getString(R.string.dl_progress, job.done.get(), job.total);
        else if (job.result == null) job.result = job.done.get() == 0 ? getString(R.string.nothing_to_cache)
                : getString(R.string.dl_done, job.title, job.done.get(), 0);
        nm.notify((int) (1000 + job.bookId), build(job.title, job.result, 0, 0, false));
    }

    private synchronized void notifyProgress(Job job, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotify < 500) return;
        lastNotify = now;
        nm.notify(NOTIFY_ID, build(getString(R.string.dl_title, job.title),
                getString(R.string.dl_progress, job.done.get(), job.total), job.done.get(), job.total, true));
        Events.post(Events.CACHE, job.bookId);
    }

    private Notification build(String title, String text, int done, int total, boolean ongoing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_book).setContentTitle(title).setContentText(text).setOngoing(ongoing).setOnlyAlertOnce(true);
        b.setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, CacheJobsActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (ongoing) {
            b.setProgress(total, done, total == 0);
            PendingIntent stop = PendingIntent.getService(this, 1,
                    new Intent(this, DownloadService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, getString(R.string.stop), stop).build());
        } else {
            b.setAutoCancel(true);
        }
        return b.build();
    }

    @Override
    public void onDestroy() {
        for (Job job : JOBS.values()) job.cancel();
        jobs.shutdownNow();
        super.onDestroy();
    }
}
