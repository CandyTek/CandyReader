package com.rc.updater;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Explicit, non-exported receiver also works after the process has been reclaimed. */
public final class InstallResult extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        UpdateService.Job job = UpdateService.current;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                UpdateActivity active = UpdateActivity.visible.get();
                if (active != null) {
                    try {
                        active.startActivity(confirm);
                        return;
                    } catch (RuntimeException ignored) {}
                }
                if (job != null) {
                    job.confirmation = confirm;
                    UpdateService.changed(job);
                    UpdateService.notifyUser(c, UpdateActivity.jobIntent(c, job), R.string.up_confirm);
                } else {
                    UpdateService.notifyUser(c, confirm, R.string.up_confirm);
                }
                return;
            }
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            UpdateService.clear(c);
        } else if (job != null) {
            job.confirmation = null;
            job.installing = false;
            if (status != PackageInstaller.STATUS_FAILURE_ABORTED) job.failure = R.string.up_install_failed;
            UpdateService.changed(job);
        } else if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            Toast.makeText(c, R.string.up_install_failed, Toast.LENGTH_LONG).show();
        }
    }
}
