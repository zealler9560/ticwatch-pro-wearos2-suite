package com.bluesteps.watchface;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Watch-face settings (long-press face -> gear).
 * Supports right-arc instrument mode, custom step goal, countdown timer controls,
 * 24h/12h format, ambient burn-in stroke toggle, 8 background themes, and city/weather refresh.
 */
public class ConfigActivity extends Activity {

    private TextView[] arcChips;
    private TextView[] cdMinChips;
    private TextView cdStatusText;
    private TextView cdStartBtn;
    private TextView cdPauseBtn;
    private TextView[] goalChips;
    private TextView fmt24Chip;
    private TextView burnInChip;
    private TextView[] burnTimeoutChips;
    private TextView[] bgLabels;
    private View[] bgSwatches;
    private TextView[] cityLabels;
    private TextView weatherMetaText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int w = getResources().getDisplayMetrics().widthPixels;
        int pad = Math.round(w * 0.13f);
        int swatch = Math.round(w * 0.16f);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(pad, Math.round(w * 0.10f), pad, Math.round(w * 0.14f));
        scroll.addView(root);

        // ---- 1. Right Arc Mode ----
        addSectionTitle(root, "右侧弧形仪表", w, false);
        addSectionHint(root, "左弧固定电量，右弧可自由切换", w);

