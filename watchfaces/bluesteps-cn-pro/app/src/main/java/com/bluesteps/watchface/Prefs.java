package com.bluesteps.watchface;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Watch-face customization preferences stored in the existing "config" SharedPreferences
 * so all v1.5 settings remain 100% compatible.
 */
final class Prefs {

    static final int ARC_STEPS = 0;
    static final int ARC_COUNTDOWN = 1;
    static final int ARC_DAY_LEFT = 2;
    static final int ARC_DAYLIGHT = 3;
    static final int ARC_YEAR_LEFT = 4;
    static final int ARC_HR_ZONE = 5;
    static final int ARC_KCAL = 6;

    static final String[] ARC_MODE_NAMES = {
            "步数目标", "倒计时", "今日剩余", "日照剩余", "今年剩余", "心率区间", "热量目标"
    };

    static final int[] STEP_GOAL_OPTIONS = {
            2000, 4000, 6000, 8000, 10000, 12000, 15000, 20000
    };

    static final int[] COUNTDOWN_MIN_OPTIONS = {
            5, 10, 15, 25, 30, 45, 60, 90, 120
    };

    static final int DEFAULT_KCAL_GOAL = 400;

    static final int[] BURN_IN_TIMEOUT_OPTIONS = {0, 1, 3, 5, 10, 15, 30};

    static int burnInTimeoutMinutes(Context ctx) {
        int m = sp(ctx).getInt("burn_in_timeout_min", 5);
        return m >= 0 ? m : 5;
    }

    static void setBurnInTimeoutMinutes(Context ctx, int minutes) {
        sp(ctx).edit().putInt("burn_in_timeout_min", Math.max(0, minutes)).apply();
    }


    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    static int rightArcMode(Context ctx) {
        int m = sp(ctx).getInt("right_arc_mode", ARC_STEPS);
        return (m >= 0 && m < ARC_MODE_NAMES.length) ? m : ARC_STEPS;
    }

    static void setRightArcMode(Context ctx, int mode) {
        sp(ctx).edit().putInt("right_arc_mode", mode).apply();
    }

    static int stepGoal(Context ctx) {
        int g = sp(ctx).getInt("step_goal", 8000);
        return g > 0 ? g : 8000;
    }

    static void setStepGoal(Context ctx, int goal) {
        sp(ctx).edit().putInt("step_goal", Math.max(500, goal)).apply();
    }

    static boolean use24Hour(Context ctx) {
        return sp(ctx).getBoolean("use_24h", true);
    }

    static void setUse24Hour(Context ctx, boolean use24h) {
        sp(ctx).edit().putBoolean("use_24h", use24h).apply();
    }

    static boolean burnInStroke(Context ctx) {
        return sp(ctx).getBoolean("burn_in_stroke", true);
    }

    static void setBurnInStroke(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean("burn_in_stroke", enabled).apply();
    }

    // ---- Countdown timer ----

    static int countdownMinutes(Context ctx) {
        int m = sp(ctx).getInt("cd_duration_min", 25);
        return m > 0 ? m : 25;
    }

    static void setCountdownMinutes(Context ctx, int minutes) {
        sp(ctx).edit().putInt("cd_duration_min", Math.max(1, minutes)).apply();
    }

    static void startCountdown(Context ctx) {
        long durMs = countdownMinutes(ctx) * 60000L;
        long endMs = System.currentTimeMillis() + durMs;
        sp(ctx).edit()
                .putLong("cd_end_ms", endMs)
                .putLong("cd_paused_rem_ms", 0L)
                .apply();
    }

    static void togglePauseCountdown(Context ctx) {
        SharedPreferences p = sp(ctx);
        long now = System.currentTimeMillis();
        long endMs = p.getLong("cd_end_ms", 0L);
        long pausedRem = p.getLong("cd_paused_rem_ms", 0L);
        if (endMs > now) {
            // Currently running -> pause
            p.edit().putLong("cd_end_ms", 0L)
                    .putLong("cd_paused_rem_ms", endMs - now).apply();
        } else if (pausedRem > 0L) {
            // Currently paused -> resume
            p.edit().putLong("cd_end_ms", now + pausedRem)
                    .putLong("cd_paused_rem_ms", 0L).apply();
        } else {
            // Not started or finished -> start fresh
            startCountdown(ctx);
        }
    }

    static void resetCountdown(Context ctx) {
        sp(ctx).edit().putLong("cd_end_ms", 0L).putLong("cd_paused_rem_ms", 0L).apply();
    }

    static boolean isCountdownRunning(Context ctx, long now) {
        return sp(ctx).getLong("cd_end_ms", 0L) > now;
    }

    static boolean isCountdownPaused(Context ctx) {
        SharedPreferences p = sp(ctx);
        return p.getLong("cd_end_ms", 0L) == 0L && p.getLong("cd_paused_rem_ms", 0L) > 0L;
    }

    /**
     * Returns remaining milliseconds:
     *  - > 0 if running or paused
     *  - 0 if finished
     *  - -1 if never started / reset (shows configured full duration)
     */
    static long countdownRemainingMs(Context ctx, long now) {
        SharedPreferences p = sp(ctx);
        long endMs = p.getLong("cd_end_ms", 0L);
        long pausedRem = p.getLong("cd_paused_rem_ms", 0L);
        if (endMs > 0L) {
            return Math.max(0L, endMs - now);
        }
        if (pausedRem > 0L) {
            return pausedRem;
        }
        return -1L;
    }
}
