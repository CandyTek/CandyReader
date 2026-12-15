package com.rc.updater;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** One user-started transfer. Only identical content can reuse a partial download. */
final class Transfer {
    interface Progress { void show(int percent); }
    static final class Corrupt extends IOException {}
    private volatile boolean cancelled;
    private volatile HttpURLConnection active;

    void cancel() {
        cancelled = true;
        HttpURLConnection c = active;
        if (c != null) new Thread(c::disconnect, "Cancel update").start();
    }

    private void check() throws InterruptedIOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    File download(Release.Apk apk, File dir, UpdateHttp.Source source, Progress progress) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        File part = new File(dir, apk.sha256 + ".apk");
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) {
            if (!f.equals(part) && f.getName().matches("[a-f0-9]{64}\\.apk")) f.delete();
        }
        check();
        if (part.length() > apk.size && !part.delete()) throw new IOException();
        long offset = part.length();
        if (offset < apk.size) {
            HttpURLConnection c = active = source.open(apk.url, offset);
            try {
                check();
                int status = c.getResponseCode();
                if (status == 200) {
                    offset = 0; // Range ignored. Truncate before writing.
                } else if (status == 206) {
                    String expected = "bytes " + offset + "-" + (apk.size - 1) + "/" + apk.size;
                    if (!expected.equals(c.getHeaderField("Content-Range"))) {
                        part.delete();
                        throw new Corrupt();
                    }
                } else {
                    if (status == 416) part.delete();
                    throw new UpdateHttp.Status(c, status, System.currentTimeMillis());
                }
                try (InputStream in = c.getInputStream();
                     FileOutputStream out = new FileOutputStream(part, offset != 0)) {
                    byte[] buffer = new byte[65536];
                    int last = -1;
                    long done = offset;
                    for (int n; (n = in.read(buffer)) != -1; ) {
                        check();
                        if (done + n > apk.size) throw new Corrupt();
                        out.write(buffer, 0, n);
                        done += n;
                        int percent = (int) (100L * done / apk.size);
                        if (percent != last) progress.show(last = percent);
                    }
                    if (done != apk.size) throw new IOException();
                    out.getFD().sync();
                } catch (Corrupt invalid) {
                    part.delete();
                    throw invalid;
                }
            } finally {
                active = null;
                c.disconnect();
            }
        }
        check();
        verify(part, apk);
        check();
        return part;
    }

    static void verify(File file, Release.Apk apk) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) != -1; ) digest.update(buf, 0, n);
        }
        StringBuilder hash = new StringBuilder();
        for (byte b : digest.digest()) hash.append(String.format(Locale.ROOT, "%02x", b & 255));
        if (file.length() != apk.size || !apk.sha256.equals(hash.toString())) {
            file.delete();
            throw new Corrupt();
        }
    }
}
