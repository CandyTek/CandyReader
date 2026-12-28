package com.rc.novelreader.reader;

import android.content.Context;
import android.os.Build;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import com.rc.novelreader.App;
import com.rc.novelreader.util.Texts;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Reads one passage at a time. Offline voices can synthesize the next passage during playback.
 */
final class Speaker {
    interface Host {
        /** The passage [a, b) of chapter idx is being spoken; a = b for the heading. */
        void onSpeakPassage(int idx, int a, int b);

        /** The voice reached this offset (not all engines report it). */
        void onSpeakProgress(int idx, int offset);

        default int speechPageEnd(int idx, int start) { return -1; }

        /** The chapter is finished: move to the next one and call {@link #speak} again, or {@link #stop}. */
        void onSpeakChapterEnd(int idx);

        /** Started, paused, resumed or stopped. */
        void onSpeakState();

        void onSpeakError(int reason);
    }

    static final int NO_ENGINE = 1, NO_VOICE = 2, ONLINE_FAILED = 3, STALLED = 4;

    /** The speaker that is talking, for the notification's stop button. */
    static Speaker current;

    private final Context ctx;
    private final boolean bookSession;
    private final SpeechPower power;
    private Host host;
    private TextToSpeech tts;
    private String engine;
    private Voice voice;
    private SpeechClip playing;
    // A run of one-word replies may last much less than the time needed to synthesize one line.
    private static final int BUFFER_MS = 8000;
    private final ArrayDeque<SpeechClip> queued = new ArrayDeque<>(OfflineVoice.MAX_AHEAD);
    private boolean prepareAhead, directOnly;
    private int connection;
    private final Runnable timeout = () -> failed(STALLED);
    private final Runnable follow = this::followClip;
    private boolean ready, active, paused, waiting;
    /** Current range in the displayed chapter. The heading uses [-1, 0). */
    private int idx, pos, end, seq, spoken, failures;
    private String title = "", text = "";
    private Locale locale;
    private final Runnable sleep = this::stop;
    private long sleepAt;

    Speaker(Context c, Host h, boolean bookSession) {
        ctx = c.getApplicationContext();
        host = h;
        this.bookSession = bookSession;
        power = bookSession ? new SpeechPower(this, ctx) : null;
    }

    boolean active() {
        return active;
    }

    int chapterIndex() { return idx; }

    /** Renumber the current utterance without interrupting the engine or restarting a passage. */
    void reindex(int newIdx) {
        if (newIdx < 0) stop();
        else idx = newIdx;
    }

    boolean paused() {
        return paused;
    }

    /** Waiting for the next chapter's text. */
    boolean waiting() {
        return active && waiting;
    }

    /** Starts (or continues with) chapter idx at the text offset. */
    void speak(int idx, String title, String text, int offset) {
        if (host == null) return; // A chapter load may complete after the reader closed.
        if (active) cancelOutput();
        this.idx = idx;
        this.title = title == null ? "" : title;
        this.text = text == null ? "" : text;
        waiting = false;
        spoken = 0;
        pos = SpeechParts.start(this.text, offset);
        // the heading is announced when the chapter is read from its start
        if (offset <= 0 && SpeechParts.readable(this.title, 0, this.title.length())) pos = -1;
        if (!active) {
            active = true;
            paused = false;
            if (current != null && current != this) current.stop();
            if (bookSession) {
                current = this;
                power.start();
            }
            configurePlayback();
        }
        host.onSpeakState();
        begin();
    }

    private void begin() {
        if (!active || paused || waiting) return;
        if (online() || ready) next();
        else {
            watch(45000);
            if (tts != null) return;
            int token = ++connection;
            try {
                tts = new TextToSpeech(ctx, status -> App.MAIN.post(() -> {
                    if (token == connection) onInit(status);
                }));
            } catch (RuntimeException unavailable) {
                failed(NO_ENGINE);
            }
        }
    }

