package com.bluesteps.watchface;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.support.wearable.watchface.CanvasWatchFaceService;
import android.support.wearable.watchface.WatchFaceStyle;
import android.view.SurfaceHolder;

import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

/**
 * BlueSteps 2.1 Pro — High-density Circular Instrument Watch Face for Wear OS 2.
 *
 * Features:
 *   - Radial depth background adapting to all 8 Bg.COLORS themes
 *   - 60-tick precision bezel with glowing live second indicator
 *   - Left curved arc: Battery % (charging green / low red / normal orange)
 *   - Right curved arc: 7 user-customizable modes in ConfigActivity
 *     (Custom Step Goal, Live Countdown Timer, Day Remaining, Daylight Remaining,
 *      Year Remaining, Heart-Rate Zone, Calorie Goal)
 *   - Vector weather icons (sun, partly cloudy, overcast, fog, rain, snow, storm)
 *     for both current weather and +1h/+2h/+3h forecast
 *   - Offline Chinese Lunar Calendar (GanZhi year, lunar month/day, festivals, 24 solar terms)
 *   - Vector Moon Phase disc, UTC dual-time, ISO week number, pressure, altitude, HR range
 */
public class BlueStepsWatchFace extends CanvasWatchFaceService {

    private static final long INTERACTIVE_UPDATE_MS = TimeUnit.SECONDS.toMillis(1);
    private static final int MSG_UPDATE_TIME = 0;

    private static final String[] MONTHS =
            {"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"};
    private static final String[] WEEKDAYS = {"日", "一", "二", "三", "四", "五", "六"};
    private static final String[] MOON_NAMES =
            {"新月", "娥眉月", "上弦月", "盈凸月", "满月", "亏凸月", "下弦月", "残月"};

    @Override
    public Engine onCreateEngine() {
        return new Engine();
    }

    private static class EngineHandler extends Handler {
        private final WeakReference<Engine> ref;

        EngineHandler(Engine engine) {
            ref = new WeakReference<>(engine);
        }

        @Override
        public void handleMessage(Message msg) {
            Engine engine = ref.get();
            if (engine != null && msg.what == MSG_UPDATE_TIME) {
                engine.handleUpdateTimeMessage();
            }
        }
    }

    private class Engine extends CanvasWatchFaceService.Engine implements SensorEventListener {

        private final Handler handler = new EngineHandler(this);
        private Calendar calendar;
        private Calendar utcCal;
        private boolean registeredTimeZoneReceiver = false;
        private boolean ambient;
        private boolean lowBitAmbient;
        private boolean burnInProtection;

        private SensorManager sensorManager;
        private Sensor stepSensor;
        private Sensor heartSensor;
        private boolean heartListening = false;

        private int todaySteps = 0;
        private boolean stepsKnown = false;
        private int heartRate = -1;
        private long lastWakeMs = System.currentTimeMillis();

        // Cached lunar date per day
        private int cachedLunarDayOfYear = -1;
        private int cachedLunarYear = -1;
        private LunarCalendar.Result cachedLunar = new LunarCalendar.Result("", "", "");

        // Reusable Paints & geometry (zero per-frame allocations)
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final RectF tmpRect = new RectF();
        private final RectF arcRect = new RectF();
        private final Path tmpPath = new Path();

        private Typeface tfCondensedBold;
        private Typeface tfCondensedReg;

        private int cachedBgChoice = Integer.MIN_VALUE;
        private float cachedW = -1f;
        private float cachedH = -1f;
        private Shader cachedBgShader = null;

