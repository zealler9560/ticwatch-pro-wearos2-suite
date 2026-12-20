package com.ticwatch.telemetryprov2;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.support.wearable.watchface.CanvasWatchFaceService;
import android.support.wearable.watchface.WatchFaceStyle;
import android.view.Gravity;
import android.view.SurfaceHolder;

import java.lang.ref.WeakReference;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Telemetry Pro V2 (v2.1.0) — High-Density Tactical HUD Watch Face for Wear OS 2.
 * Supports on-watch Settings (long-press -> gear icon):
 * - Auto GPS/WiFi location vs 28 manual Chinese cities
 * - 6 AMOLED color themes
 * - 24H / 12H (AM/PM) toggle
 * - Burn-in protection toggle (hollow outline + subtle pixel shift vs solid ambient)
 * - Plain HTTP weather/IP geolocation (fixes Android 8.0 2018 SSL CA failures over WiFi!)
 */
public class TelemetryProWatchFaceService extends CanvasWatchFaceService {

    private static final int MSG_UPDATE_TIME = 1;
    private static final int DAILY_STEP_GOAL = 8000;
    private static final float STEP_LENGTH_KM = 0.00072f;
    private static final float KCAL_PER_STEP = 0.04f;
    private static final long WEATHER_REFRESH_INTERVAL_MS = 30L * 60L * 1000L;
    private static final long GPS_REFRESH_INTERVAL_MS = 3L * 60L * 60L * 1000L;

    private static final String[] DAYS_SHORT = {
            "SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"
    };
    private static final String[] CARDINALS = {
            "N", "NE", "E", "SE", "S", "SW", "W", "NW"
    };

    private static final int COL_BG = Color.rgb(4, 6, 9);
    private static final int COL_WHITE = Color.rgb(242, 246, 250);
    private static final int COL_DIM = Color.rgb(145, 158, 172);
    private static final int COL_DARK_CARD = Color.rgb(20, 26, 34);
    private static final int COL_LINE = Color.rgb(42, 52, 64);
    private static final int COL_RED = Color.rgb(255, 71, 87);
    private static final int COL_AMBIENT = Color.rgb(225, 225, 225);
    private static final int COL_AMBIENT_DIM = Color.rgb(145, 145, 145);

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

