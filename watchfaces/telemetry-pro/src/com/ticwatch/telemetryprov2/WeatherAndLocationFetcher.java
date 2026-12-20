package com.ticwatch.telemetryprov2;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Address;
import android.location.Geocoder;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * China-friendly Wear OS 2 weather & location fetcher with 7-day offline forecast cache:
 * - Binds directly to WiFi/4G Network (falls back to Bluetooth proxy if neither active)
 * - Primary: China-domestic Upyun CDN (t.weather.itboy.net) with 7-day daily forecast cache
 * - Fallback: Open-Meteo plain HTTP with 7-day daily forecast cache
 * - Automatically rolls over to the matching cached forecast day when offline across midnight
 */
public final class WeatherAndLocationFetcher {

    private static final String PREFS = "telemetry_pro_v2_weather";
    private static final String KEY_LAT = "lat";
    private static final String KEY_LON = "lon";
    private static final String KEY_LOC_SRC = "loc_src";
    private static final String KEY_CITY = "city";
    private static final String KEY_TEMP = "temp";
    private static final String KEY_BADGE = "badge";
    private static final String KEY_TMIN = "tmin";
    private static final String KEY_TMAX = "tmax";
    private static final String KEY_HUM = "hum";
    private static final String KEY_COND = "cond";
    private static final String KEY_WIND = "wind";
    private static final String KEY_SUNRISE = "sunrise";
    private static final String KEY_SUNSET = "sunset";
    private static final String KEY_UPDATED = "updated_ms";
    private static final String KEY_UPDATED_YMD = "updated_ymd";
    private static final String KEY_FORECAST_JSON = "forecast_7d_json";

    private static final Pattern INT_PATTERN = Pattern.compile("-?\\d+");

    public static final class WeatherData {
        public double lat;
        public double lon;
        public boolean hasCoords;
        public String locSource = "";
        public String cityName = "";
        public boolean hasWeather;
        public int tempC;
        public int tempMinC;
        public int tempMaxC;
        public int humidityPct;
        public String conditionText = "待更新";
        public String windText = "风速 --";
        public String badgeText = "体感--";
        public String apiSunrise = "";
        public String apiSunset = "";
        public long updatedMs;
        public String updatedYmd = "";
        public String forecastJson = "";
    }

    private WeatherAndLocationFetcher() {}

    public static WeatherData loadCached(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        WeatherData d = new WeatherData();
        if (WatchFacePrefs.isManualLocation(ctx)) {
            WatchFacePrefs.CityPreset city = WatchFacePrefs.getManualCity(ctx);
            d.lat = city.lat;
            d.lon = city.lon;
            d.hasCoords = true;
            d.locSource = "手动";
            d.cityName = city.name;
        } else if (p.contains(KEY_LAT) && p.contains(KEY_LON)) {
            d.lat = Double.longBitsToDouble(p.getLong(KEY_LAT, 0L));
            d.lon = Double.longBitsToDouble(p.getLong(KEY_LON, 0L));
            d.hasCoords = true;
            d.locSource = p.getString(KEY_LOC_SRC, "");
            d.cityName = p.getString(KEY_CITY, "");
        }

        d.updatedMs = p.getLong(KEY_UPDATED, 0L);
        d.updatedYmd = p.getString(KEY_UPDATED_YMD, "");
        d.forecastJson = p.getString(KEY_FORECAST_JSON, "");
        if (d.updatedMs > 0L) {
            d.hasWeather = true;
            d.tempC = p.getInt(KEY_TEMP, 0);
            d.tempMinC = p.getInt(KEY_TMIN, 0);
            d.tempMaxC = p.getInt(KEY_TMAX, 0);
            d.humidityPct = p.getInt(KEY_HUM, 0);
            d.conditionText = p.getString(KEY_COND, "多云");
            d.windText = p.getString(KEY_WIND, "风速 --");
            d.badgeText = p.getString(KEY_BADGE, "体感--");
            d.apiSunrise = p.getString(KEY_SUNRISE, "");
            d.apiSunset = p.getString(KEY_SUNSET, "");
            applyOfflineForecastForToday(d, Calendar.getInstance());
        }
        return d;
    }

