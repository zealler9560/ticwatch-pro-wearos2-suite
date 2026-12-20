package com.bluesteps.watchface;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Weather / wind / sunrise-sunset / place name for the watch face.
 *
 * Sources (all key-free):
 *  - Position: watch LocationManager (last known, then a brief single
 *    update); falls back to IP geolocation (ipwho.is) when the watch has
 *    no fix — common indoors on this China Wear OS 2 build.
 *  - Weather + sunrise/sunset: Open-Meteo forecast API (only lat/lon sent).
 *  - Place name for GPS fixes: OpenStreetMap Nominatim reverse geocode
 *    (district/city level only).
 * Results are cached in SharedPreferences; refresh at most every 45 min,
 * failures back off 10 min and keep showing the last cache.
 */
final class Weather {
    private static final String TAG = "BlueSteps";
    private static final long STALE_MS = TimeUnit.MINUTES.toMillis(45);
    private static final long RETRY_MS = TimeUnit.MINUTES.toMillis(10);

    private static boolean fetching = false;

    private Weather() {}

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("weather", Context.MODE_PRIVATE);
    }

    static boolean hasData(Context ctx) {
        return prefs(ctx).contains("temp");
    }

    /** Force a refresh now (city changed / user tapped update). */
    static synchronized void forceRefresh(final Context ctx, final Runnable onDone) {
        SharedPreferences p = prefs(ctx);
        p.edit().putLong("fetched_at", 0).putLong("attempt_at", 0).apply();
        maybeRefresh(ctx, onDone);
    }

    /** Kick a background refresh if the cache is stale. onDone runs on the fetch thread. */
    static synchronized void maybeRefresh(final Context ctx, final Runnable onDone) {
        long now = System.currentTimeMillis();
        SharedPreferences p = prefs(ctx);
        long fetchedAt = p.getLong("fetched_at", 0);
        long attemptAt = p.getLong("attempt_at", 0);
        if (fetching) return;
        if (hasData(ctx) && p.getInt("schema", 0) == 4 && now - fetchedAt < STALE_MS) return;
        if (now - attemptAt < RETRY_MS && attemptAt > fetchedAt) return;
        fetching = true;
        p.edit().putLong("attempt_at", now).apply();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    fetch(ctx);
                } catch (Exception e) {
                    Log.w(TAG, "weather fetch failed: " + e);
                } finally {
                    synchronized (Weather.class) {
                        fetching = false;
                    }
                    if (onDone != null) onDone.run();
                }
            }
        }, "weather-fetch").start();
    }

    private static void fetch(Context ctx) throws Exception {
        // Default network on this watch is the Bluetooth companion proxy,
        // which times out on foreign endpoints; bind to Wi-Fi if present.
        ConnectivityManager cm = (ConnectivityManager)
                ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        boolean bound = false;
        try {
            if (cm != null) {
                for (Network n : cm.getAllNetworks()) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                    if (caps != null
                            && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        bound = cm.bindProcessToNetwork(n);
                        break;
                    }
                }
            }
            fetchInner(ctx);
        } finally {
            if (bound && cm != null) cm.bindProcessToNetwork(null);
        }
    }

    private static void fetchInner(Context ctx) throws Exception {
        double lat = Double.NaN, lon = Double.NaN;
        String place = null;
        String source = null;

        Location loc = watchLocation(ctx);
        if (loc != null) {
            lat = loc.getLatitude();
            lon = loc.getLongitude();
            source = "gps/" + loc.getProvider();
            place = reverseGeocode(lat, lon);
        }
        if (Double.isNaN(lat) && Cities.index(ctx) > 0) {
            int ci = Cities.index(ctx);
            lat = Cities.LATS[ci];
            lon = Cities.LONS[ci];
            place = Cities.NAMES[ci];
            source = "manual-city";
        }
        if (Double.isNaN(lat)) {
            // Domestic IP lookup first: foreign IP services see this home
            // network's proxy exit (Taipei) and report the wrong city.
            // Taobao's endpoint is a CN domain (direct-routed) and returns
            // the broadband city; coordinates come from Open-Meteo geocoding.
            try {
                JSONObject tb = getJson(
                        "https://ip.taobao.com/outGetIpInfo?ip=myip&accessKey=alibaba-inc");
                JSONObject data = tb != null ? tb.optJSONObject("data") : null;
                String city = data != null ? data.optString("city", "") : "";
                if (city.length() > 0) {
                    JSONObject geo = getJson("https://geocoding-api.open-meteo.com/v1/search?name="
                            + java.net.URLEncoder.encode(city, "UTF-8")
                            + "&count=1&language=zh&format=json");
                    JSONArray results = geo != null ? geo.optJSONArray("results") : null;
                    if (results != null && results.length() > 0) {
                        JSONObject first = results.getJSONObject(0);
                        lat = first.optDouble("latitude", Double.NaN);
                        lon = first.optDouble("longitude", Double.NaN);
                        place = city.endsWith("市") ? city : city + "市";
                        source = "ip-cn";
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "cn ip lookup failed: " + e);
            }
        }
        if (Double.isNaN(lat)) {
            JSONObject ip = getJson("https://ipwho.is/?lang=zh-CN");
            if (ip != null && ip.optBoolean("success", false)) {
                lat = ip.optDouble("latitude", Double.NaN);
                lon = ip.optDouble("longitude", Double.NaN);
                place = ip.optString("city", "");
                source = "ip";
            }
        }
        if (Double.isNaN(lat) || Double.isNaN(lon)) {
            Log.w(TAG, "weather: no position (no fix, IP lookup failed)");
            return;
        }

        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,relative_humidity_2m,weather_code,"
                        + "wind_speed_10m,wind_direction_10m,surface_pressure"
                        + "&hourly=temperature_2m,weather_code"
                        + "&daily=sunrise,sunset,temperature_2m_max,temperature_2m_min"
                        + "&timezone=auto&forecast_days=2",
                lat, lon);
        JSONObject resp = getJson(url);
        if (resp == null) {
            Log.w(TAG, "weather: open-meteo no response");
            return;
        }
        JSONObject cur = resp.getJSONObject("current");
        JSONObject daily = resp.getJSONObject("daily");
        String sunrise = timePart(daily.getJSONArray("sunrise").optString(0, ""));
        String sunset = timePart(daily.getJSONArray("sunset").optString(0, ""));

        SharedPreferences.Editor e = prefs(ctx).edit();
        e.putFloat("temp", (float) cur.optDouble("temperature_2m", 0));
        e.putInt("code", cur.optInt("weather_code", -1));
        e.putFloat("wind_speed", (float) cur.optDouble("wind_speed_10m", 0));
        e.putInt("wind_dir", cur.optInt("wind_direction_10m", -1));
        e.putInt("humidity", cur.optInt("relative_humidity_2m", -1));
        e.putInt("pressure", Math.round((float) cur.optDouble("surface_pressure", 0)));
        e.putFloat("elevation", (float) resp.optDouble("elevation", 0));
        JSONArray tmax = daily.optJSONArray("temperature_2m_max");
        JSONArray tmin = daily.optJSONArray("temperature_2m_min");
        if (tmax != null && tmax.length() > 0) e.putFloat("tmax", (float) tmax.optDouble(0));
        if (tmin != null && tmin.length() > 0) e.putFloat("tmin", (float) tmin.optDouble(0));
        // Next-3-hours forecast: find current hour in hourly series.
        try {
            JSONObject hourly = resp.getJSONObject("hourly");
            JSONArray times = hourly.getJSONArray("time");
            JSONArray temps = hourly.getJSONArray("temperature_2m");
            JSONArray codes = hourly.getJSONArray("weather_code");
            String curTime = cur.optString("time", "");
            int idx = -1;
            for (int i = 0; i < times.length(); i++) {
                if (times.optString(i).compareTo(curTime) > 0) { idx = i; break; }
            }
            if (idx >= 0) {
                for (int k = 0; k < 3 && idx + k < times.length(); k++) {
                    e.putFloat("fc_temp" + k, (float) temps.optDouble(idx + k));
                    e.putInt("fc_code" + k, codes.optInt(idx + k, -1));
                }
            }
        } catch (Exception ignored) {
        }
        e.putString("sunrise", sunrise);
        e.putString("sunset", sunset);
        if (place != null && place.length() > 0) e.putString("place", place);
        e.putInt("schema", 4);
        e.putLong("fetched_at", System.currentTimeMillis());
        e.apply();
        Log.i(TAG, "weather ok src=" + source + " place=" + place
                + " temp=" + cur.optDouble("temperature_2m")
                + " code=" + cur.optInt("weather_code")
                + " wind=" + cur.optDouble("wind_speed_10m")
                + "/" + cur.optInt("wind_direction_10m")
                + " sun=" + sunrise + "-" + sunset);
    }

    private static String timePart(String iso) {
        int t = iso.indexOf('T');
        return (t >= 0 && iso.length() >= t + 6) ? iso.substring(t + 1, t + 6) : "";
    }

    // ---- position ----

    private static Location watchLocation(Context ctx) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        try {
            List<String> providers = lm.getProviders(true);
            for (String provider : providers) {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (Exception ignored) {
        }
        if (best != null
                && System.currentTimeMillis() - best.getTime() < TimeUnit.HOURS.toMillis(6)) {
            return best;
        }
        // No recent fix: ask once, briefly, from any enabled provider.
        final Location[] result = new Location[1];
        final CountDownLatch latch = new CountDownLatch(1);
        LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                result[0] = location;
                latch.countDown();
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        try {
            boolean asked = false;
            for (String provider : new String[]{
                    LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER}) {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestSingleUpdate(provider, listener, Looper.getMainLooper());
                    asked = true;
                }
            }
            if (asked) latch.await(8, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        } finally {
            try {
                lm.removeUpdates(listener);
            } catch (Exception ignored) {
            }
        }
        return result[0] != null ? result[0] : best;
    }

    private static String reverseGeocode(double lat, double lon) {
        try {
            String url = String.format(Locale.US,
                    "https://nominatim.openstreetmap.org/reverse?lat=%.5f&lon=%.5f"
                            + "&format=json&zoom=10&accept-language=zh-CN", lat, lon);
            JSONObject resp = getJson(url);
            if (resp == null) return null;
            String display = resp.optString("display_name", "");
            if (display.length() == 0) return null;
            // "中原区, 郑州市, 河南省, 中国" -> "中原区 郑州市" (district/city level)
            String[] parts = display.split(",");
            String first = parts[0].trim();
            if (parts.length > 1) {
                String second = parts[1].trim();
                if (!second.equals(first)) return first + " " + second;
            }
            return first;
        } catch (Exception e) {
            return null;
        }
    }

    // ---- http ----

    private static JSONObject getJson(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "BlueStepsWatchFace/1.1");
            if (conn.getResponseCode() != 200) return null;
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
            return new JSONObject(sb.toString());
        } catch (Exception e) {
            Log.w(TAG, "GET " + url + " failed: " + e);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---- display helpers ----

    static String conditionText(int code) {
        if (code == 0) return "晴";
        if (code == 1) return "晴间多云";
        if (code == 2) return "多云";
        if (code == 3) return "阴";
        if (code == 45 || code == 48) return "雾";
        if (code >= 51 && code <= 57) return "毛毛雨";
        if (code >= 61 && code <= 67) return "雨";
        if (code >= 71 && code <= 77) return "雪";
        if (code >= 80 && code <= 82) return "阵雨";
        if (code == 85 || code == 86) return "阵雪";
        if (code >= 95) return "雷阵雨";
        return "--";
    }

    static String windDirText(int deg) {
        if (deg < 0) return "--";
        String[] dirs = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};
        int idx = (int) Math.round(((deg % 360) / 45.0)) % 8;
        return dirs[idx] + "风";
    }
}