    // ------------------------------------------------------------------ a speech service on the web
    //
    // The user's own choice of server (off unless an address is set and switched on): each passage is fetched
    // as an audio file and played. The address is a template in the form Legado's "httpTTS" sources use:
    // {{speakText}} is the passage, {{speakSpeed}} the rate in percent; an optional ",{...}" tail gives
    // "method", "body" and "headers".

    private android.media.MediaPlayer player;

    private boolean online() {
        // Temporary web pages use only the system voice, just like the browser speech toolbar.
        return bookSession && ReaderPrefs.ttsOnline && !ReaderPrefs.ttsUrl.trim().isEmpty();
    }

    private static String fill(String template, String say, boolean encode) throws java.io.IOException {
        String enc = java.net.URLEncoder.encode(say, "UTF-8");
        return template.replace("{{java.encodeURI(speakText)}}", enc)
                .replace("{{speakText}}", encode ? enc : org.json.JSONObject.quote(say).replaceAll("^\"|\"$", ""))
                .replace("{{speakSpeed}}", String.valueOf(ReaderPrefs.ttsRate));
    }

    static java.io.File fetchAudio(Context ctx, String template, String say) throws java.io.IOException {
        String url = template.trim(), method = "GET", body = null;
        org.json.JSONObject headers = null;
        int cut = url.indexOf(",{");
        if (cut > 0) {
            try {
                org.json.JSONObject o = new org.json.JSONObject(url.substring(cut + 1));
                method = o.optString("method", "GET").toUpperCase(Locale.ROOT);
                if (o.has("body")) body = o.get("body").toString();
                headers = o.optJSONObject("headers");
            } catch (org.json.JSONException e) {
                throw new java.io.IOException("Bad options after the address");
            }
            url = url.substring(0, cut);
        }
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(fill(url, say, true)).openConnection();
        try {
            c.setConnectTimeout(12000);
            c.setReadTimeout(30000);
            c.setRequestMethod(method);
            if (headers != null) {
                for (java.util.Iterator<String> it = headers.keys(); it.hasNext(); ) {
                    String k = it.next();
                    c.setRequestProperty(k, headers.optString(k));
                }
            }
            if (body != null) {
                c.setDoOutput(true);
                try (java.io.OutputStream out = c.getOutputStream()) {
                    out.write(fill(body, say, false).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            String type = String.valueOf(c.getContentType()).toLowerCase(Locale.ROOT);
            if (type.startsWith("text/") || type.contains("json")) throw new java.io.IOException("The server sent no audio (" + type + ")");
            java.io.File f = new java.io.File(ctx.getCacheDir(), "speech.audio");
            try (java.io.InputStream in = c.getInputStream(); java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            return f;
        } finally {
            c.disconnect();
        }
    }

    private void releasePlayer() {
        if (player == null) return;
        try {
            player.release();
        } catch (Exception ignored) {
        }
        player = null;
    }

    private void speakOnline(final String say, final String id) {
        final String template = ReaderPrefs.ttsUrl;
        App.IO.execute(() -> {
            java.io.File got = null;
            try {
                got = fetchAudio(ctx, template, say);
            } catch (Exception ignored) {
            }
            final java.io.File f = got;
            App.MAIN.post(() -> {
                if (!active || paused || !id.equals("u" + seq)) return;
                if (f == null) {
                    done(id, true);
                    return;
                }
                releasePlayer();
                try {
                    player = new android.media.MediaPlayer();
                    player.setDataSource(f.getPath());
                    player.setOnCompletionListener(mp -> {
                        releasePlayer();
                        done(id, false);
                    });
                    player.setOnErrorListener((mp, what, extra) -> {
                        releasePlayer();
                        done(id, true);
                        return true;
                    });
                    player.prepare();
                    player.start();
                } catch (Exception e) {
                    releasePlayer();
                    done(id, true);
                }
            });
        });
    }

    private void onInit(int status) {
        if (tts == null) return;
        if (status != TextToSpeech.SUCCESS) {
            failed(NO_ENGINE);
            return;
        }
        ready = true;
        engine = tts.getDefaultEngine();
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                App.MAIN.post(() -> {
                    if (direct(id)) watchDirect();
                });
            }

            @Override
            public void onBeginSynthesis(String id, int hz, int format, int channels) {
                App.MAIN.post(() -> {
                    SpeechClip clip = clipFor(id);
                    if (clip != null) clip.begin(hz, format, channels);
                });
            }

            @Override
            public void onAudioAvailable(String id, byte[] audio) {
                if (id != null && id.startsWith("b")) App.MAIN.post(() -> audioAvailable(id, audio));
            }

            @Override
            public void onDone(final String id) {
                App.MAIN.post(() -> synthesized(id, false));
            }

            @Override
            public void onError(final String id) {
                App.MAIN.post(() -> synthesized(id, true));
            }

            @Override
            public void onStop(String id, boolean interrupted) {
                // Our own stops invalidate their IDs before asking the engine to cancel.
                App.MAIN.post(() -> synthesized(id, true));
            }

            @Override
            public void onRangeStart(final String id, final int start, int end, int frame) {
                App.MAIN.post(() -> {
                    SpeechClip clip = clipFor(id);
                    if (clip != null) clip.mark(start, frame);
                    else if (direct(id)) {
                        watchDirect();
                        progress(start);
                    }
                });
            }
        });
        if (active && !paused && !online()) next();
    }

    private int endOf(int start) {
        if (start < 0) return 0;
        int mode = bookSession ? ReaderPrefs.ttsSplit : SpeechParts.PARAGRAPH;
        int page = mode == SpeechParts.PAGE ? host.speechPageEnd(idx, start) : -1;
        return SpeechParts.end(text, start, mode, page,
                bookSession ? TextToSpeech.getMaxSpeechInputLength() - 1 : 200);
    }

    private String passage(int start, int until) {
        return start < 0 ? title : text.substring(start, until);
    }

    /** Use the same boundaries for synthesis and playback, even across consecutive silent lines. */
    private int readableStart(int from) {
        int start = SpeechParts.start(text, from);
        while (start < text.length()) {
            int until = endOf(start);
            if (SpeechParts.readable(text, start, until)) break;
            start = SpeechParts.start(text, until);
        }
        return start;
    }

    private void next() {
        if (!active || paused || waiting) return;
        App.MAIN.removeCallbacks(timeout);
        if (pos >= 0) pos = readableStart(pos);
        if (pos >= text.length()) {
            waiting = true;
            host.onSpeakChapterEnd(idx);
            return;
        }
        spoken = 0;
        end = endOf(pos);
        // Rotation or a font change can move a page boundary while its audio is being prepared.
        SpeechClip pending = queued.peek();
        if (pending != null && (pending.passage != pos || pending.end != end)) cancelOutput();
        host.onSpeakPassage(idx, Math.max(0, pos), end);
        if (online()) {
            if (!queued.isEmpty()) cancelOutput();
            speakOnline(passage(pos, end), "u" + ++seq);
        } else if (!ready) {
            begin();
        } else if (!queued.isEmpty()) {
            // The previous passage finished before (or after) this one was synthesized.
            playPrepared();
        } else {
            request(pos, end);
        }
    }

    /** Only the current passage may use direct playback. Never queue a web request here. */
    private void request(int index, int until) {
        String say = passage(index, until);
        boolean ahead = index != pos;
        if (!ahead) watch(60000);
        try {
            Locale want = Texts.mostlyCjk(say.length() > 20 ? say : text) ? Locale.CHINA : Locale.getDefault();
            if (!want.equals(locale)) {
                locale = want;
                voice = null;
                int result = tts.setLanguage(want);
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED)
                    host.onSpeakError(NO_VOICE);
            }
            boolean adjust = ReaderPrefs.ttsRate != 100 || ReaderPrefs.ttsPitch != 100;
            if (bookSession || adjust) {
                try {
                    voice = tts.getVoice();
                } catch (RuntimeException unavailable) {
                    voice = null;
                }
            }
            // Some neural engines crash on short phrases at high synthesis rates. A confirmed
            // local voice can still adjust the current clip when preparing ahead is turned off.
            boolean localAdjustment = adjust && confirmedOffline();
            if (!directOnly && (prepareAhead && OfflineVoice.available(engine, voice) || localAdjustment)) {
                if (ahead && queued.size() >= OfflineVoice.aheadLimit(voice)) return;
                SpeechClip clip = null;
                try {
                    tts.setSpeechRate(1f);
                    tts.setPitch(1f);
                    clip = new SpeechClip(ctx, "b" + ++seq, index, until);
                    if (clip.synthesize(tts, say)) {
                        queued.addLast(clip);
                        return;
                    }
                } catch (java.io.IOException | RuntimeException unsupported) {
                    // Some engines only support direct playback.
                }
                if (clip != null) clip.close();
                directOnly = true;
            }
            if (!ahead) {
                tts.setSpeechRate(localAdjustment ? 1f : ReaderPrefs.ttsRate / 100f);
                tts.setPitch(localAdjustment ? 1f : ReaderPrefs.ttsPitch / 100f);
                if (say.length() > TextToSpeech.getMaxSpeechInputLength())
                    say = say.substring(0, TextToSpeech.getMaxSpeechInputLength());
                if (tts.speak(say, TextToSpeech.QUEUE_FLUSH, null, "u" + ++seq) != TextToSpeech.SUCCESS)
                    failed(STALLED);
            }
        } catch (RuntimeException disconnected) {
            if (ahead) directOnly = true;
            else failed(STALLED);
        }
    }

