package com.ticwatch.telemetryprov2;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Native Wear OS 2 On-Watch Settings Activity for Telemetry Pro V2.
 * Shows exact weather last-update timestamp, 7-day offline forecast cache status,
 * location selector, 6 color themes, 24/12H toggle, and burn-in protection toggle.
 */
public class ConfigActivity extends Activity {

    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private TextView mLocationValue;
    private TextView mLastUpdateTimeText;
    private TextView mStatusText;
    private TextView mThemeValue;
    private View mThemeDot;
    private TextView mTimeFormatValue;
    private TextView mBurnInValue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(36, 48, 36, 68);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Telemetry Pro V2 设置");
        title.setTextColor(Color.rgb(56, 189, 248));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, 14);
        root.addView(title);

        // 1. Location Mode / City Picker
        mLocationValue = addSettingRow(root, "位置设置", "", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLocationDialog();
            }
        });

        // 2. Refresh Location & Weather + Dedicated Last Update Timestamp
        LinearLayout refreshCard = createCard();
        TextView refreshTitle = new TextView(this);
        refreshTitle.setText("立即刷新定位/天气");
        refreshTitle.setTextColor(Color.WHITE);
        refreshTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        refreshCard.addView(refreshTitle);

        mLastUpdateTimeText = new TextView(this);
        mLastUpdateTimeText.setTextColor(Color.rgb(56, 189, 248));
        mLastUpdateTimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mLastUpdateTimeText.setPadding(0, 4, 0, 0);
        refreshCard.addView(mLastUpdateTimeText);

        mStatusText = new TextView(this);
        mStatusText.setTextColor(Color.rgb(160, 174, 192));
        mStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        mStatusText.setPadding(0, 2, 0, 0);
        refreshCard.addView(mStatusText);

        refreshCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshNow();
            }
        });
        root.addView(refreshCard);

        // 3. Color Theme Picker (6 themes)
        LinearLayout themeCard = createCard();
        LinearLayout themeHeader = new LinearLayout(this);
        themeHeader.setOrientation(LinearLayout.HORIZONTAL);
        themeHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView themeLabel = new TextView(this);
        themeLabel.setText("配色主题");
        themeLabel.setTextColor(Color.WHITE);
        themeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        themeHeader.addView(themeLabel);

        mThemeDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(18, 18);
        dotLp.leftMargin = 12;
        mThemeDot.setLayoutParams(dotLp);
        themeHeader.addView(mThemeDot);

        themeCard.addView(themeHeader);

        mThemeValue = new TextView(this);
        mThemeValue.setTextColor(Color.rgb(160, 174, 192));
        mThemeValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mThemeValue.setPadding(0, 4, 0, 0);
        themeCard.addView(mThemeValue);

        themeCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showThemeDialog();
            }
        });
        root.addView(themeCard);

        // 4. 24H / 12H Toggle
        mTimeFormatValue = addSettingRow(root, "时间制式", "", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean next = !WatchFacePrefs.is24Hour(ConfigActivity.this);
                WatchFacePrefs.set24Hour(ConfigActivity.this, next);
                refreshUi();
            }
        });

        // 5. Burn-in Protection Toggle
        mBurnInValue = addSettingRow(root, "息屏防烧屏保护", "", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean next = !WatchFacePrefs.isBurnInProtection(ConfigActivity.this);
                WatchFacePrefs.setBurnInProtection(ConfigActivity.this, next);
                refreshUi();
            }
        });

        // Done button
        TextView doneBtn = new TextView(this);
        doneBtn.setText("完成并返回表盘");
        doneBtn.setTextColor(Color.BLACK);
        doneBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setPadding(24, 14, 24, 14);
        GradientDrawable doneBg = new GradientDrawable();
        doneBg.setColor(Color.rgb(56, 189, 248));
        doneBg.setCornerRadius(24f);
        doneBtn.setBackground(doneBg);
        LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        doneLp.topMargin = 14;
        doneBtn.setLayoutParams(doneLp);
        doneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(doneBtn);

        setContentView(scroll);
        refreshUi();
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(18, 14, 18, 14);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(24, 30, 38));
        bg.setCornerRadius(16f);
        bg.setStroke(1, Color.rgb(48, 58, 72));
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = 10;
        card.setLayoutParams(lp);
        return card;
    }

    private TextView addSettingRow(LinearLayout parent, String label, String sub, View.OnClickListener listener) {
        LinearLayout card = createCard();

        TextView tvTitle = new TextView(this);
        tvTitle.setText(label);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        card.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(sub);
        tvSub.setTextColor(Color.rgb(160, 174, 192));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvSub.setPadding(0, 4, 0, 0);
        card.addView(tvSub);

        card.setOnClickListener(listener);
        parent.addView(card);
        return tvSub;
    }

    private void refreshUi() {
        if (WatchFacePrefs.isManualLocation(this)) {
            WatchFacePrefs.CityPreset c = WatchFacePrefs.getManualCity(this);
            mLocationValue.setText("手动城市: " + c.name);
        } else {
            mLocationValue.setText("自动定位 (GPS + WiFi)");
        }

        mLastUpdateTimeText.setText(WeatherAndLocationFetcher.getFormattedLastUpdate(this));
        mStatusText.setText(WatchFacePrefs.getLastStatus(this));

        WatchFacePrefs.ThemePalette theme = WatchFacePrefs.getTheme(this);
        mThemeValue.setText(theme.name + " (点击切换)");
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(theme.primary);
        mThemeDot.setBackground(dot);

        mTimeFormatValue.setText(WatchFacePrefs.is24Hour(this) ? "当前: 24小时制" : "当前: 12小时制 (AM/PM)");
        mBurnInValue.setText(WatchFacePrefs.isBurnInProtection(this)
                ? "已开启 (息屏空心描边 + 防烧屏微移)"
                : "已关闭 (息屏实心亮显)");
    }

    private void showLocationDialog() {
        int count = WatchFacePrefs.CITIES.length + 1;
        String[] items = new String[count];
        items[0] = "自动定位 (GPS + WiFi)";
        for (int i = 0; i < WatchFacePrefs.CITIES.length; i++) {
            items[i + 1] = "手动: " + WatchFacePrefs.CITIES[i].name;
        }
        int checked = WatchFacePrefs.isManualLocation(this) ? (WatchFacePrefs.getCityIndex(this) + 1) : 0;

        new AlertDialog.Builder(this)
                .setTitle("选择位置")
                .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            WatchFacePrefs.setManualLocation(ConfigActivity.this, false);
                        } else {
                            WatchFacePrefs.setCityIndex(ConfigActivity.this, which - 1);
                        }
                        dialog.dismiss();
                        refreshUi();
                        refreshNow();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showThemeDialog() {
        String[] names = new String[WatchFacePrefs.THEMES.length];
        for (int i = 0; i < WatchFacePrefs.THEMES.length; i++) {
            names[i] = WatchFacePrefs.THEMES[i].name;
        }
        int checked = WatchFacePrefs.getThemeIndex(this);

        new AlertDialog.Builder(this)
                .setTitle("选择配色主题")
                .setSingleChoiceItems(names, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        WatchFacePrefs.setThemeIndex(ConfigActivity.this, which);
                        dialog.dismiss();
                        refreshUi();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshNow() {
        mStatusText.setText("正在联网获取定位与7天天气...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                WeatherAndLocationFetcher.WeatherData cached =
                        WeatherAndLocationFetcher.loadCached(ConfigActivity.this);
                WeatherAndLocationFetcher.fetchNow(ConfigActivity.this, cached);
                mHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshUi();
                    }
                });
            }
        }, "ConfigRefreshThread").start();
    }
}
