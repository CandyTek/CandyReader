package com.rc.updater;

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

import java.io.File;

/** The only writer of the private update cache. User actions are serialised on the main thread. */
public final class UpdateService extends Service {
    private static final String CHANNEL = "app-updates";
    private static final int ID = 5301;
    static Job current;
    private Job running;

    static final class Job {
        final Release release;
        final Release.Apk apk;
        final Transfer transfer = new Transfer();
        boolean downloading = true, paused, installing, cancelled;
        int percent, failure;
        File ready;
        Intent confirmation;

        Job(Release release, Release.Apk apk) {
            this.release = release;
            this.apk = apk;
        }
    }

    static void start(Context c, Release r, Release.Apk apk) {
        if (current != null && (current.downloading || current.installing)) return;
        current = new Job(r, apk);
        Intent intent = new Intent(c, UpdateService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(intent);
            else c.startService(intent);
        } catch (RuntimeException denied) {
            current.failure = R.string.up_failed;
            current.downloading = false;
        }
        changed(current);
    }

    static void pause(Job job) {
        job.paused = true;
        job.transfer.cancel();
        changed(job);
    }

    static void cancel(Job job) {
        job.cancelled = true;
        pause(job);
    }

    static void clear(Context c) {
        current = null;
        c.getSystemService(NotificationManager.class).cancel(ID);
    }

    static void changed(Job job) {
        UpdateActivity a = UpdateActivity.visible.get();
        if (a != null && current == job) a.showJob(job);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Job job = current;
        if (running != null) return START_NOT_STICKY;
        if (job == null || !job.downloading) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        running = job;
        try {
            Notification n = progress(job);
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(ID, n);
        } catch (RuntimeException denied) {
            finish(job, null, R.string.up_failed);
            return START_NOT_STICKY;
        }
        Updater.IO.execute(() -> {
            try {
                File file = job.transfer.download(job.apk, new File(getCacheDir(), "app-updates"),
                        Updater.source.http, percent -> Updater.MAIN.post(() -> {
                            if (current != job || job.paused) return;
                            job.percent = percent;
                            changed(job);
                            if (percent % 5 == 0) post(this, progress(job));
                        }));
                try {
                    ApkInstaller.validate(this, file, job.apk);
                } catch (ApkInstaller.Rejected invalid) {
                    file.delete();
                    throw invalid;
                }
                Updater.MAIN.post(() -> finish(job, file, 0));
            } catch (Exception error) {
                int reason = error instanceof Transfer.Corrupt ? R.string.up_corrupt :
                        error instanceof ApkInstaller.Rejected ? R.string.up_wrong_apk : R.string.up_failed;
                Updater.MAIN.post(() -> finish(job, null, reason));
            }
        });
        return START_NOT_STICKY;
    }

    private void finish(Job job, File file, int error) {
        if (running != job) return;
        running = null;
        stopForeground(true);
        stopSelf();
        job.downloading = false;
        if (current != job) return;
        if (job.cancelled) {
            new File(getCacheDir(), "app-updates/" + job.apk.sha256 + ".apk").delete();
            clear(this);
            return;
        }
        if (!job.paused) {
            job.ready = file;
            job.failure = error;
        }
        changed(job);
        if (UpdateActivity.visible.get() == null && !job.paused)
            notifyUser(this, UpdateActivity.jobIntent(this, job), error == 0 ? R.string.up_ready : error);
    }

    @Override public void onDestroy() {
        if (running != null) {
            Job job = running;
            running = null;
            pause(job);
            job.downloading = false;
            changed(job);
        }
        super.onDestroy();
    }

    private Notification progress(Job job) {
        return builder(this, UpdateActivity.jobIntent(this, job))
                .setContentText(getString(R.string.up_downloading, job.apk.name))
                .setProgress(100, job.percent, false).setOngoing(true).build();
    }

    private static Notification.Builder builder(Context c, Intent open) {
        if (Build.VERSION.SDK_INT >= 26) c.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, c.getString(R.string.up_channel), NotificationManager.IMPORTANCE_LOW));
        PendingIntent click = PendingIntent.getActivity(c, ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
        return b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(c.getString(R.string.up_channel))
                .setContentIntent(click).setOnlyAlertOnce(true);
    }

    static void notifyUser(Context c, Intent open, int message) {
        post(c, builder(c, open).setContentText(c.getString(message)).setAutoCancel(true).build());
    }

    private static void post(Context c, Notification notification) {
        try {
            c.getSystemService(NotificationManager.class).notify(ID, notification);
        } catch (SecurityException ignored) {
            // The in-app progress and install actions remain available without notification permission.
        }
    }
}
