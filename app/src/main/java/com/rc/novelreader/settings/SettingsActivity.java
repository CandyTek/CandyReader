package com.rc.novelreader.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.provider.Settings;
import android.text.InputType;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.browser.AdBlocker;
import com.rc.novelreader.browser.BrowserActivity;
import com.rc.novelreader.browser.SearchEngines;
import com.rc.novelreader.browser.SearchEnginesActivity;
import com.rc.novelreader.data.RuleStore;
import com.rc.novelreader.shelf.BookOpening;

import java.util.ArrayList;
import java.util.List;

@SuppressWarnings("deprecation")
public class SettingsActivity extends Activity implements PreferenceFragment.OnPreferenceStartFragmentCallback {
    public static final String DEFAULT_AD_LIST = "https://anti-ad.net/domains.txt";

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
                    section.getIcon().mutate().setTint(getActivity().getColor(R.color.brand));
                }
                return;
            }
            String key = getArguments().getString("section");
            setPreferenceScreen((PreferenceScreen) findPreference(key));
            if ("loading_settings".equals(key)) {
                bindPositiveNumber("reader_distance", "1");
                bindPositiveNumber("reader_interval", "60");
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
                case "ad_list": adListDialog(); break;
                case "ad_sites_off": adRulesDialog(false); break;
                case "marked_ad_pages": adRulesDialog(true); break;
                case "check_update": com.rc.novelreader.shelf.Updater.check(getActivity(), true); break;
                case "about":
                    new AlertDialog.Builder(getActivity()).setMessage(getString(R.string.about_text,
                            getString(R.string.app_name), com.rc.novelreader.BuildConfig.VERSION_NAME))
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

        private void bind() {
            if (getArguments() == null) return;
            switch (getPreferenceScreen().getKey()) {
                case "tabs_settings":
                    findPreference("manage_engines").setSummary(SearchEngines.name(getActivity()));
                    break;
                case "sniff_settings":
                    int[] c = RuleStore.counts();
                    findPreference("rules").setSummary(getString(R.string.pref_rules_sum, c[0], c[1], c[2]));
                    break;
                case "ad_settings":
                    int[] a = AdBlocker.counts();
                    findPreference("ad_list").setSummary(getString(R.string.pref_ad_list_sum, a[0], a[1]));
                    findPreference("ad_sites_off").setSummary(String.valueOf(AdBlocker.sitesOff().size()));
                    findPreference("marked_ad_pages").setSummary(String.valueOf(AdBlocker.markedPages().size()));
                    break;
                case "content_settings":
                    String ua = App.prefs().getString("ua_custom", "");
                    findPreference("ua_custom").setSummary(ua.isEmpty() ? getString(R.string.none) : ua);
                    break;
            }
        }

        /** Subscribes to a hosts / domain block list, downloaded on demand. */
        private void adListDialog() {
            final Activity a = getActivity();
            final EditText url = new EditText(a);
            url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            url.setText(App.prefs().getString("ad_list_url", DEFAULT_AD_LIST));
            FrameLayout box = new FrameLayout(a);
            box.setPadding(App.dp(20), App.dp(8), App.dp(20), 0);
            box.addView(url);
            new AlertDialog.Builder(a).setTitle(R.string.pref_ad_list).setMessage(R.string.ad_list_help).setView(box)
                    .setPositiveButton(R.string.update, (d, w) -> {
                        final String u = url.getText().toString().trim();
                        if (!u.startsWith("http")) return;
                        App.prefs().edit().putString("ad_list_url", u).apply();
                        App.toast(getString(R.string.updating));
                        App.IO.execute(() -> {
                            try {
                                int n = AdBlocker.updateList(u);
                                App.toast(a.getString(R.string.ad_list_updated, n));
                            } catch (Exception e) {
                                App.toast(a.getString(R.string.download_failed, String.valueOf(e.getMessage())));
                            }
                            App.MAIN.post(() -> {
                                if (isAdded()) bind();
                            });
                        });
                    })
                    .setNeutralButton(R.string.remove, (d, w) -> {
                        AdBlocker.removeList();
                        bind();
                    })
                    .setNegativeButton(R.string.cancel, null).show();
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
