package com.rc.updater;

import android.content.Context;
import android.os.Build;
import android.preference.PreferenceScreen;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import com.rc.novelreader.App;
import com.rc.novelreader.settings.SettingsActivity;
import com.rc.novelreader.testing.Ui;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** No GitHub traffic. A local APK fixture is optional for checking a real, same-signer upgrade. */
public class UpdateScreenTest {
    private ReleaseSource saved;
    private SettingsActivity settings;
    private SettingsActivity.Prefs page;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger downloads = new AtomicInteger();

    @Before public void open() {
        saved = Updater.source;
        settings = Ui.launch(SettingsActivity.class);
        page = Ui.openSettingsPage(settings, "about_settings");
    }

    @After public void close() {
        UpdateActivity dialog = Ui.get(() -> UpdateActivity.visible.get());
        Ui.finish(dialog);
        Ui.finish(settings);
        Ui.main(() -> {
            UpdateService.clear(App.I);
            Updater.source = saved;
            App.prefs().edit().remove("app_update_skip").remove("app_update_at").putBoolean("app_update", false).apply();
        });
    }

    private void mock(String tag, String edition, String arch, File apk) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(apk)) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) != -1; ) md.update(b, 0, n);
        }
        StringBuilder sum = new StringBuilder("sha256:");
        for (byte b : md.digest()) sum.append(String.format(Locale.ROOT, "%02x", b & 255));
        String name = Catalog.name("candyreader", edition, arch);
        JSONObject asset = new JSONObject().put("name", name).put("size", apk.length()).put("digest", sum.toString())
                .put("browser_download_url", "https://github.com/example/reader/releases/download/" + tag + "/" + name);
        byte[] body = new JSONObject().put("tag_name", tag).put("assets", new JSONArray().put(asset))
                .toString().getBytes("UTF-8");
        Ui.main(() -> Updater.source = new ReleaseSource("example/reader", "candyreader", Build.SUPPORTED_ABIS,
                (url, offset) -> new HttpURLConnection(new URL(url)) {
                    @Override public int getResponseCode() { return 200; }
                    @Override public boolean usingProxy() { return false; }
                    @Override public void disconnect() {}
                    @Override public void connect() {}
                    @Override public InputStream getInputStream() throws java.io.IOException {
                        if (getURL().getPath().endsWith(".apk")) {
                            downloads.incrementAndGet();
                            return new FileInputStream(apk);
                        }
                        requests.incrementAndGet();
                        return new ByteArrayInputStream(body);
                    }
                }));
    }

    private void tapSetting(String key) {
        Ui.main(() -> {
            PreferenceScreen screen = page.getPreferenceScreen();
            assertTrue(page.onPreferenceTreeClick(screen, page.findPreference(key)));
        });
        assertTrue(Ui.waitFor(5000, () -> UpdateActivity.visible.get() != null));
    }

    // Android animates the dialog bounds as its content changes. Click the actual button,
    // not a screen coordinate sampled while the window is moving.
    private static boolean click(View v, String label) {
        if (v instanceof Button && ((Button) v).getText().toString().startsWith(label)) return v.performClick();
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) if (click(group.getChildAt(i), label)) return true;
        }
        return false;
    }

    private static void tap(String label) {
        Ui.main(() -> assertTrue(label, click(UpdateActivity.visible.get().getWindow().getDecorView(), label)));
    }

    @Test public void autoOffManualSkipAndNoAutomaticDownload() throws Exception {
        mock("v99.0.1", Updater.edition, "universal", new File(App.I.getApplicationInfo().sourceDir));
        assertTrue(Ui.get(() -> page.findPreference("switch_edition").getSummary().toString().contains(Updater.version)));
        Ui.main(() -> App.prefs().edit().remove("app_update").apply());
        Ui.main(() -> Updater.auto(settings));
        Ui.sleep(200);
        assertEquals(0, requests.get());
        tapSetting("check_update");
        tap(App.I.getString(R.string.up_skip));
        assertTrue(Ui.waitFor(3000, () -> "v99.0.1".equals(App.prefs().getString("app_update_skip", ""))));
        assertTrue(Ui.waitFor(3000, () -> UpdateActivity.visible.get() == null));
        Ui.main(() -> {
            App.prefs().edit().putBoolean("app_update", true).apply();
            Updater.auto(settings);
        });
        Ui.sleep(250);
        assertEquals(1, requests.get());
        Ui.main(() -> {
            App.prefs().edit().remove("app_update_at").apply();
            Updater.auto(settings);
        });
        assertTrue(Ui.waitFor(4000, () -> requests.get() == 2 && App.prefs().contains("app_update_at")));
        Ui.sleep(250);
        assertNull(Ui.get(() -> UpdateActivity.visible.get()));
        tapSetting("check_update");
        assertEquals(3, requests.get());
        assertEquals(0, downloads.get());
    }

    @Test public void rejectsIncorrectPayloadAfterSuccessfulDownload() throws Exception {
        mock("v99.0.1", Updater.edition, "universal", new File(App.I.getApplicationInfo().sourceDir));
        tapSetting("check_update");
        tap(App.I.getString(R.string.up_update));
        assertTrue(Ui.waitFor(12000, () -> UpdateService.current != null && !UpdateService.current.downloading));
        assertEquals(R.string.up_wrong_apk, UpdateService.current.failure);
        assertNull(UpdateService.current.ready);
        assertEquals(1, requests.get());
        assertEquals(1, downloads.get());
    }

    @Test public void editionSwitchStopsForConsent() throws Exception {
        // An optional same-key adblock debug APK can be staged in the app cache by the test harness.
        Context c = App.I;
        File fixture = new File(c.getCacheDir(), "adblock-debug.apk");
        boolean real = fixture.isFile();
        String edition = "adblock".equals(Updater.edition) ? "lite" : "adblock";
        mock(real ? "v1.0.1" : Updater.version, edition, real ? "arm64" : "universal",
                real ? fixture : new File(c.getApplicationInfo().sourceDir));
        tapSetting("switch_edition");
        tap(Updater.label(c, edition));
        assertEquals(0, downloads.get());
        if (real) {
            tap(c.getString(R.string.up_update));
            assertTrue(Ui.waitFor(15000, () -> UpdateService.current != null && !UpdateService.current.downloading));
            assertEquals(0, UpdateService.current.failure);
            assertNotNull(UpdateService.current.ready);
            assertFalse(UpdateService.current.installing);
            assertEquals(1, downloads.get());
        }
    }
}
