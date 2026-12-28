package com.rc.novelreader.reader;

import android.preference.SwitchPreference;
import android.provider.Settings;
import android.speech.tts.Voice;

import com.rc.novelreader.App;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.testing.Ui;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;

import static org.junit.Assert.*;

public class SpeakerTest implements Speaker.Host {
    private final ArrayList<Integer> starts = new ArrayList<>();
    private int ends, errors;

    @Override public void onSpeakPassage(int idx, int a, int b) { starts.add(a); }
    @Override public void onSpeakProgress(int idx, int offset) {}
    @Override public void onSpeakChapterEnd(int idx) { ends++; }
    @Override public void onSpeakState() {}
    @Override public void onSpeakError(int reason) { if (reason != Speaker.NO_VOICE) errors++; }

    @Test public void permissionsAndPowerControlsAreAvailableWithoutStartingSpeech() {
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        try {
            SettingsActivity.Prefs page = Ui.openSettingsPage(settings, "speech_settings");
            assertTrue(Ui.get(() -> ((SwitchPreference) page.findPreference("speech_background")).isChecked()));
            assertFalse(Ui.get(() -> ((SwitchPreference) page.findPreference("speech_wake")).isChecked()));
            assertNotNull(Ui.get(() -> page.findPreference("speech_notifications").getSummary()));
            assertNotNull(Ui.get(() -> page.findPreference("speech_battery").getSummary()));
            assertNull(Speaker.current);
        } finally {
            Ui.finish(settings);
        }
    }

    private int clips() {
        File[] files = new File(App.I.getCacheDir(), "local-speech").listFiles();
        return files == null ? 0 : files.length;
    }

    @Test public void aLargePendingPageKeepsItsPlayableBeginningWhileTheFileIsWritten() throws Exception {
        SpeechClip clip = new SpeechClip(App.I, "page", 0, 400);
        try {
            clip.begin(24000, android.media.AudioFormat.ENCODING_PCM_16BIT, 1);
            byte[] block = new byte[8192];
            assertFalse(clip.append(block));
            assertTrue(clip.append(block));
            for (int i = 0; i < 512; i++) assertFalse(clip.append(block));
            assertTrue(clip.ready);
            assertFalse(clip.complete);
        } finally {
            clip.close();
        }
    }

    @Test public void offlineExceptionIsBoundToOneEngineAndVoice() {
        android.content.SharedPreferences p = App.I.getSharedPreferences("speech_device", 0);
        String engine = p.getString("engine", null), voice = p.getString("voice", null);
        int ahead = p.getInt("ahead", -1);
        Voice local = new Voice("one", java.util.Locale.CHINA, 300, 300, true, java.util.Collections.emptySet());
        Voice cloud = new Voice("two", java.util.Locale.CHINA, 300, 300, true, java.util.Collections.emptySet());
        try {
            OfflineVoice.confirm("test.engine", "one");
            assertTrue(OfflineVoice.available("test.engine", local));
            assertEquals(6, OfflineVoice.aheadLimit(local));
            p.edit().remove("ahead").apply();
            assertEquals(2, OfflineVoice.aheadLimit(local));
            assertFalse(OfflineVoice.available("other.engine", local));
            assertFalse(OfflineVoice.available("test.engine", cloud));
            OfflineVoice.confirm(null, null);
            assertFalse(OfflineVoice.available("test.engine", local));
        } finally {
            OfflineVoice.confirm(engine, voice);
            if (ahead == -1) p.edit().remove("ahead").apply();
            else p.edit().putInt("ahead", ahead).apply();
        }
    }

