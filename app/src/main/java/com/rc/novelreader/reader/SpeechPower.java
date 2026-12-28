package com.rc.novelreader.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;

import com.rc.novelreader.App;

/** One book session owns the notification and, optionally, a CPU lock. Never keep the display on. */
final class SpeechPower implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final Speaker speaker;
    private final Context context;
    private final Runnable renew = this::acquire;
    private PowerManager.WakeLock lock;
    private boolean service;

    SpeechPower(Speaker speaker, Context context) {
        this.speaker = speaker;
        this.context = context;
    }

    void start() {
        App.prefs().registerOnSharedPreferenceChangeListener(this);
        update();
    }

    void stop() {
        App.prefs().unregisterOnSharedPreferenceChangeListener(this);
        update();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if ("speech_background".equals(key) && !background()) speaker.pause();
        if ("speech_background".equals(key) || "speech_wake".equals(key)) update();
    }

    static boolean background() {
        return App.prefs().getBoolean("speech_background", true);
    }

    void update() {
        boolean enabled = speaker.active() && background();
        if (enabled != service) {
            service = enabled;
            if (enabled) SpeakService.start(context);
            else SpeakService.stop(context);
        }
        if (enabled && !speaker.paused() && App.prefs().getBoolean("speech_wake", false)) {
            if (lock == null || !lock.isHeld()) acquire();
        } else {
            App.MAIN.removeCallbacks(renew);
            if (lock != null && lock.isHeld()) lock.release();
            lock = null;
        }
    }

    private void acquire() {
        App.MAIN.removeCallbacks(renew);
        try {
            if (lock == null) {
                lock = context.getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CandyReader:Speech");
                lock.setReferenceCounted(false);
            }
            lock.acquire(30 * 60000L);
            App.MAIN.postDelayed(renew, 25 * 60000L);
        } catch (SecurityException ignored) {
            // A vendor power policy may deny the optional lock. Playback is still available.
        }
    }
}
