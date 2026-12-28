package com.rc.novelreader.reader;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.speech.tts.TextToSpeech;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;

/** One local utterance. Synthesis callbacks describe the file, not what the listener hears yet. */
public final class SpeechClip {
    final String id;
    final File file;
    final int passage, end;
    private static boolean cleaned;
    private MediaPlayer audio;
    private static final AudioAttributes SPEECH = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final ArrayList<int[]> marks = new ArrayList<>();
    private int sampleRate, nextMark;
    boolean ready;

    // With a streaming engine, the first sentence is often ready seconds before the file closes.
    // Keep only a bounded queue. A clip that finishes while waiting can use the file alone.
    private final ArrayDeque<byte[]> chunks = new ArrayDeque<>();
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private int queued, offset, frameSize, written;
    private AudioTrack track;
    private float speed = 1f, pitch = 1f;
    private boolean fileOnly;
    private int seekMs;
    boolean complete;

    public SpeechClip(Context context, String id, int passage, int end) throws IOException {
        this.id = id;
        this.passage = passage;
        this.end = end;
        File dir = new File(context.getCacheDir(), "local-speech");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No speech cache");
        if (!cleaned) {
            cleaned = true;
            File[] stale = dir.listFiles();
            if (stale != null) for (File f : stale) f.delete();
        }
        file = File.createTempFile("part", ".wav", dir);
    }

    public boolean synthesize(TextToSpeech tts, String text) {
        return tts.synthesizeToFile(text, new android.os.Bundle(), file, id) == TextToSpeech.SUCCESS;
    }

    void begin(int hz, int format, int channels) {
        sampleRate = hz;
        if (format == AudioFormat.ENCODING_PCM_16BIT && (channels == 1 || channels == 2)
                && hz >= 8000 && hz <= 48000) frameSize = channels * 2;
    }

    /** Called on the main thread, in synthesis order. Return true once the first buffer is ready. */
    boolean append(byte[] bytes) {
        if (frameSize == 0 || complete || fileOnly || bytes.length == 0) return false;
        if (bytes.length % frameSize != 0 || bytes.length > MAX_BYTES - queued) {
            // Long pages and pauses can let synthesis get far ahead of playback.
            // Keep the playable prefix so even a large pending page can start before the WAV closes.
            fileOnly = true;
            if (!ready) {
                chunks.clear();
                queued = 0;
            }
            return false;
        }
        chunks.add(bytes);
        queued += bytes.length;
        if (ready || queued < sampleRate * frameSize / 4) return false;
        ready = true;
        return true;
    }

    void mark(int start, int frame) {
        if (sampleRate > 0 && frame >= 0 && start >= 0)
            marks.add(new int[]{(int) (1000L * frame / sampleRate), start});
    }

    int progress() {
        if (nextMark >= marks.size()) return -1;
        int time = track == null ? audio.getCurrentPosition()
                : (int) (1000L * track.getPlaybackHeadPosition() / sampleRate);
        int offset = -1;
        while (nextMark < marks.size() && marks.get(nextMark)[0] <= time) offset = marks.get(nextMark++)[1];
        return offset;
    }

    boolean hasMarks() { return nextMark < marks.size(); }

    /** The queue must wait for an in-flight synthesis or a file of unknown duration. */
    int preparedMillis() {
        if (!complete || !ready || audio == null) return 0;
        try { return audio.getDuration(); }
        catch (IllegalStateException unavailable) { return 0; }
    }

    /** Once the WAV is complete, resume a bounded stream at the last frame actually heard. */
    boolean switchToFile() {
        if (track == null || !fileOnly) return false;
        seekMs = (int) (1000L * track.getPlaybackHeadPosition() / sampleRate);
        track.release();
        track = null;
        speed = pitch = 1f;
        return true;
    }

    public void prepare(Runnable prepared, Runnable done, Runnable failed) {
        if (complete) return;
        complete = true;
        if (track != null) return; // Playback already started from the PCM callbacks.
        chunks.clear();
        ready = false;
        try {
            audio = new MediaPlayer();
            audio.setAudioAttributes(SPEECH);
            audio.setDataSource(file.getPath());
            audio.setOnPreparedListener(player -> {
                if (audio != player) return;
                if (seekMs == 0) {
                    ready = true;
                    prepared.run();
                    return;
                }
                player.setOnSeekCompleteListener(seeked -> {
                    if (audio != seeked) return;
                    ready = true;
                    prepared.run();
                });
                try { player.seekTo(seekMs); }
                catch (RuntimeException unavailable) { failed.run(); }
            });
            audio.setOnCompletionListener(player -> { if (audio == player) done.run(); });
            audio.setOnErrorListener((player, what, extra) -> {
                if (audio == player) failed.run();
                return true;
            });
            audio.prepareAsync();
        } catch (IOException | RuntimeException unavailable) {
            failed.run();
        }
    }

    public void start(float speed, float pitch) {
        if (audio != null) {
            audio.start();
            tune(speed, pitch);
            return;
        }
        if (track == null) {
            int mask = frameSize == 2 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
            AudioFormat format = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate).setChannelMask(mask).build();
            int min = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT);
            int size = Math.max(min * 4, (sampleRate / 4) * frameSize);
            track = new AudioTrack(SPEECH, format, size, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
            pump();
        }
        tune(speed, pitch);
        track.play();
    }

    void tune(float speed, float pitch) {
        if (this.speed == speed && this.pitch == pitch) return;
        PlaybackParams params = new PlaybackParams().setSpeed(speed).setPitch(pitch);
        if (track != null) track.setPlaybackParams(params);
        else audio.setPlaybackParams(params);
        this.speed = speed;
        this.pitch = pitch;
    }

    boolean streaming() { return track != null; }

    /** Non-blocking writes only. Playback ends when the hardware has consumed the last frame. */
    boolean pump() {
        while (!chunks.isEmpty()) {
            byte[] chunk = chunks.peek();
            int n = track.write(chunk, offset, chunk.length - offset, AudioTrack.WRITE_NON_BLOCKING);
            if (n < 0) throw new IllegalStateException("Speech playback failed");
            if (n == 0) break;
            queued -= n;
            written += n;
            offset += n;
            if (offset == chunk.length) {
                chunks.remove();
                offset = 0;
            }
        }
        return complete && chunks.isEmpty() && track.getPlaybackHeadPosition() >= written / frameSize;
    }

    void pause() {
        if (track != null) track.pause();
        else audio.pause();
    }

    int remaining() {
        if (track == null) return Math.max(0, audio.getDuration() - audio.getCurrentPosition());
        int frames = (written + queued) / frameSize - track.getPlaybackHeadPosition();
        return (int) (Math.max(0, frames) * 1000L / sampleRate);
    }

    public void close() {
        chunks.clear();
        if (track != null) {
            track.release();
            track = null;
        }
        if (audio != null) {
            audio.release();
            audio = null;
        }
        file.delete();
    }
}
