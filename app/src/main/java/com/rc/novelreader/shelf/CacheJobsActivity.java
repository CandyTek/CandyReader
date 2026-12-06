package com.rc.novelreader.shelf;

import android.app.Activity;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.Events;

public final class CacheJobsActivity extends Activity implements Events.Listener {
    private LinearLayout rows;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        ScrollView scroll = new ScrollView(this);
        rows = new LinearLayout(this);
        rows.setPadding(App.dp(16), App.dp(12), App.dp(16), App.dp(12));
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        setContentView(scroll);
    }

    @Override protected void onStart() { super.onStart(); Events.add(this); refresh(); }
    @Override protected void onStop() { Events.remove(this); super.onStop(); }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }
    @Override public void onEvent(int type, long id) { if (type == Events.CACHE) refresh(); }

    private void refresh() {
        rows.removeAllViews();
        for (DownloadService.Job job : DownloadService.active()) {
            TextView name = new TextView(this);
            name.setTextSize(18);
            name.setText(job.title);
            rows.addView(name);
            if (job.result != null) {
                TextView result = new TextView(this);
                result.setText(job.result);
                result.setPadding(0, 0, 0, App.dp(12));
                rows.addView(result);
                continue;
            }
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(job.total == 0);
            bar.setMax(job.total);
            bar.setProgress(job.done.get());
            rows.addView(bar);
            TextView text = new TextView(this);
            text.setText(job.total == 0 ? getString(R.string.dl_waiting)
                    : getString(R.string.dl_progress, job.done.get(), job.total));
            if (job.interval > 0) text.append(" · " + getString(R.string.cache_pacing, job.interval));
            rows.addView(text);
            Button stop = new Button(this);
            stop.setText(job.cancelled ? R.string.cache_stopping : R.string.stop);
            stop.setEnabled(!job.cancelled);
            stop.setOnClickListener(v -> { job.cancel(); refresh(); });
            rows.addView(stop);
        }
        if (rows.getChildCount() == 0) {
            TextView empty = new TextView(this);
            empty.setText(R.string.cache_empty);
            rows.addView(empty);
        }
    }
}
