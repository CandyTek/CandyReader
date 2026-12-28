package com.rc.novelreader.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import com.rc.novelreader.App;

/** Some engines report the same network requirement for their cloud and on-device models. */
public final class OfflineVoice {
    static final int MAX_AHEAD = 6;

    private OfflineVoice() {}

    // An exception is specific to this device. Never import it from a book backup.
    private static SharedPreferences prefs() {
        return App.I.getSharedPreferences("speech_device", Context.MODE_PRIVATE);
    }

    static boolean installed(Voice voice) {
        return voice != null && (voice.getFeatures() == null ||
                !voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED));
    }

    public static boolean available(String engine, Voice voice) {
        return installed(voice) && (!voice.isNetworkConnectionRequired() || confirmed(engine, voice.getName()));
    }

    static boolean confirmed(String engine, String name) {
        if (engine == null || engine.isEmpty() || name == null || name.isEmpty()) return false;
        SharedPreferences p = prefs();
        return engine.equals(p.getString("engine", "")) && name.equals(p.getString("voice", ""));
    }

    static int aheadLimit(Voice voice) {
        // Previous confirmations for network-labelled voices explicitly covered only two passages.
        if (voice != null && voice.isNetworkConnectionRequired())
            return Math.min(MAX_AHEAD, prefs().getInt("ahead", 2));
        return MAX_AHEAD;
    }

    static void confirm(String engine, String name) {
        prefs().edit().putString("engine", engine).putString("voice", name)
                .putInt("ahead", engine == null ? 2 : MAX_AHEAD).apply();
    }
}
