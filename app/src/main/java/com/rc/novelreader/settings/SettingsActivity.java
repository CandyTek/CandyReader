package com.rc.novelreader.settings;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.provider.Settings;
import android.text.InputType;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.rc.novelreader.App;
import com.rc.updater.Updater;
import com.rc.novelreader.BuildConfig;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.AdBlocker;
import com.rc.novelreader.browser.AdFilterLists;
import com.rc.novelreader.browser.BrowserActivity;
import com.rc.novelreader.browser.SearchEngines;
import com.rc.novelreader.browser.SearchEnginesActivity;
import com.rc.novelreader.browser.StrictSites;
import com.rc.novelreader.browser.WebFont;
import com.rc.novelreader.browser.WebTextSize;
import com.rc.novelreader.data.FontFiles;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.reader.SpeakService;
import com.rc.novelreader.shelf.BookOpening;
import com.rc.novelreader.shelf.DownloadService;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@SuppressWarnings("deprecation")
public class SettingsActivity extends Activity implements PreferenceFragment.OnPreferenceStartFragmentCallback {


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (savedInstanceState == null) {
            getFragmentManager().beginTransaction().replace(android.R.id.content, new Prefs()).commit();
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() != android.R.id.home) return super.onOptionsItemSelected(item);
        onBackPressed();
        return true;
    }

    @Override
    public boolean onPreferenceStartFragment(PreferenceFragment caller, Preference section) {
        Prefs page = new Prefs();
        Bundle args = new Bundle();
        args.putString("section", section.getKey());
        page.setArguments(args);
        getFragmentManager().beginTransaction().replace(android.R.id.content, page).addToBackStack(null).commit();
        return true;
    }

    @Override
    protected void onPause() {
        AdBlocker.reload();
        super.onPause();
    }

    public static class Prefs extends PreferenceFragment {
        private static final int PICK_WEB_FONT = 1;
        private static final int NOTIFICATIONS = 2;
        private static final String PROJECT = "https://github.com/CandyTek/CandyReader";
        private static final java.util.concurrent.ExecutorService FILTER_CHANGES =
                java.util.concurrent.Executors.newSingleThreadExecutor();
        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            if (!App.prefs().contains("image_mode")) App.prefs().edit().putString("image_mode",
                    App.prefs().getBoolean("block_images", false) ? "none" : "all").apply();
            addPreferencesFromResource(R.xml.prefs);
            if (getArguments() == null) {
                PreferenceScreen index = getPreferenceScreen();
                for (int i = 0; i < index.getPreferenceCount(); i++) {
                    Preference section = index.getPreference(i);
                    section.setFragment(Prefs.class.getName());
                    // Older framework versions load XML icons only when binding the row.
                    android.graphics.drawable.Drawable icon = section.getIcon();
                    if (icon == null) continue;
                    // Center the icon in the 72dp leading column without moving the title or summary.
                    icon = icon.mutate();
                    icon.setTint(getActivity().getColor(R.color.brand));
                    section.setIcon(new android.graphics.drawable.InsetDrawable(icon, App.dp(12), 0, 0, 0));
                }
                return;
            }
            String key = getArguments().getString("section");
            setPreferenceScreen((PreferenceScreen) findPreference(key));
            if ("reader_settings".equals(key)) {
                Preference threshold = findPreference("reader_auto_shelf");
                threshold.setSummary(shelfSummary(com.rc.novelreader.data.Library.autoShelfThreshold()));
                threshold.setOnPreferenceChangeListener((pref, value) -> {
                    try {
                        int chars = Integer.parseInt(value.toString());
                        if (chars >= 0) {
                            pref.setSummary(shelfSummary(chars));
                            return true;
                        }
                    } catch (NumberFormatException ignored) {}
                    App.toast(getString(R.string.reader_auto_shelf_invalid));
                    return false;
                });
            } else if ("loading_settings".equals(key)) {
                bindPositiveNumber("auto_check_interval", "120");
                bindPositiveNumber("reader_distance", "1");
                bindPositiveNumber("reader_interval", "60");
            } else if ("ad_settings".equals(key)) {
                if (!BuildConfig.ADBLOCK) findPreference("adblock").setSummary(R.string.pref_adblock_lite_sum);
                confirmStrict(StrictSites.CLICK, R.string.strict_click_confirm, R.string.strict_click_warning);
                confirmStrict(StrictSites.NAVIGATION, R.string.strict_navigation_confirm, R.string.strict_navigation_warning);
            } else if ("shelf_settings".equals(key)) {
                ((ListPreference) findPreference(BookOpening.STYLE_KEY)).setValue(BookOpening.style());
                findPreference("shelf_remember").setOnPreferenceChangeListener((p, value) -> {
                    if (Boolean.FALSE.equals(value)) App.prefs().edit().remove("shelf_folder")
                            .remove("shelf_status").remove("shelf_rating").apply();
                    return true;
                });
            }
        }

        @Override public boolean onPreferenceTreeClick(PreferenceScreen screen, Preference preference) {
            switch (preference.getKey()) {
                case "speech_notifications": openNotifications(); break;
                case "speech_battery": openSettings(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); break;
                case "speech_app": openSettings(appInfo(getActivity().getPackageName())); break;
                case "speech_engine":
                    String engine = Settings.Secure.getString(getActivity().getContentResolver(), Settings.Secure.TTS_DEFAULT_SYNTH);
                    openSettings(engine == null || engine.isEmpty() ? new Intent("com.android.settings.TTS_SETTINGS") : appInfo(engine));
                    break;
                case "web_font": fontDialog(); break;
                case "text_zoom":
                    WebTextSize.show(getActivity(), zoom ->
                            preference.setSummary(App.I.getString(R.string.web_font_percent, zoom)));
                    break;
                case "manage_engines": startActivity(new Intent(getActivity(), SearchEnginesActivity.class)); break;
                case "rules": startActivity(new Intent(getActivity(), RulesActivity.class)); break;
                case "user_scripts": startActivity(new Intent(getActivity(), ScriptsActivity.class)); break;
                case "clear_learned":
                    RuleStore.clearLearned();
                    bind();
                    App.toast(getString(R.string.cleared));
                    break;
                case "clear_browsing": BrowserActivity.clearDataDialog(getActivity(), null); break;
                case "long_press": com.rc.novelreader.browser.BarActions.configure(getActivity()); break;
                case "default_browser":
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
                    } catch (Exception e) {
                        App.toast(getString(R.string.no_app_found));
                    }
                    break;
                case "ad_list": AdFilterLists.whenReady(() -> { if (isAdded()) adListDialog(); }); break;
                case "ad_custom": AdFilterLists.whenReady(() -> { if (isAdded()) editFilters(true); }); break;
                case "ad_sites_off": adRulesDialog(false); break;
                case "marked_ad_pages": adRulesDialog(true); break;
                case "check_update": Updater.check(getActivity()); break;
                case "switch_edition": Updater.choose(getActivity()); break;
                case "licenses": Licenses.show(getActivity()); break;
                case "feedback": BrowserActivity.open(getActivity(), PROJECT + "/issues"); break;
                case "project_home": BrowserActivity.open(getActivity(), PROJECT); break;
                case "about":
                    new AlertDialog.Builder(getActivity()).setMessage(getString(R.string.about_text,
                            getString(R.string.app_name), BuildConfig.VERSION_NAME))
                            .setPositiveButton(R.string.ok, null).show();
                    break;
                default: return super.onPreferenceTreeClick(screen, preference);
            }
            return true;
        }

        @Override
        public void onResume() {
            super.onResume();
            getActivity().setTitle(getArguments() == null ? getString(R.string.settings) : getPreferenceScreen().getTitle());
            bind();
        }

        private String shelfSummary(int chars) {
            return chars == 0 ? getString(R.string.rd_off) : getString(R.string.reader_auto_shelf_value, chars);
        }

        private Intent appInfo(String pkg) {
            return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        }

        private void openSettings(Intent intent) {
            try {
                startActivity(intent);
            } catch (RuntimeException missing) {
                try {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                } catch (RuntimeException ignored) {
                    App.toast(getString(R.string.no_app_found));
                }
            }
        }

        private void openNotifications() {
            Activity a = getActivity();
            if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED && (!App.prefs().getBoolean("speech_notifications_asked", false)
                    || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                App.prefs().edit().putBoolean("speech_notifications_asked", true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
                return;
            }
            if (Build.VERSION.SDK_INT < 26) {
                openSettings(appInfo(a.getPackageName()));
                return;
            }
            NotificationManager manager = a.getSystemService(NotificationManager.class);
            Intent intent = manager.areNotificationsEnabled() && manager.getNotificationChannel(SpeakService.CHANNEL) != null
                    ? new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, SpeakService.CHANNEL)
                    : new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            openSettings(intent.putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
        }

        @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
            super.onRequestPermissionsResult(request, permissions, grants);
            if (request == NOTIFICATIONS && isAdded()) bind();
        }

        private void bindSpeechPermissions() {
            Activity a = getActivity();
            NotificationManager manager = a.getSystemService(NotificationManager.class);
            boolean allowed = Build.VERSION.SDK_INT < 24 || manager.areNotificationsEnabled();
            if (Build.VERSION.SDK_INT >= 26 && allowed) {
                NotificationChannel channel = manager.getNotificationChannel(SpeakService.CHANNEL);
                allowed = channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
            }
            findPreference("speech_notifications").setSummary(allowed ? R.string.speech_notifications_on
                    : R.string.speech_notifications_off);
            boolean exempt = a.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(a.getPackageName());
            findPreference("speech_battery").setSummary(exempt ? getString(R.string.speech_battery_on)
                    : getString(R.string.speech_battery_off, getString(R.string.app_name)));
        }

        private void bindPositiveNumber(String key, String defaultValue) {
            Preference number = findPreference(key);
            number.setSummary(App.prefs().getString(key, defaultValue));
            number.setOnPreferenceChangeListener((pref, value) -> {
                try {
                    if (Integer.parseInt(value.toString()) > 0) {
                        pref.setSummary(value.toString());
                        return true;
                    }
                } catch (NumberFormatException ignored) {
                }
                App.toast(getString(R.string.reader_distance_invalid));
                return false;
            });
        }

        private void confirmStrict(StrictSites mode, int question, int warning) {
            SwitchPreference toggle = (SwitchPreference) findPreference(mode.key);
            toggle.setOnPreferenceChangeListener((pref, value) -> {
                if (Boolean.FALSE.equals(value)) return true;
                String message = getString(warning, getString(mode.exceptions.add), getString(mode.blacklist.add));
                new AlertDialog.Builder(getActivity()).setTitle(question).setMessage(message)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.strict_enable, (dialog, which) -> toggle.setChecked(true)).show();
                return false;
            });
        }

        private void bindStrictList(StrictSites.SiteList sites) {
            Preference list = findPreference(sites.key);
            list.setSummary(getString(sites.summary, sites.hosts().size()));
            list.setOnPreferenceClickListener(pref -> {
                Set<String> kept = new HashSet<>(sites.hosts());
                if (kept.isEmpty()) {
                    App.toast(getString(R.string.strict_list_empty));
                    return true;
                }
                String[] names = kept.toArray(new String[0]);
                java.util.Arrays.sort(names);
                boolean[] checked = new boolean[names.length];
                java.util.Arrays.fill(checked, true);
                new AlertDialog.Builder(getActivity()).setTitle(getString(R.string.strict_keep, pref.getTitle()))
                        .setMultiChoiceItems(names, checked, (dialog, which, keep) -> {
                            if (keep) kept.add(names[which]);
                            else kept.remove(names[which]);
                        })
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.ok, (dialog, which) -> {
                            sites.save(kept);
                            bindStrictList(sites);
                        }).show();
                return true;
            });
        }

        private void bind() {
            if (getArguments() == null) return;
            switch (getPreferenceScreen().getKey()) {
                case "speech_settings": bindSpeechPermissions(); break;
                case "about_settings":
                    findPreference("switch_edition").setSummary(Updater.installed(getActivity()));
                    break;
                case "shelf_settings":
                    // The cache progress screen can also change this limit.
                    ((ListPreference) findPreference(DownloadService.LIMIT_KEY)).setValue(String.valueOf(DownloadService.limit()));
                    break;
                case "tabs_settings":
                    findPreference("manage_engines").setSummary(SearchEngines.name(getActivity()));
                    break;
                case "sniff_settings":
                    int[] c = RuleStore.counts();
                    findPreference("rules").setSummary(getString(R.string.pref_rules_sum, c[0], c[1], c[2]));
                    break;
                case "ad_settings":
                    for (StrictSites mode : StrictSites.values()) {
                        bindStrictList(mode.blacklist);
                        bindStrictList(mode.exceptions);
                    }
                    AdFilterLists.whenReady(() -> {
                        if (isAdded()) findPreference("ad_list").setSummary(getString(R.string.pref_ad_list_sum, AdFilterLists.totalCount()));
                    });
                    findPreference("ad_sites_off").setSummary(String.valueOf(AdBlocker.sitesOff().size()));
                    findPreference("marked_ad_pages").setSummary(String.valueOf(AdBlocker.markedPages().size()));
                    break;
                case "content_settings":
                    findPreference("web_font").setSummary(getString(R.string.web_font_summary,
                            WebFont.label(App.prefs().getString("web_font", ""))));
                    findPreference("text_zoom").setSummary(getString(R.string.web_font_percent, WebTextSize.percent()));
                    String ua = App.prefs().getString("ua_custom", "");
                    findPreference("ua_custom").setSummary(ua.isEmpty() ? getString(R.string.none) : ua);
                    break;
            }
        }

        private void fontDialog() {
            String current = App.prefs().getString("web_font", "");
            List<String> keys = new ArrayList<>(), labels = new ArrayList<>();
            for (WebFont.Family family : WebFont.Family.values()) {
                keys.add(family.key);
                labels.add(getString(family.label));
            }
            SystemFontPicker.addChoices(keys, labels, current, false);
            for (File file : FontFiles.list()) {
                keys.add(file.getName());
                labels.add(file.getName());
            }
            new AlertDialog.Builder(getActivity()).setTitle(R.string.web_font)
                    .setSingleChoiceItems(labels.toArray(new String[0]), Math.max(0, keys.indexOf(current)), (dialog, which) -> {
                        dialog.dismiss();
                        String key = keys.get(which);
                        if (key == null || key.startsWith(FontFiles.SYSTEM_FILE))
                            SystemFontPicker.show(getActivity(), current, false, this::selectFont);
                        else selectFont(key);
                    })
                    .setNeutralButton(R.string.rd_font_import, (dialog, which) -> pickFont())
                    .setNegativeButton(R.string.cancel, null).show();
        }

        private void pickFont() {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            try {
                startActivityForResult(intent, PICK_WEB_FONT);
            } catch (android.content.ActivityNotFoundException e) {
                try {
                    startActivityForResult(intent.setAction(Intent.ACTION_GET_CONTENT), PICK_WEB_FONT);
                } catch (android.content.ActivityNotFoundException ignored) {
                    App.toast(getString(R.string.no_app_found));
                }
            }
        }

        @Override public void onActivityResult(int request, int result, Intent data) {
            super.onActivityResult(request, result, data);
            if (request != PICK_WEB_FONT || result != RESULT_OK || data == null || data.getData() == null) return;
            App.IO.execute(() -> {
                File font = FontFiles.importFile(data.getData());
                App.MAIN.post(() -> {
                    if (font == null) App.toast(App.I.getString(R.string.rd_font_bad));
                    else selectFont(font.getName());
                });
            });
        }

        private void selectFont(String key) {
            App.prefs().edit().putString("web_font", key).apply();
            if (isAdded()) bind();
        }

        private void adListDialog() {
            List<String> urls = new ArrayList<>(AdFilterLists.counts().keySet());
            urls.remove("custom");
            String suggested = BuildConfig.ADBLOCK ? AdFilterLists.EASYLIST : AdFilterLists.LEGACY_URL;
            if (!urls.contains(suggested)) urls.add(0, suggested);
            List<String> labels = new ArrayList<>();
            for (String u : urls) {
                Integer count = AdFilterLists.counts().get(u);
                String name = BuildConfig.ADBLOCK && u.equals(AdFilterLists.EASYLIST) ? getString(R.string.ad_easylist) : u;
                labels.add(count == null ? name : getString(R.string.ad_list_entry, name, count));
            }
            new AlertDialog.Builder(getActivity()).setTitle(R.string.pref_ad_list)
                    .setItems(labels.toArray(new String[0]), (d, i) -> listActions(urls.get(i)))
                    .setPositiveButton(R.string.add, (d, w) -> editFilters(false))
                    .setNegativeButton(R.string.cancel, null).show();
        }

        private void listActions(String url) {
            boolean bundled = BuildConfig.ADBLOCK && url.equals(AdFilterLists.EASYLIST);
            AlertDialog.Builder dialog = new AlertDialog.Builder(getActivity()).setTitle(bundled ? getString(R.string.ad_easylist) : url)
                    .setMessage(R.string.ad_list_manual)
                    .setPositiveButton(R.string.update, (d, w) -> runFilterChange(() -> AdFilterLists.update(url)))
                    .setNegativeButton(R.string.cancel, null);
            if (AdFilterLists.counts().containsKey(url))
                dialog.setNeutralButton(bundled ? R.string.ad_list_reset : R.string.remove,
                        (d, w) -> runFilterChange(() -> { AdFilterLists.remove(url); return -1; }));
            dialog.show();
        }

        private void editFilters(boolean custom) {
            EditText input = new EditText(getActivity());
            FrameLayout box = new FrameLayout(getActivity());
            box.setPadding(App.dp(20), App.dp(8), App.dp(20), 0);
            box.addView(input);
            if (custom) {
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                input.setMinLines(4);
                input.setMaxLines(12);
                input.setText(AdFilterLists.custom());
            } else {
                input.setSingleLine(true);
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            }
            int help = custom ? R.string.ad_custom_help : R.string.ad_list_help;
            if (!BuildConfig.ADBLOCK) help = custom ? R.string.ad_custom_lite_help : R.string.ad_list_lite_help;
            new AlertDialog.Builder(getActivity()).setTitle(custom ? R.string.ad_custom : R.string.pref_ad_list)
                    .setMessage(help).setView(box)
                    .setPositiveButton(custom ? R.string.save : R.string.add, (d, w) -> {
                        String text = input.getText().toString().trim();
                        runFilterChange(() -> {
                            if (!custom) return AdFilterLists.update(text);
                            AdFilterLists.setCustom(text);
                            return -1;
                        });
                    }).setNegativeButton(R.string.cancel, null).show();
        }

        private void runFilterChange(java.util.concurrent.Callable<Integer> change) {
            final Activity a = getActivity();
            App.toast(a.getString(R.string.updating));
            FILTER_CHANGES.execute(() -> {
                try {
                    int count = change.call();
                    App.toast(count < 0 ? a.getString(R.string.ad_saved) : a.getString(R.string.ad_list_updated, count));
                } catch (Exception e) {
                    android.util.Log.w("AdFilterLists", "Change failed", e);
                    App.toast(a.getString(R.string.ad_list_failed));
                }
                App.MAIN.post(() -> { if (isAdded()) bind(); });
            });
        }

        private void adRulesDialog(boolean pages) {
            final List<String> rules = new ArrayList<>(pages ? AdBlocker.markedPages() : AdBlocker.sitesOff());
            if (rules.isEmpty()) {
                App.toast(getString(R.string.none));
                return;
            }
            String[] labels = rules.toArray(new String[0]);
            if (pages) for (int i = 0; i < labels.length; i++) {
                labels[i] = com.rc.novelreader.browser.AdPageDialog.label(getActivity(), rules.get(i));
            }
            final boolean[] keep = new boolean[rules.size()];
            java.util.Arrays.fill(keep, true);
            new AlertDialog.Builder(getActivity()).setTitle(pages ? R.string.keep_marked_pages : R.string.pref_ad_sites_off)
                    .setMultiChoiceItems(labels, keep, (d, which, on) -> keep[which] = on)
                    .setPositiveButton(R.string.ok, (d, w) -> {
                        for (int i = 0; i < keep.length; i++) {
                            if (keep[i]) continue;
                            if (pages) AdBlocker.setMarked(rules.get(i), false);
                            else AdBlocker.setSiteOff(rules.get(i), false);
                        }
                        bind();
                    })
                    .setNegativeButton(R.string.cancel, null).show();
        }
    }
}
