package com.ticwatch.iceblueface;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Locale;

/**
 * Tracks daily steps directly from Sensor.TYPE_STEP_COUNTER without Google Fit.
 * Handles midnight rollover and watch reboots (when hardware counter resets to 0).
 */
public final class StepTracker {

    private static final String PREFS_NAME = "iceblue_step_tracker";
    private static final String KEY_DATE = "baseline_date";
    private static final String KEY_BASELINE_RAW = "baseline_raw";
    private static final String KEY_LAST_RAW = "last_raw";
    private static final String KEY_ACCUMULATED = "accumulated_before_reboot";
    private static final String KEY_TODAY_STEPS = "today_steps";

    private final SharedPreferences prefs;
    private String savedDate;
    private float baselineRaw;
    private float lastRaw;
    private int accumulatedBeforeReboot;
    private int todaySteps;

    public StepTracker(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.savedDate = prefs.getString(KEY_DATE, "");
        this.baselineRaw = prefs.getFloat(KEY_BASELINE_RAW, -1f);
        this.lastRaw = prefs.getFloat(KEY_LAST_RAW, -1f);
        this.accumulatedBeforeReboot = prefs.getInt(KEY_ACCUMULATED, 0);
        this.todaySteps = prefs.getInt(KEY_TODAY_STEPS, 0);
    }

    public synchronized int getTodaySteps(Calendar now) {
        String today = formatDate(now);
        if (!today.equals(savedDate) && !savedDate.isEmpty()) {
            // Day changed before next sensor event arrived; show 0 until next event sets baseline.
            return 0;
        }
        return Math.max(0, todaySteps);
    }

    public synchronized int onSensorValue(float rawCounter, Calendar now) {
        if (rawCounter < 0f || Float.isNaN(rawCounter)) {
            return getTodaySteps(now);
        }

        String today = formatDate(now);

        if (savedDate.isEmpty() || baselineRaw < 0f) {
            // First-ever reading: anchor baseline to current hardware counter.
            savedDate = today;
            baselineRaw = rawCounter;
            lastRaw = rawCounter;
            accumulatedBeforeReboot = 0;
            todaySteps = 0;
        } else if (!today.equals(savedDate)) {
            // Midnight rollover: start fresh day from current hardware counter.
            savedDate = today;
            baselineRaw = rawCounter;
            lastRaw = rawCounter;
            accumulatedBeforeReboot = 0;
            todaySteps = 0;
        } else if (rawCounter < lastRaw || rawCounter < baselineRaw) {
            // Device rebooted on the same day: hardware counter reset to 0.
            // Preserve steps already accumulated today before reboot.
            accumulatedBeforeReboot = Math.max(accumulatedBeforeReboot, todaySteps);
            baselineRaw = 0f;
            lastRaw = rawCounter;
            todaySteps = accumulatedBeforeReboot + Math.round(rawCounter);
        } else {
            // Normal same-day increment.
            lastRaw = rawCounter;
            int delta = Math.round(rawCounter - baselineRaw);
            if (delta < 0) delta = 0;
            todaySteps = accumulatedBeforeReboot + delta;
        }

        persist();
        return todaySteps;
    }

    private void persist() {
        prefs.edit()
                .putString(KEY_DATE, savedDate)
                .putFloat(KEY_BASELINE_RAW, baselineRaw)
                .putFloat(KEY_LAST_RAW, lastRaw)
                .putInt(KEY_ACCUMULATED, accumulatedBeforeReboot)
                .putInt(KEY_TODAY_STEPS, todaySteps)
                .apply();
    }

    private static String formatDate(Calendar cal) {
        return String.format(
                Locale.US,
                "%04d-%02d-%02d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH));
    }
}
