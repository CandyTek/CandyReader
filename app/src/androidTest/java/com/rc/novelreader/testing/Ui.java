package com.rc.novelreader.testing;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.os.SystemClock;
import android.preference.PreferenceScreen;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ListAdapter;

import com.rc.novelreader.settings.SettingsActivity;

import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/** What a screen test needs: start an activity, act on the main thread, wait for something to become true. */
public final class Ui {
    private Ui() {
    }

    @SuppressWarnings("unchecked")
    public static <T extends Activity> T launch(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // startActivitySync waits for onCreate. A singleTop shelf left by a previous
        // screen can instead receive onNewIntent, leaving instrumentation waiting forever.
        if (i.getComponent() != null && com.rc.novelreader.shelf.ShelfActivity.class.getName().equals(i.getComponent().getClassName()))
            i.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        T a = (T) SuiteRunner.I.startActivitySync(i);
        SuiteRunner.I.waitForIdleSync();
        return a;
    }

    public static <T extends Activity> T launch(Class<T> c) {
        return launch(new Intent(SuiteRunner.I.getTargetContext(), c));
    }

    public static SettingsActivity.Prefs openSettingsPage(SettingsActivity settings, String key) {
        return get(() -> {
            SettingsActivity.Prefs root = (SettingsActivity.Prefs) settings.getFragmentManager().findFragmentById(android.R.id.content);
            PreferenceScreen index = root.getPreferenceScreen();
            ListAdapter rows = index.getRootAdapter();
            for (int i = 0; i < rows.getCount(); i++) {
                PreferenceScreen section = (PreferenceScreen) rows.getItem(i);
                if (key.equals(section.getKey())) {
                    index.onItemClick(settings.findViewById(android.R.id.list), null, i, i);
                    settings.getFragmentManager().executePendingTransactions();
                    SettingsActivity.Prefs page = (SettingsActivity.Prefs) settings.getFragmentManager().findFragmentById(android.R.id.content);
                    org.junit.Assert.assertEquals(key, page.getPreferenceScreen().getKey());
                    return page;
                }
            }
            throw new AssertionError("Missing settings page " + key);
        });
    }

    public static void main(Runnable r) {
        SuiteRunner.I.runOnMainSync(r);
    }

    private static AccessibilityNodeInfo editor(AccessibilityNodeInfo node) {
        if (node == null || node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = editor(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    /** Replace the text of the editor in the active dialog. */
    public static void type(String value) {
        long end = SystemClock.uptimeMillis() + 4000;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        do {
            AccessibilityNodeInfo input = editor(SuiteRunner.I.getUiAutomation().getRootInActiveWindow());
            if (input != null && input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return;
            sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("Missing editor");
    }

    /** Wait for the requested dialog before targeting an editor (the browser also has a URL field). */
    public static void waitForText(String label) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        do {
            AccessibilityNodeInfo root = SuiteRunner.I.getUiAutomation().getRootInActiveWindow();
            if (root != null && !root.findAccessibilityNodeInfosByText(label).isEmpty()) return;
            sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Missing " + label);
    }

    public static void tapText(String label) throws Exception {
        android.app.UiAutomation ui = SuiteRunner.I.getUiAutomation();
        ui.waitForIdle(400, 5000);
        // When one sheet opens another, the old window can lose focus before
        // the new one has an accessibility root.
        long deadline = SystemClock.uptimeMillis() + 3000;
        java.util.List<android.view.accessibility.AccessibilityNodeInfo> items = java.util.Collections.emptyList();
        do {
            android.view.accessibility.AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null) items = root.findAccessibilityNodeInfosByText(label);
            if (!items.isEmpty()) break;
            sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        org.junit.Assert.assertFalse("Missing on screen: " + label, items.isEmpty());
        android.graphics.Rect bounds = new android.graphics.Rect();
        android.view.accessibility.AccessibilityNodeInfo target = items.get(0);
        for (android.view.accessibility.AccessibilityNodeInfo item : items) {
            if (item.isClickable() && (label.equalsIgnoreCase(String.valueOf(item.getText()))
                    || label.equals(String.valueOf(item.getContentDescription())))) {
                // A dialog can move as the keyboard opens or closes on Android 6 and 7.
                // Activate its actual button instead of tapping the old screen coordinates.
                if (("android.widget.Button".equals(item.getClassName()) || "android.widget.ImageButton".equals(item.getClassName()))
                        && item.isEnabled() && item.isVisibleToUser() && item.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                target = item;
                break;
            }
        }
        target.getBoundsInScreen(bounds);
        try (java.io.InputStream done = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                ui.executeShellCommand("input tap " + bounds.centerX() + " " + bounds.centerY()))) {
            while (done.read() >= 0) { }
        }
    }

    public static <V> V get(final Callable<V> c) {
        final AtomicReference<V> out = new AtomicReference<>();
        final AtomicReference<Throwable> err = new AtomicReference<>();
        SuiteRunner.I.runOnMainSync(() -> {
            try {
                out.set(c.call());
            } catch (Throwable t) {
                err.set(t);
            }
        });
        if (err.get() != null) throw new AssertionError("on the main thread", err.get());
        return out.get();
    }

    /** Asks on the main thread every 100 ms. @return whether it became true in time */
    public static boolean waitFor(long ms, Callable<Boolean> what) {
        long end = SystemClock.uptimeMillis() + ms;
        while (true) {
            if (Boolean.TRUE.equals(get(what))) return true;
            if (SystemClock.uptimeMillis() > end) return false;
            SystemClock.sleep(100);
        }
    }

    public static void sleep(long ms) {
        SystemClock.sleep(ms);
    }

    /** Turns the screen to and fro; ends as the user had it. */
    public static void rotate(final Activity a, int times) {
        for (int i = 0; i < times; i++) {
            final int o = i % 2 == 0 ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            main(() -> a.setRequestedOrientation(o));
            sleep(700);
            SuiteRunner.I.waitForIdleSync();
        }
        main(() -> a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
        sleep(700);
        SuiteRunner.I.waitForIdleSync();
    }

    public static void finish(final Activity a) {
        if (a == null) return;
        main(a::finish);
        sleep(500);
        SuiteRunner.I.waitForIdleSync();
    }
}
