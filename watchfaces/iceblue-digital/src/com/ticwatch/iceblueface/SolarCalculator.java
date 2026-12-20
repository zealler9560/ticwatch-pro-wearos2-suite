package com.ticwatch.iceblueface;

import java.util.Calendar;
import java.util.Locale;

/**
 * Pure offline NOAA astronomical sunrise/sunset calculator.
 * Requires zero network or GMS dependencies.
 */
public final class SolarCalculator {

    private static final double ZENITH_OFFICIAL = 90.83333333333333;

    private SolarCalculator() {}

    public static final class SunTimes {
        public final String sunriseText;
        public final String sunsetText;

        public SunTimes(String sunriseText, String sunsetText) {
            this.sunriseText = sunriseText;
            this.sunsetText = sunsetText;
        }
    }

    public static SunTimes calculate(Calendar cal, double latitude, double longitude) {
        int dayOfYear = cal.get(Calendar.DAY_OF_YEAR);
        double tzOffsetHours = cal.getTimeZone().getOffset(cal.getTimeInMillis()) / 3600000.0;

        double riseHours = computeSolarEventHours(dayOfYear, latitude, longitude, tzOffsetHours, true);
        double setHours = computeSolarEventHours(dayOfYear, latitude, longitude, tzOffsetHours, false);

        return new SunTimes(formatHours24(riseHours), formatHours24(setHours));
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
        l = normalizeDegrees(l);

        double ra = Math.toDegrees(Math.atan(0.91764 * Math.tan(Math.toRadians(l))));
        ra = normalizeDegrees(ra);

        double lQuadrant = Math.floor(l / 90.0) * 90.0;
        double raQuadrant = Math.floor(ra / 90.0) * 90.0;
        ra = (ra + (lQuadrant - raQuadrant)) / 15.0;

        double sinDec = 0.39782 * Math.sin(Math.toRadians(l));
        double cosDec = Math.cos(Math.asin(sinDec));

        double cosH = (Math.cos(Math.toRadians(ZENITH_OFFICIAL))
                - (sinDec * Math.sin(Math.toRadians(lat))))
                / (cosDec * Math.cos(Math.toRadians(lat)));

        if (cosH > 1.0 || cosH < -1.0) {
            return Double.NaN;
        }

        double h = isSunrise
                ? 360.0 - Math.toDegrees(Math.acos(cosH))
                : Math.toDegrees(Math.acos(cosH));
        h /= 15.0;

        double localMeanTime = h + ra - (0.06571 * t) - 6.622;
        double utc = localMeanTime - lngHour;
        double localTime = utc + tzOffset;

        while (localTime < 0.0) localTime += 24.0;
        while (localTime >= 24.0) localTime -= 24.0;
        return localTime;
    }

    private static double normalizeDegrees(double deg) {
        double res = deg % 360.0;
        return res < 0.0 ? res + 360.0 : res;
    }

    private static String formatHours24(double hours) {
        if (Double.isNaN(hours)) {
            return "--:--";
        }
        int totalMinutes = (int) Math.round(hours * 60.0);
        totalMinutes = ((totalMinutes % 1440) + 1440) % 1440;
        int hh = totalMinutes / 60;
        int mm = totalMinutes % 60;
        return String.format(Locale.US, "%02d:%02d", hh, mm);
    }
}
