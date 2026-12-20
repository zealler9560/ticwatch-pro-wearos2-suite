package com.bluesteps.watchface;

import java.util.Calendar;
import java.util.GregorianCalendar;

/**
 * Pure-Java offline Chinese Lunar Calendar (1900-2100) with GanZhi year,
 * leap month support, traditional lunar festivals, and 24 solar terms.
 */
final class LunarCalendar {

    // Bit layout per year (1900..2100):
    // bits 0..3   : leap month (1..12, 0 if none)
    // bits 4..15  : 12 normal months (1 = 30 days, 0 = 29 days, bit 15 = month 1)
    // bit 16      : leap month days (1 = 30 days, 0 = 29 days)
    private static final int[] LUNAR_INFO = {
            0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2,
            0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977,
            0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970,
            0x06566, 0x0d4a0, 0x0ea50, 0x06e95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950,
            0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557,
            0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0,
            0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0,
            0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
            0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570,
            0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60, 0x096d5, 0x092e0,
            0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5,
            0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930,
            0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530,
            0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45,
            0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0,
            0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1a6c4, 0x0aae0,
            0x0a2e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4,
            0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0,
            0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160,
            0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252,
            0x0d520
    };

    private static final String[] GAN = {"甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸"};
    private static final String[] ZHI = {"子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥"};
    private static final String[] MONTHS = {
            "正月", "二月", "三月", "四月", "五月", "六月",
            "七月", "八月", "九月", "十月", "冬月", "腊月"
    };
    private static final String[] DAYS = {
            "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
            "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
            "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"
    };

    // 24 Solar terms (C constants for 21st century 2000-2099)
    private static final String[] TERM_NAMES = {
            "小寒", "大寒", "立春", "雨水", "惊蛰", "春分",
            "清明", "谷雨", "立夏", "小满", "芒种", "夏至",
            "小暑", "大暑", "立秋", "处暑", "白露", "秋分",
            "寒露", "霜降", "立冬", "小雪", "大雪", "冬至"
    };
    private static final double[] TERM_C21 = {
            5.4055, 20.12, 3.87, 18.73, 5.63, 20.646,
            4.81, 20.1, 5.52, 21.04, 5.678, 21.37,
            7.108, 22.83, 7.5, 23.13, 7.646, 23.042,
            8.318, 23.438, 7.438, 22.36, 7.18, 21.94
    };

    static final class Result {
        final String ganzhiYear;
        final String monthDay;
        final String special; // festival or solar term, empty if none

        Result(String ganzhiYear, String monthDay, String special) {
            this.ganzhiYear = ganzhiYear;
            this.monthDay = monthDay;
            this.special = special;
        }
    }

    private LunarCalendar() {}

    private static int leapMonth(int y) {
        return LUNAR_INFO[y - 1900] & 0xf;
    }

    private static int leapDays(int y) {
        if (leapMonth(y) != 0) {
            return (LUNAR_INFO[y - 1900] & 0x10000) != 0 ? 30 : 29;
        }
        return 0;
    }

    private static int monthDays(int y, int m) {
        return (LUNAR_INFO[y - 1900] & (0x10000 >> m)) != 0 ? 30 : 29;
    }

    private static int yearDays(int y) {
        int sum = 348;
        int info = LUNAR_INFO[y - 1900];
        for (int i = 0x8000; i > 0x8; i >>= 1) {
            if ((info & i) != 0) sum += 1;
        }
        return sum + leapDays(y);
    }

    static Result fromCalendar(Calendar cal) {
        int gy = cal.get(Calendar.YEAR);
        int gm = cal.get(Calendar.MONTH) + 1;
        int gd = cal.get(Calendar.DAY_OF_MONTH);

        // Days since 1900-01-31 (Lunar 1900-01-01)
        Calendar base = new GregorianCalendar(1900, Calendar.JANUARY, 31);
        Calendar cur = new GregorianCalendar(gy, gm - 1, gd);
        long offset = Math.round((cur.getTimeInMillis() - base.getTimeInMillis()) / 86400000.0);
        if (offset < 0) {
            return new Result("", "", "");
        }

        int iYear = 1900;
        int daysOfYear;
        while (iYear < 2100 && offset > 0) {
            daysOfYear = yearDays(iYear);
            if (offset < daysOfYear) break;
            offset -= daysOfYear;
            iYear++;
        }

        int leap = leapMonth(iYear);
        boolean isLeap = false;
        int iMonth = 1;
        int daysOfMonth = 0;
        while (iMonth <= 12 && offset > 0) {
            if (leap > 0 && iMonth == (leap + 1) && !isLeap) {
                --iMonth;
                isLeap = true;
                daysOfMonth = leapDays(iYear);
            } else {
                daysOfMonth = monthDays(iYear, iMonth);
            }
            if (offset < daysOfMonth) break;
            offset -= daysOfMonth;
            if (isLeap && iMonth == leap) {
                isLeap = false;
            }
            iMonth++;
        }
        int iDay = (int) offset + 1;

        String gz = GAN[(iYear - 4) % 10] + ZHI[(iYear - 4) % 12] + "年";
        String md = (isLeap ? "闰" : "") + MONTHS[(iMonth - 1) % 12] + DAYS[(iDay - 1) % 30];

        String special = "";
        if (!isLeap) {
            if (iMonth == 1 && iDay == 1) special = "春节";
            else if (iMonth == 1 && iDay == 15) special = "元宵";
            else if (iMonth == 5 && iDay == 5) special = "端午";
            else if (iMonth == 7 && iDay == 7) special = "七夕";
            else if (iMonth == 8 && iDay == 15) special = "中秋";
            else if (iMonth == 9 && iDay == 9) special = "重阳";
            else if (iMonth == 12 && iDay == monthDays(iYear, 12)) special = "除夕";
        }
        if (special.isEmpty() && gy >= 2000 && gy <= 2099) {
            int y2 = gy - 2000;
            int idx1 = (gm - 1) * 2;
            int idx2 = idx1 + 1;
            int d1 = (int) (y2 * 0.2422 + TERM_C21[idx1]) - (y2 - 1) / 4;
            int d2 = (int) (y2 * 0.2422 + TERM_C21[idx2]) - (y2 - 1) / 4;
            if (gd == d1) special = TERM_NAMES[idx1];
            else if (gd == d2) special = TERM_NAMES[idx2];
        }
        return new Result(gz, md, special);
    }
}
