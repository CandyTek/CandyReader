package com.rc.novelreader.reader;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.DialogFragment;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.Button;

import com.rc.novelreader.R;

import java.util.Calendar;

public final class ReadingHistoryActivity extends ReadingPlacesActivity {
    private static final int CUSTOM = -1;
    private static final int[] DAYS = {0, 1, 7, 30, CUSTOM};
    private static final int[] BUTTONS = {R.id.rangeAll, R.id.rangeToday, R.id.rangeWeek, R.id.rangeMonth, R.id.rangeCustom};
    private int days;
    private long firstDay, lastDay;

    @Override boolean history() { return true; }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            days = state.getInt("days");
            firstDay = state.getLong("firstDay");
            lastDay = state.getLong("lastDay");
        }
        findViewById(R.id.historyRanges).setVisibility(View.VISIBLE);
        for (int i = 0; i < BUTTONS.length; i++) {
            final int value = DAYS[i];
            findViewById(BUTTONS[i]).setOnClickListener(v -> {
                if (value == CUSTOM) DateChoice.show(this, false, firstDay, 0);
                else select(value);
            });
        }
        updateButtons();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("days", days);
        out.putLong("firstDay", firstDay);
        out.putLong("lastDay", lastDay);
    }

    private void select(int value) {
        days = value;
        updateButtons();
        reload();
    }

    private void updateButtons() {
        Button custom = findViewById(R.id.rangeCustom);
        if (days == CUSTOM) {
            custom.setText(DateUtils.formatDateRange(this, firstDay, shiftDay(lastDay, 1) - 1,
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH));
        } else custom.setText(R.string.range_custom);
        for (int i = 0; i < BUTTONS.length; i++) {
            View button = findViewById(BUTTONS[i]);
            button.setSelected(days == DAYS[i]);
            if (button.isSelected()) button.post(() -> button.requestRectangleOnScreen(
                    new Rect(0, 0, button.getWidth(), button.getHeight()), true));
        }
    }

    @Override long[] timeRange() {
        if (days == 0) return null;
        if (days == CUSTOM) return new long[]{firstDay, shiftDay(lastDay, 1)};
        long today = shiftDay(System.currentTimeMillis(), 0);
        return new long[]{shiftDay(today, 1 - days), shiftDay(today, 1)};
    }

    private static long shiftDay(long time, int delta) {
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(time);
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        day.add(Calendar.DATE, delta);
        return day.getTimeInMillis();
    }

    public static final class DateChoice extends DialogFragment {
        static void show(ReadingHistoryActivity activity, boolean end, long initial, long minimum) {
            DateChoice choice = new DateChoice();
            Bundle args = new Bundle();
            args.putBoolean("end", end);
            args.putLong("initial", initial);
            args.putLong("minimum", minimum);
            choice.setArguments(args);
            choice.show(activity.getFragmentManager(), "historyDate");
        }

        @Override public Dialog onCreateDialog(Bundle state) {
            ReadingHistoryActivity activity = (ReadingHistoryActivity) getActivity();
            Bundle args = getArguments();
            boolean end = args.getBoolean("end");
            long minimum = args.getLong("minimum");
            Calendar date = Calendar.getInstance();
            long initial = args.getLong("initial");
            if (initial != 0) date.setTimeInMillis(initial);
            DatePickerDialog picker = new DatePickerDialog(activity, (view, year, month, day) -> {
                Calendar picked = Calendar.getInstance();
                picked.clear();
                picked.set(year, month, day);
                long time = picked.getTimeInMillis();
                if (end) {
                    activity.firstDay = minimum;
                    activity.lastDay = time;
                    activity.select(CUSTOM);
                } else {
                    show(activity, true, Math.max(time, activity.lastDay), time);
                }
            }, date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH));
            picker.setTitle(end ? R.string.range_end : R.string.range_start);
            picker.getDatePicker().setMaxDate(System.currentTimeMillis());
            if (end) picker.getDatePicker().setMinDate(minimum);
            return picker;
        }
    }
}
