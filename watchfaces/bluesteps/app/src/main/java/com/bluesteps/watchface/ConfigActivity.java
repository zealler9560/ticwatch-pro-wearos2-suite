package com.bluesteps.watchface;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Watch-face settings (long-press face -> gear). Pick a background colour;
 * stored in SharedPreferences and picked up by the face on its next draw.
 * Layout is padded for the round 400x400 screen so nothing sits under the
 * bezel / status area.
 */
public class ConfigActivity extends Activity {

    private TextView[] labels;
    private View[] swatches;
    private TextView[] cityLabels;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int w = getResources().getDisplayMetrics().widthPixels;
        int pad = Math.round(w * 0.14f);          // round-screen safe inset
        int swatch = Math.round(w * 0.17f);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(pad, Math.round(w * 0.10f), pad, Math.round(w * 0.12f));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("背景颜色");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("点选后立即生效");
        hint.setTextColor(Color.GRAY);
        hint.setTextSize(12);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, 4, 0, Math.round(w * 0.04f));
        root.addView(hint);

        labels = new TextView[Bg.COLORS.length];
        swatches = new View[Bg.COLORS.length];

        LinearLayout row = null;
        for (int i = 0; i < Bg.COLORS.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                root.addView(row);
            }
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            int m = Math.round(w * 0.02f);
            cell.setPadding(m, m, m, m);

            View sw = new View(this);
            sw.setLayoutParams(new LinearLayout.LayoutParams(swatch, swatch));
            swatches[i] = sw;
            cell.addView(sw);

            TextView label = new TextView(this);
            label.setText(Bg.NAMES[i]);
            label.setTextSize(13);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, 4, 0, 0);
            labels[i] = label;
            cell.addView(label);

            final int idx = i;
            cell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Bg.setIndex(ConfigActivity.this, idx);
                    refreshSelection();
                }
            });
            row.addView(cell);
        }

        TextView cityTitle = new TextView(this);
        cityTitle.setText("天气城市");
        cityTitle.setTextColor(Color.WHITE);
        cityTitle.setTextSize(18);
        cityTitle.setGravity(Gravity.CENTER);
        cityTitle.setPadding(0, Math.round(w * 0.06f), 0, 4);
        root.addView(cityTitle);

        final TextView cityHint = new TextView(this);
        cityHint.setText("IP定位会被代理带偏，建议手动选");
        cityHint.setTextColor(Color.GRAY);
        cityHint.setTextSize(11);
        cityHint.setGravity(Gravity.CENTER);
        cityHint.setPadding(0, 0, 0, Math.round(w * 0.03f));
        root.addView(cityHint);

        cityLabels = new TextView[Cities.NAMES.length];
        LinearLayout cityRow = null;
        for (int i = 0; i < Cities.NAMES.length; i++) {
            if (i % 3 == 0) {
                cityRow = new LinearLayout(this);
                cityRow.setOrientation(LinearLayout.HORIZONTAL);
                cityRow.setGravity(Gravity.CENTER);
                root.addView(cityRow);
            }
            TextView chip = new TextView(this);
            chip.setText(Cities.NAMES[i]);
            chip.setTextSize(13);
            chip.setGravity(Gravity.CENTER);
            int chipW = Math.round(w * 0.22f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    chipW, LinearLayout.LayoutParams.WRAP_CONTENT);
            int m = Math.round(w * 0.015f);
            lp.setMargins(m, m, m, m);
            chip.setLayoutParams(lp);
            chip.setPadding(0, Math.round(w * 0.025f), 0, Math.round(w * 0.025f));
            cityLabels[i] = chip;
            final int idx = i;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Cities.setIndex(ConfigActivity.this, idx);
                    refreshSelection();
                    cityHint.setText("正在更新位置/天气…");
                    Weather.forceRefresh(ConfigActivity.this, new Runnable() {
                        @Override public void run() {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    boolean ok = Weather.hasData(ConfigActivity.this);
                                    cityHint.setText(ok
                                            ? "已更新，返回表盘查看"
                                            : "更新失败：无定位/网络，保留上次数据");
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
    }

    private void refreshSelection() {
        int selected = Bg.index(this);
        for (int i = 0; i < Bg.COLORS.length; i++) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(Bg.COLORS[i]);
            if (i == selected) {
                d.setStroke(6, Color.rgb(255, 170, 0));
            } else {
                d.setStroke(2, Color.DKGRAY);
            }
            swatches[i].setBackground(d);
            labels[i].setTextColor(i == selected ? Color.rgb(255, 170, 0) : Color.WHITE);
        }
        if (cityLabels != null) {
            int city = Cities.index(this);
            for (int i = 0; i < cityLabels.length; i++) {
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.RECTANGLE);
                d.setCornerRadius(24f);
                d.setColor(i == city ? Color.rgb(255, 170, 0) : Color.rgb(40, 40, 40));
                cityLabels[i].setBackground(d);
                cityLabels[i].setTextColor(i == city ? Color.BLACK : Color.WHITE);
            }
        }
    }
}
