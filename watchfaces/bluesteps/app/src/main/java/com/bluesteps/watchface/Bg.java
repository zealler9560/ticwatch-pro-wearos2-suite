package com.bluesteps.watchface;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/** Background colour choices shared by the watch face and its config UI. */
final class Bg {
    static final String[] NAMES = {"浅蓝", "白色", "黑色", "深蓝", "米黄", "粉色", "薄荷", "深灰"};
    static final int[] COLORS = {
            Color.rgb(168, 216, 248), // 浅蓝 (default)
            Color.rgb(255, 255, 255), // 白色
            Color.rgb(0, 0, 0),       // 黑色
            Color.rgb(18, 54, 94),    // 深蓝
            Color.rgb(245, 230, 200), // 米黄
            Color.rgb(248, 200, 216), // 粉色
            Color.rgb(191, 232, 208), // 薄荷
            Color.rgb(58, 58, 58),    // 深灰
    };

    private Bg() {}

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    static int index(Context ctx) {
        int i = prefs(ctx).getInt("bg_index", 0);
        return (i >= 0 && i < COLORS.length) ? i : 0;
    }

    static void setIndex(Context ctx, int i) {
        prefs(ctx).edit().putInt("bg_index", i).apply();
    }

    static boolean isDark(int color) {
        double lum = 0.299 * Color.red(color) + 0.587 * Color.green(color)
                + 0.114 * Color.blue(color);
        return lum < 128;
    }
}
