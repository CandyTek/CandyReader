package com.rc.updater;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** A dialog-sized activity keeps the download accessible across navigation and rotation. */
public final class UpdateActivity extends Activity {
    static WeakReference<UpdateActivity> visible = new WeakReference<>(null);
    private Release release;
    private Release.Apk selected;
    private boolean choosing;
    private LinearLayout box;
    private ProgressBar progress;
    private TextView percent;
    private UpdateService.Job shown;

    static void error(Activity a, String reason) {
        a.startActivity(new Intent(a, UpdateActivity.class).putExtra("error", reason));
    }

    static void offer(Activity a, Release release, boolean choose) {
        a.startActivity(new Intent(a, UpdateActivity.class).putExtra("release", release).putExtra("choose", choose));
    }

    static Intent jobIntent(Context c, UpdateService.Job job) {
        return new Intent(c, UpdateActivity.class).putExtra("release", job.release)
                .putExtra("edition", job.apk.edition).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(12));
        scroll.addView(box);
        setContentView(scroll);
        setFinishOnTouchOutside(true);
        int width = getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(Math.min(dp(480), width - dp(24)), ViewGroup.LayoutParams.WRAP_CONTENT);
        release = (Release) getIntent().getSerializableExtra("release");
        choosing = getIntent().getBooleanExtra("choose", false);
        String id = state == null ? getIntent().getStringExtra("edition") : state.getString("edition");
        if (id != null && !id.equals(Updater.edition)) choosing = true;
        if (release != null) selected = release.find(id != null ? id : choosing ? "" : Updater.edition);
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (selected != null) state.putString("edition", selected.edition);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = new WeakReference<>(this);
        if (UpdateService.current != null) showJob(UpdateService.current);
        else if (shown != null) finish();
    }

    @Override protected void onPause() {
        if (visible.get() == this) visible.clear();
        super.onPause();
    }

    private void render() {
        box.removeAllViews();
        if (release == null) {
            title(R.string.up_check_failed);
            String why = getIntent().getStringExtra("error");
            if (why != null && !why.equals(getString(R.string.up_check_failed))) text(why);
        } else if (choosing && selected == null) {
            title(R.string.up_choose);
            text(Updater.installed(this));
            boolean any = false;
            for (Release.Apk apk : release.packages) {
                if (apk.edition.equals(Updater.edition)) continue;
                any = true;
                button(getString(R.string.up_choice, Updater.label(this, apk.edition), apk.arch, mb(apk)),
                        () -> { selected = apk; render(); });
            }
            if (!any) text(getString(R.string.up_none));
        } else {
            title(choosing ? R.string.up_change : R.string.up_title);
            text(Updater.installed(this));
            if (selected != null) {
                describe(selected);
                if (choosing) text(getString(R.string.up_warning));
                button(getString(R.string.up_update), () -> UpdateService.start(this, release, selected));
            } else {
                text(getString(R.string.up_missing, release.tag, Updater.label(this, Updater.edition)));
                if (!release.packages.isEmpty()) button(getString(R.string.up_choose), () -> {
                    choosing = true;
                    getIntent().putExtra("choose", true);
                    render();
                });
            }
            if (!release.notes.isEmpty()) text(release.notes).setTextIsSelectable(true);
            if (!choosing) button(getString(R.string.up_skip), () -> {
                Updater.prefs().edit().putString(Updater.SKIP, release.tag).apply();
                finish();
            });
        }
        pageButton();
        button(getString(android.R.string.cancel), this::finish);
    }

    private float mb(Release.Apk apk) { return apk.size / 1048576f; }

    private void describe(Release.Apk apk) {
        text(getString(R.string.up_target, Updater.label(this, apk.edition), apk.tag, mb(apk), apk.name));
    }

    private void pageButton() {
        button(getString(R.string.up_open_page), () -> {
            Updater.browser.open(this, release == null ? Updater.source.page : release.page);
            finish();
        });
    }

    void showJob(UpdateService.Job job) {
        if (isFinishing() || isDestroyed()) return;
        boolean active = job.downloading && !job.paused;
        if (shown == job && active && progress != null) {
            updatePercent(job);
            return;
        }
        shown = job;
        release = job.release;
        selected = job.apk;
        box.removeAllViews();
        progress = null;
        title(job.installing ? R.string.up_confirm : job.failure != 0 ? R.string.up_failed_title :
                job.paused ? R.string.up_paused : active ? R.string.up_channel : R.string.up_ready);
        describe(selected);
        if (job.failure != 0) text(getString(job.failure));
        if (job.confirmation != null) {
            button(getString(R.string.up_install), () -> {
                try {
                    startActivity(job.confirmation);
                } catch (RuntimeException unavailable) {
                    job.installing = false;
                    job.failure = R.string.up_install_failed;
                }
                job.confirmation = null;
                showJob(job);
            });
        } else if (active) {
            progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            box.addView(progress);
            percent = text("");
            percent.setGravity(Gravity.END);
            updatePercent(job);
            button(getString(R.string.up_pause), () -> UpdateService.pause(job));
            button(getString(android.R.string.cancel), () -> {
                UpdateService.cancel(job);
                finish();
            });
        } else if (!job.downloading && !job.installing) {
            if (job.ready != null) {
                button(getString(R.string.up_install), () -> install(job));
            } else {
                button(getString(job.paused ? R.string.up_resume : R.string.up_retry),
                        () -> UpdateService.start(this, release, selected));
            }
            pageButton();
            button(getString(R.string.up_dismiss), () -> {
                UpdateService.clear(this);
                finish();
            });
        }
        if (job.downloading || job.installing) button(getString(R.string.up_background), this::finish);
    }

    private void updatePercent(UpdateService.Job job) {
        progress.setProgress(job.percent);
        percent.setText(getString(R.string.up_progress, job.percent));
    }

    private void install(UpdateService.Job job) {
        job.installing = true;
        job.failure = 0;
        showJob(job);
        Context app = getApplicationContext();
        Updater.IO.execute(() -> {
            try {
                ApkInstaller.install(app, job.ready, job.apk);
            } catch (Exception e) {
                Updater.MAIN.post(() -> {
                    job.installing = false;
                    job.ready = null;
                    job.failure = R.string.up_install_failed;
                    UpdateService.changed(job);
                });
            }
        });
    }

    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }

    private void title(int id) {
        TextView heading = text(getString(id));
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextSize(20);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    }

    private TextView text(String value) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(15);
        v.setPadding(dp(4), dp(4), dp(4), dp(10));
        box.addView(v);
        return v;
    }

    private void button(String label, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setOnClickListener(v -> click.run());
        box.addView(button, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
