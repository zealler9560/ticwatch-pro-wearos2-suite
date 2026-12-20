package com.ticwatch.findphone.phone;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Companion app UI on the Android phone.
 * Requests Android 12+ BLUETOOTH_CONNECT & Android 13+ POST_NOTIFICATIONS,
 * starts FindPhoneService, and lets the user test/stop ringing.
 */
public class MainActivity extends Activity {

    private TextView statusCard;
    private final Handler handler = new Handler();
    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            handler.postDelayed(this, 1200);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(244, 247, 252));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        scroll.addView(root);

        TextView header = new TextView(this);
        header.setText("TicWatch 查找手机伴侣");
        header.setTextSize(22);
        header.setTextColor(Color.rgb(20, 32, 48));
        header.setPadding(0, 0, 0, 12);
        root.addView(header);

        TextView desc = new TextView(this);
        desc.setText("在手表打开「查找手机」点击按钮后，手机会忽略静音模式以最大闹钟音量响铃并震动。\n支持蓝牙直连（无 WiFi 也可用）与局域网 WiFi 双通道。");
        desc.setTextSize(14);
        desc.setTextColor(Color.rgb(80, 96, 118));
        desc.setPadding(0, 0, 0, 32);
        root.addView(desc);

        statusCard = new TextView(this);
        statusCard.setTextSize(15);
        statusCard.setTextColor(Color.rgb(25, 40, 58));
        statusCard.setPadding(36, 32, 36, 32);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.WHITE);
        cardBg.setCornerRadius(24f);
        cardBg.setStroke(2, Color.rgb(218, 228, 240));
        statusCard.setBackground(cardBg);
        root.addView(statusCard);

        addBtn(root, "启动 / 重启后台监听服务", Color.rgb(22, 122, 228), new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestNeededPermissions();
                startServiceSafe(null);
                updateStatus();
            }
        });

        addBtn(root, "本机测试响铃（3秒后可点停止）", Color.rgb(230, 118, 16), new View.OnClickListener() {
            @Override public void onClick(View v) {
                startServiceSafe(FindPhoneService.ACTION_TEST_RING);
            }
        });

        addBtn(root, "停止响铃", Color.rgb(220, 42, 56), new View.OnClickListener() {
            @Override public void onClick(View v) {
                startServiceSafe(FindPhoneService.ACTION_STOP_RING);
            }
        });

        TextView tip = new TextView(this);
        tip.setText("提示：建议在手机系统设置里为本应用关闭「电池优化 / 省电限制」并允许后台运行，以确保随时能被手表唤醒响铃。");
        tip.setTextSize(12);
        tip.setTextColor(Color.rgb(115, 130, 150));
        tip.setPadding(0, 36, 0, 0);
        root.addView(tip);

        setContentView(scroll);

        requestNeededPermissions();
        startServiceSafe(null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refreshTask);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refreshTask);
        super.onPause();
    }

    private void addBtn(LinearLayout root, String label, int bgColor, View.OnClickListener l) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(16);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(24, 30, 24, 30);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 24;
        btn.setLayoutParams(lp);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(24f);
        btn.setBackground(d);
        btn.setOnClickListener(l);
        root.addView(btn);
    }

    private void requestNeededPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
                perms.add("android.permission.BLUETOOTH_CONNECT");
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                perms.add("android.permission.POST_NOTIFICATIONS");
            }
        }
        if (!perms.isEmpty()) {
            requestPermissions(perms.toArray(new String[0]), 101);
        }
    }

    private void startServiceSafe(String action) {
        Intent svc = new Intent(this, FindPhoneService.class);
        if (action != null) svc.setAction(action);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception ignored) {}
    }

    private void updateStatus() {
        String s = "服务状态：" + (FindPhoneService.running ? "运行中" : "未启动")
                + "\n蓝牙通道：" + (FindPhoneService.btListening ? "已就绪（无WiFi可用）" : "未就绪（请开蓝牙并授权）")
                + "\nWiFi通道：" + (FindPhoneService.udpListening ? "已就绪（端口 45678）" : "未启动")
                + "\n当前状态：" + FindPhoneService.lastEvent;
        statusCard.setText(s);
    }
}
