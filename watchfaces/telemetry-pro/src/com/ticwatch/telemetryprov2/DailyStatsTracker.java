package com.ticwatch.telemetryprov2;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Locale;

/**
 * Persists daily steps (direct TYPE_STEP_COUNTER with midnight rollover & reboot recovery)
 * and daily heart rate MIN/MAX (reset at midnight).
 */
public final class DailyStatsTracker {

    private static final String PREFS = "telemetry_pro_stats";
    private static final String KEY_DATE = "date";
    private static final String KEY_BASE_RAW = "base_raw";
    private static final String KEY_LAST_RAW = "last_raw";
    private static final String KEY_ACCUM = "accum";
    private static final String KEY_STEPS = "steps";
    private static final String KEY_HR_MIN = "hr_min";
    private static final String KEY_HR_MAX = "hr_max";

    private final SharedPreferences prefs;
    private String savedDate;
    private float baselineRaw;
    private float lastRaw;
    private int accumulatedBeforeReboot;
    private int todaySteps;
    private int hrMin;
    private int hrMax;

    public DailyStatsTracker(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.savedDate = prefs.getString(KEY_DATE, "");
        this.baselineRaw = prefs.getFloat(KEY_BASE_RAW, -1f);
        this.lastRaw = prefs.getFloat(KEY_LAST_RAW, -1f);
        this.accumulatedBeforeReboot = prefs.getInt(KEY_ACCUM, 0);
        this.todaySteps = prefs.getInt(KEY_STEPS, 0);
        this.hrMin = prefs.getInt(KEY_HR_MIN, 0);
        this.hrMax = prefs.getInt(KEY_HR_MAX, 0);
    }

    public synchronized int getTodaySteps(Calendar now) {
        String today = formatDate(now);
        if (!today.equals(savedDate) && !savedDate.isEmpty()) {
            return 0;
        }
        return Math.max(0, todaySteps);
    }

    public synchronized int getHrMin(Calendar now) {
        return formatDate(now).equals(savedDate) ? hrMin : 0;
    }

    public synchronized int getHrMax(Calendar now) {
        return formatDate(now).equals(savedDate) ? hrMax : 0;
    }

    public synchronized int onStepCounterValue(float rawCounter, Calendar now) {
        if (rawCounter < 0f || Float.isNaN(rawCounter)) {
            return getTodaySteps(now);
        }
        String today = formatDate(now);

        if (savedDate.isEmpty() || baselineRaw < 0f) {
            savedDate = today;
            baselineRaw = rawCounter;
            lastRaw = rawCounter;
            accumulatedBeforeReboot = 0;
            todaySteps = 0;
            hrMin = 0;
            hrMax = 0;
        } else if (!today.equals(savedDate)) {
            savedDate = today;
            baselineRaw = rawCounter;
            lastRaw = rawCounter;
            accumulatedBeforeReboot = 0;
            todaySteps = 0;
            hrMin = 0;
            hrMax = 0;
        } else if (rawCounter < lastRaw || rawCounter < baselineRaw) {
            accumulatedBeforeReboot = Math.max(accumulatedBeforeReboot, todaySteps);
            baselineRaw = 0f;
            lastRaw = rawCounter;
            todaySteps = accumulatedBeforeReboot + Math.round(rawCounter);
        } else {
            lastRaw = rawCounter;
            int delta = Math.round(rawCounter - baselineRaw);
            if (delta < 0) delta = 0;
            todaySteps = accumulatedBeforeReboot + delta;
        }

        persist();
        return todaySteps;
    }

    public synchronized void onHeartRateValue(int bpm, Calendar now) {
        if (bpm <= 25 || bpm >= 240) return;
        String today = formatDate(now);
        if (!today.equals(savedDate)) {
            savedDate = today;
            // Don't overwrite baselineRaw if step sensor hasn't fired yet; reset daily HR stats
            hrMin = bpm;
            hrMax = bpm;
            if (baselineRaw >= 0f) {
                accumulatedBeforeReboot = 0;
                todaySteps = 0;
            }
        } else {
            if (hrMin == 0 || bpm < hrMin) hrMin = bpm;
            if (bpm > hrMax) hrMax = bpm;
        }
        persist();
    }

    private void persist() {
        prefs.edit()
                .putString(KEY_DATE, savedDate)
                .putFloat(KEY_BASE_RAW, baselineRaw)
                .putFloat(KEY_LAST_RAW, lastRaw)
                .putInt(KEY_ACCUM, accumulatedBeforeReboot)
                .putInt(KEY_STEPS, todaySteps)
                .putInt(KEY_HR_MIN, hrMin)
                .putInt(KEY_HR_MAX, hrMax)
                .apply();
    }

    private static String formatDate(Calendar cal) {
        return String.format(Locale.US, "%04d-%02d-%02d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH));
    }
}
