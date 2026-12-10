package com.rc.novelreader.browser;

import android.content.Intent;
import android.provider.Settings;
import android.view.KeyEvent;
import android.widget.TextView;
import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.testing.MiniSite;
import com.rc.novelreader.testing.Ui;
import org.junit.Assume;
import org.junit.Test;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class WebSpeechTest {
    private static String js(Tab t, String code) throws Exception {
        ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
        Ui.main(() -> t.web.evaluateJavascript(code, result::offer));
        return result.poll(4, TimeUnit.SECONDS);
    }

    @Test public void offlineVoicePauseSeekFinishReplayAndNavigate() throws Exception {
        Assume.assumeNotNull(Settings.Secure.getString(App.I.getContentResolver(), "tts_default_synth"));
        try (MiniSite site = new MiniSite()) {
            BrowserActivity a = Ui.launch(new Intent(App.I, BrowserActivity.class)
                    .putExtra(BrowserActivity.EXTRA_QUERY, site.url("/speech/")));
            try {
                Tab tab = Ui.get(a::current);
                assertTrue(Ui.waitFor(8000, () -> "Speech".equals(tab.title) && !tab.busy()));
                Ui.main(() -> a.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN,
                        KeyEvent.KEYCODE_U, 0, KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON)));
                assertTrue("TTS engine did not start", Ui.waitFor(12000, () -> a.getString(R.string.rd_pause)
                        .contentEquals(a.findViewById(R.id.speechPlay).getContentDescription())));
                Ui.main(() -> a.findViewById(R.id.speechPlay).performClick());
                Ui.main(() -> a.findViewById(R.id.speechNext).performClick());
                String second = "第二段有不同的文字。";
                TextView caption = a.findViewById(R.id.speechCaption);
                assertEquals(second, Ui.get(() -> caption.getText().toString()));
                assertEquals("true", js(tab, "window.scrollY > 0"));
                assertEquals("true", js(tab, "!window.CSS || !CSS.highlights || "
                        + "String(Array.from(CSS.highlights.get('candy-speech-phrase'))[0]) === '" + second + "'"));
                Ui.main(() -> a.findViewById(R.id.speechPrev).performClick());
                assertTrue(Ui.get(() -> caption.getText().toString().startsWith("窗外")));
                Ui.main(() -> a.findViewById(R.id.speechPosition).performClick());
                Ui.tapText("结束。");
                assertTrue(Ui.waitFor(3000, () -> "结束。".contentEquals(caption.getText())));
                Ui.main(() -> a.findViewById(R.id.speechRate).performClick());
                Ui.tapText(a.getString(R.string.speech_rate_value, java.text.NumberFormat.getInstance().format(1.5)));
                assertTrue(Ui.waitFor(3000, () -> App.prefs().getInt("web_speech_rate", 0) == 150));
                Ui.main(() -> a.findViewById(R.id.speechPlay).performClick());
                assertTrue(Ui.waitFor(10000, () -> a.getString(R.string.speech_finished).contentEquals(caption.getText())));
                assertEquals(1, site.hits("/speech/"));
                Ui.main(() -> a.findViewById(R.id.speechPlay).performClick());
                assertTrue(Ui.get(() -> caption.getText().toString().startsWith("窗外")));
                Ui.main(() -> tab.load(site.url("/links/")));
                assertTrue(Ui.waitFor(8000, () -> !a.findViewById(R.id.speechBar).isShown()));
            } finally {
                Ui.finish(a);
                App.prefs().edit().remove("web_speech_rate").apply();
            }
        }
    }
}
