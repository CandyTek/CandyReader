package com.rc.novelreader.shelf;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import com.rc.novelreader.data.PrivateFolder;

import com.rc.novelreader.net.FetchError;
import com.rc.novelreader.net.Http;
import com.rc.novelreader.net.RequestPace;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Foreground service that caches chapters of one or more books in the background. */
public class DownloadService extends Service implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String ACTION_STOP = "stop", CHANNEL = "download";
    private static final int NOTIFY_ID = 7;
    public static final String LIMIT_KEY = "cache_concurrency";
    private static final int DEFAULT_BOOKS = 3, MAX_BOOKS = 10;

    public static int limit() {
        try {
            int value = Integer.parseInt(App.prefs().getString(LIMIT_KEY, String.valueOf(DEFAULT_BOOKS)));
            return Math.max(1, Math.min(MAX_BOOKS, value));
        } catch (NumberFormatException | ClassCastException invalid) {
            return DEFAULT_BOOKS;
        }
    }

    /** One entry per book, including books waiting for their first chapter. */
    public static final class Job {
        public final long bookId;
        public volatile String title;
        final int from, count, interval;
        public final AtomicInteger done = new AtomicInteger(), failed = new AtomicInteger();
        public volatile int total;
        private boolean started;
        volatile boolean queued = true;
        volatile String result;
        long lastRequest;

        private Job(Book book, Intent request) {
            bookId = book.id;
            title = book.folderId == PrivateFolder.ID ? App.I.getString(R.string.sh_private) : book.title;
            from = Math.max(0, request.getIntExtra("from", 0));
            count = request.getIntExtra("count", -1);
            interval = Math.max(0, Math.min(3600, request.getIntExtra("interval", 0)));
        }

        private synchronized void setQueued(boolean value) {
            if (queued == value) return;
            queued = value;
            notifyAll();
        }

        private synchronized void cancel() {
            cancelled = true;
            notifyAll();
        }

        synchronized void awaitRequest() throws IOException {
            awaitSlot(false);
            lastRequest = android.os.SystemClock.elapsedRealtime();
        }

        // A lower limit takes effect between chapters, never while holding a Library or WebView lock.
        synchronized void awaitSlot(boolean betweenChapters) throws IOException {
            while (!cancelled) {
                try {
                    if (betweenChapters && queued) {
                        wait();
                        continue;
                    }
                    long remaining = lastRequest + interval * 1000L - android.os.SystemClock.elapsedRealtime();
                    if (lastRequest == 0 || remaining <= 0) return;
                    wait(remaining);
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            throw new java.io.InterruptedIOException();
        }
        volatile boolean cancelled;
        /** The site turned us away (verification, "too many requests"). */
        volatile boolean blocked;
    }

    // Only the main thread changes queue membership. Cancellation can also come from another thread.
    private static volatile DownloadService current;
    private final Map<Long, Job> jobs = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final LinkedHashMap<Long, Job> recent = new LinkedHashMap<>();

    public static Job job(long bookId) {
        DownloadService service = current;
        return service == null ? null : service.jobs.get(bookId);
    }

    /** Moving a book can happen while its old title is still in the queue or a notification. */
    static void hideTitle(long bookId) {
        recent.remove(bookId);
        App.I.getSystemService(NotificationManager.class).cancel((int) (1000 + bookId));
        Job job = job(bookId);
        if (job != null) {
            job.title = App.I.getString(R.string.sh_private);
            current.nm.notify(NOTIFY_ID, current.progressNotification());
        }
    }

    public static void cancel(long bookId) {
        DownloadService service = current;
        if (service == null) return;
        Job job = service.jobs.get(bookId);
        if (job == null) return;
        job.cancel();
        App.MAIN.post(() -> {
            if (service.jobs.get(bookId) == job) service.schedule();
        });
    }

    static List<Job> active() {
        List<Job> list = new ArrayList<>();
        DownloadService service = current;
        if (service != null) list.addAll(service.jobs.values());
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

    static void start(Context c, long bookId, int from, int count, int seconds) {
        Intent i = new Intent(c, DownloadService.class).putExtra("interval", seconds).putExtra("book", bookId).putExtra("from", from).putExtra("count", count);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    // Each worker follows one book in order, including its own request interval and cancellation gate.
    private final ExecutorService workers = Executors.newFixedThreadPool(MAX_BOOKS);
    private NotificationManager nm;
    private int lastStartId;

    @Override
    public void onCreate() {
        super.onCreate();
        current = this;
        App.prefs().registerOnSharedPreferenceChangeListener(this);
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.channel_download),
                    NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if ((key == null || LIMIT_KEY.equals(key)) && !jobs.isEmpty()) schedule();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        Notification n = progressNotification();
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIFY_ID, n);
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            for (Job job : jobs.values()) job.cancel();
        } else if (intent != null) {
            long bookId = intent.getLongExtra("book", -1);
            if (!jobs.containsKey(bookId)) {
                Book book = Db.book(bookId);
                if (book != null && !book.local()) {
                    recent.remove(bookId);
                    jobs.put(bookId, new Job(book, intent));
                }
            }
        }
        schedule();
        return START_NOT_STICKY;
    }

    /** The first N books own the slots. Lowering N parks excess workers with their cursor and pace intact. */
    private void schedule() {
        int capacity = limit(), position = 0;
        for (Iterator<Job> it = jobs.values().iterator(); it.hasNext();) {
            Job job = it.next();
            if (job.cancelled && !job.started) {
                it.remove();
                remember(job);
                continue;
            }
            job.setQueued(++position > capacity);
            if (!job.queued && !job.started) {
                job.started = true;
                workers.execute(() -> download(job));
            }
        }
        Events.post(Events.CACHE, 0);
        if (jobs.isEmpty()) {
            // Android may have accepted a new book whose start command is still in transit.
            if (stopSelfResult(lastStartId)) stopForeground(true);
        } else {
            nm.notify(NOTIFY_ID, progressNotification());
        }
    }

    private void remember(Job job) {
        if (changed.remove(job) && changed.isEmpty()) App.MAIN.removeCallbacks(publishProgress);
        if (job.result == null) job.result = getString(R.string.cache_stopped);
        recent.put(job.bookId, job);
        if (recent.size() > 12) recent.remove(recent.keySet().iterator().next());
        Events.post(Events.CACHE, job.bookId);
    }

    private void download(Job job) {
        try {
            RequestPace.install(job::awaitRequest);
            // A book may have been deleted or its chapter list changed while waiting.
            Book book = Db.book(job.bookId);
            if (!job.cancelled && book != null && !book.local()) run(book, job);
        } catch (Throwable t) {
            android.util.Log.e("Download", "job", t);
        } finally {
            RequestPace.clear();
            App.MAIN.post(() -> {
                if (jobs.get(job.bookId) != job) return;
                jobs.remove(job.bookId);
                remember(job);
                schedule();
            });
        }
    }

    private void run(Book book, Job job) throws InterruptedException {
        int index = job.from;
        long end = job.count < 0 ? Long.MAX_VALUE : (long) index + job.count;
        Chapter pendingText = null;
        try {
            // An existing chapter can lead to its successor even when the contents page is unavailable.
            if (Db.chapterAt(book.id, 0) == null) {
                job.awaitSlot(true);
                Library.refreshToc(book);
                if (Db.chapterAt(book.id, 0) == null) throw new IOException(getString(R.string.cache_incomplete_list));
            }
            // Count in SQLite instead of keeping up to ten entire chapter lists in memory.
            String id = String.valueOf(book.id);
            int knownEnd = Db.count("SELECT COUNT(*) FROM chapters WHERE bookId=?", id);
            job.total = Db.count("SELECT COUNT(*) FROM chapters WHERE bookId=? AND idx>=? AND idx<? AND cached=0",
                    id, String.valueOf(index), String.valueOf(Math.min(knownEnd, end)));
            notifyProgress(job);
            while (!job.cancelled && index < end) {
                Chapter chapter = Db.chapterAt(book.id, index);
                if (chapter == null) {
                    // The cache menu can also be opened on the reader's virtual end page.
                    Chapter last = Db.chapterAt(book.id, index - 1);
                    if (last == null) throw new IOException(getString(R.string.cache_incomplete_list));
                    job.awaitSlot(true);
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
                    job.awaitSlot(true);
                    boolean more = true;
                    if (seekNext) more = Library.cacheTail(book, chapter);
                    else Library.loadChapter(book, chapter, false);
                    if (needsText) job.done.incrementAndGet();
                    pendingText = null;
                    notifyProgress(job);
                    if (!more) {
                        job.result = getString(R.string.cache_reached_end, index + 1);
                        break;
                    }
                    if (job.interval == 0) Thread.sleep(120);
                }
                index++;
            }
        } catch (Http.ToContents endOfBook) {
            job.total = job.done.get();
            job.result = getString(R.string.cache_reached_end, index);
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

    // Publish the latest count even when a fast first chapter is followed by a long slow-mode wait.
    private final Set<Job> changed = new LinkedHashSet<>();
    private final Runnable publishProgress = () -> {
        if (changed.isEmpty()) return;
        nm.notify(NOTIFY_ID, progressNotification());
        for (Job job : changed) Events.post(Events.CACHE, job.bookId);
        changed.clear();
    };

    private void notifyProgress(Job job) {
        App.MAIN.post(() -> {
            if (jobs.get(job.bookId) != job) return;
            if (changed.isEmpty()) App.MAIN.postDelayed(publishProgress, 500);
            changed.add(job);
        });
    }

    /** The foreground notification belongs to the service. Individual results keep their own IDs. */
    private Notification progressNotification() {
        if (jobs.isEmpty()) return build(getString(R.string.app_name), getString(R.string.loading), 0, 0, true);
        int done = 0, total = 0, queued = 0;
        for (Job job : jobs.values()) {
            if (job.queued) {
                queued++;
                continue;
            }
            done += job.done.get();
            total += job.total;
        }
        String title = queued > 0 ? getString(R.string.dl_queue_counts, jobs.size() - queued, queued)
                : jobs.size() == 1 ? getString(R.string.dl_title, jobs.values().iterator().next().title)
                : getString(R.string.dl_books, jobs.size());
        return build(title, total == 0 ? getString(R.string.loading) : getString(R.string.dl_progress, done, total),
                done, total, true);
    }

    private Notification build(String title, String text, int done, int total, boolean ongoing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_book).setContentTitle(title).setContentText(text).setOngoing(ongoing).setOnlyAlertOnce(true);
        b.setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, CacheJobsActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (ongoing) {
            b.setProgress(total, done, total == 0);
            PendingIntent stop = PendingIntent.getService(this, 1,
                    new Intent(this, DownloadService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null,
                    getString(R.string.dl_stop_all), stop).build());
        } else {
            b.setAutoCancel(true);
        }
        return b.build();
    }

    @Override
    public void onDestroy() {
        App.prefs().unregisterOnSharedPreferenceChangeListener(this);
        App.MAIN.removeCallbacks(publishProgress);
        if (current == this) current = null;
        for (Job job : jobs.values()) job.cancel();
        jobs.clear();
        workers.shutdownNow();
        super.onDestroy();
    }
}
