package com.rc.novelreader.shelf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;

import com.rc.novelreader.R;

/** Shared-storage access is requested only for manual library searches. */
abstract class StorageActivity extends Activity {
    private static final int ACCESS = 1;
    private boolean requested, resumed;
    AlertDialog access;

    boolean needsStorage() { return true; }
    abstract void onStorageReady();
    abstract void onStorageUnavailable();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requested = state != null && state.getBoolean("requested");
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("requested", requested);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (needsStorage()) ensureStorage();
    }

    @Override protected void onPause() {
        resumed = false;
        if (access != null) access.dismiss();
        access = null;
        super.onPause();
    }

    final void pickFiles() {
        // Let the shelf launch its normal picker, which does not require shared-storage access.
        setResult(RESULT_OK);
        finish();
    }

    final boolean permitted() {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
                : checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    final void ensureStorage() {
        if (isFinishing()) return;
        if (permitted()) {
            onStorageReady();
            return;
        }
        onStorageUnavailable();
        access = new AlertDialog.Builder(this).setTitle(getTitle())
                .setMessage(requested ? R.string.sh_scan_denied : Build.VERSION.SDK_INT >= 30
                        ? R.string.sh_scan_permission : R.string.sh_scan_permission_legacy)
                .setNegativeButton(R.string.cancel, (d, w) -> finish())
                .setNeutralButton(R.string.sh_import_file, (d, w) -> pickFiles())
                .setPositiveButton(R.string.sh_scan_allow, (d, w) -> requestAccess())
                .setOnCancelListener(d -> finish()).show();
    }

    private void requestAccess() {
        requested = true;
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, ACCESS);
            return;
        }
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())), ACCESS);
        } catch (RuntimeException missing) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), ACCESS);
            } catch (RuntimeException unavailable) {
                pickFiles();
            }
        }
        // Settings does not return a grant in its result. Check again in onResume.
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == ACCESS && resumed) {
            if (access != null) access.dismiss();
            access = null;
            ensureStorage();
        }
    }
}
