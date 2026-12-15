package com.rc.novelreader.data;

import android.content.ContentValues;
import android.database.Cursor;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** One password prompt. Only the salted verifier travels with the shelf database. */
public final class PrivateFolder {
    public static final long ID = -2;
    private static final int SALT_BYTES = 16;
    private static final int ITERATIONS = 210_000;
    private static volatile boolean unlocked;
    private static volatile int session;

    public static boolean unlocked() {
        return unlocked;
    }

    public static boolean locked(Book book) {
        return book != null && book.folderId == ID && !unlocked;
    }

    public static void lock() {
        unlocked = false;
        session++;
    }

    private final int started = session;
    private final byte[] original = read();
    private byte[] verified;

    public boolean configured() {
        return original != null;
    }

    private static byte[] read() {
        try (Cursor c = Db.get().rawQuery("SELECT verifier FROM shelf_folders WHERE id=" + ID, null)) {
            if (!c.moveToFirst()) throw new IllegalStateException("Missing private folder");
            return c.getBlob(0);
        }
    }

    /** Run off the UI thread. A null replacement only verifies the existing password. */
    public boolean verify(char[] password, char[] replacement) throws GeneralSecurityException {
        verified = null;
        try {
            if (configured()) {
                if (password == null || !MessageDigest.isEqual(original,
                        derive(password, Arrays.copyOf(original, SALT_BYTES)))) return false;
            }
            if (replacement != null && replacement.length > 0) {
                byte[] salt = new byte[SALT_BYTES];
                new SecureRandom().nextBytes(salt);
                verified = derive(replacement, salt);
            } else if (replacement == null) verified = original;
            return verified != null;
        } finally {
            if (password != null) Arrays.fill(password, '\0');
            if (replacement != null) Arrays.fill(replacement, '\0');
        }
    }

    // Use one format supported on every device from API 23, including after backup restore.
    private static byte[] derive(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 160);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
            byte[] result = Arrays.copyOf(salt, salt.length + key.length);
            System.arraycopy(key, 0, result, salt.length, key.length);
            return result;
        } finally {
            spec.clearPassword();
        }
    }

    /** Commit on the main thread only while the prompt is still open and the session is current. */
    public boolean unlock() {
        if (verified == null || started != session || !Arrays.equals(original, read())) return false;
        if (verified != original) {
            ContentValues values = new ContentValues();
            values.put("verifier", verified);
            if (Db.get().update("shelf_folders", values, "id=" + ID, null) != 1) return false;
        }
        unlocked = true;
        return true;
    }
}
