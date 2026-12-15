package com.rc.updater;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

/** Check the payload against the selected asset before handing it to Android for final approval. */
final class ApkInstaller {
    static final class Rejected extends IOException {}

    @SuppressWarnings("deprecation")
    static void validate(Context c, File path, Release.Apk expected) throws Exception {
        PackageManager pm = c.getPackageManager();
        int flags = PackageManager.GET_META_DATA | PackageManager.GET_SIGNATURES;
        PackageInfo local = pm.getPackageInfo(c.getPackageName(), flags);
        PackageInfo next = pm.getPackageArchiveInfo(path.getAbsolutePath(), flags);
        if (next == null || !local.packageName.equals(next.packageName) || next.applicationInfo == null
                || local.signatures == null || local.signatures.length == 0
                || !Arrays.equals(local.signatures, next.signatures)
                || (next.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE) !=
                   (local.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE)) throw new Rejected();
        Bundle data = next.applicationInfo.metaData;
        if (data == null || !expected.edition.equals(data.getString("com.rc.updater.edition"))
                || !expected.arch.equals(data.getString("com.rc.updater.abi"))) throw new Rejected();
        ReleaseVersion version = ReleaseVersion.parse(next.versionName);
        ReleaseVersion current = ReleaseVersion.parse(local.versionName);
        if (version == null || current == null || version.compareTo(ReleaseVersion.parse(expected.tag)) != 0)
            throw new Rejected();
        int change = version.compareTo(current);
        int code = Build.VERSION.SDK_INT >= 28 ? Long.compare(next.getLongVersionCode(), local.getLongVersionCode())
                : Integer.compare(next.versionCode, local.versionCode);
        if (change < 0 || code < 0 || (change > 0 && code == 0)
                || (change == 0 && expected.edition.equals(Updater.edition))) throw new Rejected();
    }

    static void install(Context c, File file, Release.Apk apk) throws Exception {
        Transfer.verify(file, apk);
        validate(c, file, apk);
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(c.getPackageName());
        params.setSize(apk.size);
        int id = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (FileInputStream in = new FileInputStream(file);
                 OutputStream out = session.openWrite("update.apk", 0, apk.size)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
                session.fsync(out);
            }
            Intent result = new Intent(c, InstallResult.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(c, id, result, flags).getIntentSender());
            committed = true;
        } finally {
            if (!committed) installer.abandonSession(id);
        }
    }
}