        arcChips = new TextView[Prefs.ARC_MODE_NAMES.length];
        LinearLayout arcRow = null;
        for (int i = 0; i < Prefs.ARC_MODE_NAMES.length; i++) {
            if (i % 2 == 0) {
                arcRow = makeRow(root);
            }
            TextView chip = makeChip(Prefs.ARC_MODE_NAMES[i], Math.round(w * 0.34f), w);
            arcChips[i] = chip;
            final int mode = i;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Prefs.setRightArcMode(ConfigActivity.this, mode);
                    refreshSelection();
                }
            });
            arcRow.addView(chip);
        }

        // ---- 2. Countdown Timer Controls ----
        addSectionTitle(root, "倒计时设置", w, true);
        cdStatusText = addSectionHint(root, "", w);

        LinearLayout cdCtrlRow = makeRow(root);
        cdStartBtn = makeChip("▶ 开始/重置", Math.round(w * 0.34f), w);
        cdStartBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setRightArcMode(ConfigActivity.this, Prefs.ARC_COUNTDOWN);
                Prefs.startCountdown(ConfigActivity.this);
                refreshSelection();
            }
        });
        cdCtrlRow.addView(cdStartBtn);

        cdPauseBtn = makeChip("⏸ 暂停/继续", Math.round(w * 0.34f), w);
        cdPauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setRightArcMode(ConfigActivity.this, Prefs.ARC_COUNTDOWN);
                Prefs.togglePauseCountdown(ConfigActivity.this);
                refreshSelection();
            }
        });
        cdCtrlRow.addView(cdPauseBtn);

        cdMinChips = new TextView[Prefs.COUNTDOWN_MIN_OPTIONS.length];
        LinearLayout cdRow = null;
        for (int i = 0; i < Prefs.COUNTDOWN_MIN_OPTIONS.length; i++) {
            if (i % 3 == 0) {
                cdRow = makeRow(root);
            }
            final int mins = Prefs.COUNTDOWN_MIN_OPTIONS[i];
            TextView chip = makeChip(mins + "分", Math.round(w * 0.22f), w);
            cdMinChips[i] = chip;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Prefs.setCountdownMinutes(ConfigActivity.this, mins);
                    Prefs.setRightArcMode(ConfigActivity.this, Prefs.ARC_COUNTDOWN);
                    Prefs.startCountdown(ConfigActivity.this);
                    refreshSelection();
                }
            });
            cdRow.addView(chip);
        }

        // ---- 3. Custom Step Goal ----
        addSectionTitle(root, "每日步数目标", w, true);
        goalChips = new TextView[Prefs.STEP_GOAL_OPTIONS.length];
        LinearLayout goalRow = null;
        for (int i = 0; i < Prefs.STEP_GOAL_OPTIONS.length; i++) {
            if (i % 4 == 0) {
                goalRow = makeRow(root);
            }
            final int goal = Prefs.STEP_GOAL_OPTIONS[i];
            TextView chip = makeChip((goal >= 10000 && goal % 10000 == 0) ? ((goal / 10000) + "万") : ((goal / 1000) + "千"), Math.round(w * 0.165f), w);
            goalChips[i] = chip;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Prefs.setStepGoal(ConfigActivity.this, goal);
                    refreshSelection();
                }
            });
            goalRow.addView(chip);
        }

        // ---- 4. Display Toggles ----
        addSectionTitle(root, "显示选项", w, true);
        LinearLayout togRow = makeRow(root);
        fmt24Chip = makeChip("", Math.round(w * 0.34f), w);
        fmt24Chip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setUse24Hour(ConfigActivity.this, !Prefs.use24Hour(ConfigActivity.this));
                refreshSelection();
            }
        });
        togRow.addView(fmt24Chip);

        burnInChip = makeChip("", Math.round(w * 0.34f), w);
        burnInChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setBurnInStroke(ConfigActivity.this, !Prefs.burnInStroke(ConfigActivity.this));
                refreshSelection();
            }
        });
        togRow.addView(burnInChip);

        addSectionTitle(root, "防烧屏超时", w, true);
        addSectionHint(root, "亮屏超时自动降亮护屏 / 息屏定时像素位移", w);
        burnTimeoutChips = new TextView[Prefs.BURN_IN_TIMEOUT_OPTIONS.length];
        LinearLayout btRow = null;
        for (int i = 0; i < Prefs.BURN_IN_TIMEOUT_OPTIONS.length; i++) {
            if (i % 4 == 0) {
                btRow = makeRow(root);
            }
            final int mins = Prefs.BURN_IN_TIMEOUT_OPTIONS[i];
            TextView chip = makeChip(mins == 0 ? "关闭" : (mins + "分"), Math.round(w * 0.165f), w);
            burnTimeoutChips[i] = chip;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Prefs.setBurnInTimeoutMinutes(ConfigActivity.this, mins);
                    refreshSelection();
                }
            });
            btRow.addView(chip);
        }

        // ---- 5. Background Colours (original 8 Bg.COLORS) ----
        addSectionTitle(root, "背景颜色", w, true);
        addSectionHint(root, "点选后立即生效", w);

        bgLabels = new TextView[Bg.COLORS.length];
        bgSwatches = new View[Bg.COLORS.length];
        LinearLayout row = null;
        for (int i = 0; i < Bg.COLORS.length; i++) {
            if (i % 3 == 0) {
                row = makeRow(root);
            }
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            int m = Math.round(w * 0.02f);
            cell.setPadding(m, m, m, m);

            View sw = new View(this);
            sw.setLayoutParams(new LinearLayout.LayoutParams(swatch, swatch));
            bgSwatches[i] = sw;
            cell.addView(sw);

            TextView label = new TextView(this);
            label.setText(Bg.NAMES[i]);
            label.setTextSize(12);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, 4, 0, 0);
            bgLabels[i] = label;
            cell.addView(label);

            final int idx = i;
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Bg.setIndex(ConfigActivity.this, idx);
                    refreshSelection();
                }
            });
            row.addView(cell);
        }

        // ---- 6. Weather City & Last Update ----
        addSectionTitle(root, "天气城市", w, true);
        weatherMetaText = addSectionHint(root, "", w);

        cityLabels = new TextView[Cities.NAMES.length];
        LinearLayout cityRow = null;
        for (int i = 0; i < Cities.NAMES.length; i++) {
            if (i % 3 == 0) {
                cityRow = makeRow(root);
            }
            TextView chip = makeChip(Cities.NAMES[i], Math.round(w * 0.22f), w);
            cityLabels[i] = chip;
            final int idx = i;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Cities.setIndex(ConfigActivity.this, idx);
                    refreshSelection();
                    weatherMetaText.setText("正在更新位置/天气…");
                    Weather.forceRefresh(ConfigActivity.this, new Runnable() {
                        @Override public void run() {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    updateWeatherMeta(true);
                                }
                            });
                        }
                    });
                }
            });
            cityRow.addView(chip);
        }

        setContentView(scroll);
        refreshSelection();
        updateWeatherMeta(false);
    }

    private void addSectionTitle(LinearLayout root, String text, int w, boolean topMargin) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(16);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, topMargin ? Math.round(w * 0.055f) : 0, 0, 4);
        root.addView(tv);
    }

    private TextView addSectionHint(LinearLayout root, String text, int w) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.rgb(160, 170, 180));
        tv.setTextSize(11);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, 0, 0, Math.round(w * 0.025f));
        root.addView(tv);
        return tv;
    }

    private LinearLayout makeRow(LinearLayout root) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER);
        root.addView(r);
        return r;
    }

    private TextView makeChip(String text, int chipW, int w) {
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(12);
        chip.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                chipW, LinearLayout.LayoutParams.WRAP_CONTENT);
        int m = Math.round(w * 0.012f);
        lp.setMargins(m, m, m, m);
        chip.setLayoutParams(lp);
        chip.setPadding(0, Math.round(w * 0.022f), 0, Math.round(w * 0.022f));
        return chip;
    }

    private void styleChip(TextView chip, boolean active, int activeBg) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(22f);
        d.setColor(active ? activeBg : Color.rgb(42, 46, 54));
        chip.setBackground(d);
        chip.setTextColor(active ? Color.BLACK : Color.WHITE);
    }

    private void updateWeatherMeta(boolean justAttempted) {
        SharedPreferences wp = Weather.prefs(this);
        long fetchedAt = wp.getLong("fetched_at", 0L);
        String place = wp.getString("place", "");
        if (fetchedAt > 0L) {
            String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(fetchedAt));
            weatherMetaText.setText((place.length() > 0 ? place + " · " : "") + "更新 " + ts);
        } else if (justAttempted) {
            weatherMetaText.setText("更新失败：请检查网络/定位");
        } else {
            weatherMetaText.setText("尚未获取天气，点选城市立即刷新");
        }
    }

    private void refreshSelection() {
        int curMode = Prefs.rightArcMode(this);
        for (int i = 0; i < arcChips.length; i++) {
            styleChip(arcChips[i], i == curMode, Color.rgb(88, 178, 255));
        }

        // Countdown status & chips
        long now = System.currentTimeMillis();
        long rem = Prefs.countdownRemainingMs(this, now);
        int cdMins = Prefs.countdownMinutes(this);
        if (Prefs.isCountdownRunning(this, now)) {
            long totalSec = (rem + 999) / 1000;
            cdStatusText.setText(String.format(Locale.US, "运行中 · 剩余 %02d:%02d",
                    totalSec / 60, totalSec % 60));
            cdPauseBtn.setText("⏸ 暂停");
        } else if (Prefs.isCountdownPaused(this)) {
            long totalSec = (rem + 999) / 1000;
            cdStatusText.setText(String.format(Locale.US, "已暂停 · 剩余 %02d:%02d",
                    totalSec / 60, totalSec % 60));
            cdPauseBtn.setText("▶ 继续");
        } else if (rem == 0L) {
            cdStatusText.setText("倒计时已结束 · 点开始重新计时");
            cdPauseBtn.setText("▶ 重新开始");
        } else {
            cdStatusText.setText("已设 " + cdMins + " 分钟 · 点下方时长即刻开始");
            cdPauseBtn.setText("▶ 开始");
        }
        styleChip(cdStartBtn, true, Color.rgb(255, 170, 0));
        styleChip(cdPauseBtn, false, Color.rgb(88, 178, 255));

        for (int i = 0; i < cdMinChips.length; i++) {
            styleChip(cdMinChips[i], Prefs.COUNTDOWN_MIN_OPTIONS[i] == cdMins, Color.rgb(255, 170, 0));
        }

        int curGoal = Prefs.stepGoal(this);
        for (int i = 0; i < goalChips.length; i++) {
            styleChip(goalChips[i], Prefs.STEP_GOAL_OPTIONS[i] == curGoal, Color.rgb(66, 214, 124));
        }

        boolean use24 = Prefs.use24Hour(this);
        fmt24Chip.setText(use24 ? "时间: 24小时制" : "时间: 12小时制");
        styleChip(fmt24Chip, use24, Color.rgb(88, 178, 255));

        boolean burnSafe = Prefs.burnInStroke(this);
        burnInChip.setText(burnSafe ? "防烧屏描边: 开" : "防烧屏描边: 关");
        styleChip(burnInChip, burnSafe, Color.rgb(66, 214, 124));

        int curBt = Prefs.burnInTimeoutMinutes(this);
        for (int i = 0; i < burnTimeoutChips.length; i++) {
            styleChip(burnTimeoutChips[i], Prefs.BURN_IN_TIMEOUT_OPTIONS[i] == curBt, Color.rgb(255, 170, 0));
        }

        int selectedBg = Bg.index(this);
        for (int i = 0; i < Bg.COLORS.length; i++) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(Bg.COLORS[i]);
            d.setStroke(i == selectedBg ? 6 : 2,
                    i == selectedBg ? Color.rgb(255, 170, 0) : Color.DKGRAY);
            bgSwatches[i].setBackground(d);
            bgLabels[i].setTextColor(i == selectedBg ? Color.rgb(255, 170, 0) : Color.WHITE);
        }

        int city = Cities.index(this);
        for (int i = 0; i < cityLabels.length; i++) {
            styleChip(cityLabels[i], i == city, Color.rgb(255, 170, 0));
        }
    }
}
