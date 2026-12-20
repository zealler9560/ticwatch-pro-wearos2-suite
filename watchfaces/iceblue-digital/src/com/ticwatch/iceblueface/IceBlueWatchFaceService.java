package com.ticwatch.iceblueface;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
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
import android.location.Location;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.support.wearable.watchface.CanvasWatchFaceService;
import android.support.wearable.watchface.WatchFaceService;
import android.support.wearable.watchface.WatchFaceStyle;
import android.view.Gravity;
import android.view.SurfaceHolder;

import java.lang.ref.WeakReference;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Native Wear OS 2 CanvasWatchFaceService for TicWatch Pro (400x400 round AMOLED, API 25-28).
 * - Direct SensorManager TYPE_STEP_COUNTER (no Google Fit)
 * - Direct SensorManager TYPE_HEART_RATE (active only when visible & interactive)
 * - Direct BatteryManager for battery percentage & charging status
 * - Pure offline NOAA sunrise & sunset calculation (symmetric left/right around centered battery)
 */
public class IceBlueWatchFaceService extends CanvasWatchFaceService {

    private static final int MSG_UPDATE_TIME = 1;
    private static final int DAILY_STEP_GOAL = 8000;
    private static final float STEP_LENGTH_KM = 0.00072f;

    // Default fallback coordinates (East China, UTC+8) if LocationManager has no cached fix
    private static final double DEFAULT_LAT = 31.2304;
    private static final double DEFAULT_LON = 121.4737;

    private static final String LOC_PREFS = "iceblue_location";
    private static final String KEY_LAT = "lat";
    private static final String KEY_LON = "lon";

    private static final String[] MONTHS_SHORT = {
            "JAN", "FEB", "MAR", "APR", "MAY", "JUN",
            "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"
    };
    private static final String[] DAYS_SHORT = {
            "SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"
    };

    // Palette
    private static final int COLOR_DARK = Color.rgb(22, 26, 29);
    private static final int COLOR_LIGHT_ON_DARK = Color.rgb(198, 213, 221);
    private static final int COLOR_SUB_ON_DARK = Color.rgb(150, 170, 180);
    private static final int COLOR_RED = Color.rgb(226, 27, 34);
    private static final int COLOR_CHARGING_GREEN = Color.rgb(24, 138, 62);
    private static final int COLOR_AMBIENT_TEXT = Color.rgb(228, 228, 228);
    private static final int COLOR_AMBIENT_DIM = Color.rgb(165, 165, 165);

    @Override
    public Engine onCreateEngine() {
        return new Engine();
    }

    private static final class EngineHandler extends Handler {
        private final WeakReference<Engine> weakEngine;

        EngineHandler(Engine engine) {
            super(Looper.getMainLooper());
            this.weakEngine = new WeakReference<>(engine);
        }

        @Override
        public void handleMessage(Message msg) {
            Engine engine = weakEngine.get();
            if (engine != null && msg.what == MSG_UPDATE_TIME) {
                engine.handleUpdateTimeMessage();
            }
        }
    }

    private class Engine extends CanvasWatchFaceService.Engine implements SensorEventListener {

        private final Handler mUpdateTimeHandler = new EngineHandler(this);
        private Calendar mCalendar;

        private boolean mAmbient;
        private boolean mLowBitAmbient;
        private boolean mBurnInProtection;

        private boolean mRegisteredTimeZoneReceiver = false;
        private boolean mRegisteredBatteryReceiver = false;
        private boolean mStepRegistered = false;
        private boolean mHeartRateRegistered = false;

        private SensorManager mSensorManager;
        private Sensor mStepSensor;
        private Sensor mHeartRateSensor;
        private StepTracker mStepTracker;

        private int mBatteryPercent = -1;
        private boolean mIsCharging = false;
        private int mHeartRate = 0;
        private int mTodaySteps = 0;

        // Cached sunrise/sunset
        private int mSunCalcDayOfYear = -1;
        private String mSunriseText = "06:30";
        private String mSunsetText = "17:30";
        private double mLatitude = DEFAULT_LAT;
        private double mLongitude = DEFAULT_LON;

        // Pre-rendered 400x400 interactive background bitmap (ice-blue gradient + halftone bezel)
        private Bitmap mBgBitmap;

        // Reusable Paints & geometry objects (zero allocations in onDraw)
        private Typeface mCondensedBold;
        private Typeface mCondensedRegular;

        private Paint mDarkFillPaint;
        private Paint mDarkStrokePaint;
        private Paint mRedFillPaint;
        private Paint mAmbientStrokePaint;

        private Paint mHoursPaint;
        private Paint mMinutesPaint;
        private Paint mSecondsPaint;
        private Paint mDatePaint;
        private Paint mBadgePaint;
        private Paint mDayTextPaint;
        private Paint mStepsPaint;
        private Paint mRow2TextPaint;
        private Paint mRow1ValuePaint;
        private Paint mRow1LabelPaint;
        private Paint mHrValuePaint;
        private Paint mHrSubPaint;

        private final RectF mTempRect = new RectF();
        private final Path mTempPath = new Path();

