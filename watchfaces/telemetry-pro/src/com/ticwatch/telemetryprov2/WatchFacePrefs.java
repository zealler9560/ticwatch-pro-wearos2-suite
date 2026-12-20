package com.ticwatch.telemetryprov2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * Shared user configuration for Telemetry Pro V2.
 * Includes official China Meteorological Administration city codes for fast domestic HTTP weather.
 */
public final class WatchFacePrefs {

    public static final String PREFS_NAME = "telemetry_pro_v2_prefs";

    public static final String KEY_THEME = "theme_index";
    public static final String KEY_IS_24H = "is_24h";
    public static final String KEY_BURN_IN = "burn_in_protect";
    public static final String KEY_MANUAL_LOC = "manual_loc";
    public static final String KEY_CITY_INDEX = "city_index";
    public static final String KEY_LAST_STATUS = "last_status";

    public static final class ThemePalette {
        public final String name;
        public final int primary;
        public final int secondary;
        public final int tertiary;

        public ThemePalette(String name, int primary, int secondary, int tertiary) {
            this.name = name;
            this.primary = primary;
            this.secondary = secondary;
            this.tertiary = tertiary;
        }
    }

    public static final ThemePalette[] THEMES = {
            new ThemePalette("战术橙青", Color.rgb(255, 109, 31), Color.rgb(56, 189, 248), Color.rgb(46, 213, 115)),
            new ThemePalette("赛博霓虹", Color.rgb(255, 46, 147), Color.rgb(0, 240, 255), Color.rgb(168, 85, 247)),
            new ThemePalette("军绿夜视", Color.rgb(57, 255, 20), Color.rgb(163, 230, 53), Color.rgb(34, 211, 238)),
            new ThemePalette("烈焰红金", Color.rgb(255, 59, 48), Color.rgb(255, 179, 0), Color.rgb(52, 211, 153)),
            new ThemePalette("冰川蓝白", Color.rgb(96, 165, 250), Color.rgb(226, 232, 240), Color.rgb(56, 189, 248)),
            new ThemePalette("琥珀复古", Color.rgb(245, 158, 11), Color.rgb(253, 230, 138), Color.rgb(132, 204, 22))
    };

    public static final class CityPreset {
        public final String name;
        public final double lat;
        public final double lon;
        public final String cnCode;

        public CityPreset(String name, double lat, double lon, String cnCode) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.cnCode = cnCode;
        }
    }

    public static final CityPreset[] CITIES = {
            new CityPreset("北京", 39.9042, 116.4074, "101010100"),
            new CityPreset("上海", 31.2304, 121.4737, "101020100"),
            new CityPreset("广州", 23.1291, 113.2644, "101280101"),
            new CityPreset("深圳", 22.5431, 114.0579, "101280601"),
            new CityPreset("杭州", 30.2741, 120.1551, "101210101"),
            new CityPreset("南京", 32.0603, 118.7969, "101190101"),
            new CityPreset("苏州", 31.2989, 120.5853, "101190401"),
            new CityPreset("成都", 30.5728, 104.0668, "101270101"),
            new CityPreset("重庆", 29.4316, 106.9123, "101040100"),
            new CityPreset("武汉", 30.5928, 114.3055, "101200101"),
            new CityPreset("西安", 34.3416, 108.9398, "101110101"),
            new CityPreset("天津", 39.3434, 117.3616, "101030100"),
            new CityPreset("长沙", 28.2282, 112.9388, "101250101"),
            new CityPreset("郑州", 34.7466, 113.6253, "101180101"),
            new CityPreset("青岛", 36.0671, 120.3826, "101120201"),
            new CityPreset("大连", 38.9140, 121.6147, "101070201"),
            new CityPreset("沈阳", 41.8057, 123.4315, "101070101"),
            new CityPreset("哈尔滨", 45.8038, 126.5349, "101050101"),
            new CityPreset("济南", 36.6512, 117.1201, "101120101"),
            new CityPreset("合肥", 31.8206, 117.2272, "101220101"),
            new CityPreset("厦门", 24.4798, 118.0894, "101230201"),
            new CityPreset("福州", 26.0745, 119.2965, "101230101"),
            new CityPreset("昆明", 24.8801, 102.8329, "101290101"),
            new CityPreset("贵阳", 26.6470, 106.6302, "101260101"),
            new CityPreset("南宁", 22.8170, 108.3665, "101300101"),
            new CityPreset("台北", 25.0330, 121.5654, "101340101"),
            new CityPreset("香港", 22.3193, 114.1694, "101320101"),
            new CityPreset("乌鲁木齐", 43.8256, 87.6168, "101130101")
    };

    private WatchFacePrefs() {}

    public static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static int getThemeIndex(Context ctx) {
        int idx = get(ctx).getInt(KEY_THEME, 0);
        return (idx < 0 || idx >= THEMES.length) ? 0 : idx;
    }

    public static ThemePalette getTheme(Context ctx) {
        return THEMES[getThemeIndex(ctx)];
    }

    public static void setThemeIndex(Context ctx, int idx) {
        get(ctx).edit().putInt(KEY_THEME, ((idx % THEMES.length) + THEMES.length) % THEMES.length).apply();
    }

    public static boolean is24Hour(Context ctx) {
        return get(ctx).getBoolean(KEY_IS_24H, true);
    }

    public static void set24Hour(Context ctx, boolean is24h) {
        get(ctx).edit().putBoolean(KEY_IS_24H, is24h).apply();
    }

    public static boolean isBurnInProtection(Context ctx) {
        return get(ctx).getBoolean(KEY_BURN_IN, true);
    }

    public static void setBurnInProtection(Context ctx, boolean enabled) {
        get(ctx).edit().putBoolean(KEY_BURN_IN, enabled).apply();
    }

    public static boolean isManualLocation(Context ctx) {
        return get(ctx).getBoolean(KEY_MANUAL_LOC, false);
    }

    public static void setManualLocation(Context ctx, boolean manual) {
        get(ctx).edit().putBoolean(KEY_MANUAL_LOC, manual).apply();
    }

    public static int getCityIndex(Context ctx) {
        int idx = get(ctx).getInt(KEY_CITY_INDEX, 13); // Zhengzhou
        return (idx < 0 || idx >= CITIES.length) ? 0 : idx;
    }

    public static CityPreset getManualCity(Context ctx) {
        return CITIES[getCityIndex(ctx)];
    }

    public static void setCityIndex(Context ctx, int idx) {
        get(ctx).edit()
                .putBoolean(KEY_MANUAL_LOC, true)
                .putInt(KEY_CITY_INDEX, ((idx % CITIES.length) + CITIES.length) % CITIES.length)
                .apply();
    }

    public static String getLastStatus(Context ctx) {
        return get(ctx).getString(KEY_LAST_STATUS, "等待更新");
    }

    public static void setLastStatus(Context ctx, String status) {
        get(ctx).edit().putString(KEY_LAST_STATUS, status).apply();
    }

    public static CityPreset findCityByName(String text) {
        if (text == null || text.isEmpty()) return null;
        for (CityPreset c : CITIES) {
            if (text.contains(c.name)) return c;
        }
        return null;
    }

    public static CityPreset findNearestCity(double lat, double lon) {
        double bestDist = Double.MAX_VALUE;
        CityPreset best = null;
        for (CityPreset c : CITIES) {
            double d = Math.hypot(c.lat - lat, c.lon - lon);
            if (d < bestDist) {
                bestDist = d;
                best = c;
            }
        }
        return (best != null && bestDist < 2.8) ? best : null;
    }
}