    /** Only offer the exception for an installed voice that reports it needs the network. */
    String networkVoice() {
        if (online() || !ready || engine == null || engine.isEmpty() || !OfflineVoice.installed(voice)
                || !voice.isNetworkConnectionRequired()) return null;
        return voice.getName();
    }

    boolean confirmedOffline() {
        return OfflineVoice.confirmed(engine, networkVoice());
    }

    void confirmOffline(String name, boolean confirmed) {
        if (name == null || !name.equals(networkVoice())) return;
        OfflineVoice.confirm(confirmed ? engine : null, confirmed ? name : null);
        if (!paused) reset();
        else {
            interruptPassage();
            configurePlayback();
        }
    }

    private boolean direct(String id) {
        return active && !paused && !waiting && ("u" + seq).equals(id);
    }

    private SpeechClip clipFor(String id) {
        for (SpeechClip clip : queued) if (clip.id.equals(id)) return clip;
        return playing != null && playing.id.equals(id) ? playing : null;
    }

    private void audioAvailable(String id, byte[] bytes) {
        SpeechClip clip = clipFor(id);
        if (clip == null) return;
        if (clip.append(bytes)) playPrepared();
        if (clip == playing && !paused) watch(remaining() + 45000L);
    }

    private void synthesized(String id, boolean error) {
        SpeechClip clip = clipFor(id);
        if (clip != null) {
            if (error) clipFailed(clip);
            else {
                if (clip == playing && clip.switchToFile()) {
                    App.MAIN.removeCallbacks(follow);
                    playing = null;
                    queued.addFirst(clip);
                    if (!paused) watch(15000);
                }
                clip.prepare(() -> {
                    if (playing == null) playPrepared();
                    else fillQueue();
                }, () -> clipFinished(clip), () -> clipFailed(clip));
                if (playing == clip && !paused) prepareNext();
            }
        } else if (direct(id)) {
            if (error) failed(STALLED);
            else advance();
        }
    }

