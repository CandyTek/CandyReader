package com.rc.novelreader.data;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Log;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.testing.SuiteRunner;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.io.InputStream;
import java.util.Scanner;
import static org.junit.Assert.*;

/** Explicit local-corpus benchmark; see the optional OCR build in README. */
public class GlyphOcrBenchmark {
    @Test public void comparePredictionsWithTranscribedImages() throws Exception {
        AssetManager assets = SuiteRunner.I.getContext().getAssets();
        JSONArray samples;
        try (Scanner manifest = new Scanner(assets.open("labels.json"), "UTF-8").useDelimiter("\\A")) {
            samples = new JSONArray(manifest.next());
        }
        int correct = 0, accepted = 0, wrong = 0, uses = 0, matchedUses = 0, wrongUses = 0;
        long start = SystemClock.elapsedRealtime();
        for (int i = 0; i < samples.length(); i++) {
            JSONObject sample = samples.getJSONObject(i);
            try (InputStream in = assets.open(sample.getString("file"))) {
                Bitmap bitmap = BitmapFactory.decodeStream(in);
                assertNotNull(bitmap);
                GlyphOcr.Prediction guess = GlyphOcr.predict(bitmap);
                String expected = sample.getString("expected");
                int count = sample.getInt("count");
                uses += count;
                if (expected.equals(guess.text)) correct++;
                if (sample.optBoolean(BuildConfig.CHINESE_OCR ? "expectChineseText" : "expectTesseractText")) {
                    assertEquals("Regression for " + sample.getString("file"), expected, guess.accepted());
                }
                if (!guess.accepted().isEmpty()) {
                    accepted++;
                    if (expected.equals(guess.text)) matchedUses += count;
                    else { wrong++; wrongUses += count; }
                }
                Log.i("GlyphBench", expected + " " + guess.text + " " + guess.confidence + " " + count);
            }
        }
        Log.i("GlyphBench", "samples=" + samples.length() + " rawCorrect=" + correct + " accepted=" + accepted
                + " wrong=" + wrong + " uses=" + uses + " matchedUses=" + matchedUses + " wrongUses=" + wrongUses
                + " ms=" + (SystemClock.elapsedRealtime() - start));
        assertTrue(samples.length() > 0);
        assertEquals("Incorrect substitutions among accepted predictions", 0, wrong);
    }
}
