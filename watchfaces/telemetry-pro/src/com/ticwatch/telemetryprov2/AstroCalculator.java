package com.ticwatch.telemetryprov2;

import java.util.Calendar;
import java.util.Locale;

/**
 * Pure offline astronomical calculator:
 * - NOAA sunrise & sunset times (24h)
 * - Exact daylight duration (e.g., 10h08m)
 * - Lunar synodic phase (0..1) and illumination percentage (0..100%)
 */
public final class AstroCalculator {

    private static final double ZENITH_OFFICIAL = 90.83333333333333;
    // Known New Moon reference: 2000-01-06 18:14:00 UTC in milliseconds
    private static final long NEW_MOON_EPOCH_MS = 947182440000L;
    private static final double SYNODIC_MONTH_MS = 29.53058867 * 86400000.0;

    private AstroCalculator() {}

    public static final class AstroData {
        public final String sunriseText;
        public final String sunsetText;
        public final String daylightText;
        public final double moonPhase;       // 0 = New, 0.25 = First Quarter, 0.5 = Full, 0.75 = Last Quarter
        public final int moonIllumPercent;   // 0..100

        public AstroData(String sunriseText, String sunsetText, String daylightText,
                         double moonPhase, int moonIllumPercent) {
            this.sunriseText = sunriseText;
            this.sunsetText = sunsetText;
            this.daylightText = daylightText;
            this.moonPhase = moonPhase;
            this.moonIllumPercent = moonIllumPercent;
        }
    }

    public static AstroData calculate(Calendar cal, double lat, double lon) {
        int dayOfYear = cal.get(Calendar.DAY_OF_YEAR);
        double tzOffset = cal.getTimeZone().getOffset(cal.getTimeInMillis()) / 3600000.0;

        double riseH = computeSolarEventHours(dayOfYear, lat, lon, tzOffset, true);
        double setH = computeSolarEventHours(dayOfYear, lat, lon, tzOffset, false);

        String daylightStr = "--h--m";
        if (!Double.isNaN(riseH) && !Double.isNaN(setH)) {
            double diffH = setH - riseH;
            if (diffH < 0) diffH += 24.0;
            int totalMin = (int) Math.round(diffH * 60.0);
            daylightStr = String.format(Locale.US, "%dh%02dm", totalMin / 60, totalMin % 60);
        }

        // Moon phase from synodic cycle
        double cycles = (cal.getTimeInMillis() - NEW_MOON_EPOCH_MS) / SYNODIC_MONTH_MS;
        double phase = cycles - Math.floor(cycles);
        if (phase < 0.0) phase += 1.0;
        int illumPct = (int) Math.round(((1.0 - Math.cos(2.0 * Math.PI * phase)) / 2.0) * 100.0);

        return new AstroData(
                formatHours24(riseH),
                formatHours24(setH),
                daylightStr,
                phase,
                illumPct);
    }

    private static double computeSolarEventHours(
            int dayOfYear, double lat, double lon, double tzOffset, boolean isSunrise) {
        double lngHour = lon / 15.0;
        double t = isSunrise
                ? dayOfYear + ((6.0 - lngHour) / 24.0)
                : dayOfYear + ((18.0 - lngHour) / 24.0);

        double m = (0.9856 * t) - 3.289;
        double l = m + (1.916 * Math.sin(Math.toRadians(m)))
                + (0.020 * Math.sin(Math.toRadians(2.0 * m))) + 282.634;
        l = norm360(l);

        double ra = Math.toDegrees(Math.atan(0.91764 * Math.tan(Math.toRadians(l))));
        ra = norm360(ra);

        double lQuadrant = Math.floor(l / 90.0) * 90.0;
        double raQuadrant = Math.floor(ra / 90.0) * 90.0;
        ra = (ra + (lQuadrant - raQuadrant)) / 15.0;

        double sinDec = 0.39782 * Math.sin(Math.toRadians(l));
        double cosDec = Math.cos(Math.asin(sinDec));

        double cosH = (Math.cos(Math.toRadians(ZENITH_OFFICIAL))
                - (sinDec * Math.sin(Math.toRadians(lat))))
                / (cosDec * Math.cos(Math.toRadians(lat)));

        if (cosH > 1.0 || cosH < -1.0) return Double.NaN;

        double h = isSunrise
                ? 360.0 - Math.toDegrees(Math.acos(cosH))
                : Math.toDegrees(Math.acos(cosH));
        h /= 15.0;

        double localMeanTime = h + ra - (0.06571 * t) - 6.622;
        double localTime = (localMeanTime - lngHour) + tzOffset;
        while (localTime < 0.0) localTime += 24.0;
        while (localTime >= 24.0) localTime -= 24.0;
        return localTime;
    }

    private static double norm360(double deg) {
        double r = deg % 360.0;
        return r < 0.0 ? r + 360.0 : r;
    }

    private static String formatHours24(double hours) {
        if (Double.isNaN(hours)) return "--:--";
        int mins = ((int) Math.round(hours * 60.0) % 1440 + 1440) % 1440;
        return String.format(Locale.US, "%02d:%02d", mins / 60, mins % 60);
    }
}