    @Test public void offlinePlaybackBuffersWithoutAdvancingThePageAndRebindsAtTheCurrentPassage() {
        Assume.assumeNotNull(Settings.Secure.getString(App.I.getContentResolver(), "tts_default_synth"));
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        Speaker speaker = Ui.get(() -> new Speaker(settings, this, true));
        String first = "窗前落了一层薄薄的雪。小路上有人走过来。";
        String second = "天亮了。";
        int oldRate = ReaderPrefs.ttsRate;
        try {
            Ui.main(() -> {
                App.prefs().edit().putBoolean("speech_wake", true).apply();
                ReaderPrefs.ttsRate = 170;
                speaker.speak(1, "", first + "\n" + second, 0);
                speaker.sleepIn(2);
            });
            assertTrue(Ui.waitFor(30000, () -> clips() == 2 || starts.size() > 1 || errors != 0));
            assertEquals(0, errors);
            if (Ui.get(speaker::confirmedOffline)) assertEquals(2, clips());
            Assume.assumeTrue("This voice only supports direct playback", clips() == 2);
            assertEquals(1, Ui.get(starts::size).intValue());
            Ui.main(speaker::pause);
            assertTrue(Ui.get(speaker::paused));
            Ui.main(speaker::reset);
            assertFalse(Ui.get(speaker::paused));
            assertTrue(Ui.get(speaker::sleepLeft) > 0);
            assertTrue(Ui.waitFor(30000, () -> ends == 1 || errors != 0));
            assertEquals(0, errors);
            assertEquals(1, ends);
            assertEquals(java.util.Arrays.asList(0, 0, first.length() + 1), starts);
            assertEquals(0, clips());
        } finally {
            Ui.main(() -> {
                speaker.release();
                ReaderPrefs.ttsRate = oldRate;
                App.prefs().edit().remove("speech_wake").apply();
            });
            Ui.finish(settings);
        }
        assertNull(Speaker.current);
    }

    @Test public void preparesPastATwoCharacterReplyAndSkipsOnlySilentDividers() {
        Assume.assumeNotNull(Settings.Secure.getString(App.I.getContentResolver(), "tts_default_synth"));
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        Speaker speaker = Ui.get(() -> new Speaker(settings, this, true));
        String text = "夜色渐渐笼罩了整条街道\uFF0C他提着一盏灯站在门口等候远方来的客人。\n"
                + "……\n好的\n“……”\n——\n她合上那本已经翻得有些破旧的书\uFF0C轻轻推开了窗户。\n……";
        int oldSplit = ReaderPrefs.ttsSplit;
        boolean[] prepared = {false};
        try {
            Ui.main(() -> {
                ReaderPrefs.ttsSplit = SpeechParts.PARAGRAPH;
                speaker.speak(1, "……", text, 0);
            });
            assertTrue(Ui.waitFor(40000, () -> {
                if (starts.size() == 1 && clips() == 3) prepared[0] = true;
                return ends > 0 || errors > 0;
            }));
            assertEquals(0, errors);
            assertEquals(1, ends);
            assertEquals(java.util.Arrays.asList(0, text.indexOf('好'), text.indexOf('她')), starts);
            if (Ui.get(speaker::confirmedOffline)) assertTrue(prepared[0]);
            assertEquals(0, clips());
        } finally {
            Ui.main(() -> {
                speaker.release();
                ReaderPrefs.ttsSplit = oldSplit;
            });
            Ui.finish(settings);
        }
    }

    @Test public void commaModeReadsFromSelectionWithoutPreparingAheadWhenDisabled() {
        Assume.assumeNotNull(Settings.Secure.getString(App.I.getContentResolver(), "tts_default_synth"));
        SettingsActivity settings = Ui.launch(SettingsActivity.class);
        Speaker speaker = Ui.get(() -> new Speaker(settings, this, true));
        int oldRate = ReaderPrefs.ttsRate, oldSplit = ReaderPrefs.ttsSplit;
        boolean oldBuffer = App.prefs().getBoolean("speech_buffer", true);
        String text = "从这里开始。云散了\uFF0C天亮了。";
        try {
            Ui.main(() -> {
                App.prefs().edit().putBoolean("speech_buffer", false).apply();
                ReaderPrefs.ttsRate = 150;
                ReaderPrefs.ttsSplit = SpeechParts.COMMA;
                speaker.speak(1, "标题", text, text.indexOf('云'));
            });
            assertTrue(Ui.waitFor(30000, () -> {
                assertTrue(clips() <= 1);
                return ends == 1 || errors != 0;
            }));
            assertEquals(0, errors);
            assertEquals(java.util.Arrays.asList(text.indexOf('云'), text.indexOf('天')), starts);
            assertEquals(0, clips());
        } finally {
            Ui.main(() -> {
                speaker.release();
                ReaderPrefs.ttsRate = oldRate;
                ReaderPrefs.ttsSplit = oldSplit;
                App.prefs().edit().putBoolean("speech_buffer", oldBuffer).apply();
            });
            Ui.finish(settings);
        }
    }
}
