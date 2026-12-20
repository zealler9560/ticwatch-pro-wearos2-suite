package com.bluesteps.watchface;

import android.content.Context;

/**
 * Manual city override for weather/sunrise. Needed because this home
 * network proxies foreign traffic, so IP geolocation reports the proxy
 * exit city, and the watch rarely has a GPS fix indoors.
 * Index 0 = auto (GPS, then IP). Default is Zhengzhou (home).
 */
final class Cities {
    static final String[] NAMES = {
            "自动定位", "郑州市", "北京市", "上海市", "广州市", "深圳市",
            "杭州市", "南京市", "武汉市", "成都市", "西安市", "济南市",
    };
    static final double[] LATS = {
            0, 34.7578, 39.9042, 31.2304, 23.1291, 22.5431,
            30.2741, 32.0603, 30.5928, 30.5728, 34.3416, 36.6512,
    };
    static final double[] LONS = {
            0, 113.6486, 116.4074, 121.4737, 113.2644, 114.0579,
            120.1551, 118.7969, 114.3055, 104.0668, 108.9398, 117.1201,
    };

    private Cities() {}

    static int index(Context ctx) {
        int i = Bg.prefs(ctx).getInt("city_index", 1);
        return (i >= 0 && i < NAMES.length) ? i : 1;
    }

    static void setIndex(Context ctx, int i) {
        Bg.prefs(ctx).edit().putInt("city_index", i).apply();
        // Force the next weather refresh to pick up the new city.
        Weather.prefs(ctx).edit().putInt("schema", 0).putLong("attempt_at", 0).apply();
    }
}
