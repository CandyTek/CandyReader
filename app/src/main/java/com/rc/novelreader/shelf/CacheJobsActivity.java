package com.rc.novelreader.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Events;

import java.util.Collections;
import java.util.List;

public final class CacheJobsActivity extends Activity implements Events.Listener {
    AlertDialog limitDialog;
    private List<DownloadService.Job> jobs = Collections.emptyList();
    private final BaseAdapter rows = new BaseAdapter() {
        @Override public int getCount() { return jobs.size(); }
        @Override public DownloadService.Job getItem(int position) { return jobs.get(position); }
        @Override public long getItemId(int position) { return getItem(position).bookId; }
        @Override public boolean hasStableIds() { return true; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Row row = recycled == null ? new Row() : (Row) recycled;
            row.bind(getItem(position));
            return row;
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView empty = new TextView(this);
        empty.setText(R.string.cache_empty);
        empty.setPadding(App.dp(16), App.dp(12), App.dp(16), App.dp(12));
        root.addView(empty);
        ListView list = new ListView(this);
        list.setEmptyView(empty);
        list.setAdapter(rows);
        root.addView(list, -1, -1);
        setContentView(root);
    }

    @Override public boolean onCreateOptionsMenu(Menu menu) {
        MenuItem limit = menu.add(getString(R.string.cache_limit_action, DownloadService.limit()));
        limit.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        limit.setOnMenuItemClickListener(item -> {
            String[] choices = getResources().getStringArray(R.array.cache_concurrency_values);
            limitDialog = new AlertDialog.Builder(this).setTitle(R.string.cache_concurrency)
                    .setSingleChoiceItems(choices, DownloadService.limit() - 1, (dialog, which) -> {
                        App.prefs().edit().putString(DownloadService.LIMIT_KEY, choices[which]).apply();
                        invalidateOptionsMenu();
                        dialog.dismiss();
                    }).setNegativeButton(R.string.cancel, null)
                    .setOnDismissListener(dialog -> limitDialog = null).show();
            return true;
        });
        return true;
    }

    @Override protected void onStart() { super.onStart(); Events.add(this); refresh(); invalidateOptionsMenu(); }
    @Override protected void onStop() { Events.remove(this); super.onStop(); }
    @Override protected void onDestroy() {
        if (limitDialog != null) limitDialog.dismiss();
        super.onDestroy();
    }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }
    @Override public void onEvent(int type, long id) { if (type == Events.CACHE) refresh(); }

    private void refresh() {
        jobs = DownloadService.active();
        rows.notifyDataSetChanged();
    }

    private final class Row extends LinearLayout {
        final TextView name = new TextView(getContext()), status = new TextView(getContext());
        final ProgressBar bar = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
        final Button stop = new Button(getContext());

        Row() {
            super(CacheJobsActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(App.dp(16), App.dp(12), App.dp(12), App.dp(12));
            LinearLayout details = new LinearLayout(getContext());
            details.setOrientation(VERTICAL);
            name.setTextSize(18);
            details.addView(name);
            details.addView(bar, -1, -2);
            details.addView(status);
            addView(details, new LayoutParams(0, -2, 1));
            addView(stop);
        }

        void bind(DownloadService.Job job) {
            name.setText(job.title);
            if (job.result != null) {
                status.setText(job.result);
                bar.setVisibility(GONE);
                stop.setVisibility(GONE);
                return;
            }
            bar.setVisibility(job.queued ? GONE : VISIBLE);
            bar.setIndeterminate(job.total == 0);
            bar.setMax(Math.max(1, job.total));
            bar.setProgress(job.done.get());
            String text = job.total == 0 ? getString(job.queued ? R.string.cache_queued : R.string.loading)
                    : getString(R.string.dl_progress, job.done.get(), job.total);
            if (job.queued && job.total > 0) text = getString(R.string.cache_queued) + " · " + text;
            if (job.interval > 0) text += " · " + getString(R.string.cache_pacing, job.interval);
            status.setText(text);
            stop.setVisibility(VISIBLE);
            stop.setText(job.cancelled ? R.string.cache_stopping : R.string.stop);
            stop.setEnabled(!job.cancelled);
            stop.setOnClickListener(v -> DownloadService.cancel(job.bookId));
        }
    }
}