    private void playPrepared() {
        SpeechClip pending = queued.peek();
        if (paused || pending == null || playing != null || pending.passage != pos) return;
        if (!pending.ready) {
            watch(60000);
            return;
        }
        playing = queued.removeFirst();
        startClip();
    }

    private void startClip() {
        try {
            playing.start(ReaderPrefs.ttsRate / 100f, ReaderPrefs.ttsPitch / 100f);
            if (playing.complete) prepareNext();
            else watch(45000L);
            followClip();
        } catch (RuntimeException invalidAudio) {
            clipFailed(playing);
        }
    }

    private long remaining() {
        return playing.remaining() * 100L / Math.max(30, ReaderPrefs.ttsRate);
    }

    private void prepareNext() {
        watch(remaining() + 15000L);
        fillQueue();
    }

    private void fillQueue() {
        if (!prepareAhead || directOnly || paused || online() || playing == null
                || !playing.complete || queued.size() >= OfflineVoice.MAX_AHEAD) return;
        long prepared = 0;
        int from = end;
        for (SpeechClip clip : queued) {
            int millis = clip.preparedMillis();
            if (millis <= 0) return; // Never issue concurrent synthesis requests.
            prepared += millis;
            if (prepared * 100 >= BUFFER_MS * (long) ReaderPrefs.ttsRate) return;
            from = clip.end;
        }
        int next = readableStart(from);
        if (next < text.length()) request(next, endOf(next));
    }

