package com.rc.novelreader.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rc.novelreader.App;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.R;
import com.rc.novelreader.data.RuleStore;

import java.io.IOException;
import java.util.LinkedHashMap;

/** Show the notices shipped with this build, including the selected OCR engine. */
final class Licenses {
    static void show(Activity a) {
        LinkedHashMap<String, String[]> entries = new LinkedHashMap<>();
        entries.put(a.getString(R.string.oss_app), new String[]{"licenses/GPL-3.0.txt"});
        entries.put(a.getString(R.string.oss_jsoup), new String[]{"licenses/jsoup.txt"});
        entries.put(a.getString(R.string.oss_desugar), new String[]{"licenses/desugar_jdk_libs.txt"});
        entries.put(a.getString(R.string.oss_apache), new String[]{"licenses/NOTICE.txt", "licenses/Apache-2.0.txt"});
        if (BuildConfig.ADBLOCK) {
            entries.put(a.getString(R.string.oss_filter), new String[]{"adblock/NOTICE.txt", "adblock/MPL-2.0.txt", "licenses/GPL-3.0.txt"});
            entries.put(a.getString(R.string.oss_rust), new String[]{"adblock/THIRD-PARTY.txt"});
        }
        entries.put(a.getString(R.string.oss_paper), new String[]{"paper/LICENSE.txt"});
        if (BuildConfig.CHINESE_OCR) {
            entries.put(a.getString(R.string.oss_chinese), new String[]{"chinese-ocr/SOURCES.txt",
                    "chinese-ocr/LICENSE-ncnn.txt", "chinese-ocr/LICENSE-PaddleOCR.txt"});
        } else {
            try (java.io.InputStream ignored = a.getAssets().open("ocr/LICENSE.txt")) {
                entries.put(a.getString(R.string.oss_tesseract), new String[]{"ocr/NOTICE.txt", "ocr/LICENSE.txt"});
            } catch (IOException ignored) {} // Build without OCR
        }
        String[] labels = entries.keySet().toArray(new String[0]);
        new AlertDialog.Builder(a).setTitle(R.string.oss_licenses).setItems(labels, (d, i) ->
                App.IO.execute(() -> read(a, labels[i], entries.get(labels[i]))))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private static void read(Activity a, String title, String[] assets) {
        StringBuilder text = new StringBuilder();
        try {
            for (String path : assets) text.append(RuleStore.readAsset(a, path)).append("\n\n");
        } catch (IOException e) {
            App.toast(a.getString(R.string.open_failed, e.getMessage()));
            return;
        }
        App.MAIN.post(() -> {
            if (a.isDestroyed() || a.isFinishing()) return;
            TextView body = new TextView(a);
            body.setTextSize(14);
            body.setTextIsSelectable(true);
            body.setPadding(App.dp(20), App.dp(12), App.dp(20), App.dp(12));
            body.setText(text);
            ScrollView scroll = new ScrollView(a);
            scroll.addView(body);
            new AlertDialog.Builder(a).setTitle(title).setView(scroll).setPositiveButton(R.string.ok, null).show();
        });
    }
}
