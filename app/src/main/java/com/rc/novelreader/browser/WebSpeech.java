package com.rc.novelreader.browser;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.view.View;
import android.view.ActionMode;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.reader.OfflineVoice;
import com.rc.novelreader.reader.SpeechClip;
import com.rc.novelreader.util.Texts;
import org.json.JSONObject;

import java.io.IOException;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** All session state is main-thread owned. A session identifies the document, and each
 * utterance has its own key because an engine can finish a flushed request after a seek. */
final class WebSpeech {
    private final BrowserActivity activity;
    private Tab tab;
    private int document, session, utterance;
    private TextToSpeech engine;
    private final List<Voice> voices = new ArrayList<>();
    private List<String> paragraphs = Collections.emptyList();
    private int paragraph, phraseStart, end, offset, utteranceStart;
    private String key, phrase;
    private Voice automatic;
    private boolean confirmedLocal;
    private SpeechClip clip;
    private final BackgroundColorSpan wordColor = new BackgroundColorSpan(0xffffdf78);
    private boolean playing, ready, finished, follow;
    private int rate;
    private AlertDialog dialog;
    private PopupMenu menu;
    private static String script;
    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        if (change < 0 && playing) pause();
    };

    WebSpeech(BrowserActivity activity) { this.activity = activity; }
    boolean active() { return tab != null; }

    void checkDocument(Tab current) {
        if (active() && (tab != current || document != tab.pageSeq || tab.web == null || tab.isHome())) stop();
    }

    void toggle(Tab current) {
        if (active()) { stop(); return; }
        if (current == null || current.web == null) return;
        int id = begin(current);
        ReadingView.readText(activity, tab, (title, value) -> {
            if (id == session) open(value, tab.sniffed == null ? "" : tab.sniffed.contentSelector, null);
        });
    }

    void selection(Tab current, ActionMode mode) {
        if (active()) stop();
        if (current != activity.current() || current.web == null) return;
        int id = begin(current);
        current.web.evaluateJavascript("(function(){var e=document.activeElement;"
                + "return e&&(e.matches('input,textarea')||e.isContentEditable)?'':"
                + "String(window.getSelection()).trim().slice(0,1000000)})()", raw -> {
            if (id != session) return;
            String value = WebFetcher.decodeJs(raw);
            if (value.isEmpty()) {
                mode.finish();
                App.toast(activity.getString(R.string.no_readable_text));
                stop();
            } else open(value, "body", mode);
        });
    }

    private int begin(Tab current) {
        tab = current;
        document = tab.pageSeq;
        return ++session;
    }

    private void open(String value, String selector, ActionMode selection) {
        paragraphs = SpeechText.paragraphs(value);
        if (paragraphs.isEmpty()) { stop(); return; }
        rate = App.prefs().getInt("web_speech_rate", 100);
        follow = App.prefs().getBoolean("web_speech_follow", true);
        Locale fallback = SpeechText.fallbackLanguage(value, Locale.getDefault());
        final int id = session;
        if (!tab.web.getSettings().getJavaScriptEnabled()) { initEngine(id, fallback); return; }
        if (script == null) {
            try { script = RuleStore.readAsset(activity, "web-speech.js"); }
            catch (IOException e) { script = "(function(){return ''})"; }
        }
        tab.web.evaluateJavascript(script + "(" + JSONObject.quote(selector == null ? "" : selector)
                + "," + (selection != null) + ")", raw -> {
            if (selection != null) selection.finish();
            if (id != session) return;
            Locale language = Locale.forLanguageTag(WebFetcher.decodeJs(raw));
            initEngine(id, language.getLanguage().isEmpty() ? fallback : language);
        });
    }

    private void initEngine(int id, Locale language) {
        bind();
        preparePhrase();
        engine = new TextToSpeech(activity.getApplicationContext(), status -> App.MAIN.post(() -> {
            if (id != session) return;
            if (status != TextToSpeech.SUCCESS) { error(R.string.rd_tts_no_engine); return; }
            loadVoices(language);
            engine.setOnUtteranceProgressListener(listener);
            ready = true;
            if (applyVoice()) resume();
        }));
    }

    private void bind() {
        activity.findViewById(R.id.speechBar).setVisibility(View.VISIBLE);
        activity.findViewById(R.id.speechPrev).setOnClickListener(v -> jump(paragraph - 1));
        activity.findViewById(R.id.speechNext).setOnClickListener(v -> jump(paragraph + 1));
        activity.findViewById(R.id.speechPlay).setOnClickListener(v -> {
            if (playing) pause(); else if (ready && applyVoice()) resume();
        });
        activity.findViewById(R.id.speechClose).setOnClickListener(v -> stop());
        activity.findViewById(R.id.speechRate).setOnClickListener(v -> rates());
        activity.findViewById(R.id.speechVoice).setOnClickListener(this::options);
        activity.findViewById(R.id.speechPosition).setOnClickListener(v -> chooseParagraph());
        update();
    }

    private void update() {
        TextView pos = activity.findViewById(R.id.speechPosition);
        pos.setText(activity.getString(R.string.speech_position, paragraph + 1, paragraphs.size()));
        pos.setContentDescription(activity.getString(R.string.speech_jump) + " " + pos.getText());
        enable(R.id.speechPrev, paragraph > 0);
        enable(R.id.speechNext, paragraph + 1 < paragraphs.size());
        enable(R.id.speechPlay, ready);
        ImageButton play = activity.findViewById(R.id.speechPlay);
        play.setImageResource(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        play.setContentDescription(activity.getString(playing ? R.string.rd_pause
                : finished ? R.string.speech_replay : R.string.rd_resume));
        TextView speed = activity.findViewById(R.id.speechRate);
        speed.setText(rateLabel(rate));
        speed.setContentDescription(activity.getString(R.string.rd_rate) + " " + speed.getText());
    }

    private void enable(int id, boolean on) {
        View v = activity.findViewById(id);
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.35f);
    }

    private void loadVoices(Locale language) {
        Set<Voice> available = engine.getVoices();
        String packageName = engine.getDefaultEngine();
        if (available != null) for (Voice voice : available) {
            if (OfflineVoice.available(packageName, voice)) voices.add(voice);
        }
        java.text.Collator collation = java.text.Collator.getInstance();
        Collections.sort(voices, (a, b) -> {
            int order = Integer.compare(languageRank(b, language), languageRank(a, language));
            return order != 0 ? order : collation.compare(voiceLabel(a), voiceLabel(b));
        });
        Voice preferred = engine.getVoice();
        int best = 0;
        for (Voice voice : voices) {
            int score = languageRank(voice, language) + (voice.equals(preferred) ? 2 : 0);
            if (score > best) { best = score; automatic = voice; }
        }
    }

    private static int languageRank(Voice voice, Locale language) {
        Locale loc = voice.getLocale();
        boolean matches = loc.getLanguage().equals(language.getLanguage())
                || ("zh".equals(language.getLanguage()) && "cmn".equals(loc.getLanguage()));
        return (matches ? 8 : 0) + (loc.equals(language) ? 4 : 0)
                + (loc.getLanguage().equals(Locale.getDefault().getLanguage()) ? 1 : 0);
    }

    private boolean applyVoice() {
        Voice selected = automatic;
        String name = App.prefs().getString("web_speech_voice", "");
        for (Voice v : voices) if (v.getName().equals(name)) { selected = v; break; }
        if (selected == null || engine.setVoice(selected) == TextToSpeech.ERROR) {
            error(R.string.rd_tts_no_voice);
            return false;
        }
        confirmedLocal = selected.isNetworkConnectionRequired();
        return true;
    }

    private final UtteranceProgressListener listener = new UtteranceProgressListener() {
        @Override public void onStart(String id) {}
        @Override public void onDone(String id) {
            App.MAIN.post(() -> {
                if (!id.equals(key)) return;
                if (clip == null) advance();
                else clip.prepare(() -> {
                    try { clip.start(rate / 100f, 1f); }
                    catch (RuntimeException failed) { error(R.string.rd_tts_no_voice); }
                }, () -> { if (id.equals(key)) advance(); }, () -> error(R.string.rd_tts_no_voice));
            });
        }
        @Override public void onError(String id) {
            App.MAIN.post(() -> { if (id.equals(key)) error(R.string.rd_tts_no_voice); });
        }
        @Override public void onRangeStart(String id, int start, int last, int frame) {
            App.MAIN.post(() -> {
                if (!id.equals(key) || clip != null || start < 0 || last <= start || last > end - utteranceStart) return;
                offset = utteranceStart + start;
                int a = offset - phraseStart, b = utteranceStart + last - phraseStart;
                TextView view = caption();
                Spannable caption = (Spannable) view.getText();
                caption.setSpan(wordColor, a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                view.bringPointIntoView(b);
                page("word(" + a + "," + b + "," + follow + ")");
            });
        }
    };

    private TextView caption() { return activity.findViewById(R.id.speechCaption); }
    private AudioManager audio() { return (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE); }

    private void preparePhrase() {
        String line = paragraphs.get(paragraph);
        end = SpeechText.end(line, phraseStart);
        phrase = line.substring(phraseStart, end);
        caption().setText(phrase, TextView.BufferType.SPANNABLE);
        caption().scrollTo(0, 0);
        page("show('" + paragraph + "-" + phraseStart + "'," + JSONObject.quote(phrase) + "," + follow + ")");
        update();
    }

    private void page(String call) {
        if (active() && tab.web != null && tab.pageSeq == document)
            tab.web.evaluateJavascript("window.__candySpeech && window.__candySpeech." + call, null);
    }

    private void speak() {
        if (key != null) engine.stop();
        closeClip();
        utteranceStart = offset;
        key = Integer.toString(++utterance);
        String text = paragraphs.get(paragraph).substring(offset, end);
        // A user-confirmed local model can require normal-speed inference even for short sentences.
        if (confirmedLocal && rate != 100) {
            try {
                engine.setSpeechRate(1f);
                clip = new SpeechClip(activity, key, offset, end);
                if (clip.synthesize(engine, text)) return;
            } catch (IOException | RuntimeException unsupported) {
                // The error path releases the temporary file and the audio focus.
            }
            error(R.string.rd_tts_no_voice);
            return;
        }
        engine.setSpeechRate(rate / 100f);
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, key) == TextToSpeech.ERROR) error(R.string.rd_tts_no_voice);
    }

    private void closeClip() {
        if (clip != null) clip.close();
        clip = null;
    }

    private void advance() {
        closeClip();
        key = null;
        String line = paragraphs.get(paragraph);
        offset = end;
        while (offset < line.length() && Texts.isSpace(line.charAt(offset))) offset++;
        if (offset == line.length()) {
            if (paragraph + 1 == paragraphs.size()) {
                finished = true;
                pause();
                caption().setText(R.string.speech_finished);
                return;
            }
            paragraph++;
            offset = 0;
        }
        phraseStart = offset;
        preparePhrase();
        speak();
    }

    private void pause() {
        closeClip();
        playing = false;
        key = null;
        if (engine != null) engine.stop();
        audio().abandonAudioFocus(focus);
        update();
    }

    private void resume() {
        if (audio().requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { update(); return; }
        if (finished) jump(0);
        playing = true;
        update();
        speak();
    }

    private void jump(int index) {
        if (index < 0 || index >= paragraphs.size()) return;
        finished = false;
        paragraph = index;
        offset = phraseStart = 0;
        preparePhrase();
        if (playing) speak();
    }

    private void chooseParagraph() {
        String[] labels = new String[paragraphs.size()];
        for (int i = 0; i < labels.length; i++) {
            String p = paragraphs.get(i);
            labels[i] = (i + 1) + "   " + (p.length() <= 56 ? p : p.substring(0, 56) + "…");
        }
        dialog = new AlertDialog.Builder(activity).setTitle(R.string.speech_jump)
                .setSingleChoiceItems(labels, paragraph, (d, i) -> { jump(i); d.dismiss(); }).show();
    }

    private String rateLabel(int speed) {
        return activity.getString(R.string.speech_rate_value, NumberFormat.getInstance().format(speed / 100.0));
    }

    private void rates() {
        int[] speeds = {50, 75, 100, 125, 150, 175, 200, 250, 300};
        String[] labels = new String[speeds.length];
        int selected = -1;
        for (int i = 0; i < speeds.length; i++) {
            labels[i] = rateLabel(speeds[i]);
            if (speeds[i] == rate) selected = i;
        }
        dialog = new AlertDialog.Builder(activity).setTitle(R.string.rd_rate)
                .setSingleChoiceItems(labels, selected, (d, i) -> {
                    rate = speeds[i];
                    App.prefs().edit().putInt("web_speech_rate", rate).apply();
                    d.dismiss();
                    update();
                    if (playing) speak();
                }).show();
    }

    private void options(View anchor) {
        menu = new PopupMenu(activity, anchor);
        menu.getMenu().add(0, R.string.rd_voice, 0, R.string.rd_voice).setEnabled(ready && !voices.isEmpty());
        menu.getMenu().add(0, R.string.speech_follow, 1, R.string.speech_follow).setCheckable(true).setChecked(follow);
        menu.getMenu().add(0, R.string.rt_voice_system, 2, R.string.rt_voice_system);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.string.rd_voice) chooseVoice();
            else if (item.getItemId() == R.string.rt_voice_system) systemSettings();
            else {
                follow = !follow;
                App.prefs().edit().putBoolean("web_speech_follow", follow).apply();
                if (follow && phrase != null && !finished) preparePhrase();
            }
            return true;
        });
        menu.show();
    }

    private static String voiceLabel(Voice v) { return v.getLocale().getDisplayName() + " · " + v.getName(); }

    private void chooseVoice() {
        String saved = App.prefs().getString("web_speech_voice", "");
        String[] names = new String[voices.size() + 1];
        names[0] = activity.getString(R.string.speech_auto_voice)
                + (automatic == null ? "" : " · " + automatic.getLocale().getDisplayName());
        int selected = 0;
        for (int i = 0; i < voices.size(); i++) {
            names[i + 1] = voiceLabel(voices.get(i));
            if (saved.equals(voices.get(i).getName())) selected = i + 1;
        }
        dialog = new AlertDialog.Builder(activity).setTitle(R.string.rd_voice)
                .setSingleChoiceItems(names, selected, (d, i) -> {
                    App.prefs().edit().putString("web_speech_voice", i == 0 ? "" : voices.get(i - 1).getName()).apply();
                    d.dismiss();
                    if (applyVoice() && playing) speak();
                }).show();
    }

    private void systemSettings() {
        try { activity.startActivity(new Intent("com.android.settings.TTS_SETTINGS")); }
        catch (android.content.ActivityNotFoundException e) {
            activity.startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        }
    }

    private void error(int message) {
        pause();
        if (dialog != null) dialog.dismiss();
        dialog = new AlertDialog.Builder(activity).setTitle(R.string.web_speak).setMessage(message)
                .setPositiveButton(R.string.rt_voice_system, (d, i) -> systemSettings())
                .setNegativeButton(R.string.cancel, null).show();
    }

    void stop() {
        if (!active()) return;
        closeClip();
        ++session;
        key = null;
        page("close()");
        tab = null;
        if (dialog != null) { dialog.dismiss(); dialog = null; }
        if (menu != null) { menu.dismiss(); menu = null; }
        if (engine != null) {
            engine.setOnUtteranceProgressListener(null);
            engine.stop();
            engine.shutdown();
            engine = null;
        }
        audio().abandonAudioFocus(focus);
        activity.findViewById(R.id.speechBar).setVisibility(View.GONE);
        caption().setText(null);
        paragraphs = Collections.emptyList();
        voices.clear();
        automatic = null;
        phrase = null;
        playing = ready = finished = false;
        paragraph = offset = phraseStart = 0;
    }
}