    /**
     * If today's date differs from the last live sync date (offline day rollover),
     * automatically switches displayed weather/high/low/wind/sunrise/sunset to today's cached forecast!
     */
    public static void applyOfflineForecastForToday(WeatherData d, Calendar cal) {
        if (d == null || !d.hasWeather || d.forecastJson == null || d.forecastJson.isEmpty()) return;
        String todayYmd = String.format(Locale.US, "%04d-%02d-%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
        if (todayYmd.equals(d.updatedYmd)) {
            return; // Same day as live fetch — keep live real-time temperature
        }
        try {
            JSONArray arr = new JSONArray(d.forecastJson);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                if (todayYmd.equals(item.optString("ymd", ""))) {
                    d.tempMaxC = item.optInt("high", d.tempMaxC);
                    d.tempMinC = item.optInt("low", d.tempMinC);
                    d.tempC = Math.round((d.tempMaxC + d.tempMinC) / 2f);
                    d.conditionText = item.optString("type", d.conditionText);
                    d.windText = item.optString("wind", d.windText);
                    String sr = item.optString("sr", "");
                    String ss = item.optString("ss", "");
                    if (!sr.isEmpty()) d.apiSunrise = sr;
                    if (!ss.isEmpty()) d.apiSunset = ss;
                    d.badgeText = "离线预报";
                    return;
                }
            }
        } catch (Exception ignored) {
        }
    }