        private final BroadcastReceiver timeZoneReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                calendar.setTimeZone(TimeZone.getDefault());
                invalidate();
            }
        };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            setWatchFaceStyle(new WatchFaceStyle.Builder(BlueStepsWatchFace.this)
                    .setAcceptsTapEvents(false)
                    .setShowUnreadCountIndicator(false)
                    .build());

            calendar = Calendar.getInstance();
            utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));

            tfCondensedBold = Typeface.create("sans-serif-condensed", Typeface.BOLD);
            tfCondensedReg = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
            textPaint.setTypeface(tfCondensedBold);

            borderPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            tickPaint.setStyle(Paint.Style.STROKE);
            tickPaint.setStrokeCap(Paint.Cap.ROUND);

            sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            if (sensorManager != null) {
                stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
                heartSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE);
                if (stepSensor != null) {
                    sensorManager.registerListener(this, stepSensor,
                            SensorManager.SENSOR_DELAY_NORMAL);
                }
            }
            restoreSteps();
            refreshWeather();
        }

        private void refreshWeather() {
            Weather.maybeRefresh(BlueStepsWatchFace.this, new Runnable() {
                @Override
                public void run() {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            invalidate();
                        }
                    });
                }
            });
        }

        @Override
        public void onDestroy() {
            handler.removeMessages(MSG_UPDATE_TIME);
            if (sensorManager != null) {
                sensorManager.unregisterListener(this);
            }
            super.onDestroy();
        }

        @Override
        public void onPropertiesChanged(Bundle properties) {
            super.onPropertiesChanged(properties);
            lowBitAmbient = properties.getBoolean(PROPERTY_LOW_BIT_AMBIENT, false);
            burnInProtection = properties.getBoolean(PROPERTY_BURN_IN_PROTECTION, false);
        }

        @Override
        public void onTimeTick() {
            super.onTimeTick();
            invalidate();
        }

        @Override
        public void onAmbientModeChanged(boolean inAmbientMode) {
            super.onAmbientModeChanged(inAmbientMode);
            ambient = inAmbientMode;
            if (!inAmbientMode) lastWakeMs = System.currentTimeMillis();
            updateHeartListener();
            updateTimer();
            invalidate();
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            if (visible) {
                lastWakeMs = System.currentTimeMillis();
                registerReceiver();
                calendar.setTimeZone(TimeZone.getDefault());
                refreshWeather();
                invalidate();
            } else {
                unregisterReceiver();
            }
            updateHeartListener();
            updateTimer();
        }

        private void registerReceiver() {
            if (registeredTimeZoneReceiver) return;
            registeredTimeZoneReceiver = true;
            IntentFilter filter = new IntentFilter(Intent.ACTION_TIMEZONE_CHANGED);
            BlueStepsWatchFace.this.registerReceiver(timeZoneReceiver, filter);
        }

        private void unregisterReceiver() {
            if (!registeredTimeZoneReceiver) return;
            registeredTimeZoneReceiver = false;
            BlueStepsWatchFace.this.unregisterReceiver(timeZoneReceiver);
        }

        private void updateHeartListener() {
            if (sensorManager == null || heartSensor == null) return;
            boolean want = isVisible() && !ambient;
            if (want && !heartListening) {
                heartListening = sensorManager.registerListener(
                        this, heartSensor, SensorManager.SENSOR_DELAY_NORMAL);
            } else if (!want && heartListening) {
                sensorManager.unregisterListener(this, heartSensor);
                heartListening = false;
            }
        }

        // ---- steps: daily baseline over the cumulative hardware counter ----

        private SharedPreferences prefs() {
            return getSharedPreferences("steps", Context.MODE_PRIVATE);
        }

        private String todayKey() {
            return new SimpleDateFormat("yyyyMMdd", Locale.US)
                    .format(Calendar.getInstance().getTime());
        }

        private void restoreSteps() {
            SharedPreferences p = prefs();
            if (todayKey().equals(p.getString("day", ""))) {
                todaySteps = p.getInt("today", 0);
                stepsKnown = p.contains("baseline");
            }
        }

        private void onStepCounter(float total) {
            SharedPreferences p = prefs();
            String today = todayKey();
            String day = p.getString("day", "");
            float baseline = p.getFloat("baseline", -1f);

            if (!today.equals(day) || baseline < 0 || total < baseline) {
                baseline = total;
                p.edit().putString("day", today).putFloat("baseline", baseline)
                        .putInt("today", 0).apply();
                todaySteps = 0;
            } else {
                todaySteps = Math.max(0, Math.round(total - baseline));
                p.edit().putInt("today", todaySteps).apply();
            }
            stepsKnown = true;
            invalidate();
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event.sensor.getType() == Sensor.TYPE_STEP_COUNTER) {
                onStepCounter(event.values[0]);
            } else if (event.sensor.getType() == Sensor.TYPE_HEART_RATE) {
                int bpm = Math.round(event.values[0]);
                if (bpm > 0) {
                    heartRate = bpm;
                    SharedPreferences p = prefs();
                    String today = todayKey();
                    if (!today.equals(p.getString("hr_day", ""))) {
                        p.edit().putString("hr_day", today)
                                .putInt("hr_min", bpm).putInt("hr_max", bpm).apply();
                    } else {
                        int mn = p.getInt("hr_min", bpm);
                        int mx = p.getInt("hr_max", bpm);
                        if (bpm < mn || bpm > mx) {
                            p.edit().putInt("hr_min", Math.min(mn, bpm))
                                    .putInt("hr_max", Math.max(mx, bpm)).apply();
                        }
                    }
                    invalidate();
                }
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }

        private int[] batteryStatus() {
            Intent intent = BlueStepsWatchFace.this.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent == null) return new int[]{-1, 0};
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
            int charging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL) ? 1 : 0;
            return new int[]{pct, charging};
        }

        private LunarCalendar.Result getLunar() {
            int y = calendar.get(Calendar.YEAR);
            int doy = calendar.get(Calendar.DAY_OF_YEAR);
            if (y != cachedLunarYear || doy != cachedLunarDayOfYear) {
                cachedLunar = LunarCalendar.fromCalendar(calendar);
                cachedLunarYear = y;
                cachedLunarDayOfYear = doy;
            }
            return cachedLunar;
        }

        private Shader getBgShader(float w, float h, int bgChoice, boolean dark) {
            if (cachedBgShader != null && cachedBgChoice == bgChoice
                    && cachedW == w && cachedH == h) {
                return cachedBgShader;
            }
            int r = Color.red(bgChoice);
            int g = Color.green(bgChoice);
            int b = Color.blue(bgChoice);
            int centerColor;
            int edgeColor;
            if (dark) {
                centerColor = Color.rgb(
                        Math.min(255, r + 24),
                        Math.min(255, g + 30),
                        Math.min(255, b + 38));
                edgeColor = bgChoice;
            } else {
                centerColor = Color.rgb(
                        Math.min(255, r + (int) ((255 - r) * 0.44f)),
                        Math.min(255, g + (int) ((255 - g) * 0.44f)),
                        Math.min(255, b + (int) ((255 - b) * 0.44f)));
                edgeColor = Color.rgb(
                        Math.max(0, (int) (r * 0.80f)),
                        Math.max(0, (int) (g * 0.82f)),
                        Math.max(0, (int) (b * 0.86f)));
            }
            cachedBgShader = new RadialGradient(
                    w / 2f, h / 2f, Math.max(w, h) * 0.52f,
                    centerColor, edgeColor, Shader.TileMode.CLAMP);
            cachedBgChoice = bgChoice;
            cachedW = w;
            cachedH = h;
            return cachedBgShader;
        }

        private int parseHhMmMinutes(String hhmm) {
            if (hhmm == null || hhmm.length() < 4) return -1;
            int idx = hhmm.indexOf(':');
            if (idx <= 0) return -1;
            try {
                int h = Integer.parseInt(hhmm.substring(0, idx).trim());
                int m = Integer.parseInt(hhmm.substring(idx + 1).trim());
                return h * 60 + m;
            } catch (Exception e) {
                return -1;
            }
        }

        // ---- drawing ----

        @Override
        public void onDraw(Canvas canvas, Rect bounds) {
            long now = System.currentTimeMillis();
            calendar.setTimeInMillis(now);
            utcCal.setTimeInMillis(now);

            float w = bounds.width();
            float h = bounds.height();
            float cx = w / 2f;
            float cy = h / 2f;

            boolean aa = !(ambient && (lowBitAmbient || burnInProtection));
            bgPaint.setAntiAlias(aa);
            textPaint.setAntiAlias(aa);
            cardPaint.setAntiAlias(aa);
            borderPaint.setAntiAlias(aa);
            arcPaint.setAntiAlias(aa);
            tickPaint.setAntiAlias(aa);
            pillPaint.setAntiAlias(aa);
            iconPaint.setAntiAlias(aa);

            int[] battInfo = batteryStatus();
            int batt = battInfo[0];
            boolean charging = battInfo[1] == 1;
            LunarCalendar.Result lunar = getLunar();

            int burnTimeoutMin = Prefs.burnInTimeoutMinutes(BlueStepsWatchFace.this);
            boolean interactiveBurnTimeout = !ambient && burnTimeoutMin > 0
                    && (now - lastWakeMs) >= burnTimeoutMin * 60000L;
            if (ambient || interactiveBurnTimeout) {
                float shiftX = 0f;
                float shiftY = 0f;
                if (burnTimeoutMin > 0) {
                    long step = (now / Math.max(60000L, burnTimeoutMin * 60000L)) % 8;
                    double ang = step * (Math.PI / 4.0);
                    shiftX = (float) Math.cos(ang) * 5f;
                    shiftY = (float) Math.sin(ang) * 5f;
                }
                canvas.save();
                canvas.translate(shiftX, shiftY);
                drawAmbient(canvas, w, h, cx, cy, batt, lunar);
                canvas.restore();
                return;
            }

            int bgChoice = Bg.COLORS[Bg.index(BlueStepsWatchFace.this)];
            boolean dark = Bg.isDark(bgChoice);

            int fg = dark ? Color.rgb(242, 246, 252) : Color.rgb(18, 28, 42);
            int dim = dark ? Color.rgb(156, 176, 198) : Color.rgb(66, 90, 114);
            int accent = dark ? Color.rgb(255, 148, 36) : Color.rgb(228, 92, 12);
            int blueAccent = dark ? Color.rgb(88, 178, 255) : Color.rgb(16, 108, 206);
            int redAccent = dark ? Color.rgb(245, 72, 82) : Color.rgb(222, 32, 48);
            int greenAccent = dark ? Color.rgb(66, 214, 124) : Color.rgb(20, 152, 78);
            int cyanAccent = dark ? Color.rgb(56, 212, 224) : Color.rgb(0, 140, 168);
            int purpleAccent = dark ? Color.rgb(186, 134, 255) : Color.rgb(118, 62, 204);
            int cardBg = dark ? Color.argb(28, 255, 255, 255) : Color.argb(206, 255, 255, 255);
            int cardBorder = dark ? Color.argb(52, 255, 255, 255) : Color.argb(240, 255, 255, 255);
            int trackColor = dark ? Color.argb(46, 255, 255, 255) : Color.argb(175, 255, 255, 255);
            int pillBg = dark ? Color.argb(42, 255, 255, 255) : Color.rgb(20, 32, 46);
            int pillFg = Color.WHITE;

            // 0. Radial depth background
            bgPaint.setShader(getBgShader(w, h, bgChoice, dark));
            canvas.drawRect(0, 0, w, h, bgPaint);
            bgPaint.setShader(null);

            // 1. Outer 60-tick precision bezel ring
            int sec = calendar.get(Calendar.SECOND);
            drawBezelTicks(canvas, cx, cy, w, sec, dark, accent);

            // Weather & astronomy data
            SharedPreferences wp = Weather.prefs(BlueStepsWatchFace.this);
            boolean haveWeather = Weather.hasData(BlueStepsWatchFace.this);
            String place = wp.getString("place", "");
            String sunrise = wp.getString("sunrise", "");
            String sunset = wp.getString("sunset", "");

            // 2. Twin curved side arcs (Left = Battery, Right = Customizable 7 modes)
            int stepGoal = Prefs.stepGoal(BlueStepsWatchFace.this);
            int kcal = Math.round(todaySteps * 0.04f);
            int stepGoalPctInt = stepsKnown ? Math.min(999, Math.round(todaySteps * 100f / stepGoal)) : -1;

            int battArcColor = charging ? greenAccent
                    : (batt >= 0 && batt <= 20 ? redAccent : accent);

            // Compute Right Arc state based on user setting
            int rMode = Prefs.rightArcMode(BlueStepsWatchFace.this);
            float rFrac = 0f;
            String rTopLbl = "步数";
            String rBotLbl = "--";
            int rCol = blueAccent;

            if (rMode == Prefs.ARC_STEPS) {
                rTopLbl = "步数";
                rFrac = stepsKnown ? Math.min(1f, todaySteps / (float) stepGoal) : 0f;
                rBotLbl = stepGoalPctInt >= 0 ? (Math.min(100, stepGoalPctInt) + "%") : "--%";
                rCol = (stepGoalPctInt >= 100) ? greenAccent : blueAccent;
            } else if (rMode == Prefs.ARC_COUNTDOWN) {
                rTopLbl = "倒计时";
                long totalMs = Prefs.countdownMinutes(BlueStepsWatchFace.this) * 60000L;
                long remMs = Prefs.countdownRemainingMs(BlueStepsWatchFace.this, now);
                if (remMs < 0L) {
                    rFrac = 1f;
                    rBotLbl = Prefs.countdownMinutes(BlueStepsWatchFace.this) + "分";
                    rCol = cyanAccent;
                } else if (remMs == 0L) {
                    rFrac = 0f;
                    rBotLbl = "完成";
                    rCol = redAccent;
                } else {
                    rFrac = Math.min(1f, remMs / (float) Math.max(1L, totalMs));
                    long totalSec = (remMs + 999) / 1000;
                    if (totalSec >= 3600) {
                        rBotLbl = (totalSec / 3600) + "时" + ((totalSec % 3600) / 60);
                    } else {
                        rBotLbl = String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60);
                    }
                    rCol = totalSec <= 60 ? redAccent : (totalSec <= 300 ? accent : cyanAccent);
                }
            } else if (rMode == Prefs.ARC_DAY_LEFT) {
                rTopLbl = "今日";
                int secPassed = calendar.get(Calendar.HOUR_OF_DAY) * 3600
                        + calendar.get(Calendar.MINUTE) * 60 + sec;
                int secLeft = Math.max(0, 86400 - secPassed);
                rFrac = secLeft / 86400f;
                int hLeft = secLeft / 3600;
                int mLeft = (secLeft % 3600) / 60;
                rBotLbl = hLeft > 0 ? (hLeft + "时" + (mLeft < 10 ? "0" : "") + mLeft) : (mLeft + "分");
                rCol = cyanAccent;
            } else if (rMode == Prefs.ARC_DAYLIGHT) {
                int srMin = parseHhMmMinutes(sunrise);
                int ssMin = parseHhMmMinutes(sunset);
                int curMin = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
                if (srMin >= 0 && ssMin > srMin) {
                    if (curMin >= srMin && curMin < ssMin) {
                        rTopLbl = "日照";
                        int remMin = ssMin - curMin;
                        rFrac = remMin / (float) (ssMin - srMin);
                        rBotLbl = (remMin / 60) + "时" + String.format(Locale.US, "%02d", remMin % 60);
                        rCol = accent;
                    } else {
                        rTopLbl = "夜间";
                        int nightDur = 1440 - (ssMin - srMin);
                        int remMin = (curMin >= ssMin) ? (1440 - curMin + srMin) : (srMin - curMin);
                        rFrac = Math.min(1f, remMin / (float) Math.max(1, nightDur));
                        rBotLbl = (remMin / 60) + "时" + String.format(Locale.US, "%02d", remMin % 60);
                        rCol = purpleAccent;
                    }
                } else {
                    rTopLbl = "日照";
                    rFrac = 0f;
                    rBotLbl = "--";
                    rCol = accent;
                }
            } else if (rMode == Prefs.ARC_YEAR_LEFT) {
                rTopLbl = "今年";
                int maxD = calendar.getActualMaximum(Calendar.DAY_OF_YEAR);
                int doy = calendar.get(Calendar.DAY_OF_YEAR);
                int remD = Math.max(0, maxD - doy);
                rFrac = remD / (float) Math.max(1, maxD);
                rBotLbl = remD + "天";
                rCol = purpleAccent;
            } else if (rMode == Prefs.ARC_HR_ZONE) {
                rTopLbl = "心率";
                if (heartRate > 0) {
                    rFrac = Math.max(0.05f, Math.min(1f, (heartRate - 40f) / 140f));
                    rBotLbl = String.valueOf(heartRate);
                    rCol = heartRate >= 145 ? redAccent
                            : (heartRate >= 115 ? accent
                            : (heartRate >= 85 ? greenAccent : blueAccent));
                } else {
                    rFrac = 0f;
                    rBotLbl = "--";
                    rCol = redAccent;
                }
            } else if (rMode == Prefs.ARC_KCAL) {
                rTopLbl = "热量";
                rFrac = Math.min(1f, kcal / (float) Prefs.DEFAULT_KCAL_GOAL);
                rBotLbl = String.valueOf(kcal);
                rCol = kcal >= Prefs.DEFAULT_KCAL_GOAL ? greenAccent : accent;
            }

            drawSideArcs(canvas, cx, cy, w, batt, battArcColor,
                    rFrac, rTopLbl, rBotLbl, rCol, trackColor, fg);

            // Moon phase
            double moonAge = ((now / 86400000.0 - 10957.76) % 29.53058867 + 29.53058867)
                    % 29.53058867;
            double moonPhase = moonAge / 29.53058867;
            int moonIdx = (int) Math.round(moonPhase * 8) % 8;

            // 3. Top Crown: Sunrise | Vector Moon Disc | Sunset
            float crownY = h * 0.106f;
            int sunriseColor = dark ? Color.rgb(255, 160, 36) : Color.rgb(228, 96, 10);
            int sunsetColor = dark ? Color.rgb(255, 92, 108) : Color.rgb(212, 40, 68);
            textPaint.setTypeface(tfCondensedBold);
            textPaint.setTextScaleX(1f);
            textPaint.setTextSize(w * 0.036f);
            textPaint.setColor(fg);
            drawSunGroup(canvas, cx - w * 0.155f, crownY,
                    sunrise.length() > 0 ? sunrise : "--:--", sunriseColor, true, w);
            drawMoonDisc(canvas, cx, crownY - w * 0.011f, w * 0.021f, moonPhase, fg);
            drawSunGroup(canvas, cx + w * 0.155f, crownY,
                    sunset.length() > 0 ? sunset : "--:--", sunsetColor, false, w);

            // 4. Translucent Glass Weather Card (with Vector Weather Icons!)
            drawWeatherCard(canvas, w, h, wp, haveWeather, place,
                    fg, dim, cardBg, cardBorder, dark);

            // 5. Hero Center Zone: Giant HH:MM + right stack (SS / DEC 20 pill / Lunar + 24H/AMPM)
            boolean use24 = Prefs.use24Hour(BlueStepsWatchFace.this);
            int hourDisp = use24 ? calendar.get(Calendar.HOUR_OF_DAY) : calendar.get(Calendar.HOUR);
            if (!use24 && hourDisp == 0) hourDisp = 12;
            String timeStr = String.format(Locale.US, "%02d:%02d",
                    hourDisp, calendar.get(Calendar.MINUTE));
            textPaint.setTypeface(tfCondensedBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(fg);
            textPaint.setTextSize(w * 0.224f);
            textPaint.setTextScaleX(0.86f);
            canvas.drawText(timeStr, cx - w * 0.088f, h * 0.500f, textPaint);
            textPaint.setTextScaleX(1f);

            // Right stack (centered at cx + 0.298w)
            float rx = cx + w * 0.298f;
            textPaint.setColor(accent);
            textPaint.setTextSize(w * 0.080f);
            canvas.drawText(String.format(Locale.US, "%02d", sec), rx, h * 0.398f, textPaint);

            // Date pill
            float dateW = w * 0.174f;
            float dateH = h * 0.064f;
            float dateTop = h * 0.425f;
            tmpRect.set(rx - dateW / 2f, dateTop, rx + dateW / 2f, dateTop + dateH);
            pillPaint.setStyle(Paint.Style.FILL);
            pillPaint.setColor(dark ? Color.rgb(232, 240, 248) : Color.rgb(20, 32, 46));
            canvas.drawRoundRect(tmpRect, dateH * 0.34f, dateH * 0.34f, pillPaint);

            String dateStr = (calendar.get(Calendar.MONTH) + 1) + "月"
                    + calendar.get(Calendar.DAY_OF_MONTH) + "日";
            textPaint.setColor(dark ? Color.rgb(18, 28, 42) : Color.WHITE);
            textPaint.setTextSize(w * 0.033f);
            drawTextFitted(canvas, dateStr, rx, dateTop + dateH * 0.70f, dateW - w * 0.016f, w * 0.033f);

            // Lunar short tag (festival/term or monthDay) + AM/PM/24H below date pill
            String lunarShort = lunar.special.length() > 0
                    ? (lunar.monthDay + "·" + lunar.special)
                    : lunar.monthDay;
            String ampmTag = use24 ? "24时"
                    : (calendar.get(Calendar.AM_PM) == Calendar.AM ? "上午" : "下午");
            textPaint.setColor(dim);
            drawTextFitted(canvas, lunarShort + " " + ampmTag, rx, h * 0.525f, w * 0.19f, w * 0.027f);

            // 6. 7-Day Weekday Pill Bar
            int todayDow = calendar.get(Calendar.DAY_OF_WEEK);
            float pw = w * 0.090f;
            float ph = h * 0.050f;
            float pgap = w * 0.009f;
            float totalW = pw * 7 + pgap * 6;
            float startX = cx - totalW / 2f;
            float pillTop = h * 0.556f;
            textPaint.setTextSize(w * 0.028f);
            for (int i = 0; i < 7; i++) {
                float left = startX + i * (pw + pgap);
                boolean isToday = (i + 1) == todayDow;
                tmpRect.set(left, pillTop, left + pw, pillTop + ph);
                pillPaint.setColor(isToday ? redAccent : pillBg);
                canvas.drawRoundRect(tmpRect, ph * 0.28f, ph * 0.28f, pillPaint);
                textPaint.setColor(isToday ? Color.WHITE : pillFg);
                canvas.drawText(WEEKDAYS[i], left + pw / 2f, pillTop + ph * 0.71f, textPaint);
            }

            // 7. 3-Column Rounded Instrument Cards (Distance | Heart Rate | Steps)
            SharedPreferences sp = prefs();
            double distKm = todaySteps * 0.7 / 1000.0;
            String hrRange = sp.contains("hr_min")
                    ? (sp.getInt("hr_min", 0) + "-" + sp.getInt("hr_max", 0))
                    : "--";

            float cw = w * 0.205f;
            float ch = h * 0.152f;
            float cgap = w * 0.020f;
            float csx = cx - (cw * 3 + cgap * 2) / 2f;
            float cy0 = h * 0.628f;

            drawMetricCard(canvas, csx, cy0, cw, ch, w,
                    "公里",
                    String.format(Locale.US, "%.2f", distKm),
                    kcal + " 千卡",
                    fg, dim, cardBg, cardBorder);

            drawMetricCard(canvas, csx + cw + cgap, cy0, cw, ch, w,
                    "♥ 心率",
                    heartRate > 0 ? String.valueOf(heartRate) : "--",
                    hrRange,
                    redAccent, dim, cardBg, cardBorder);

            drawMetricCard(canvas, csx + (cw + cgap) * 2, cy0, cw, ch, w,
                    "步数",
                    stepsKnown ? String.valueOf(todaySteps) : "--",
                    stepGoalPctInt >= 0 ? ("目标 " + stepGoalPctInt + "%") : ("目标 " + stepGoal),
                    blueAccent, dim, cardBg, cardBorder);

            // 8. Dual-Line Bottom Telemetry Footer (maximum info inside bottom curve)
            String utcStr = String.format(Locale.US, "世界时%02d:%02d",
                    utcCal.get(Calendar.HOUR_OF_DAY), utcCal.get(Calendar.MINUTE));
            int weekOfYear = calendar.get(Calendar.WEEK_OF_YEAR);
            String botLine1 = (haveWeather
                    ? (wp.getInt("pressure", 0) + "百帕 • 海拔"
                            + Math.round(wp.getFloat("elevation", 0)) + "米 • ")
                    : "--百帕 • 海拔--米 • ")
                    + "第" + weekOfYear + "周 • " + utcStr;
            textPaint.setTypeface(tfCondensedBold);
            textPaint.setColor(fg);
            drawTextFitted(canvas, botLine1, cx, h * 0.834f, w * 0.66f, w * 0.029f);

            String botLine2 = lunar.ganzhiYear + " " + lunar.monthDay
                    + (lunar.special.length() > 0 ? ("(" + lunar.special + ")") : "")
                    + " • " + MOON_NAMES[moonIdx];
            textPaint.setTypeface(tfCondensedReg);
            textPaint.setColor(dim);
            drawTextFitted(canvas, botLine2, cx, h * 0.884f, w * 0.56f, w * 0.028f);
            textPaint.setTypeface(tfCondensedBold);
        }

        private void drawAmbient(Canvas canvas, float w, float h, float cx, float cy,
                                 int batt, LunarCalendar.Result lunar) {
            bgPaint.setShader(null);
            bgPaint.setColor(Color.BLACK);
            canvas.drawRect(0, 0, w, h, bgPaint);

            borderPaint.setColor(Color.rgb(65, 65, 65));
            borderPaint.setStrokeWidth(1.5f);
            canvas.drawCircle(cx, cy, w * 0.482f, borderPaint);

            boolean use24 = Prefs.use24Hour(BlueStepsWatchFace.this);
            int hourDisp = use24 ? calendar.get(Calendar.HOUR_OF_DAY) : calendar.get(Calendar.HOUR);
            if (!use24 && hourDisp == 0) hourDisp = 12;
            String timeStr = String.format(Locale.US, "%02d:%02d",
                    hourDisp, calendar.get(Calendar.MINUTE));
            textPaint.setTypeface(tfCondensedBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(w * 0.25f);
            textPaint.setTextScaleX(0.90f);
            textPaint.setColor(Color.WHITE);
            if (burnInProtection || Prefs.burnInStroke(BlueStepsWatchFace.this)) {
                textPaint.setStyle(Paint.Style.STROKE);
                textPaint.setStrokeWidth(3f);
            } else {
                textPaint.setStyle(Paint.Style.FILL);
            }
            canvas.drawText(timeStr, cx, cy + w * 0.055f, textPaint);
            textPaint.setStyle(Paint.Style.FILL);
            textPaint.setTextScaleX(1f);

            int dow = calendar.get(Calendar.DAY_OF_WEEK);
            String dateStr = (calendar.get(Calendar.MONTH) + 1) + "月"
                    + calendar.get(Calendar.DAY_OF_MONTH) + "日 · 周"
                    + WEEKDAYS[(dow - 1 + 7) % 7] + " · " + lunar.monthDay;
            textPaint.setColor(Color.rgb(185, 185, 185));
            textPaint.setTextSize(w * 0.042f);
            canvas.drawText(dateStr, cx, cy - w * 0.165f, textPaint);

            String sub = "电量 " + (batt >= 0 ? batt + "%" : "--%")
                    + "   ·   步数 " + (stepsKnown ? String.valueOf(todaySteps) : "--");
            textPaint.setColor(Color.rgb(160, 160, 160));
            textPaint.setTextSize(w * 0.040f);
            canvas.drawText(sub, cx, cy + w * 0.21f, textPaint);
        }

        private void drawBezelTicks(Canvas canvas, float cx, float cy, float w,
                                    int sec, boolean dark, int accent) {
            float rOut = w * 0.494f;
            int majorCol = dark ? Color.argb(180, 220, 234, 248) : Color.argb(165, 42, 68, 94);
            int minorCol = dark ? Color.argb(72, 220, 234, 248) : Color.argb(145, 255, 255, 255);
            for (int i = 0; i < 60; i++) {
                double ang = Math.toRadians(i * 6 - 90);
                boolean isMajor = (i % 5 == 0);
                boolean isSec = (i == sec);
                float rIn = isSec ? w * 0.468f : (isMajor ? w * 0.472f : w * 0.483f);
                tickPaint.setColor(isSec ? accent : (isMajor ? majorCol : minorCol));
                tickPaint.setStrokeWidth(isSec ? w * 0.0085f : (isMajor ? w * 0.005f : w * 0.0028f));
                float cos = (float) Math.cos(ang);
                float sin = (float) Math.sin(ang);
                canvas.drawLine(cx + cos * rIn, cy + sin * rIn,
                        cx + cos * rOut, cy + sin * rOut, tickPaint);
            }
        }

        private void drawSideArcs(Canvas canvas, float cx, float cy, float w,
                                  int batt, int battCol,
                                  float rFrac, String rTopLbl, String rBotLbl, int rCol,
                                  int trackCol, int fg) {
            float r = w * 0.445f;
            arcRect.set(cx - r, cy - r, cx + r, cy + r);
            arcPaint.setStrokeWidth(w * 0.0175f);

            // Left arc: Battery
            arcPaint.setColor(trackCol);
            canvas.drawArc(arcRect, 146f, 68f, false, arcPaint);
            if (batt > 0) {
                arcPaint.setColor(battCol);
                canvas.drawArc(arcRect, 146f, 68f * Math.min(100, batt) / 100f, false, arcPaint);
            }

            // Right arc: Customizable
            arcPaint.setColor(trackCol);
            canvas.drawArc(arcRect, 34f, -68f, false, arcPaint);
            if (rFrac > 0f) {
                arcPaint.setColor(rCol);
                canvas.drawArc(arcRect, 34f, -68f * Math.min(1f, rFrac), false, arcPaint);
            }

            textPaint.setTypeface(tfCondensedBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(w * 0.026f);
            textPaint.setColor(battCol);
            drawTextFitted(canvas, "电量", w * 0.125f, w * 0.220f, w * 0.11f, w * 0.026f);
            textPaint.setColor(rCol);
            drawTextFitted(canvas, rTopLbl, w * 0.875f, w * 0.220f, w * 0.11f, w * 0.026f);

            textPaint.setColor(fg);
            drawTextFitted(canvas, batt >= 0 ? (batt + "%") : "--%",
                    w * 0.132f, w * 0.785f, w * 0.11f, w * 0.028f);
            drawTextFitted(canvas, rBotLbl,
                    w * 0.868f, w * 0.785f, w * 0.12f, w * 0.028f);
        }

        private void drawWeatherCard(Canvas canvas, float w, float h,
                                     SharedPreferences wp, boolean haveWeather, String place,
                                     int fg, int dim, int cardBg, int cardBorder, boolean dark) {
            float left = w * 0.180f;
            float top = h * 0.142f;
            float right = w * 0.820f;
            float bottom = h * 0.288f;
            float rad = w * 0.040f;

            tmpRect.set(left, top, right, bottom);
            cardPaint.setStyle(Paint.Style.FILL);
            cardPaint.setColor(cardBg);
            canvas.drawRoundRect(tmpRect, rad, rad, cardPaint);

            borderPaint.setColor(cardBorder);
            borderPaint.setStrokeWidth(1.2f);
            canvas.drawRoundRect(tmpRect, rad, rad, borderPaint);

            float divX = w * 0.408f;
            borderPaint.setColor(dark ? Color.argb(60, 255, 255, 255) : Color.argb(75, 80, 110, 140));
            borderPaint.setStrokeWidth(1.2f);
            canvas.drawLine(divX, top + h * 0.020f, divX, bottom - h * 0.020f, borderPaint);

            // Left column: City on top, Vector Weather Icon + Temp below
            float leftCx = (left + divX) / 2f;
            float leftMaxW = (divX - left) - w * 0.020f;
            String cityStr = place.length() > 0 ? place : "定位中";
            textPaint.setTypeface(tfCondensedBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(dim);
            drawTextFitted(canvas, cityStr, leftCx, top + h * 0.044f, leftMaxW, w * 0.030f);

            int curCode = haveWeather ? wp.getInt("code", -1) : -1;
            drawWeatherIcon(canvas, left + w * 0.056f, top + h * 0.100f, w * 0.030f, curCode, dark);

            String tempStr = haveWeather ? (Math.round(wp.getFloat("temp", 0)) + "°") : "--°";
            textPaint.setColor(fg);
            drawTextFitted(canvas, tempStr, left + w * 0.155f, top + h * 0.118f, w * 0.115f, w * 0.062f);

            // Right column line 1: Condition + Range + RH + Wind
            float rightCx = (divX + right) / 2f;
            float rightMaxW = (right - divX) - w * 0.022f;
            String line1 = haveWeather
                    ? (Weather.conditionText(curCode) + " "
                            + Math.round(wp.getFloat("tmin", 0)) + "~"
                            + Math.round(wp.getFloat("tmax", 0)) + "° 湿"
                            + wp.getInt("humidity", -1) + "% "
                            + Weather.windDirText(wp.getInt("wind_dir", -1))
                            + Math.round(wp.getFloat("wind_speed", 0)))
                    : "-- --~--° 湿--% --";
            textPaint.setTypeface(tfCondensedBold);
            textPaint.setColor(fg);
            drawTextFitted(canvas, line1, rightCx, top + h * 0.048f, rightMaxW, w * 0.029f);

            // Right column line 2: +1h / +2h / +3h with mini vector weather icons!
            float slotW = (right - divX - w * 0.016f) / 3f;
            float baseX = divX + w * 0.008f;
            float iconY = top + h * 0.098f;
            float txtY = top + h * 0.132f;
            textPaint.setTypeface(tfCondensedReg);
            textPaint.setColor(dim);
            for (int k = 0; k < 3; k++) {
                float sx = baseX + slotW * (k + 0.5f);
                int fCode = (haveWeather && wp.contains("fc_code" + k)) ? wp.getInt("fc_code" + k, -1) : -1;
                String fTxt = "+" + (k + 1) + "时 "
                        + ((haveWeather && wp.contains("fc_temp" + k))
                        ? (Math.round(wp.getFloat("fc_temp" + k, 0)) + "°")
                        : "--°");
                drawWeatherIcon(canvas, sx - slotW * 0.28f, iconY, w * 0.017f, fCode, dark);
                drawTextFitted(canvas, fTxt, sx + slotW * 0.14f, iconY + w * 0.010f,
                        slotW * 0.68f, w * 0.026f);
            }
            textPaint.setTypeface(tfCondensedBold);
        }

        /**
         * Crisp custom vector weather icon (sun, partly cloudy, overcast, fog, rain, snow, storm).
         * Works cleanly at both large (r=12px) and mini (r=7px) sizes without emoji.
         */
        private void drawWeatherIcon(Canvas canvas, float cx, float cy, float r,
                                     int code, boolean dark) {
            int sunCol = Color.rgb(255, 178, 20);
            int cloudMain = dark ? Color.rgb(228, 236, 246) : Color.rgb(108, 128, 148);
            int cloudDark = dark ? Color.rgb(156, 172, 190) : Color.rgb(74, 92, 112);
            int rainCol = dark ? Color.rgb(86, 194, 255) : Color.rgb(24, 132, 224);
            int snowCol = dark ? Color.rgb(220, 244, 255) : Color.rgb(66, 152, 228);

            iconPaint.setStrokeCap(Paint.Cap.ROUND);

            if (code == 0) {
                // Clear sun + 8 rays
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(sunCol);
                canvas.drawCircle(cx, cy, r * 0.52f, iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(Math.max(1.3f, r * 0.16f));
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4.0;
                    canvas.drawLine(
                            cx + (float) Math.cos(a) * r * 0.72f,
                            cy + (float) Math.sin(a) * r * 0.72f,
                            cx + (float) Math.cos(a) * r * 1.02f,
                            cy + (float) Math.sin(a) * r * 1.02f, iconPaint);
                }
                iconPaint.setStyle(Paint.Style.FILL);
            } else if (code == 1 || code == 2) {
                // Sun peeking behind cloud
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(sunCol);
                canvas.drawCircle(cx + r * 0.30f, cy - r * 0.28f, r * 0.42f, iconPaint);
                drawCloudShape(canvas, cx - r * 0.08f, cy + r * 0.14f, r * 0.85f, cloudMain);
            } else if (code == 3) {
                // Overcast double cloud
                drawCloudShape(canvas, cx + r * 0.18f, cy - r * 0.18f, r * 0.70f, cloudDark);
                drawCloudShape(canvas, cx - r * 0.10f, cy + r * 0.14f, r * 0.86f, cloudMain);
            } else if (code == 45 || code == 48) {
                // Fog: cloud + mist lines
                drawCloudShape(canvas, cx, cy - r * 0.14f, r * 0.78f, cloudMain);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(Math.max(1.3f, r * 0.15f));
                iconPaint.setColor(cloudDark);
                canvas.drawLine(cx - r * 0.65f, cy + r * 0.44f, cx + r * 0.65f, cy + r * 0.44f, iconPaint);
                canvas.drawLine(cx - r * 0.45f, cy + r * 0.72f, cx + r * 0.45f, cy + r * 0.72f, iconPaint);
                iconPaint.setStyle(Paint.Style.FILL);
            } else if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) {
                // Rain: cloud + 3 diagonal drops
                drawCloudShape(canvas, cx, cy - r * 0.20f, r * 0.80f, cloudMain);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(Math.max(1.4f, r * 0.16f));
                iconPaint.setColor(rainCol);
                for (int i = -1; i <= 1; i++) {
                    float rx0 = cx + i * r * 0.36f;
                    canvas.drawLine(rx0, cy + r * 0.32f, rx0 - r * 0.16f, cy + r * 0.76f, iconPaint);
                }
                iconPaint.setStyle(Paint.Style.FILL);
            } else if ((code >= 71 && code <= 77) || code == 85 || code == 86) {
                // Snow: cloud + 3 snow dots
                drawCloudShape(canvas, cx, cy - r * 0.20f, r * 0.80f, cloudMain);
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(snowCol);
                float sr = Math.max(1.4f, r * 0.16f);
                canvas.drawCircle(cx - r * 0.42f, cy + r * 0.56f, sr, iconPaint);
                canvas.drawCircle(cx, cy + r * 0.70f, sr, iconPaint);
                canvas.drawCircle(cx + r * 0.42f, cy + r * 0.56f, sr, iconPaint);
            } else if (code >= 95) {
                // Thunderstorm: dark cloud + lightning bolt
                drawCloudShape(canvas, cx, cy - r * 0.22f, r * 0.82f, cloudDark);
                tmpPath.reset();
                tmpPath.moveTo(cx + r * 0.08f, cy + r * 0.15f);
                tmpPath.lineTo(cx - r * 0.22f, cy + r * 0.52f);
                tmpPath.lineTo(cx + r * 0.02f, cy + r * 0.52f);
                tmpPath.lineTo(cx - r * 0.14f, cy + r * 0.92f);
                tmpPath.lineTo(cx + r * 0.28f, cy + r * 0.44f);
                tmpPath.lineTo(cx + r * 0.04f, cy + r * 0.44f);
                tmpPath.close();
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(sunCol);
                canvas.drawPath(tmpPath, iconPaint);
            } else {
                // Unknown / loading: subtle cloud
                drawCloudShape(canvas, cx, cy, r * 0.78f, cloudDark);
            }
        }

        private void drawCloudShape(Canvas canvas, float cx, float cy, float r, int color) {
            iconPaint.setStyle(Paint.Style.FILL);
            iconPaint.setColor(color);
            canvas.drawCircle(cx - r * 0.36f, cy + r * 0.08f, r * 0.36f, iconPaint);
            canvas.drawCircle(cx + r * 0.34f, cy + r * 0.10f, r * 0.34f, iconPaint);
            canvas.drawCircle(cx - r * 0.02f, cy - r * 0.14f, r * 0.46f, iconPaint);
            tmpRect.set(cx - r * 0.38f, cy + r * 0.05f, cx + r * 0.36f, cy + r * 0.44f);
            canvas.drawRect(tmpRect, iconPaint);
        }

        private void drawMetricCard(Canvas canvas, float x, float y, float cw, float ch, float w,
                                    String label, String value, String sub,
                                    int valColor, int dimColor, int cardBg, int cardBorder) {
            float rad = w * 0.034f;
            tmpRect.set(x, y, x + cw, y + ch);
            cardPaint.setStyle(Paint.Style.FILL);
            cardPaint.setColor(cardBg);
            canvas.drawRoundRect(tmpRect, rad, rad, cardPaint);

            borderPaint.setColor(cardBorder);
            borderPaint.setStrokeWidth(1.2f);
            canvas.drawRoundRect(tmpRect, rad, rad, borderPaint);

            float cardCx = x + cw / 2f;
            float maxW = cw - w * 0.020f;

            textPaint.setTypeface(tfCondensedBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(dimColor);
            drawTextFitted(canvas, label, cardCx, y + ch * 0.25f, maxW, w * 0.027f);

            textPaint.setColor(valColor);
            drawTextFitted(canvas, value, cardCx, y + ch * 0.62f, maxW, w * 0.060f);

            textPaint.setColor(dimColor);
            drawTextFitted(canvas, sub, cardCx, y + ch * 0.88f, maxW, w * 0.025f);
        }

        private void drawMoonDisc(Canvas canvas, float cx, float cy, float r,
                                  double phase, int rimColor) {
            int darkSide = Color.rgb(30, 42, 58);
            int litSide = Color.rgb(255, 244, 198);

            iconPaint.setStyle(Paint.Style.FILL);
            iconPaint.setColor(darkSide);
            canvas.drawCircle(cx, cy, r, iconPaint);

            boolean waxing = phase < 0.5;
            tmpRect.set(cx - r, cy - r, cx + r, cy + r);
            iconPaint.setColor(litSide);
            canvas.drawArc(tmpRect, waxing ? -90f : 90f, 180f, true, iconPaint);

            double cosP = Math.cos(phase * 2.0 * Math.PI);
            float termRx = (float) Math.abs(cosP) * r;
            boolean gibbous = (phase > 0.25 && phase < 0.75);
            iconPaint.setColor(gibbous ? litSide : darkSide);
            tmpRect.set(cx - termRx, cy - r, cx + termRx, cy + r);
            canvas.drawOval(tmpRect, iconPaint);

            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(1.2f);
            iconPaint.setColor(rimColor);
            canvas.drawCircle(cx, cy, r, iconPaint);
            iconPaint.setStyle(Paint.Style.FILL);
        }

        private void drawSunGroup(Canvas canvas, float centerX, float baseline,
                                  String time, int color, boolean rising, float w) {
            float iconW = w * 0.042f;
            float gap = w * 0.011f;
            float textW = textPaint.measureText(time);
            float groupW = iconW + gap + textW;
            float leftX = centerX - groupW / 2f;
            float iconCx = rising ? (leftX + iconW / 2f) : (leftX + textW + gap + iconW / 2f);
            float textX = rising ? (leftX + iconW + gap) : leftX;
            float horizonY = baseline - w * 0.003f;
            float r = w * 0.013f;

            iconPaint.setColor(color);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);

            iconPaint.setStyle(Paint.Style.FILL);
            tmpRect.set(iconCx - r, horizonY - r, iconCx + r, horizonY + r);
            canvas.drawArc(tmpRect, 180f, 180f, true, iconPaint);

            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(w * 0.0052f);
            canvas.drawLine(iconCx - iconW / 2f, horizonY,
                    iconCx + iconW / 2f, horizonY, iconPaint);

            float chevW = w * 0.010f;
            float chevY = horizonY - r * 1.90f;
            float chevH = w * 0.008f;
            iconPaint.setStrokeWidth(w * 0.0042f);
            if (rising) {
                canvas.drawLine(iconCx - chevW, chevY + chevH, iconCx, chevY, iconPaint);
                canvas.drawLine(iconCx, chevY, iconCx + chevW, chevY + chevH, iconPaint);
            } else {
                canvas.drawLine(iconCx - chevW, chevY, iconCx, chevY + chevH, iconPaint);
                canvas.drawLine(iconCx, chevY + chevH, iconCx + chevW, chevY, iconPaint);
            }

            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(time, textX, baseline, textPaint);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        private void drawTextFitted(Canvas canvas, String text, float x, float y,
                                    float maxW, float baseSize) {
            textPaint.setTextSize(baseSize);
            float measured = textPaint.measureText(text);
            if (measured > maxW && measured > 0f) {
                textPaint.setTextSize(baseSize * (maxW / measured));
            }
            canvas.drawText(text, x, y, textPaint);
        }

        private void updateTimer() {
            handler.removeMessages(MSG_UPDATE_TIME);
            if (shouldTimerBeRunning()) {
                handler.sendEmptyMessage(MSG_UPDATE_TIME);
            }
        }

        private boolean shouldTimerBeRunning() {
            return isVisible() && !ambient;
        }

        void handleUpdateTimeMessage() {
            invalidate();
            if (shouldTimerBeRunning()) {
                long now = System.currentTimeMillis();
                long delay = INTERACTIVE_UPDATE_MS - (now % INTERACTIVE_UPDATE_MS);
                handler.sendEmptyMessageDelayed(MSG_UPDATE_TIME, delay);
            }
        }
    }
}