    private void followClip() {
        if (playing == null || paused) return;
        try {
            if (playing.streaming() && playing.pump()) {
                clipFinished(playing);
                return;
            }
            progress(playing.progress());
            if (playing.streaming()) App.MAIN.postDelayed(follow, 40);
            else if (playing.hasMarks()) App.MAIN.postDelayed(follow, 100);
        } catch (RuntimeException invalidAudio) {
            clipFailed(playing);
        }
    }

    private void progress(int start) {
        if (start < 0 || pos < 0 || start >= end - pos) return;
        spoken = start;
        host.onSpeakProgress(idx, pos + start);
    }

    private void clipFinished(SpeechClip clip) {
        if (playing != clip) return;
        App.MAIN.removeCallbacks(follow);
        playing.close();
        playing = null;
        advance();
    }

    private void clipFailed(SpeechClip clip) {
        if (clip == null || clip != playing && !queued.contains(clip)) return;
        directOnly = true;
        if (clip.passage == pos) {
            // Repeat the failed passage through speak(), never skip it or interrupt its predecessor.
            interruptPassage();
            begin();
        } else {
            // Keep any playable passage before the failure.
            while (!queued.isEmpty()) {
                SpeechClip discarded = queued.removeLast();
                discarded.close();
                if (discarded == clip) break;
            }
        }
    }

    private void configurePlayback() {
        prepareAhead = bookSession && App.prefs().getBoolean("speech_buffer", true);
        directOnly = false;
    }

    private void done(String id, boolean error) {
        if (!direct(id)) return;
        if (!error) failures = 0;
        if (error && ++failures >= 2) {
            host.onSpeakError(ONLINE_FAILED);
            stop();
            return;
        }
        advance();
    }

    private void advance() {
        App.MAIN.removeCallbacks(timeout);
        spoken = 0;
        pos = end;
        next();
    }

    private void watch(long millis) {
        App.MAIN.removeCallbacks(timeout);
        App.MAIN.postDelayed(timeout, millis);
    }

    private void watchDirect() {
        // Voices without progress callbacks can be slow. Allow for the whole passage at the chosen rate.
        int length = pos < 0 ? title.length() : end - pos;
        watch(45000L + length * 80000L / Math.max(30, ReaderPrefs.ttsRate));
    }

    private void failed(int reason) {
        if (!active || host == null) return;
        paused = true;
        interruptPassage();
        disconnect();
        if (power != null) power.update();
        host.onSpeakState();
        host.onSpeakError(reason);
    }