    public static String getFormattedLastUpdate(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long ms = p.getLong(KEY_UPDATED, 0L);
        if (ms <= 0L) {
            return "最后更新: 尚未更新";
        }
        String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ms));
        int forecastDays = 0;
        String fj = p.getString(KEY_FORECAST_JSON, "");
        if (!fj.isEmpty()) {
            try { forecastDays = new JSONArray(fj).length(); } catch (Exception ignored) {}
        }
        String suffix = (forecastDays > 1) ? (" · 已缓存" + forecastDays + "天预报") : "";
        return "最后更新: " + ts + suffix;
    }

    public static void saveCoords(Context ctx, double lat, double lon, String source) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAT, Double.doubleToLongBits(lat))
                .putLong(KEY_LON, Double.doubleToLongBits(lon))
                .putString(KEY_LOC_SRC, source)
                .apply();
    }

    private static void saveAll(Context ctx, WeatherData d) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAT, Double.doubleToLongBits(d.lat))
                .putLong(KEY_LON, Double.doubleToLongBits(d.lon))
                .putString(KEY_LOC_SRC, d.locSource)
                .putString(KEY_CITY, d.cityName)
                .putInt(KEY_TEMP, d.tempC)
                .putInt(KEY_TMIN, d.tempMinC)
                .putInt(KEY_TMAX, d.tempMaxC)
                .putInt(KEY_HUM, d.humidityPct)
                .putString(KEY_COND, d.conditionText)
                .putString(KEY_WIND, d.windText)
                .putString(KEY_BADGE, d.badgeText)
                .putString(KEY_SUNRISE, d.apiSunrise)
                .putString(KEY_SUNSET, d.apiSunset)
                .putLong(KEY_UPDATED, d.updatedMs)
                .putString(KEY_UPDATED_YMD, d.updatedYmd)
                .putString(KEY_FORECAST_JSON, d.forecastJson)
                .apply();
    }

    public static WeatherData fetchNow(Context ctx, WeatherData current) {
        WeatherData d = new WeatherData();
        Date nowDate = new Date();
        String nowHHMM = new SimpleDateFormat("HH:mm", Locale.US).format(nowDate);
        String todayYmd = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(nowDate);
        String cnCode = null;
        StringBuilder errLog = new StringBuilder();

        if (WatchFacePrefs.isManualLocation(ctx)) {
            WatchFacePrefs.CityPreset preset = WatchFacePrefs.getManualCity(ctx);
            d.lat = preset.lat;
            d.lon = preset.lon;
            d.hasCoords = true;
            d.locSource = "手动";
            d.cityName = preset.name;
            cnCode = preset.cnCode;
        } else {
            d.lat = current.lat;
            d.lon = current.lon;
            d.hasCoords = current.hasCoords;
            d.locSource = current.locSource;
            d.cityName = current.cityName;

            if (!d.hasCoords || "IP".equals(d.locSource)) {
                tryChinaIpGeolocation(ctx, d, errLog);
            }
            if (!d.hasCoords) {
                WatchFacePrefs.setLastStatus(ctx, nowHHMM + " 定位失败:" + (errLog.length() > 0 ? errLog.toString() : "无网络"));
                return current;
            }
            if (d.cityName == null || d.cityName.isEmpty()) {
                resolveCityName(ctx, d);
            }
            WatchFacePrefs.CityPreset matched = WatchFacePrefs.findCityByName(d.cityName);
            if (matched == null) matched = WatchFacePrefs.findNearestCity(d.lat, d.lon);
            if (matched != null) cnCode = matched.cnCode;
        }

        // 1. Primary: China-domestic Upyun CDN Weather API (live + 7-day forecast cache)
        if (cnCode != null && !cnCode.isEmpty()) {
            if (tryChinaItboyWeather(ctx, cnCode, d, errLog)) {
                d.updatedMs = System.currentTimeMillis();
                d.updatedYmd = todayYmd;
                saveAll(ctx, d);
                WatchFacePrefs.setLastStatus(ctx, nowHHMM + " 成功: " + d.cityName + " " + d.tempC + "°C " + d.conditionText);
                return d;
            }
        }

        // 2. Fallback: Open-Meteo plain HTTP (live + 7-day forecast cache)
        if (tryOpenMeteoWeather(ctx, d, errLog)) {
            d.updatedMs = System.currentTimeMillis();
            d.updatedYmd = todayYmd;
            saveAll(ctx, d);
            WatchFacePrefs.setLastStatus(ctx, nowHHMM + " 成功: " + d.cityName + " " + d.tempC + "°C");
            return d;
        }

        if (d.hasCoords) {
            saveCoords(ctx, d.lat, d.lon, d.locSource);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_CITY, d.cityName).apply();
        }
        String err = errLog.length() > 0 ? errLog.toString() : "超时";
        if (err.length() > 30) err = err.substring(0, 30);
        WatchFacePrefs.setLastStatus(ctx, nowHHMM + " 失败(" + err + ")");
        // Return previous cached data so we don't wipe out valid cached weather on temporary failure
        return current.hasWeather ? current : d;
    }

    private static boolean tryChinaItboyWeather(Context ctx, String cnCode, WeatherData d, StringBuilder errLog) {
        try {
            String body = httpGetDirect(ctx, "http://t.weather.itboy.net/api/weather/city/" + cnCode, errLog);
            if (body == null || body.isEmpty()) return false;
            JSONObject root = new JSONObject(body);
            if (root.optInt("status", 0) != 200) return false;
            JSONObject data = root.optJSONObject("data");
            if (data == null) return false;

            String wenduStr = data.optString("wendu", "");
            if (!wenduStr.isEmpty()) {
                d.tempC = (int) Math.round(Double.parseDouble(wenduStr));
            }
            d.humidityPct = extractFirstInt(data.optString("shidu", "0"), 0);
            String quality = data.optString("quality", "");
            d.badgeText = !quality.isEmpty() ? ("空气" + quality) : ("湿" + d.humidityPct + "%");

            JSONArray forecast = data.optJSONArray("forecast");
            if (forecast != null && forecast.length() > 0) {
                JSONArray cacheArr = new JSONArray();
                int limit = Math.min(7, forecast.length());
                for (int i = 0; i < limit; i++) {
                    JSONObject f = forecast.getJSONObject(i);
                    int hi = extractFirstInt(f.optString("high", ""), d.tempC);
                    int lo = extractFirstInt(f.optString("low", ""), d.tempC);
                    String type = f.optString("type", "多云");
                    String fx = f.optString("fx", "");
                    String fl = f.optString("fl", "");
                    String wind = (!fx.isEmpty() || !fl.isEmpty()) ? (fx + " " + fl).trim() : "微风";
                    String sr = f.optString("sunrise", "");
                    String ss = f.optString("sunset", "");
                    String ymd = f.optString("ymd", "");

                    if (i == 0) {
                        d.tempMaxC = hi;
                        d.tempMinC = lo;
                        d.conditionText = type;
                        d.windText = wind;
                        if (sr.length() == 5) d.apiSunrise = sr;
                        if (ss.length() == 5) d.apiSunset = ss;
                    }
                    if (!ymd.isEmpty()) {
                        JSONObject cObj = new JSONObject();
                        cObj.put("ymd", ymd);
                        cObj.put("high", hi);
                        cObj.put("low", lo);
                        cObj.put("type", type);
                        cObj.put("wind", wind);
                        cObj.put("sr", sr);
                        cObj.put("ss", ss);
                        cacheArr.put(cObj);
                    }
                }
                d.forecastJson = cacheArr.toString();
            }
            d.hasWeather = true;
            return true;
        } catch (Exception e) {
            errLog.append("CN:").append(e.getClass().getSimpleName());
            return false;
        }
    }

    private static boolean tryOpenMeteoWeather(Context ctx, WeatherData d, StringBuilder errLog) {
        try {
            String urlStr = String.format(Locale.US,
                    "http://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,wind_speed_10m_max,wind_direction_10m_dominant,sunrise,sunset"
                            + "&timezone=auto&forecast_days=7",
                    d.lat, d.lon);
            String body = httpGetDirect(ctx, urlStr, errLog);
            if (body == null || body.isEmpty()) return false;

            JSONObject root = new JSONObject(body);
            JSONObject cur = root.optJSONObject("current");
            if (cur == null) return false;

            d.tempC = (int) Math.round(cur.optDouble("temperature_2m", 0));
            int feels = (int) Math.round(cur.optDouble("apparent_temperature", d.tempC));
            d.badgeText = "体感" + feels + "\u00B0";
            d.humidityPct = (int) Math.round(cur.optDouble("relative_humidity_2m", 0));
            d.conditionText = wmoToZh(cur.optInt("weather_code", 0));
            int wspd = (int) Math.round(cur.optDouble("wind_speed_10m", 0));
            int wdir = (int) Math.round(cur.optDouble("wind_direction_10m", 0));
            d.windText = degToWindZh(wdir) + " " + wspd + "km/h";

            JSONObject daily = root.optJSONObject("daily");
            if (daily != null) {
                JSONArray times = daily.optJSONArray("time");
                JSONArray wmos = daily.optJSONArray("weather_code");
                JSONArray tmax = daily.optJSONArray("temperature_2m_max");
                JSONArray tmin = daily.optJSONArray("temperature_2m_min");
                JSONArray wspds = daily.optJSONArray("wind_speed_10m_max");
                JSONArray wdirs = daily.optJSONArray("wind_direction_10m_dominant");
                JSONArray sr = daily.optJSONArray("sunrise");
                JSONArray ss = daily.optJSONArray("sunset");

                if (tmax != null && tmax.length() > 0) d.tempMaxC = (int) Math.round(tmax.optDouble(0, d.tempC));
                if (tmin != null && tmin.length() > 0) d.tempMinC = (int) Math.round(tmin.optDouble(0, d.tempC));
                if (sr != null && sr.length() > 0) d.apiSunrise = extractHHMM(sr.optString(0, ""));
                if (ss != null && ss.length() > 0) d.apiSunset = extractHHMM(ss.optString(0, ""));

                if (times != null && times.length() > 0) {
                    JSONArray cacheArr = new JSONArray();
                    int limit = Math.min(7, times.length());
                    for (int i = 0; i < limit; i++) {
                        JSONObject cObj = new JSONObject();
                        cObj.put("ymd", times.optString(i, ""));
                        cObj.put("high", tmax != null ? (int) Math.round(tmax.optDouble(i, d.tempC)) : d.tempC);
                        cObj.put("low", tmin != null ? (int) Math.round(tmin.optDouble(i, d.tempC)) : d.tempC);
                        cObj.put("type", wmos != null ? wmoToZh(wmos.optInt(i, 0)) : d.conditionText);
                        int dwSpd = wspds != null ? (int) Math.round(wspds.optDouble(i, 0)) : 0;
                        int dwDir = wdirs != null ? (int) Math.round(wdirs.optDouble(i, 0)) : 0;
                        cObj.put("wind", degToWindZh(dwDir) + " " + dwSpd + "km/h");
                        cObj.put("sr", sr != null ? extractHHMM(sr.optString(i, "")) : "");
                        cObj.put("ss", ss != null ? extractHHMM(ss.optString(i, "")) : "");
                        cacheArr.put(cObj);
                    }
                    d.forecastJson = cacheArr.toString();
                }
            }
            d.hasWeather = true;
            return true;
        } catch (Exception e) {
            errLog.append(" OM:").append(e.getClass().getSimpleName());
            return false;
        }
    }

    private static void tryChinaIpGeolocation(Context ctx, WeatherData d, StringBuilder errLog) {
        try {
            String resp = httpGetDirect(ctx, "http://myip.ipip.net/json", errLog);
            if (resp != null && !resp.isEmpty()) {
                JSONObject obj = new JSONObject(resp);
                JSONObject data = obj.optJSONObject("data");
                if (data != null) {
                    JSONArray loc = data.optJSONArray("location");
                    if (loc != null && loc.length() >= 3) {
                        String prov = loc.optString(1, "");
                        String city = loc.optString(2, "");
                        WatchFacePrefs.CityPreset matched = WatchFacePrefs.findCityByName(city);
                        if (matched == null) matched = WatchFacePrefs.findCityByName(prov);
                        if (matched != null) {
                            d.lat = matched.lat;
                            d.lon = matched.lon;
                            d.hasCoords = true;
                            d.locSource = "IP";
                            d.cityName = matched.name;
                            return;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        try {
            String resp = httpGetDirect(ctx, "http://ip-api.com/json/?lang=zh-CN", errLog);
            if (resp != null && !resp.isEmpty()) {
                JSONObject obj = new JSONObject(resp);
                if ("success".equals(obj.optString("status"))) {
                    double lat = obj.optDouble("lat", 0);
                    double lon = obj.optDouble("lon", 0);
                    if (lat != 0 || lon != 0) {
                        d.lat = lat;
                        d.lon = lon;
                        d.hasCoords = true;
                        d.locSource = "IP";
                        String city = obj.optString("city", "");
                        if (city.isEmpty()) city = obj.optString("regionName", "");
                        if (city.length() > 6) city = city.substring(0, 6);
                        d.cityName = city;
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private static void resolveCityName(Context ctx, WeatherData d) {
        try {
            if (Geocoder.isPresent()) {
                Geocoder g = new Geocoder(ctx, Locale.SIMPLIFIED_CHINESE);
                List<Address> list = g.getFromLocation(d.lat, d.lon, 1);
                if (list != null && !list.isEmpty()) {
                    Address a = list.get(0);
                    String name = a.getSubLocality();
                    if (name == null || name.isEmpty()) name = a.getLocality();
                    if (name == null || name.isEmpty()) name = a.getAdminArea();
                    if (name != null && !name.isEmpty()) {
                        if (name.length() > 6) name = name.substring(0, 6);
                        d.cityName = name;
                        return;
                    }
                }
            }
        } catch (Exception ignored) {}

        WatchFacePrefs.CityPreset nearest = WatchFacePrefs.findNearestCity(d.lat, d.lon);
        if (nearest != null) d.cityName = nearest.name;
    }

    private static String httpGetDirect(Context ctx, String urlStr, StringBuilder errLog) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            Network directNet = findDirectNetwork(ctx);
            if (directNet != null) {
                conn = (HttpURLConnection) directNet.openConnection(url);
            } else {
                conn = (HttpURLConnection) url.openConnection();
            }
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(9000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 8.0) AppleWebKit/537.36");
            int code = conn.getResponseCode();
            if (code != 200) {
                errLog.append("HTTP").append(code);
                return null;
            }
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return sb.toString();
        } catch (Exception e) {
            String msg = e.getClass().getSimpleName();
            if ("UnknownHostException".equals(msg)) msg = "DNS解析失败";
            else if ("SocketTimeoutException".equals(msg)) msg = "连接超时";
            else if ("ConnectException".equals(msg)) msg = "无法连接";
            errLog.append(msg);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Network findDirectNetwork(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            Network[] nets = cm.getAllNetworks();
            Network cellularFallback = null;
            for (Network n : nets) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps == null) continue;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    return n;
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    cellularFallback = n;
                }
            }
            return cellularFallback;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int extractFirstInt(String s, int fallback) {
        if (s == null) return fallback;
        Matcher m = INT_PATTERN.matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group()); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private static String extractHHMM(String iso) {
        if (iso == null) return "";
        int tIdx = iso.indexOf('T');
        return (tIdx >= 0 && iso.length() >= tIdx + 6) ? iso.substring(tIdx + 1, tIdx + 6) : "";
    }

    private static String wmoToZh(int wmo) {
        if (wmo == 0) return "晴";
        if (wmo == 1) return "晴间多云";
        if (wmo == 2) return "多云";
        if (wmo == 3) return "阴";
        if (wmo == 45 || wmo == 48) return "雾";
        if (wmo >= 51 && wmo <= 57) return "毛毛雨";
        if (wmo == 61 || wmo == 80) return "小雨";
        if (wmo == 63 || wmo == 81) return "中雨";
        if (wmo == 65 || wmo == 82) return "大雨";
        if (wmo >= 71 && wmo <= 77 || wmo == 85 || wmo == 86) return "雪";
        if (wmo >= 95) return "雷阵雨";
        return "多云";
    }

    private static String degToWindZh(int deg) {
        String[] dirs = {"北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风"};
        return dirs[(((deg % 360) + 360 + 22) / 45) % 8];
    }
}