    private class Engine extends CanvasWatchFaceService.Engine
            implements SensorEventListener, SharedPreferences.OnSharedPreferenceChangeListener {

        private final Handler mUpdateTimeHandler = new EngineHandler(this);
        private final Handler mMainHandler = new Handler(Looper.getMainLooper());
        private Calendar mCalendar;

        private boolean mAmbient;
        private boolean mLowBitAmbient;

        // User preferences (loaded live from WatchFacePrefs)
        private WatchFacePrefs.ThemePalette mTheme = WatchFacePrefs.THEMES[0];
        private boolean mIs24Hour = true;
        private boolean mBurnInEnabled = true;

        private boolean mTimeZoneReceiverRegistered = false;
        private boolean mBatteryReceiverRegistered = false;

        private SensorManager mSensorManager;
        private Sensor mStepSensor;
        private Sensor mHeartRateSensor;
        private Sensor mAccelSensor;
        private Sensor mMagSensor;
        private Sensor mLightSensor;

        private boolean mStepRegistered = false;
        private boolean mHrRegistered = false;
        private boolean mCompassRegistered = false;
        private boolean mLightRegistered = false;

        private DailyStatsTracker mStats;

        private int mBatteryPct = -1;
        private boolean mIsCharging = false;
        private float mBatteryTempC = 0f;
        private float mBatteryVolt = 0f;

        private int mTodaySteps = 0;
        private int mHeartRate = 0;
        private int mHrMin = 0;
        private int mHrMax = 0;
        private int mAmbientLux = -1;

        // Compass
        private final float[] mGravity = new float[3];
        private final float[] mGeomagnetic = new float[3];
        private final float[] mRotMatrix = new float[9];
        private final float[] mOrient = new float[3];
        private boolean mHasGravity = false;
        private boolean mHasMag = false;
        private float mAzimuthDeg = 0f;
        private boolean mCompassValid = false;
        private long mLastCompassRedrawMs = 0L;

        // Weather, GPS, Lunar & Astronomy
        private volatile WeatherAndLocationFetcher.WeatherData mWeather;
        private volatile boolean mIsFetchingWeather = false;
        private long mLastGpsRequestMs = 0L;
        private long mLastWeatherAttemptMs = 0L;

        private int mCachedDayOfYear = -1;
        private String mLunarDateStr = "";
        private AstroCalculator.AstroData mAstro =
                new AstroCalculator.AstroData("--:--", "--:--", "--h--m", 0.5, 100);

        private LocationManager mLocationManager;
        private final LocationListener mSingleFixListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                if (location != null && !WatchFacePrefs.isManualLocation(TelemetryProWatchFaceService.this)) {
                    applyLocationFix(location);
                    stopActiveLocationUpdates();
                    triggerWeatherFetchAsync(true);
                }
            }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onProviderDisabled(String provider) {}
        };

        private Typeface mCondensedBold;
        private Paint mFillPaint;
        private Paint mStrokePaint;
        private Paint mTimePaint;
        private Paint mSecPaint;
        private Paint mTextPaint;
        private Paint mBigMetricPaint;

        private final RectF mRectF = new RectF();
        private final Path mPath = new Path();

        private final BroadcastReceiver mTimeZoneReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                mCalendar.setTimeZone(TimeZone.getDefault());
                mCachedDayOfYear = -1;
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

            setWatchFaceStyle(new WatchFaceStyle.Builder(TelemetryProWatchFaceService.this)
                    .setStatusBarGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL)
                    .setAcceptsTapEvents(true)
                    .build());

            mCalendar = Calendar.getInstance();
            mStats = new DailyStatsTracker(TelemetryProWatchFaceService.this);
            syncStatsFromTracker();

            reloadPreferences();
            WatchFacePrefs.get(TelemetryProWatchFaceService.this).registerOnSharedPreferenceChangeListener(this);

            mWeather = WeatherAndLocationFetcher.loadCached(TelemetryProWatchFaceService.this);
            mLocationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

            mSensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
            if (mSensorManager != null) {
                mStepSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
                mHeartRateSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE);
                mAccelSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                mMagSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
                mLightSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
            }

            if (!WatchFacePrefs.isManualLocation(TelemetryProWatchFaceService.this)) {
                readLastKnownLocation();
                requestActiveLocationFixIfNeeded(false);
            }
            triggerWeatherFetchAsync(false);
            readInitialBattery();
            initPaints();
        }

        private void reloadPreferences() {
            mTheme = WatchFacePrefs.getTheme(TelemetryProWatchFaceService.this);
            mIs24Hour = WatchFacePrefs.is24Hour(TelemetryProWatchFaceService.this);
            mBurnInEnabled = WatchFacePrefs.isBurnInProtection(TelemetryProWatchFaceService.this);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
            reloadPreferences();
            if (WatchFacePrefs.KEY_MANUAL_LOC.equals(key) || WatchFacePrefs.KEY_CITY_INDEX.equals(key)
                    || WatchFacePrefs.KEY_LAST_STATUS.equals(key)) {
                mWeather = WeatherAndLocationFetcher.loadCached(TelemetryProWatchFaceService.this);
                mCachedDayOfYear = -1;
            }
            invalidate();
        }

        private void initPaints() {
            mCondensedBold = Typeface.create("sans-serif-condensed", Typeface.BOLD);

            mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mFillPaint.setStyle(Paint.Style.FILL);

            mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mStrokePaint.setStyle(Paint.Style.STROKE);
            mStrokePaint.setStrokeCap(Paint.Cap.ROUND);

            mTimePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mTimePaint.setTypeface(mCondensedBold);
            mTimePaint.setTextSize(82f);
            mTimePaint.setTextScaleX(0.78f);
            mTimePaint.setTextAlign(Paint.Align.CENTER);
            mTimePaint.setColor(COL_WHITE);

            mSecPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mSecPaint.setTypeface(mCondensedBold);
            mSecPaint.setTextSize(34f);
            mSecPaint.setTextScaleX(0.88f);
            mSecPaint.setTextAlign(Paint.Align.CENTER);

            mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mTextPaint.setTypeface(mCondensedBold);

            mBigMetricPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mBigMetricPaint.setTypeface(mCondensedBold);
            mBigMetricPaint.setTextAlign(Paint.Align.CENTER);
            mBigMetricPaint.setColor(COL_WHITE);
        }

        private void syncStatsFromTracker() {
            mTodaySteps = mStats.getTodaySteps(mCalendar);
            mHrMin = mStats.getHrMin(mCalendar);
            mHrMax = mStats.getHrMax(mCalendar);
        }

        private boolean hasLocationPermission() {
            return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        }

        private void readLastKnownLocation() {
            if (mLocationManager == null || !hasLocationPermission()) return;
            try {
                List<String> providers = mLocationManager.getProviders(true);
                Location best = null;
                for (String p : providers) {
                    Location loc = mLocationManager.getLastKnownLocation(p);
                    if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                        best = loc;
                    }
                }
                if (best != null) {
                    applyLocationFix(best);
                }
            } catch (RuntimeException ignored) {
            }
        }

        private void applyLocationFix(Location loc) {
            if (loc == null) return;
            String src = LocationManager.GPS_PROVIDER.equals(loc.getProvider()) ? "GPS" : "NET";
            mWeather.lat = loc.getLatitude();
            mWeather.lon = loc.getLongitude();
            mWeather.hasCoords = true;
            mWeather.locSource = src;
            WeatherAndLocationFetcher.saveCoords(TelemetryProWatchFaceService.this, mWeather.lat, mWeather.lon, src);
            mCachedDayOfYear = -1;
            invalidate();
        }

        private void requestActiveLocationFixIfNeeded(boolean force) {
            if (WatchFacePrefs.isManualLocation(TelemetryProWatchFaceService.this)) return;
            if (mLocationManager == null || !hasLocationPermission()) return;
            long now = System.currentTimeMillis();
            if (!force && mWeather.hasCoords && "GPS".equals(mWeather.locSource)
                    && (now - mLastGpsRequestMs) < GPS_REFRESH_INTERVAL_MS) {
                return;
            }
            mLastGpsRequestMs = now;
            try {
                if (mLocationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                        && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    mLocationManager.requestSingleUpdate(LocationManager.GPS_PROVIDER, mSingleFixListener, Looper.getMainLooper());
                }
                if (mLocationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    mLocationManager.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, mSingleFixListener, Looper.getMainLooper());
                }
            } catch (RuntimeException ignored) {
            }
        }

        private void stopActiveLocationUpdates() {
            if (mLocationManager != null) {
                try { mLocationManager.removeUpdates(mSingleFixListener); } catch (RuntimeException ignored) {}
            }
        }

        private void triggerWeatherFetchAsync(boolean force) {
            long now = System.currentTimeMillis();
            if (mIsFetchingWeather) return;
            if (!force && mWeather.hasWeather && (now - mWeather.updatedMs) < WEATHER_REFRESH_INTERVAL_MS) {
                return;
            }
            if (!force && (now - mLastWeatherAttemptMs) < 30_000L) {
                return;
            }
            mLastWeatherAttemptMs = now;
            mIsFetchingWeather = true;
            invalidate();

            final WeatherAndLocationFetcher.WeatherData snapshot = mWeather;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final WeatherAndLocationFetcher.WeatherData fresh =
                                WeatherAndLocationFetcher.fetchNow(TelemetryProWatchFaceService.this, snapshot);
                        mMainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                mWeather = fresh;
                                mCachedDayOfYear = -1;
                                mIsFetchingWeather = false;
                                invalidate();
                            }
                        });
                    } catch (Throwable t) {
                        mMainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                mIsFetchingWeather = false;
                                invalidate();
                            }
                        });
                    }
                }
            }, "WeatherFetchThread").start();
        }

        private void updateDailyAstroAndLunarIfNeeded() {
            int doy = mCalendar.get(Calendar.DAY_OF_YEAR);
            if (doy != mCachedDayOfYear) {
                mLunarDateStr = LunarCalendar.getLunarDateString(mCalendar);
                WeatherAndLocationFetcher.applyOfflineForecastForToday(mWeather, mCalendar);
                if (mWeather.hasCoords) {
                    AstroCalculator.AstroData calc = AstroCalculator.calculate(mCalendar, mWeather.lat, mWeather.lon);
                    String sr = (mWeather.hasWeather && mWeather.apiSunrise != null && !mWeather.apiSunrise.isEmpty())
                            ? mWeather.apiSunrise : calc.sunriseText;
                    String ss = (mWeather.hasWeather && mWeather.apiSunset != null && !mWeather.apiSunset.isEmpty())
                            ? mWeather.apiSunset : calc.sunsetText;
                    mAstro = new AstroCalculator.AstroData(sr, ss, calc.daylightText, calc.moonPhase, calc.moonIllumPercent);
                } else {
                    AstroCalculator.AstroData moonOnly = AstroCalculator.calculate(mCalendar, 0.0, 0.0);
                    mAstro = new AstroCalculator.AstroData("--:--", "--:--", "--h--m", moonOnly.moonPhase, moonOnly.moonIllumPercent);
                }
                mCachedDayOfYear = doy;
            }
        }

        private void readInitialBattery() {
            try {
                Intent sticky = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (sticky != null) updateBatteryFromIntent(sticky);
            } catch (RuntimeException ignored) {}
        }

        private void updateBatteryFromIntent(Intent intent) {
            if (intent == null) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) mBatteryPct = Math.round((level * 100f) / scale);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            mIsCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL);
            int tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            if (tempTenths > 0) mBatteryTempC = tempTenths / 10f;
            int voltMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
            if (voltMv > 0) mBatteryVolt = voltMv / 1000f;
        }

        @Override
        public void onPropertiesChanged(Bundle properties) {
            super.onPropertiesChanged(properties);
            mLowBitAmbient = properties.getBoolean(PROPERTY_LOW_BIT_AMBIENT, false);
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
                boolean aa = !(mAmbient && mLowBitAmbient);
                mFillPaint.setAntiAlias(aa);
                mStrokePaint.setAntiAlias(aa);
                mTimePaint.setAntiAlias(aa);
                mSecPaint.setAntiAlias(aa);
                mTextPaint.setAntiAlias(aa);
                mBigMetricPaint.setAntiAlias(aa);
                updateSensorsState();
                invalidate();
            }
            updateTimer();
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            if (visible) {
                registerReceivers();
                reloadPreferences();
                mWeather = WeatherAndLocationFetcher.loadCached(TelemetryProWatchFaceService.this);
                mCachedDayOfYear = -1;
                mCalendar.setTimeZone(TimeZone.getDefault());
                if (!WatchFacePrefs.isManualLocation(TelemetryProWatchFaceService.this)) {
                    readLastKnownLocation();
                    requestActiveLocationFixIfNeeded(false);
                }
                triggerWeatherFetchAsync(false);
                syncStatsFromTracker();
                invalidate();
            } else {
                unregisterReceivers();
                stopActiveLocationUpdates();
            }
            updateSensorsState();
            updateTimer();
        }

        @Override
        public void onTapCommand(int tapType, int x, int y, long eventTime) {
            if (tapType == TAP_TYPE_TAP && !mAmbient) {
                Rect bounds = getSurfaceHolder().getSurfaceFrame();
                float size = Math.min(bounds.width(), bounds.height());
                if (size > 0) {
                    float scale = size / 400f;
                    float nx = (x - (bounds.width() - size) / 2f) / scale;
                    float ny = (y - (bounds.height() - size) / 2f) / scale;
                    if (ny >= 20 && ny <= 105) {
                        requestActiveLocationFixIfNeeded(true);
                        triggerWeatherFetchAsync(true);
                    } else if (nx >= 145 && nx <= 255 && ny >= 242 && ny <= 322) {
                        if (mSensorManager != null && mHeartRateSensor != null && mHrRegistered) {
                            mSensorManager.unregisterListener(this, mHeartRateSensor);
                            mHrRegistered = false;
                            updateSensorsState();
                        }
                    }
                }
            }
        }

        private void registerReceivers() {
            if (!mTimeZoneReceiverRegistered) {
                mTimeZoneReceiverRegistered = true;
                registerReceiver(mTimeZoneReceiver, new IntentFilter(Intent.ACTION_TIMEZONE_CHANGED));
            }
            if (!mBatteryReceiverRegistered) {
                mBatteryReceiverRegistered = true;
                Intent sticky = registerReceiver(mBatteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (sticky != null) updateBatteryFromIntent(sticky);
            }
        }

        private void unregisterReceivers() {
            if (mTimeZoneReceiverRegistered) {
                mTimeZoneReceiverRegistered = false;
                try { unregisterReceiver(mTimeZoneReceiver); } catch (IllegalArgumentException ignored) {}
            }
            if (mBatteryReceiverRegistered) {
                mBatteryReceiverRegistered = false;
                try { unregisterReceiver(mBatteryReceiver); } catch (IllegalArgumentException ignored) {}
            }
        }

        private void updateSensorsState() {
            if (mSensorManager == null) return;
            boolean visible = isVisible();
            boolean interactive = visible && !mAmbient;

            if (visible && mStepSensor != null && !mStepRegistered) {
                try {
                    mStepRegistered = mSensorManager.registerListener(
                            this, mStepSensor, SensorManager.SENSOR_DELAY_NORMAL);
                } catch (RuntimeException ignored) { mStepRegistered = false; }
            } else if (!visible && mStepRegistered) {
                mSensorManager.unregisterListener(this, mStepSensor);
                mStepRegistered = false;
            }

            boolean wantHr = interactive && mHeartRateSensor != null
                    && checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED;
            if (wantHr && !mHrRegistered) {
                try {
                    mHrRegistered = mSensorManager.registerListener(
                            this, mHeartRateSensor, SensorManager.SENSOR_DELAY_NORMAL);
                } catch (RuntimeException ignored) { mHrRegistered = false; }
            } else if (!wantHr && mHrRegistered) {
                mSensorManager.unregisterListener(this, mHeartRateSensor);
                mHrRegistered = false;
            }

            boolean wantCompass = interactive && mAccelSensor != null && mMagSensor != null;
            if (wantCompass && !mCompassRegistered) {
                try {
                    boolean a = mSensorManager.registerListener(this, mAccelSensor, SensorManager.SENSOR_DELAY_NORMAL);
                    boolean m = mSensorManager.registerListener(this, mMagSensor, SensorManager.SENSOR_DELAY_NORMAL);
                    mCompassRegistered = a && m;
                } catch (RuntimeException ignored) { mCompassRegistered = false; }
            } else if (!wantCompass && mCompassRegistered) {
                if (mAccelSensor != null) mSensorManager.unregisterListener(this, mAccelSensor);
                if (mMagSensor != null) mSensorManager.unregisterListener(this, mMagSensor);
                mCompassRegistered = false;
            }

            boolean wantLight = interactive && mLightSensor != null;
            if (wantLight && !mLightRegistered) {
                try {
                    mLightRegistered = mSensorManager.registerListener(
                            this, mLightSensor, SensorManager.SENSOR_DELAY_NORMAL);
                } catch (RuntimeException ignored) { mLightRegistered = false; }
            } else if (!wantLight && mLightRegistered) {
                mSensorManager.unregisterListener(this, mLightSensor);
                mLightRegistered = false;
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
                int s = mStats.onStepCounterValue(event.values[0], mCalendar);
                if (s != mTodaySteps) {
                    mTodaySteps = s;
                    invalidate();
                }
            } else if (type == Sensor.TYPE_HEART_RATE) {
                int hr = Math.round(event.values[0]);
                if (hr > 25 && hr < 240) {
                    mCalendar.setTimeInMillis(System.currentTimeMillis());
                    mStats.onHeartRateValue(hr, mCalendar);
                    mHrMin = mStats.getHrMin(mCalendar);
                    mHrMax = mStats.getHrMax(mCalendar);
                    if (hr != mHeartRate) {
                        mHeartRate = hr;
                        invalidate();
                    }
                }
            } else if (type == Sensor.TYPE_LIGHT) {
                int lux = Math.max(0, Math.round(event.values[0]));
                if (Math.abs(lux - mAmbientLux) >= 5) mAmbientLux = lux;
            } else if (type == Sensor.TYPE_ACCELEROMETER) {
                final float alpha = 0.2f;
                if (!mHasGravity) {
                    System.arraycopy(event.values, 0, mGravity, 0, 3);
                    mHasGravity = true;
                } else {
                    mGravity[0] += alpha * (event.values[0] - mGravity[0]);
                    mGravity[1] += alpha * (event.values[1] - mGravity[1]);
                    mGravity[2] += alpha * (event.values[2] - mGravity[2]);
                }
                updateCompassHeading();
            } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
                final float alpha = 0.2f;
                if (!mHasMag) {
                    System.arraycopy(event.values, 0, mGeomagnetic, 0, 3);
                    mHasMag = true;
                } else {
                    mGeomagnetic[0] += alpha * (event.values[0] - mGeomagnetic[0]);
                    mGeomagnetic[1] += alpha * (event.values[1] - mGeomagnetic[1]);
                    mGeomagnetic[2] += alpha * (event.values[2] - mGeomagnetic[2]);
                }
                updateCompassHeading();
            }
        }

        private void updateCompassHeading() {
            if (!mHasGravity || !mHasMag) return;
            if (SensorManager.getRotationMatrix(mRotMatrix, null, mGravity, mGeomagnetic)) {
                SensorManager.getOrientation(mRotMatrix, mOrient);
                float deg = (float) Math.toDegrees(mOrient[0]);
                if (deg < 0f) deg += 360f;
                float diff = Math.abs(deg - mAzimuthDeg);
                if (diff > 180f) diff = 360f - diff;
                mAzimuthDeg = deg;
                mCompassValid = true;
                long now = System.currentTimeMillis();
                if (diff >= 4f && (now - mLastCompassRedrawMs) >= 300L && !mAmbient) {
                    mLastCompassRedrawMs = now;
                    invalidate();
                }
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {}

        @Override
        public void onDestroy() {
            mUpdateTimeHandler.removeMessages(MSG_UPDATE_TIME);
            WatchFacePrefs.get(TelemetryProWatchFaceService.this).unregisterOnSharedPreferenceChangeListener(this);
            unregisterReceivers();
            stopActiveLocationUpdates();
            if (mSensorManager != null) {
                mSensorManager.unregisterListener(this);
                mStepRegistered = false;
                mHrRegistered = false;
                mCompassRegistered = false;
                mLightRegistered = false;
            }
            super.onDestroy();
        }

        private void updateTimer() {
            mUpdateTimeHandler.removeMessages(MSG_UPDATE_TIME);
            if (isVisible() && !mAmbient) {
                mUpdateTimeHandler.sendEmptyMessage(MSG_UPDATE_TIME);
            }
        }

        private void handleUpdateTimeMessage() {
            invalidate();
            if (isVisible() && !mAmbient) {
                long now = System.currentTimeMillis();
                long delay = 1000L - (now % 1000L);
                if (delay < 50L) delay += 1000L;
                mUpdateTimeHandler.sendEmptyMessageDelayed(MSG_UPDATE_TIME, delay);
            }
        }

        @Override
        public void onDraw(Canvas canvas, Rect bounds) {
            long now = System.currentTimeMillis();
            mCalendar.setTimeInMillis(now);
            updateDailyAstroAndLunarIfNeeded();
            syncStatsFromTracker();

            int w = bounds.width();
            int h = bounds.height();
            float size = Math.min(w, h);
            float scale = size / 400f;
            float ox = (w - size) / 2f;
            float oy = (h - size) / 2f;

            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(scale, scale);

            if (mAmbient) {
                drawAmbientMode(canvas);
            } else {
                drawInteractiveMode(canvas);
            }

            canvas.restore();
        }

        private String formatDisplayHourMinute() {
            int mm = mCalendar.get(Calendar.MINUTE);
            if (mIs24Hour) {
                return String.format(Locale.US, "%02d:%02d", mCalendar.get(Calendar.HOUR_OF_DAY), mm);
            } else {
                int h12 = mCalendar.get(Calendar.HOUR);
                if (h12 == 0) h12 = 12;
                return String.format(Locale.US, "%02d:%02d", h12, mm);
            }
        }

        private String getTimeModeBadge() {
            if (mIs24Hour) return "24H";
            return (mCalendar.get(Calendar.AM_PM) == Calendar.AM) ? "AM" : "PM";
        }

        // ==================== INTERACTIVE HUD ====================

        private void drawInteractiveMode(Canvas canvas) {
            canvas.drawColor(COL_BG);
            int second = mCalendar.get(Calendar.SECOND);

            drawOuterTickRing(canvas, second);
            drawRow1LocationAndMoon(canvas);
            drawRow2SunAndTemp(canvas);
            drawRow3WeatherAndWind(canvas);
            drawRow4DateAndLunar(canvas);
            drawRow5WeekdayStrip(canvas);

            mStrokePaint.setColor(COL_LINE);
            mStrokePaint.setStrokeWidth(1.2f);
            canvas.drawLine(42f, 129f, 358f, 129f, mStrokePaint);

            drawRow6HeroTime(canvas, second);
            drawRow7PowerBar(canvas);

            mStrokePaint.setColor(COL_LINE);
            mStrokePaint.setStrokeWidth(1.2f);
            canvas.drawLine(42f, 241f, 358f, 241f, mStrokePaint);

            drawRow8TelemetryGrid(canvas);

            mStrokePaint.setColor(COL_LINE);
            mStrokePaint.setStrokeWidth(1.2f);
            canvas.drawLine(76f, 322f, 324f, 322f, mStrokePaint);

            drawRow9BottomStrip(canvas);
        }

        private void drawOuterTickRing(Canvas canvas, int second) {
            int secColor = mTheme.secondary;
            int secAlpha = Color.argb(135, Color.red(secColor), Color.green(secColor), Color.blue(secColor));

            for (int i = 0; i < 60; i++) {
                double rad = Math.toRadians(i * 6.0 - 90.0);
                boolean major = (i % 5 == 0);
                float rOut = 197.5f;
                float rIn = major ? 187.5f : 192.0f;

                if (i == second) {
                    mStrokePaint.setColor(mTheme.primary);
                    mStrokePaint.setStrokeWidth(3.2f);
                    rIn = 185.0f;
                } else if (i < second) {
                    mStrokePaint.setColor(major ? secColor : secAlpha);
                    mStrokePaint.setStrokeWidth(major ? 2.0f : 1.1f);
                } else {
                    mStrokePaint.setColor(major ? Color.rgb(115, 128, 142) : Color.rgb(55, 64, 76));
                    mStrokePaint.setStrokeWidth(major ? 1.8f : 1.0f);
                }
                float x1 = 200f + (float) (rIn * Math.cos(rad));
                float y1 = 200f + (float) (rIn * Math.sin(rad));
                float x2 = 200f + (float) (rOut * Math.cos(rad));
                float y2 = 200f + (float) (rOut * Math.sin(rad));
                canvas.drawLine(x1, y1, x2, y2, mStrokePaint);
            }
            mStrokePaint.setColor(Color.rgb(28, 36, 46));
            mStrokePaint.setStrokeWidth(1.0f);
            canvas.drawCircle(200f, 200f, 184f, mStrokePaint);
        }

        private void drawRow1LocationAndMoon(Canvas canvas) {
            String locLabel;
            if (mIsFetchingWeather) {
                locLabel = "更新定位/天气...";
            } else if (mWeather.cityName != null && !mWeather.cityName.isEmpty()) {
                String tag = (mWeather.locSource != null && !mWeather.locSource.isEmpty())
                        ? (" " + mWeather.locSource) : "";
                locLabel = mWeather.cityName + tag;
            } else if (mWeather.hasCoords) {
                locLabel = String.format(Locale.US, "%.1f°N %.1f°E", mWeather.lat, mWeather.lon);
            } else {
                locLabel = "轻触刷新定位";
            }

            mTextPaint.setTextSize(12.5f);
            mTextPaint.setColor(mTheme.secondary);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            float textW = mTextPaint.measureText(locLabel);
            float moonD = 14f;
            float gap = 6f;
            float startX = 200f - (moonD + gap + textW) / 2f;

            drawMoonPhaseDisc(canvas, startX + moonD / 2f, 36f, 7f, mAstro.moonPhase);
            canvas.drawText(locLabel, startX + moonD + gap, 40.5f, mTextPaint);
        }

        private void drawMoonPhaseDisc(Canvas canvas, float cx, float cy, float r, double phase) {
            mFillPaint.setColor(Color.rgb(34, 42, 54));
            canvas.drawCircle(cx, cy, r, mFillPaint);

            boolean waxing = (phase < 0.5);
            mFillPaint.setColor(Color.rgb(236, 242, 248));
            mRectF.set(cx - r, cy - r, cx + r, cy + r);
            canvas.drawArc(mRectF, waxing ? -90f : 90f, 180f, true, mFillPaint);

            double cosP = Math.cos(2.0 * Math.PI * phase);
            float rx = (float) (r * Math.abs(cosP));
            mRectF.set(cx - rx, cy - r, cx + rx, cy + r);
            mFillPaint.setColor(cosP > 0 ? Color.rgb(34, 42, 54) : Color.rgb(236, 242, 248));
            canvas.drawOval(mRectF, mFillPaint);

            mStrokePaint.setColor(Color.rgb(120, 134, 150));
            mStrokePaint.setStrokeWidth(0.9f);
            canvas.drawCircle(cx, cy, r, mStrokePaint);
        }

        private void drawMiniSunIcon(Canvas canvas, float cx, float baseY, int color) {
            mStrokePaint.setColor(color);
            mStrokePaint.setStrokeWidth(1.5f);
            canvas.drawLine(cx - 7f, baseY, cx + 7f, baseY, mStrokePaint);
            mFillPaint.setColor(color);
            mRectF.set(cx - 4.5f, baseY - 4.5f, cx + 4.5f, baseY + 4.5f);
            canvas.drawArc(mRectF, 180f, 180f, true, mFillPaint);
        }

        private void drawRow2SunAndTemp(Canvas canvas) {
            drawMiniSunIcon(canvas, 96f, 59f, mTheme.primary);
            mTextPaint.setColor(COL_WHITE);
            mTextPaint.setTextSize(13.5f);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(mAstro.sunriseText, 106f, 60f, mTextPaint);

            String tempCenter = mWeather.hasWeather
                    ? String.format(Locale.US, "%d\u00B0C  %d/%d\u00B0",
                            mWeather.tempC, mWeather.tempMinC, mWeather.tempMaxC)
                    : "--\u00B0C  --/--\u00B0";
            mTextPaint.setColor(mTheme.primary);
            mTextPaint.setTextSize(13.5f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(tempCenter, 200f, 60f, mTextPaint);

            mTextPaint.setColor(COL_WHITE);
            mTextPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(mAstro.sunsetText, 294f, 60f, mTextPaint);
            drawMiniSunIcon(canvas, 304f, 59f, mTheme.secondary);
        }

        private void drawRow3WeatherAndWind(Canvas canvas) {
            String weatherLine;
            if (mWeather.hasWeather) {
                weatherLine = String.format(Locale.US, "%s  \u2022  湿%d%%  \u2022  %s",
                        mWeather.conditionText,
                        mWeather.humidityPct,
                        mWeather.windText);
            } else {
                weatherLine = "天气待更新  \u2022  湿--%  \u2022  风速 --km/h";
            }
            mTextPaint.setColor(COL_DIM);
            mTextPaint.setTextSize(11.5f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(weatherLine, 200f, 78f, mTextPaint);
        }

        private void drawRow4DateAndLunar(Canvas canvas) {
            int y = mCalendar.get(Calendar.YEAR);
            int m = mCalendar.get(Calendar.MONTH) + 1;
            int d = mCalendar.get(Calendar.DAY_OF_MONTH);
            int wk = mCalendar.get(Calendar.WEEK_OF_YEAR);

            String dateLine = String.format(Locale.US, "%04d.%02d.%02d  \u2022  %s  \u2022  W%02d",
                    y, m, d, mLunarDateStr, wk);
            mTextPaint.setColor(mTheme.secondary);
            mTextPaint.setTextSize(12.5f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(dateLine, 200f, 97f, mTextPaint);
        }

        private void drawRow5WeekdayStrip(Canvas canvas) {
            int curDow = mCalendar.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY;
            float pw = 36f;
            float ph = 17f;
            float gap = 3f;
            float sx = (400f - (7f * pw + 6f * gap)) / 2f;
            float top = 107f;

            mTextPaint.setTextSize(10.5f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);

            for (int i = 0; i < 7; i++) {
                float x0 = sx + i * (pw + gap);
                mRectF.set(x0, top, x0 + pw, top + ph);
                boolean today = (i == curDow);
                mFillPaint.setColor(today ? mTheme.primary : COL_DARK_CARD);
                canvas.drawRoundRect(mRectF, 4f, 4f, mFillPaint);
                mTextPaint.setColor(today ? COL_BG : COL_DIM);
                canvas.drawText(DAYS_SHORT[i], x0 + pw / 2f, top + 12.5f, mTextPaint);
            }
        }

        private void drawRow6HeroTime(Canvas canvas, int second) {
            // Left: Live Compass
            float ccx = 61f;
            float ccy = 167f;
            float cr = 20f;

            mStrokePaint.setColor(mCompassValid ? mTheme.secondary : COL_LINE);
            mStrokePaint.setStrokeWidth(1.8f);
            canvas.drawCircle(ccx, ccy, cr, mStrokePaint);

            mStrokePaint.setStrokeWidth(1.2f);
            canvas.drawLine(ccx, ccy - cr, ccx, ccy - cr + 4f, mStrokePaint);
            canvas.drawLine(ccx, ccy + cr, ccx, ccy + cr - 4f, mStrokePaint);
            canvas.drawLine(ccx - cr, ccy, ccx - cr + 4f, ccy, mStrokePaint);
            canvas.drawLine(ccx + cr, ccy, ccx + cr - 4f, ccy, mStrokePaint);

            canvas.save();
            canvas.rotate(-mAzimuthDeg, ccx, ccy);
            mPath.reset();
            mPath.moveTo(ccx, ccy - 14f);
            mPath.lineTo(ccx - 4.2f, ccy);
            mPath.lineTo(ccx + 4.2f, ccy);
            mPath.close();
            mFillPaint.setColor(mTheme.primary);
            canvas.drawPath(mPath, mFillPaint);

            mPath.reset();
            mPath.moveTo(ccx, ccy + 14f);
            mPath.lineTo(ccx - 4.2f, ccy);
            mPath.lineTo(ccx + 4.2f, ccy);
            mPath.close();
            mFillPaint.setColor(COL_DIM);
            canvas.drawPath(mPath, mFillPaint);
            canvas.restore();

            String headingStr;
            if (mCompassValid) {
                int degInt = Math.round(mAzimuthDeg) % 360;
                int cardIdx = ((degInt + 22) / 45) % 8;
                headingStr = CARDINALS[cardIdx] + " " + degInt + "\u00B0";
            } else {
                headingStr = "CMP --";
            }
            mTextPaint.setColor(mTheme.secondary);
            mTextPaint.setTextSize(11f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(headingStr, ccx, 203f, mTextPaint);

            // Center: Giant Time (24H or 12H)
            mTimePaint.setStyle(Paint.Style.FILL);
            mTimePaint.setColor(COL_WHITE);
            canvas.drawText(formatDisplayHourMinute(), 198f, 200f, mTimePaint);

            // Right: Feels-Like Temp Pill + 24H/AM/PM + Big Seconds
            String feelsStr = (mWeather.hasWeather && mWeather.badgeText != null && !mWeather.badgeText.isEmpty()) ? mWeather.badgeText : "体感--";
            mRectF.set(312f, 137f, 362f, 154f);
            mFillPaint.setColor(COL_DARK_CARD);
            canvas.drawRoundRect(mRectF, 3.5f, 3.5f, mFillPaint);
            mTextPaint.setColor(mTheme.secondary);
            mTextPaint.setTextSize(11f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(feelsStr, 337f, 149.5f, mTextPaint);

            mTextPaint.setColor(COL_DIM);
            mTextPaint.setTextSize(10.5f);
            canvas.drawText(getTimeModeBadge(), 337f, 166f, mTextPaint);

            mSecPaint.setColor(mTheme.primary);
            canvas.drawText(String.format(Locale.US, "%02d", second), 337f, 201f, mSecPaint);
        }

        private void drawRow7PowerBar(Canvas canvas) {
            float cy = 226f;
            mTextPaint.setColor(COL_DIM);
            mTextPaint.setTextSize(11.5f);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("PWR", 46f, cy + 4f, mTextPaint);

            int pct = Math.max(0, mBatteryPct);
            int filledSegs = Math.round(pct / 10f);
            int segColor = mIsCharging ? mTheme.tertiary : (pct <= 20 ? COL_RED : mTheme.primary);

            float sx0 = 78f;
            for (int i = 0; i < 10; i++) {
                float x = sx0 + i * 13.5f;
                mRectF.set(x, cy - 6f, x + 10.5f, cy + 6f);
                mFillPaint.setColor(i < filledSegs ? segColor : Color.rgb(28, 35, 44));
                canvas.drawRoundRect(mRectF, 2f, 2f, mFillPaint);
            }

            String pctStr = (mBatteryPct >= 0) ? (mBatteryPct + "%") : "--%";
            mTextPaint.setColor(mIsCharging ? mTheme.tertiary : COL_WHITE);
            mTextPaint.setTextSize(13.5f);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(pctStr, 219f, cy + 4.5f, mTextPaint);

            String hwStr = (mBatteryTempC > 0f && mBatteryVolt > 0f)
                    ? String.format(Locale.US, "%.1f\u00B0C  %.1fV", mBatteryTempC, mBatteryVolt)
                    : (mIsCharging ? "CHARGING" : "BAT OK");
            mTextPaint.setColor(COL_DIM);
            mTextPaint.setTextSize(11f);
            mTextPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(hwStr, 354f, cy + 4f, mTextPaint);
        }

        private void drawRow8TelemetryGrid(Canvas canvas) {
            mStrokePaint.setColor(COL_LINE);
            mStrokePaint.setStrokeWidth(1.2f);
            canvas.drawLine(145f, 247f, 145f, 315f, mStrokePaint);
            canvas.drawLine(255f, 247f, 255f, 315f, mStrokePaint);

            // Col 1: STEPS
            int goalPct = Math.min(999, Math.round((mTodaySteps * 100f) / DAILY_STEP_GOAL));
            mTextPaint.setColor(mTheme.secondary);
            mTextPaint.setTextSize(11f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("STEPS  " + goalPct + "%", 94f, 257f, mTextPaint);

            mBigMetricPaint.setTextSize(23.5f);
            mBigMetricPaint.setColor(COL_WHITE);
            canvas.drawText(String.valueOf(mTodaySteps), 94f, 283f, mBigMetricPaint);

            float barL = 56f, barR = 132f, barT = 291f, barB = 296f;
            mRectF.set(barL, barT, barR, barB);
            mFillPaint.setColor(Color.rgb(30, 38, 48));
            canvas.drawRoundRect(mRectF, 2.5f, 2.5f, mFillPaint);
            float ratio = Math.min(1f, mTodaySteps / (float) DAILY_STEP_GOAL);
            if (ratio > 0f) {
                mRectF.set(barL, barT, barL + (barR - barL) * ratio, barB);
                mFillPaint.setColor(ratio >= 1f ? mTheme.tertiary : mTheme.secondary);
                canvas.drawRoundRect(mRectF, 2.5f, 2.5f, mFillPaint);
            }

            float km = mTodaySteps * STEP_LENGTH_KM;
            mTextPaint.setColor(COL_DIM);
            mTextPaint.setTextSize(11.5f);
            canvas.drawText(String.format(Locale.US, "%.2f KM", km), 94f, 312f, mTextPaint);

            // Col 2: HEART RATE
            mTextPaint.setColor(COL_RED);
            mTextPaint.setTextSize(11f);
            canvas.drawText("\u2665 HEART BPM", 200f, 257f, mTextPaint);

            mBigMetricPaint.setTextSize(28f);
            mBigMetricPaint.setColor(COL_WHITE);
            canvas.drawText(mHeartRate > 0 ? String.valueOf(mHeartRate) : "--", 200f, 287f, mBigMetricPaint);

            String minStr = mHrMin > 0 ? String.valueOf(mHrMin) : "--";
            String maxStr = mHrMax > 0 ? String.valueOf(mHrMax) : "--";
            mTextPaint.setColor(mTheme.secondary);
            mTextPaint.setTextSize(11.5f);
            mTextPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("\u25BC" + minStr, 195f, 311f, mTextPaint);
            mTextPaint.setColor(mTheme.primary);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("\u25B2" + maxStr, 205f, 311f, mTextPaint);

            // Col 3: ENERGY
            int kcal = Math.round(mTodaySteps * KCAL_PER_STEP);
            int activeMin = Math.round(mTodaySteps / 100f);

            mTextPaint.setColor(mTheme.primary);
            mTextPaint.setTextSize(11f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("ENERGY", 306f, 257f, mTextPaint);

            mBigMetricPaint.setTextSize(23.5f);
            mBigMetricPaint.setColor(COL_WHITE);
            canvas.drawText(String.valueOf(kcal), 306f, 283f, mBigMetricPaint);

            mTextPaint.setColor(COL_DIM);
            mTextPaint.setTextSize(10f);
            canvas.drawText("KCAL", 306f, 296f, mTextPaint);

            mTextPaint.setColor(mTheme.tertiary);
            mTextPaint.setTextSize(11.5f);
            canvas.drawText("ACT " + activeMin + "m", 306f, 312f, mTextPaint);
        }

        private void drawRow9BottomStrip(Canvas canvas) {
            String luxStr = (mAmbientLux >= 0) ? ("LUX " + mAmbientLux) : "LUX --";
            int doy = mCalendar.get(Calendar.DAY_OF_YEAR);
            int maxDays = mCalendar.getActualMaximum(Calendar.DAY_OF_YEAR);
            int yrPct = Math.round((doy * 100f) / Math.max(1, maxDays));

            String line1 = luxStr + "  \u2022  昼 " + mAstro.daylightText + "  \u2022  年 " + yrPct + "%";
            mTextPaint.setColor(COL_DIM);
            mTextPaint.setTextSize(11.5f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(line1, 200f, 340f, mTextPaint);

            String line2 = String.format(Locale.US, "D%03d/%d  \u2022  月相 %d%%",
                    doy, maxDays, mAstro.moonIllumPercent);
            mTextPaint.setColor(Color.rgb(92, 106, 122));
            mTextPaint.setTextSize(10f);
            canvas.drawText(line2, 200f, 357f, mTextPaint);
        }

        // ==================== AMBIENT MODE ====================

        private void drawAmbientMode(Canvas canvas) {
            canvas.drawColor(Color.BLACK);

            // Subtle pixel shift every minute when Burn-In Protection is ON
            float shiftX = 0f;
            float shiftY = 0f;
            if (mBurnInEnabled) {
                int min = mCalendar.get(Calendar.MINUTE);
                shiftX = ((min % 5) - 2) * 1.2f;
                shiftY = (((min / 5) % 5) - 2) * 1.2f;
            }

            canvas.save();
            canvas.translate(shiftX, shiftY);

            int y = mCalendar.get(Calendar.YEAR);
            int m = mCalendar.get(Calendar.MONTH) + 1;
            int d = mCalendar.get(Calendar.DAY_OF_MONTH);
            String dow = DAYS_SHORT[mCalendar.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY];
            mTextPaint.setColor(COL_AMBIENT_DIM);
            mTextPaint.setTextSize(15f);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(String.format(Locale.US, "%04d.%02d.%02d  %s  %s", y, m, d, mLunarDateStr, dow),
                    200f, 96f, mTextPaint);

            mTimePaint.setColor(COL_AMBIENT);
            if (mBurnInEnabled) {
                mTimePaint.setStyle(Paint.Style.STROKE);
                mTimePaint.setStrokeWidth(2.6f);
            } else {
                mTimePaint.setStyle(Paint.Style.FILL);
            }
            canvas.drawText(formatDisplayHourMinute(), 200f, 206f, mTimePaint);
            mTimePaint.setStyle(Paint.Style.FILL);

            if (!mIs24Hour) {
                mTextPaint.setColor(COL_AMBIENT_DIM);
                mTextPaint.setTextSize(13f);
                canvas.drawText(getTimeModeBadge(), 315f, 165f, mTextPaint);
            }

            String batStr = (mBatteryPct >= 0) ? ("PWR " + mBatteryPct + "%") : "PWR --%";
            String tmpStr = mWeather.hasWeather ? ("  \u2022  " + mWeather.tempC + "\u00B0C") : "";
            mTextPaint.setColor(COL_AMBIENT);
            mTextPaint.setTextSize(16f);
            canvas.drawText(batStr + tmpStr + "  \u2022  " + mTodaySteps + " 步", 200f, 272f, mTextPaint);

            mTextPaint.setColor(COL_AMBIENT_DIM);
            mTextPaint.setTextSize(13f);
            canvas.drawText("\u2191" + mAstro.sunriseText + "   \u2193" + mAstro.sunsetText, 200f, 306f, mTextPaint);

            canvas.restore();
        }
    }
}