    void pause() {
        if (!active || paused) return;
        paused = true;
        App.MAIN.removeCallbacks(timeout);
        App.MAIN.removeCallbacks(follow);
        if (playing != null || player != null) {
            try {
                if (playing != null) playing.pause();
                else player.pause();
            } catch (RuntimeException e) {
                interruptPassage();
            }
        } else {
            interruptPassage();
        }
        if (power != null) power.update();
        host.onSpeakState();
    }

    void resume() {
        if (!active || !paused) return;
        paused = false;
        if (power != null) power.update();
        host.onSpeakState();
        if (playing != null) {
            startClip();
            return;
        }
        if (player != null) {
            try {
                player.start();
                return;
            } catch (RuntimeException e) {
                releasePlayer();
            }
        }
        begin();
    }

    /** Rebind even if a third-party engine died without reporting an error. Keep the sleep timer. */
    void reset() {
        if (!active || waiting) return;
        interruptPassage();
        disconnect();
        paused = false;
        failures = 0;
        configurePlayback();
        if (power != null) power.update();
        host.onSpeakState();
        begin();
    }

    /** New rate or pitch: say the rest of the passage with it. */
    void retune() {
        if (!active || waiting || tts == null || player != null || online()) return;
        if (playing != null) {
            if (!paused) {
                try {
                    playing.tune(ReaderPrefs.ttsRate / 100f, ReaderPrefs.ttsPitch / 100f);
                    watch(remaining() + (playing.complete ? 15000L : 45000L));
                    fillQueue();
                } catch (RuntimeException unsupported) {
                    failed(STALLED);
                }
            }
            return;
        }
        if (!queued.isEmpty()) return; // Parameters are applied when the clip starts.
        resplit();
    }

    void resplit() {
        if (!active || waiting) return;
        interruptPassage();
        begin();
    }

    private void interruptPassage() {
        if (pos >= 0 && spoken > 0) pos = SpeechParts.start(text, pos + spoken);
        cancelOutput();
    }

    private void cancelOutput() {
        App.MAIN.removeCallbacks(timeout);
        App.MAIN.removeCallbacks(follow);
        seq++;
        spoken = 0;
        releasePlayer();
        if (playing != null) playing.close();
        playing = null;
        while (!queued.isEmpty()) queued.removeFirst().close();
        if (tts != null) {
            try { tts.stop(); } catch (RuntimeException ignored) {}
        }
    }

    void stop() {
        App.MAIN.removeCallbacks(sleep);
        sleepAt = 0;
        if (!active) return;
        active = paused = waiting = false;
        failures = 0;
        cancelOutput();
        disconnect();
        if (current == this) current = null;
        if (power != null) power.stop();
        host.onSpeakState();
    }

    /** Stops by itself after this many minutes; 0 cancels the timer. */
    void sleepIn(int minutes) {
        App.MAIN.removeCallbacks(sleep);
        sleepAt = 0;
        if (minutes > 0) {
            sleepAt = System.currentTimeMillis() + minutes * 60000L;
            App.MAIN.postDelayed(sleep, minutes * 60000L);
        }
    }

    /** Minutes until the sleep timer fires, 0 when it is not set. */
    int sleepLeft() {
        return sleepAt == 0 ? 0 : (int) Math.max(1, (sleepAt - System.currentTimeMillis() + 59999) / 60000);
    }

    void release() {
        stop();
        // Pending audio downloads and TTS initialization can outlive the reader.
        host = null;
        disconnect();
    }

    private void disconnect() {
        connection++;
        locale = null;
        engine = null;
        voice = null;
        if (tts != null) {
            // Android can retain the binder connection and its listener after shutdown.
            tts.setOnUtteranceProgressListener(null);
            try {
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
        ready = false;
    }

    /** Opens the system screen where the engine, voice and language data are chosen. */
    static void openSystemSettings(Context c) {
        try {
            c.startActivity(new android.content.Intent("com.android.settings.TTS_SETTINGS")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            if (Build.VERSION.SDK_INT >= 23) {
                try {
                    c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) {
                }
            }
        }
    }
}
