package com.rc.novelreader.browser;

import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import com.rc.novelreader.App;
import com.rc.novelreader.R;

/** A foreground page reading session. Only one passage is queued at a time. */
final class WebSpeech {
    private final BrowserActivity activity;
    private Tab tab;
    private int document, session, offset;
    private TextToSpeech engine;
    private String text;

    WebSpeech(BrowserActivity activity) { this.activity = activity; }

    boolean active() { return tab != null; }

    void checkDocument(Tab current) {
        if (tab != null && (tab != current || document != tab.pageSeq || tab.isHome())) stop();
    }

    void toggle(Tab current) {
        if (active()) {
            stop();
            return;
        }
        int id = ++session;
        tab = current;
        document = tab.pageSeq;
        ReadingView.readText(activity, tab, (title, value) -> {
            if (id != session) return;
            if (value.isEmpty()) { stop(); return; }
            text = value;
            offset = 0;
            engine = new TextToSpeech(activity.getApplicationContext(), status -> App.MAIN.post(() -> {
                if (id != session) return;
                if (status != TextToSpeech.SUCCESS) { fail(R.string.rd_tts_no_engine); return; }
                engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String key) {}
                    @Override public void onDone(String key) { App.MAIN.post(() -> next(id)); }
                    @Override public void onError(String key) {
                        App.MAIN.post(() -> { if (session == id) fail(R.string.rd_tts_no_voice); });
                    }
                });
                next(id);
            }));
        });
    }

    private void next(int id) {
        if (id != session) return;
        if (offset >= text.length()) { stop(); return; }
        int limit = Math.min(text.length(), offset + Math.min(2000, TextToSpeech.getMaxSpeechInputLength()));
        int end = limit;
        if (end < text.length()) {
            while (end > offset && "\n。\uFF01\uFF1F.!? ".indexOf(text.charAt(end - 1)) < 0) end--;
            if (end == offset) end = limit;
            if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
        }
        String passage = text.substring(offset, end);
        offset = end;
        if (engine.speak(passage, TextToSpeech.QUEUE_FLUSH, null, String.valueOf(end)) == TextToSpeech.ERROR)
            fail(R.string.rd_tts_no_voice);
    }

    private void fail(int message) {
        App.toast(activity.getString(message));
        stop();
    }

    void stop() {
        session++;
        tab = null;
        text = null;
        if (engine != null) {
            engine.stop();
            engine.shutdown();
            engine = null;
        }
    }
}