        private final BroadcastReceiver mTimeZoneReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                mCalendar.setTimeZone(TimeZone.getDefault());
                mSunCalcDayOfYear = -1;
                invalidate();
            }
        };

        private final BroadcastReceiver mBatteryReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                updateBatteryFromIntent(intent);
                invalidate();
            }
        };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);

            setWatchFaceStyle(new WatchFaceStyle.Builder(IceBlueWatchFaceService.this)
                    .setStatusBarGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL)
                    .setAcceptsTapEvents(true)
                    .build());

            mCalendar = Calendar.getInstance();
            mStepTracker = new StepTracker(IceBlueWatchFaceService.this);
            mTodaySteps = mStepTracker.getTodaySteps(mCalendar);

            mSensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
            if (mSensorManager != null) {
                mStepSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
                mHeartRateSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE);
            }

            loadSavedLocation();
            refreshLastKnownLocation();
            readInitialBattery();

            initPaints();
            mBgBitmap = createInteractiveBackgroundBitmap();
        }

        private void initPaints() {
            mCondensedBold = Typeface.create("sans-serif-condensed", Typeface.BOLD);
            mCondensedRegular = Typeface.create("sans-serif-condensed", Typeface.NORMAL);

            mDarkFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mDarkFillPaint.setColor(COLOR_DARK);
            mDarkFillPaint.setStyle(Paint.Style.FILL);

            mDarkStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mDarkStrokePaint.setColor(COLOR_DARK);
            mDarkStrokePaint.setStyle(Paint.Style.STROKE);
            mDarkStrokePaint.setStrokeWidth(2.2f);
            mDarkStrokePaint.setStrokeCap(Paint.Cap.ROUND);
            mDarkStrokePaint.setStrokeJoin(Paint.Join.ROUND);

            mRedFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mRedFillPaint.setColor(COLOR_RED);
            mRedFillPaint.setStyle(Paint.Style.FILL);

            mAmbientStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mAmbientStrokePaint.setColor(COLOR_AMBIENT_DIM);
            mAmbientStrokePaint.setStyle(Paint.Style.STROKE);
            mAmbientStrokePaint.setStrokeWidth(1.6f);

            mHoursPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mHoursPaint.setTypeface(mCondensedBold);
            mHoursPaint.setTextSize(142f);
            mHoursPaint.setTextScaleX(0.84f);
            mHoursPaint.setTextAlign(Paint.Align.CENTER);
            mHoursPaint.setColor(COLOR_DARK);

            mMinutesPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mMinutesPaint.setTypeface(mCondensedBold);
            mMinutesPaint.setTextSize(88f);
            mMinutesPaint.setTextScaleX(0.88f);
            mMinutesPaint.setTextAlign(Paint.Align.CENTER);
            mMinutesPaint.setColor(COLOR_DARK);

            mSecondsPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mSecondsPaint.setTypeface(mCondensedBold);
            mSecondsPaint.setTextSize(31f);
            mSecondsPaint.setTextScaleX(0.92f);
            mSecondsPaint.setTextAlign(Paint.Align.CENTER);
            mSecondsPaint.setColor(COLOR_DARK);

            mBadgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mBadgePaint.setTypeface(mCondensedBold);
            mBadgePaint.setTextSize(15f);
            mBadgePaint.setTextAlign(Paint.Align.CENTER);
            mBadgePaint.setColor(COLOR_LIGHT_ON_DARK);

            mDatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mDatePaint.setTypeface(mCondensedBold);
            mDatePaint.setTextSize(25f);
            mDatePaint.setTextScaleX(0.94f);
            mDatePaint.setTextAlign(Paint.Align.CENTER);
            mDatePaint.setColor(COLOR_LIGHT_ON_DARK);

            mDayTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mDayTextPaint.setTypeface(mCondensedBold);
            mDayTextPaint.setTextSize(13.5f);
            mDayTextPaint.setTextAlign(Paint.Align.CENTER);

            mStepsPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mStepsPaint.setTypeface(mCondensedBold);
            mStepsPaint.setTextSize(36f);
            mStepsPaint.setTextScaleX(0.92f);
            mStepsPaint.setTextAlign(Paint.Align.LEFT);
            mStepsPaint.setColor(COLOR_DARK);

            mRow2TextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mRow2TextPaint.setTypeface(mCondensedBold);
            mRow2TextPaint.setTextSize(20.5f);
            mRow2TextPaint.setTextScaleX(0.92f);
            mRow2TextPaint.setColor(COLOR_DARK);

            mRow1ValuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mRow1ValuePaint.setTypeface(mCondensedBold);
            mRow1ValuePaint.setTextSize(19f);
            mRow1ValuePaint.setTextScaleX(0.92f);
            mRow1ValuePaint.setTextAlign(Paint.Align.CENTER);
            mRow1ValuePaint.setColor(COLOR_DARK);

            mRow1LabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mRow1LabelPaint.setTypeface(mCondensedBold);
            mRow1LabelPaint.setTextSize(12.5f);
            mRow1LabelPaint.setTextAlign(Paint.Align.CENTER);
            mRow1LabelPaint.setColor(COLOR_DARK);

            mHrValuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mHrValuePaint.setTypeface(mCondensedBold);
            mHrValuePaint.setTextSize(24f);
            mHrValuePaint.setTextScaleX(0.94f);
            mHrValuePaint.setTextAlign(Paint.Align.CENTER);
            mHrValuePaint.setColor(COLOR_LIGHT_ON_DARK);

            mHrSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mHrSubPaint.setTypeface(mCondensedBold);
            mHrSubPaint.setTextSize(9.5f);
            mHrSubPaint.setTextAlign(Paint.Align.CENTER);
            mHrSubPaint.setColor(COLOR_SUB_ON_DARK);
        }

        private Bitmap createInteractiveBackgroundBitmap() {
            Bitmap bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);

            // Soft pale ice-blue radial LCD backdrop
            Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            RadialGradient grad = new RadialGradient(
                    200f, 200f, 200f,
                    new int[]{
                            Color.rgb(197, 213, 221),
                            Color.rgb(183, 200, 210),
                            Color.rgb(159, 178, 190)
                    },
                    new float[]{0.0f, 0.72f, 1.0f},
                    Shader.TileMode.CLAMP);
            bgPaint.setShader(grad);
            c.drawCircle(200f, 200f, 200f, bgPaint);

            // Signature 4-ring halftone dotted bezel
            Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            dotPaint.setColor(Color.argb(235, 24, 27, 30));
            dotPaint.setStyle(Paint.Style.FILL);

            float[] ringRadii = {194.5f, 188.0f, 182.0f, 176.5f};
            float[] dotRadii = {3.1f, 2.25f, 1.45f, 0.85f};
            int count = 68;
            for (int rIdx = 0; rIdx < ringRadii.length; rIdx++) {
                float rad = ringRadii[rIdx];
                float dr = dotRadii[rIdx];
                double offset = (rIdx % 2 == 1) ? (Math.PI / count) : 0.0;
                for (int i = 0; i < count; i++) {
                    double angle = (2.0 * Math.PI * i / count) + offset;
                    float px = 200f + (float) (rad * Math.cos(angle));
                    float py = 200f + (float) (rad * Math.sin(angle));
                    c.drawCircle(px, py, dr, dotPaint);
                }
            }
            return bmp;
        }

        private void loadSavedLocation() {
            SharedPreferences prefs = getSharedPreferences(LOC_PREFS, MODE_PRIVATE);
            if (prefs.contains(KEY_LAT) && prefs.contains(KEY_LON)) {
                mLatitude = Double.longBitsToDouble(prefs.getLong(KEY_LAT, Double.doubleToLongBits(DEFAULT_LAT)));
                mLongitude = Double.longBitsToDouble(prefs.getLong(KEY_LON, Double.doubleToLongBits(DEFAULT_LON)));
            }
        }

        private void refreshLastKnownLocation() {
            boolean hasFine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            boolean hasCoarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            if (!hasFine && !hasCoarse) {
                return;
            }
            try {
                LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
                if (lm == null) return;
                List<String> providers = lm.getProviders(true);
                Location best = null;
                for (String p : providers) {
                    Location loc = lm.getLastKnownLocation(p);
                    if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                        best = loc;
                    }
                }
                if (best != null) {
                    mLatitude = best.getLatitude();
                    mLongitude = best.getLongitude();
                    getSharedPreferences(LOC_PREFS, MODE_PRIVATE)
                            .edit()
                            .putLong(KEY_LAT, Double.doubleToLongBits(mLatitude))
                            .putLong(KEY_LON, Double.doubleToLongBits(mLongitude))
                            .apply();
                    mSunCalcDayOfYear = -1;
                }
            } catch (RuntimeException ignored) {
                // Safe fallback to cached/default coordinates
            }
        }

        private void updateSunTimesIfNeeded() {
            int dayOfYear = mCalendar.get(Calendar.DAY_OF_YEAR);
            if (dayOfYear != mSunCalcDayOfYear) {
                SolarCalculator.SunTimes sun = SolarCalculator.calculate(mCalendar, mLatitude, mLongitude);
                mSunriseText = sun.sunriseText;
                mSunsetText = sun.sunsetText;
                mSunCalcDayOfYear = dayOfYear;
            }
        }

        private void readInitialBattery() {
            try {
                Intent sticky = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (sticky != null) {
                    updateBatteryFromIntent(sticky);
                }
            } catch (RuntimeException ignored) {
            }
        }

        private void updateBatteryFromIntent(Intent intent) {
            if (intent == null) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) {
                mBatteryPercent = Math.round((level * 100f) / scale);
            }
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            mIsCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL);
        }

        @Override
        public void onPropertiesChanged(Bundle properties) {
            super.onPropertiesChanged(properties);
            mLowBitAmbient = properties.getBoolean(PROPERTY_LOW_BIT_AMBIENT, false);
            mBurnInProtection = properties.getBoolean(PROPERTY_BURN_IN_PROTECTION, false);
        }

        @Override
        public void onTimeTick() {
            super.onTimeTick();
            invalidate();
        }

        @Override
        public void onAmbientModeChanged(boolean inAmbientMode) {
            super.onAmbientModeChanged(inAmbientMode);
            if (mAmbient != inAmbientMode) {
                mAmbient = inAmbientMode;
                updatePaintAntiAlias();
                updateSensorsState();
                invalidate();
            }
            updateTimer();
        }

        private void updatePaintAntiAlias() {
            boolean aa = !(mAmbient && mLowBitAmbient);
            mDarkFillPaint.setAntiAlias(aa);
            mDarkStrokePaint.setAntiAlias(aa);
            mRedFillPaint.setAntiAlias(aa);
            mAmbientStrokePaint.setAntiAlias(aa);
            mHoursPaint.setAntiAlias(aa);
            mMinutesPaint.setAntiAlias(aa);
            mSecondsPaint.setAntiAlias(aa);
            mDatePaint.setAntiAlias(aa);
            mBadgePaint.setAntiAlias(aa);
            mDayTextPaint.setAntiAlias(aa);
            mStepsPaint.setAntiAlias(aa);
            mRow2TextPaint.setAntiAlias(aa);
            mRow1ValuePaint.setAntiAlias(aa);
            mRow1LabelPaint.setAntiAlias(aa);
            mHrValuePaint.setAntiAlias(aa);
            mHrSubPaint.setAntiAlias(aa);
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            if (visible) {
                registerReceivers();
                mCalendar.setTimeZone(TimeZone.getDefault());
                refreshLastKnownLocation();
                mTodaySteps = mStepTracker.getTodaySteps(mCalendar);
                invalidate();
            } else {
                unregisterReceivers();
            }
            updateSensorsState();
            updateTimer();
        }

        @Override
        public void onTapCommand(int tapType, int x, int y, long eventTime) {
            if (tapType == TAP_TYPE_TAP && !mAmbient) {
                // Tapping top-center heart rate card refreshes HR sensor
                Rect bounds = getSurfaceHolder().getSurfaceFrame();
                float size = Math.min(bounds.width(), bounds.height());
                if (size > 0) {
                    float scale = size / 400f;
                    float nx = (x - (bounds.width() - size) / 2f) / scale;
                    float ny = (y - (bounds.height() - size) / 2f) / scale;
                    if (nx >= 155 && nx <= 245 && ny >= 25 && ny <= 110) {
                        restartHeartRateSensor();
                    }
                }
            }
        }

        private void restartHeartRateSensor() {
            if (mSensorManager == null || mHeartRateSensor == null) return;
            if (mHeartRateRegistered) {
                mSensorManager.unregisterListener(this, mHeartRateSensor);
                mHeartRateRegistered = false;
            }
            updateSensorsState();
        }

        private void registerReceivers() {
            if (!mRegisteredTimeZoneReceiver) {
                mRegisteredTimeZoneReceiver = true;
                registerReceiver(mTimeZoneReceiver, new IntentFilter(Intent.ACTION_TIMEZONE_CHANGED));
            }
            if (!mRegisteredBatteryReceiver) {
                mRegisteredBatteryReceiver = true;
                Intent sticky = registerReceiver(mBatteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (sticky != null) {
                    updateBatteryFromIntent(sticky);
                }
            }
        }

        private void unregisterReceivers() {
            if (mRegisteredTimeZoneReceiver) {
                mRegisteredTimeZoneReceiver = false;
                try {
                    unregisterReceiver(mTimeZoneReceiver);
                } catch (IllegalArgumentException ignored) {
                }
            }
            if (mRegisteredBatteryReceiver) {
                mRegisteredBatteryReceiver = false;
                try {
                    unregisterReceiver(mBatteryReceiver);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        private void updateSensorsState() {
            if (mSensorManager == null) return;

            boolean visible = isVisible();

            // Step counter: register while visible (low-power hardware sensor hub)
            if (visible && mStepSensor != null && !mStepRegistered) {
                try {
                    mStepRegistered = mSensorManager.registerListener(
                            this, mStepSensor, SensorManager.SENSOR_DELAY_NORMAL);
                } catch (RuntimeException ignored) {
                    mStepRegistered = false;
                }
            } else if (!visible && mStepRegistered) {
                mSensorManager.unregisterListener(this, mStepSensor);
                mStepRegistered = false;
            }

            // Heart rate: ONLY active when visible AND NOT in ambient mode, AND permission granted
            boolean shouldListenHr = visible && !mAmbient && mHeartRateSensor != null
                    && checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED;

            if (shouldListenHr && !mHeartRateRegistered) {
                try {
                    mHeartRateRegistered = mSensorManager.registerListener(
                            this, mHeartRateSensor, SensorManager.SENSOR_DELAY_NORMAL);
                } catch (RuntimeException ignored) {
                    mHeartRateRegistered = false;
                }
            } else if (!shouldListenHr && mHeartRateRegistered) {
                mSensorManager.unregisterListener(this, mHeartRateSensor);
                mHeartRateRegistered = false;
            }
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event == null || event.sensor == null || event.values == null || event.values.length == 0) {
                return;
            }
            int type = event.sensor.getType();
            if (type == Sensor.TYPE_STEP_COUNTER) {
                mCalendar.setTimeInMillis(System.currentTimeMillis());
                int newSteps = mStepTracker.onSensorValue(event.values[0], mCalendar);
                if (newSteps != mTodaySteps) {
                    mTodaySteps = newSteps;
                    invalidate();
                }
            } else if (type == Sensor.TYPE_HEART_RATE) {
                int hr = Math.round(event.values[0]);
                if (hr > 0 && hr < 250 && hr != mHeartRate) {
                    mHeartRate = hr;
                    invalidate();
                }
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
            // No action needed
        }

        @Override
        public void onDestroy() {
            mUpdateTimeHandler.removeMessages(MSG_UPDATE_TIME);
            unregisterReceivers();
            if (mSensorManager != null) {
                mSensorManager.unregisterListener(this);
                mStepRegistered = false;
                mHeartRateRegistered = false;
            }
            if (mBgBitmap != null && !mBgBitmap.isRecycled()) {
                mBgBitmap.recycle();
                mBgBitmap = null;
            }
            super.onDestroy();
        }

        private void updateTimer() {
            mUpdateTimeHandler.removeMessages(MSG_UPDATE_TIME);
            if (shouldTimerBeRunning()) {
                mUpdateTimeHandler.sendEmptyMessage(MSG_UPDATE_TIME);
            }
        }

        private boolean shouldTimerBeRunning() {
            return isVisible() && !mAmbient;
        }

        private void handleUpdateTimeMessage() {
            invalidate();
            if (shouldTimerBeRunning()) {
                long timeMs = System.currentTimeMillis();
                long delayMs = 1000L - (timeMs % 1000L);
                if (delayMs < 50L) delayMs += 1000L;
                mUpdateTimeHandler.sendEmptyMessageDelayed(MSG_UPDATE_TIME, delayMs);
            }
        }

        @Override
        public void onDraw(Canvas canvas, Rect bounds) {
            long now = System.currentTimeMillis();
            mCalendar.setTimeInMillis(now);
            updateSunTimesIfNeeded();
            mTodaySteps = mStepTracker.getTodaySteps(mCalendar);

            int w = bounds.width();
            int h = bounds.height();
            float size = Math.min(w, h);
            float scale = size / 400f;
            float offsetX = (w - size) / 2f;
            float offsetY = (h - size) / 2f;

            canvas.save();
            canvas.translate(offsetX, offsetY);
            canvas.scale(scale, scale);

            if (mAmbient) {
                drawAmbientMode(canvas);
            } else {
                drawInteractiveMode(canvas);
            }

            canvas.restore();
        }

        private void drawInteractiveMode(Canvas canvas) {
            // 1. Pre-rendered pale ice-blue radial background + halftone dotted bezel
            if (mBgBitmap != null && !mBgBitmap.isRecycled()) {
                canvas.drawBitmap(mBgBitmap, 0f, 0f, null);
            } else {
                canvas.drawColor(Color.rgb(188, 205, 214));
            }

            // 2. Row 1: Top Telemetry Trio (Goal % | Heart Rate Card | Distance)
            drawRow1Interactive(canvas);

            // 3. Row 2: Symmetric Sunrise (Left) | Battery (Center) | Sunset (Right)
            drawRow2Interactive(canvas);

            // 4. Row 3: Giant Time (HH:MM + SS + 24 HR pill) & Date Block
            drawRow3Interactive(canvas);

            // 5. Row 4: Day of Week Strip (current day highlighted in red)
            drawRow4Interactive(canvas);

            // 6. Row 5: Bottom Steps + Running Shoe Icon
            drawRow5Interactive(canvas);
        }

        private void drawRow1Interactive(Canvas canvas) {
            // --- Center Dark Card: Live PPG Heart Rate ---
            mTempRect.set(166f, 34f, 234f, 102f);
            canvas.drawRoundRect(mTempRect, 10f, 10f, mDarkFillPaint);

            // Heart icon
            mRedFillPaint.setColor(mHeartRate > 0 ? COLOR_RED : COLOR_SUB_ON_DARK);
            drawHeartIcon(canvas, 200f, 54f, 9.5f, mRedFillPaint);
            mRedFillPaint.setColor(COLOR_RED);

            // BPM Value
            String hrStr = mHeartRate > 0 ? String.valueOf(mHeartRate) : "--";
            mHrValuePaint.setColor(COLOR_LIGHT_ON_DARK);
            canvas.drawText(hrStr, 200f, 87f, mHrValuePaint);
            canvas.drawText("BPM", 200f, 98f, mHrSubPaint);

            // --- Left Module: Daily Step Goal % ---
            int goalPct = Math.min(999, Math.round((mTodaySteps * 100f) / DAILY_STEP_GOAL));
            // Target ring icon
            mDarkStrokePaint.setStrokeWidth(2.2f);
            canvas.drawCircle(128f, 62f, 8.5f, mDarkStrokePaint);
            canvas.drawCircle(128f, 62f, 3.2f, mDarkFillPaint);
            mRow1ValuePaint.setColor(COLOR_DARK);
            canvas.drawText(goalPct + "%", 128f, 93f, mRow1ValuePaint);

            // --- Right Module: Distance (km from real steps) ---
            float distKm = mTodaySteps * STEP_LENGTH_KM;
            drawNavigationArrowIcon(canvas, 272f, 61f, mDarkFillPaint);
            canvas.drawText("DIST", 272f, 81f, mRow1LabelPaint);
            String distStr = String.format(Locale.US, "%.1f KM", distKm);
            mRow1ValuePaint.setTextSize(16f);
            canvas.drawText(distStr, 272f, 97f, mRow1ValuePaint);
            mRow1ValuePaint.setTextSize(19f);
        }

        private void drawRow2Interactive(Canvas canvas) {
            final float cy = 128f;
            final float baseline = 135f;

            // --- Left: Sunrise Icon + Up Arrow + Sunrise Time ---
            drawHorizonSunIcon(canvas, 64f, cy + 4f, COLOR_DARK);
            drawVerticalArrow(canvas, 83f, cy, true, COLOR_DARK);
            mRow2TextPaint.setColor(COLOR_DARK);
            mRow2TextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(mSunriseText, 92f, baseline, mRow2TextPaint);

            // --- Center: Lightning Bolt + Battery % (dead center at x = 200) ---
            String batStr = (mBatteryPercent >= 0) ? (mBatteryPercent + "%") : "--%";
            float boltW = 11f;
            float gap = 3.5f;
            float textW = mRow2TextPaint.measureText(batStr);
            float totalW = boltW + gap + textW;
            float startX = 200f - (totalW / 2f);

            int boltColor = COLOR_DARK;
            if (mIsCharging) {
                boltColor = COLOR_CHARGING_GREEN;
            } else if (mBatteryPercent >= 0 && mBatteryPercent <= 20) {
                boltColor = COLOR_RED;
            }
            drawLightningBolt(canvas, startX + boltW / 2f, cy, boltColor);

            mRow2TextPaint.setColor((mBatteryPercent >= 0 && mBatteryPercent <= 20 && !mIsCharging)
                    ? COLOR_RED : COLOR_DARK);
            mRow2TextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(batStr, startX + boltW + gap, baseline, mRow2TextPaint);

            // --- Right: Mirror-Symmetric Sunset Time + Down Arrow + Sunset Icon ---
            mRow2TextPaint.setColor(COLOR_DARK);
            mRow2TextPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(mSunsetText, 308f, baseline, mRow2TextPaint);
            drawVerticalArrow(canvas, 317f, cy, false, COLOR_DARK);
            drawHorizonSunIcon(canvas, 336f, cy + 4f, COLOR_DARK);
        }

        private void drawRow3Interactive(Canvas canvas) {
            int hour24 = mCalendar.get(Calendar.HOUR_OF_DAY);
            int minute = mCalendar.get(Calendar.MINUTE);
            int second = mCalendar.get(Calendar.SECOND);

            String hhStr = String.format(Locale.US, "%02d", hour24);
            String mmStr = String.format(Locale.US, "%02d", minute);
            String ssStr = String.format(Locale.US, "%02d", second);

            // Giant Hours (left)
            mHoursPaint.setStyle(Paint.Style.FILL);
            mHoursPaint.setColor(COLOR_DARK);
            canvas.drawText(hhStr, 112f, 268f, mHoursPaint);

            // Colon dots
            canvas.drawCircle(191f, 179f, 5.2f, mDarkFillPaint);
            canvas.drawCircle(191f, 206f, 5.2f, mDarkFillPaint);

            // Large Minutes (top-right)
            mMinutesPaint.setStyle(Paint.Style.FILL);
            mMinutesPaint.setColor(COLOR_DARK);
            canvas.drawText(mmStr, 248f, 221f, mMinutesPaint);

            // Seconds (far right, upper)
            mSecondsPaint.setColor(COLOR_DARK);
            canvas.drawText(ssStr, 324f, 183f, mSecondsPaint);

            // "24 HR" pill (far right, lower)
            mTempRect.set(298f, 194f, 350f, 220f);
            canvas.drawRoundRect(mTempRect, 6f, 6f, mDarkFillPaint);
            mBadgePaint.setColor(COLOR_LIGHT_ON_DARK);
            canvas.drawText("24 HR", 324f, 212.5f, mBadgePaint);

            // Date Block (bottom-right, aligned with bottom of giant Hours)
            mTempRect.set(204f, 231f, 348f, 270f);
            canvas.drawRoundRect(mTempRect, 8f, 8f, mDarkFillPaint);

            String monthStr = MONTHS_SHORT[mCalendar.get(Calendar.MONTH)];
            int dayNum = mCalendar.get(Calendar.DAY_OF_MONTH);
            String dateStr = String.format(Locale.US, "%s   %02d", monthStr, dayNum);
            mDatePaint.setColor(COLOR_LIGHT_ON_DARK);
            canvas.drawText(dateStr, 276f, 259f, mDatePaint);
        }

        private void drawRow4Interactive(Canvas canvas) {
            int currentDow = mCalendar.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY; // 0..6
            float pw = 35f;
            float ph = 25f;
            float gap = 3.5f;
            float totalW = 7f * pw + 6f * gap;
            float sx = (400f - totalW) / 2f;
            float top = 284f;

            for (int i = 0; i < 7; i++) {
                float x0 = sx + i * (pw + gap);
                mTempRect.set(x0, top, x0 + pw, top + ph);
                boolean isToday = (i == currentDow);
                canvas.drawRoundRect(mTempRect, 5f, 5f, isToday ? mRedFillPaint : mDarkFillPaint);
                mDayTextPaint.setColor(isToday ? Color.WHITE : COLOR_LIGHT_ON_DARK);
                canvas.drawText(DAYS_SHORT[i], x0 + pw / 2f, top + 17.5f, mDayTextPaint);
            }
        }

        private void drawRow5Interactive(Canvas canvas) {
            String stepStr = String.valueOf(mTodaySteps);
            mStepsPaint.setColor(COLOR_DARK);
            float textW = mStepsPaint.measureText(stepStr);
            float shoeW = 28f;
            float gap = 10f;
            float totalW = textW + gap + shoeW;
            float startX = 200f - totalW / 2f;

            canvas.drawText(stepStr, startX, 358f, mStepsPaint);
            drawShoeIcon(canvas, startX + textW + gap, 341f, COLOR_DARK);
        }

        // ==================== AMBIENT MODE (Pure Black, Burn-in Safe) ====================

        private void drawAmbientMode(Canvas canvas) {
            canvas.drawColor(Color.BLACK);

            int hour24 = mCalendar.get(Calendar.HOUR_OF_DAY);
            int minute = mCalendar.get(Calendar.MINUTE);
            String hhStr = String.format(Locale.US, "%02d", hour24);
            String mmStr = String.format(Locale.US, "%02d", minute);

            // Row 2 Ambient: Battery centered, Sunrise left, Sunset right (dim white)
            mRow2TextPaint.setColor(COLOR_AMBIENT_DIM);
            mRow2TextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(mSunriseText, 82f, 134f, mRow2TextPaint);

            String batStr = (mBatteryPercent >= 0) ? (mBatteryPercent + "%") : "--%";
            mRow2TextPaint.setColor(COLOR_AMBIENT_TEXT);
            mRow2TextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(batStr, 200f, 134f, mRow2TextPaint);

            mRow2TextPaint.setColor(COLOR_AMBIENT_DIM);
            mRow2TextPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(mSunsetText, 318f, 134f, mRow2TextPaint);

            // Row 3 Ambient: Burn-in-safe Hours (outline stroke) & Minutes
            mHoursPaint.setColor(COLOR_AMBIENT_TEXT);
            if (mBurnInProtection) {
                mHoursPaint.setStyle(Paint.Style.STROKE);
                mHoursPaint.setStrokeWidth(3.0f);
            } else {
                mHoursPaint.setStyle(Paint.Style.FILL);
            }
            canvas.drawText(hhStr, 116f, 266f, mHoursPaint);
            mHoursPaint.setStyle(Paint.Style.FILL);

            // Colon dots (hollow circles for burn-in safety)
            mAmbientStrokePaint.setColor(COLOR_AMBIENT_TEXT);
            mAmbientStrokePaint.setStrokeWidth(2.2f);
            canvas.drawCircle(194f, 179f, 4.5f, mAmbientStrokePaint);
            canvas.drawCircle(194f, 206f, 4.5f, mAmbientStrokePaint);

            // Minutes
            mMinutesPaint.setColor(COLOR_AMBIENT_TEXT);
            if (mBurnInProtection) {
                mMinutesPaint.setStyle(Paint.Style.STROKE);
                mMinutesPaint.setStrokeWidth(2.4f);
            } else {
                mMinutesPaint.setStyle(Paint.Style.FILL);
            }
            canvas.drawText(mmStr, 254f, 221f, mMinutesPaint);
            mMinutesPaint.setStyle(Paint.Style.FILL);

            // Date outline box (no solid fill to prevent burn-in)
            mTempRect.set(208f, 232f, 344f, 268f);
            mAmbientStrokePaint.setColor(COLOR_AMBIENT_DIM);
            mAmbientStrokePaint.setStrokeWidth(1.5f);
            canvas.drawRoundRect(mTempRect, 7f, 7f, mAmbientStrokePaint);

            String monthStr = MONTHS_SHORT[mCalendar.get(Calendar.MONTH)];
            int dayNum = mCalendar.get(Calendar.DAY_OF_MONTH);
            String dowStr = DAYS_SHORT[mCalendar.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY];
            mDatePaint.setColor(COLOR_AMBIENT_TEXT);
            canvas.drawText(String.format(Locale.US, "%s %02d  %s", monthStr, dayNum, dowStr),
                    276f, 258f, mDatePaint);

            // Bottom Steps in ambient mode
            String stepStr = mTodaySteps + " STEPS";
            mRow2TextPaint.setColor(COLOR_AMBIENT_DIM);
            mRow2TextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(stepStr, 200f, 336f, mRow2TextPaint);
        }

        // ==================== VECTOR ICON HELPERS ====================

        private void drawHeartIcon(Canvas c, float cx, float cy, float size, Paint paint) {
            mTempPath.reset();
            mTempPath.moveTo(cx, cy + size * 0.85f);
            mTempPath.cubicTo(
                    cx - size * 1.25f, cy + size * 0.1f,
                    cx - size * 1.15f, cy - size * 0.95f,
                    cx, cy - size * 0.25f);
            mTempPath.cubicTo(
                    cx + size * 1.15f, cy - size * 0.95f,
                    cx + size * 1.25f, cy + size * 0.1f,
                    cx, cy + size * 0.85f);
            mTempPath.close();
            c.drawPath(mTempPath, paint);
        }

        private void drawNavigationArrowIcon(Canvas c, float cx, float cy, Paint paint) {
            mTempPath.reset();
            mTempPath.moveTo(cx, cy - 9f);
            mTempPath.lineTo(cx - 7.5f, cy + 8f);
            mTempPath.lineTo(cx, cy + 3.5f);
            mTempPath.lineTo(cx + 7.5f, cy + 8f);
            mTempPath.close();
            c.drawPath(mTempPath, paint);
        }

        private void drawHorizonSunIcon(Canvas c, float cx, float baseY, int color) {
            mDarkFillPaint.setColor(color);
            mDarkStrokePaint.setColor(color);
            mDarkStrokePaint.setStrokeWidth(1.8f);

            // Horizon line + thin reflection line
            c.drawLine(cx - 12f, baseY, cx + 12f, baseY, mDarkStrokePaint);
            mDarkStrokePaint.setStrokeWidth(1.2f);
            c.drawLine(cx - 8f, baseY + 3f, cx + 8f, baseY + 3f, mDarkStrokePaint);

            // Half-sun dome
            mTempRect.set(cx - 6.5f, baseY - 6.5f, cx + 6.5f, baseY + 6.5f);
            c.drawArc(mTempRect, 180f, 180f, true, mDarkFillPaint);

            // Short crisp sun rays
            mDarkStrokePaint.setStrokeWidth(1.4f);
            int[] rayAngles = {205, 238, 270, 302, 335};
            for (int deg : rayAngles) {
                double rad = Math.toRadians(deg);
                float x1 = cx + (float) (8.5 * Math.cos(rad));
                float y1 = baseY + (float) (8.5 * Math.sin(rad));
                float x2 = cx + (float) (11.5 * Math.cos(rad));
                float y2 = baseY + (float) (11.5 * Math.sin(rad));
                c.drawLine(x1, y1, x2, y2, mDarkStrokePaint);
            }
            mDarkFillPaint.setColor(COLOR_DARK);
            mDarkStrokePaint.setColor(COLOR_DARK);
        }

        private void drawVerticalArrow(Canvas c, float cx, float cy, boolean pointUp, int color) {
            mDarkFillPaint.setColor(color);
            mDarkStrokePaint.setColor(color);
            mDarkStrokePaint.setStrokeWidth(2.0f);

            float topY = cy - 6.5f;
            float botY = cy + 6.5f;
            c.drawLine(cx, topY + 2f, cx, botY - 2f, mDarkStrokePaint);

            mTempPath.reset();
            if (pointUp) {
                mTempPath.moveTo(cx, topY - 1.5f);
                mTempPath.lineTo(cx - 4.2f, topY + 4.5f);
                mTempPath.lineTo(cx + 4.2f, topY + 4.5f);
            } else {
                mTempPath.moveTo(cx, botY + 1.5f);
                mTempPath.lineTo(cx - 4.2f, botY - 4.5f);
                mTempPath.lineTo(cx + 4.2f, botY - 4.5f);
            }
            mTempPath.close();
            c.drawPath(mTempPath, mDarkFillPaint);

            mDarkFillPaint.setColor(COLOR_DARK);
            mDarkStrokePaint.setColor(COLOR_DARK);
        }

        private void drawLightningBolt(Canvas c, float cx, float cy, int color) {
            mDarkFillPaint.setColor(color);
            mTempPath.reset();
            mTempPath.moveTo(cx + 1.5f, cy - 9f);
            mTempPath.lineTo(cx - 5.5f, cy + 1f);
            mTempPath.lineTo(cx - 0.5f, cy + 1f);
            mTempPath.lineTo(cx - 2.0f, cy + 9.5f);
            mTempPath.lineTo(cx + 5.5f, cy - 1.5f);
            mTempPath.lineTo(cx + 0.5f, cy - 1.5f);
            mTempPath.close();
            c.drawPath(mTempPath, mDarkFillPaint);
            mDarkFillPaint.setColor(COLOR_DARK);
        }

        private void drawShoeIcon(Canvas c, float x, float y, int color) {
            mDarkFillPaint.setColor(color);
            // Crisp tilted running shoe silhouette
            mTempPath.reset();
            mTempPath.moveTo(x + 2f, y + 12f);
            mTempPath.lineTo(x + 8f, y + 2f);
            mTempPath.lineTo(x + 12f, y + 5f);
            mTempPath.lineTo(x + 22f, y + 10f);
            mTempPath.quadTo(x + 27f, y + 12f, x + 26f, y + 15.5f);
            mTempPath.lineTo(x + 2f, y + 15.5f);
            mTempPath.close();
            c.drawPath(mTempPath, mDarkFillPaint);

            // Sole accent line
            mDarkStrokePaint.setColor(color);
            mDarkStrokePaint.setStrokeWidth(1.6f);
            c.drawLine(x + 1.5f, y + 18f, x + 26.5f, y + 18f, mDarkStrokePaint);

            mDarkFillPaint.setColor(COLOR_DARK);
            mDarkStrokePaint.setColor(COLOR_DARK);
        }
    }
}
