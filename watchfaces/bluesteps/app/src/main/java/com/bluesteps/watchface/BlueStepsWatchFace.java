package com.bluesteps.watchface;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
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
 * Native Wear OS 2 watch face modelled on the user's Facer face:
 * light-blue background, big black HH:MM, small seconds, date block,
 * weekday pills (today red), big step count at the bottom.
 * Steps come straight from TYPE_STEP_COUNTER with a self-kept daily
 * baseline; heart rate from TYPE_HEART_RATE (interactive mode only).
 */
public class BlueStepsWatchFace extends CanvasWatchFaceService {

    private static final long INTERACTIVE_UPDATE_MS = TimeUnit.SECONDS.toMillis(1);
    private static final int MSG_UPDATE_TIME = 0;

    private static final String[] MONTHS =
            {"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"};
    private static final String[] WEEKDAYS = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};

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

        private final Paint bgPaint = new Paint();
        private final Paint textPaint = new Paint();
        private final Paint blockPaint = new Paint();
        private final Paint pillPaint = new Paint();
        private final Paint iconPaint = new Paint();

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

            Typeface condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
            textPaint.setTypeface(condensed);
            textPaint.setAntiAlias(true);
            bgPaint.setAntiAlias(true);
            blockPaint.setAntiAlias(true);
            pillPaint.setAntiAlias(true);

            sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            if (sensorManager != null) {
                stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
                heartSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE);
                if (stepSensor != null) {
                    // Step counter is a low-power hardware counter; keep it
                    // registered so the midnight baseline rollover is caught.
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
            updateHeartListener();
            updateTimer();
            invalidate();
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            if (visible) {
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
                // New day, first run, or counter reset by a reboot:
                // (re)anchor the baseline at the current cumulative value.
                // Steps already walked earlier today (before install /
                // before midnight rollover was observed) are not counted.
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

        private int batteryPercent() {
            Intent intent = BlueStepsWatchFace.this.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent == null) return -1;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level < 0 || scale <= 0) return -1;
            return Math.round(level * 100f / scale);
        }

        // ---- drawing ----

        @Override
        public void onDraw(Canvas canvas, Rect bounds) {
            long now = System.currentTimeMillis();
            calendar.setTimeInMillis(now);

            float w = bounds.width();
            float h = bounds.height();
            float cx = w / 2f;

            int bgChoice = Bg.COLORS[Bg.index(BlueStepsWatchFace.this)];
            int bg = ambient ? Color.BLACK : bgChoice;
            boolean dark = ambient || Bg.isDark(bgChoice);
            int fg = dark ? Color.WHITE : Color.BLACK;
            int accent = dark ? Color.rgb(255, 140, 0) : Color.rgb(200, 80, 0);
            int dim = dark ? Color.rgb(170, 170, 170) : Color.rgb(70, 70, 70);
            bgPaint.setColor(bg);
            canvas.drawRect(0, 0, w, h, bgPaint);

            boolean aa = !(ambient && (lowBitAmbient || burnInProtection));
            textPaint.setAntiAlias(aa);
            blockPaint.setAntiAlias(aa);
            pillPaint.setAntiAlias(aa);
            textPaint.setTextAlign(Paint.Align.CENTER);

            SharedPreferences wp = Weather.prefs(BlueStepsWatchFace.this);
            boolean haveWeather = Weather.hasData(BlueStepsWatchFace.this);
            String place = wp.getString("place", "");
            String sunrise = wp.getString("sunrise", "");
            String sunset = wp.getString("sunset", "");

            // Moon phase (local astronomy: synodic month from known new moon)
            double moonAge = ((now / 86400000.0 - 10957.76) % 29.53058867 + 29.53058867)
                    % 29.53058867;
            String[] moonIcons = {"🌑", "🌒", "🌓", "🌔", "🌕", "🌖", "🌗", "🌘"};
            String[] moonNames = {"新月", "娥眉月", "上弦月", "盈凸月", "满月", "亏凸月", "下弦月", "残月"};
            int moonIdx = (int) Math.round(moonAge / 29.53058867 * 8) % 8;

            // Row 1: sunrise icon+time | moon | sunset icon+time.
            // Columns pulled in from the rim so nothing clips on the circle.
            int sunriseColor = dark ? Color.rgb(255, 150, 20) : Color.rgb(225, 105, 0);
            int sunsetColor = dark ? Color.rgb(255, 95, 110) : Color.rgb(205, 45, 75);
            textPaint.setColor(fg);
            textPaint.setTextSize(w * 0.047f);
            drawSunGroup(canvas, cx - w * 0.175f, h * 0.120f,
                    sunrise.length() > 0 ? sunrise : "--:--",
                    sunriseColor, true, w, aa);
            canvas.drawText(moonIcons[moonIdx] + moonNames[moonIdx], cx, h * 0.120f, textPaint);
            drawSunGroup(canvas, cx + w * 0.175f, h * 0.120f,
                    sunset.length() > 0 ? sunset : "--:--",
                    sunsetColor, false, w, aa);

            // Row 2: place + condition + temperature
            String row2 = (place.length() > 0 ? place : "定位中") + " · "
                    + (haveWeather
                            ? (Weather.conditionText(wp.getInt("code", -1)) + " "
                                    + Math.round(wp.getFloat("temp", 0)) + "°C")
                            : "-- --°C");
            textPaint.setTextSize(w * 0.058f);
            canvas.drawText(row2, cx, h * 0.190f, textPaint);

            // Row 3: today min/max, humidity, wind
            String row3 = haveWeather
                    ? (Math.round(wp.getFloat("tmin", 0)) + "°~"
                            + Math.round(wp.getFloat("tmax", 0)) + "°  湿度"
                            + wp.getInt("humidity", -1) + "%  "
                            + Weather.windDirText(wp.getInt("wind_dir", -1))
                            + Math.round(wp.getFloat("wind_speed", 0)) + "km/h")
                    : "--°~--°  湿度--%  --风--km/h";
            textPaint.setColor(dim);
            textPaint.setTextSize(w * 0.045f);
            canvas.drawText(row3, cx, h * 0.248f, textPaint);

            // Row 4: next 3 hours forecast
            StringBuilder fc = new StringBuilder();
            for (int k = 0; k < 3; k++) {
                if (k > 0) fc.append("   ");
                fc.append("+").append(k + 1).append("h ");
                if (haveWeather && wp.contains("fc_temp" + k)) {
                    fc.append(Math.round(wp.getFloat("fc_temp" + k, 0))).append("°")
                            .append(Weather.conditionText(wp.getInt("fc_code" + k, -1)));
                } else {
                    fc.append("--°--");
                }
            }
            canvas.drawText(fc.toString(), cx, h * 0.303f, textPaint);

            // Big time HH:MM + small seconds
            String time = String.format(Locale.US, "%02d:%02d",
                    calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE));
            textPaint.setColor(fg);
            textPaint.setTextSize(w * 0.235f);
            float timeCx = cx - w * 0.035f;
            canvas.drawText(time, timeCx, h * 0.488f, textPaint);
            if (!ambient) {
                float timeWidth = textPaint.measureText(time);
                textPaint.setColor(accent);
                textPaint.setTextSize(w * 0.080f);
                textPaint.setTextAlign(Paint.Align.LEFT);
                canvas.drawText(String.format(Locale.US, "%02d", calendar.get(Calendar.SECOND)),
                        timeCx + timeWidth / 2f + w * 0.012f, h * 0.410f, textPaint);
                textPaint.setTextAlign(Paint.Align.CENTER);
            }

            // Battery bar + percent (Huawei-style segmented bar)
            int batt = batteryPercent();
            float barW = w * 0.42f;
            float barX = cx - (barW + w * 0.105f) / 2f;
            float barY = h * 0.515f;
            int segs = 10;
            float segW = barW / segs;
            for (int i = 0; i < segs; i++) {
                boolean on = batt >= 0 && batt > i * 10;
                blockPaint.setColor(on ? accent : (dark ? Color.DKGRAY : Color.LTGRAY));
                canvas.drawRoundRect(new RectF(barX + i * segW + 1, barY,
                        barX + (i + 1) * segW - 1, barY + h * 0.022f), 3f, 3f, blockPaint);
            }
            textPaint.setColor(fg);
            textPaint.setTextSize(w * 0.052f);
            canvas.drawText(batt >= 0 ? batt + "%" : "--%",
                    barX + barW + w * 0.055f, barY + h * 0.026f, textPaint);

            // Date block + weekday pills
            String date = MONTHS[calendar.get(Calendar.MONTH)] + "  "
                    + calendar.get(Calendar.DAY_OF_MONTH);
            float blockW = w * 0.30f;
            float blockH = h * 0.075f;
            float blockCx = cx;
            float blockTop = h * 0.558f;
            blockPaint.setColor(ambient ? Color.DKGRAY : fg);
            canvas.drawRoundRect(new RectF(blockCx - blockW / 2f, blockTop,
                    blockCx + blockW / 2f, blockTop + blockH), blockH * 0.25f, blockH * 0.25f, blockPaint);
            textPaint.setColor(ambient ? Color.WHITE : bg);
            textPaint.setTextSize(w * 0.064f);
            canvas.drawText(date, blockCx, blockTop + blockH * 0.72f, textPaint);

            int todayDow = calendar.get(Calendar.DAY_OF_WEEK);
            float pillW = w * 0.090f;
            float pillH = h * 0.048f;
            float gap = w * 0.010f;
            float totalW = pillW * 7 + gap * 6;
            float startX = cx - totalW / 2f;
            float pillTop = h * 0.652f;
            textPaint.setTextSize(w * 0.040f);
            for (int i = 0; i < 7; i++) {
                float left = startX + i * (pillW + gap);
                boolean isToday = (i + 1) == todayDow;
                if (ambient) {
                    pillPaint.setStyle(Paint.Style.STROKE);
                    pillPaint.setStrokeWidth(2f);
                    pillPaint.setColor(isToday ? Color.WHITE : Color.GRAY);
                } else {
                    pillPaint.setStyle(Paint.Style.FILL);
                    pillPaint.setColor(isToday ? Color.rgb(230, 30, 40) : fg);
                }
                canvas.drawRoundRect(new RectF(left, pillTop, left + pillW, pillTop + pillH),
                        pillH * 0.3f, pillH * 0.3f, pillPaint);
                textPaint.setColor(ambient ? (isToday ? Color.WHITE : Color.GRAY)
                        : (isToday ? Color.WHITE : bg));
                canvas.drawText(WEEKDAYS[i], left + pillW / 2f, pillTop + pillH * 0.72f, textPaint);
            }
            pillPaint.setStyle(Paint.Style.FILL);

            // Three-column grid: distance | heart rate | steps
            double distKm = todaySteps * 0.7 / 1000.0;
            String[] values = {
                    String.format(Locale.US, "%.2f", distKm),
                    heartRate > 0 ? String.valueOf(heartRate) : "--",
                    stepsKnown ? String.valueOf(todaySteps) : "--",
            };
            String[] labels = {"公里", "心率", "步数"};
            float[] colX = {cx - w * 0.24f, cx, cx + w * 0.24f};
            // column dividers
            blockPaint.setColor(dark ? Color.DKGRAY : Color.rgb(150, 180, 205));
            for (float dx : new float[]{-0.12f, 0.12f}) {
                canvas.drawRect(cx + w * dx - 1, h * 0.722f, cx + w * dx + 1, h * 0.802f, blockPaint);
            }
            textPaint.setColor(fg);
            textPaint.setTextSize(w * 0.078f);
            for (int i = 0; i < 3; i++) {
                canvas.drawText(values[i], colX[i], h * 0.770f, textPaint);
            }
            textPaint.setColor(dim);
            textPaint.setTextSize(w * 0.042f);
            for (int i = 0; i < 3; i++) {
                canvas.drawText(labels[i], colX[i], h * 0.808f, textPaint);
            }

            // Bottom row: pressure, elevation, calories, HR range
            SharedPreferences sp = prefs();
            String hrRange = sp.contains("hr_min")
                    ? (sp.getInt("hr_min", 0) + "-" + sp.getInt("hr_max", 0))
                    : "--";
            String bottom = (haveWeather
                    ? (wp.getInt("pressure", 0) + "hPa · 海拔"
                            + Math.round(wp.getFloat("elevation", 0)) + "m · ")
                    : "--hPa · 海拔--m · ")
                    + Math.round(todaySteps * 0.04f) + "kcal · ♥" + hrRange;
            textPaint.setColor(dim);
            textPaint.setTextSize(w * 0.040f);
            canvas.drawText(bottom, cx, h * 0.868f, textPaint);
        }

        /**
         * Sunrise/sunset group centred on centerX: a small sun icon
         * (semicircle over a horizon line, short rays, up/down chevron)
         * followed by the HH:MM text on the same baseline.
         */
        private void drawSunGroup(Canvas canvas, float centerX, float baseline,
                                  String time, int color, boolean rising,
                                  float w, boolean aa) {
            float iconW = w * 0.052f;          // icon box width
            float gap = w * 0.014f;
            float textW = textPaint.measureText(time);
            float groupW = iconW + gap + textW;
            float iconCx = centerX - groupW / 2f + iconW / 2f;
            float horizonY = baseline - w * 0.004f;
            float r = w * 0.016f;              // sun semicircle radius

            iconPaint.setAntiAlias(aa);
            iconPaint.setColor(color);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);

            // Sun semicircle sitting on the horizon
            iconPaint.setStyle(Paint.Style.FILL);
            canvas.drawArc(new RectF(iconCx - r, horizonY - r, iconCx + r, horizonY + r),
                    180f, 180f, true, iconPaint);

            // Rays: left, top-left, top-right, right (top centre left
            // free for the chevron)
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(w * 0.006f);
            for (int i = 0; i < 4; i++) {
                double ang = Math.toRadians(i < 2 ? 180 - i * 45 : 180 - (i + 1) * 45);
                float x1 = iconCx + (float) Math.cos(ang) * r * 1.35f;
                float y1 = horizonY - (float) Math.sin(ang) * r * 1.35f;
                float x2 = iconCx + (float) Math.cos(ang) * r * 1.85f;
                float y2 = horizonY - (float) Math.sin(ang) * r * 1.85f;
                canvas.drawLine(x1, y1, x2, y2, iconPaint);
            }

            // Horizon line
            iconPaint.setStrokeWidth(w * 0.007f);
            canvas.drawLine(iconCx - iconW / 2f, horizonY,
                    iconCx + iconW / 2f, horizonY, iconPaint);

            // Chevron above the sun: up for sunrise, down for sunset
            float chevW = w * 0.013f;
            float chevY = horizonY - r * 2.15f;
            float chevH = w * 0.010f;
            if (rising) {
                canvas.drawLine(iconCx - chevW, chevY + chevH, iconCx, chevY, iconPaint);
                canvas.drawLine(iconCx, chevY, iconCx + chevW, chevY + chevH, iconPaint);
            } else {
                canvas.drawLine(iconCx - chevW, chevY, iconCx, chevY + chevH, iconPaint);
                canvas.drawLine(iconCx, chevY + chevH, iconCx + chevW, chevY, iconPaint);
            }

            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(time, centerX - groupW / 2f + iconW + gap, baseline, textPaint);
            textPaint.setTextAlign(Paint.Align.CENTER);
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
