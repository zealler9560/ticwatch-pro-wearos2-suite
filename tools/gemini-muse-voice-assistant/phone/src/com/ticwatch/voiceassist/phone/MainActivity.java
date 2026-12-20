package com.ticwatch.voiceassist.phone;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Phone companion UI v1.1 with persistent Chat Log & live status display.
 */
public class MainActivity extends Activity {

    private TextView statusCard;
    private TextView chatLogCard;
    private EditText etGeminiKey;
    private EditText etGeminiModel;
    private EditText etBusUrl;
    private EditText etBusKey;
    private TextView testResult;

    private final Handler handler = new Handler();
    private final Runnable refreshTask = new Runnable() {
        @Override public void run() {
            updateStatus();
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences sp = getSharedPreferences("va_phone_cfg", Context.MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(244, 247, 252));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(44, 40, 44, 64);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("星语助手伴侣 v1.1");
        title.setTextSize(20);
        title.setTextColor(Color.rgb(20, 32, 48));
        title.setPadding(0, 0, 0, 16);
        root.addView(title);

        statusCard = makeCard();
        root.addView(statusCard);

        // Chat History & Log Section (right near the top for easy reading!)
        LinearLayout logHeader = new LinearLayout(this);
        logHeader.setOrientation(LinearLayout.HORIZONTAL);
        logHeader.setGravity(Gravity.CENTER_VERTICAL);
        logHeader.setPadding(4, 28, 4, 8);
        root.addView(logHeader);

        TextView logTitle = new TextView(this);
        logTitle.setText("聊天记录与运行日志（最近50条）");
        logTitle.setTextSize(15);
        logTitle.setTextColor(Color.rgb(20, 32, 48));
        logTitle.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        logHeader.addView(logTitle);

        TextView clearBtn = new TextView(this);
        clearBtn.setText("清空");
        clearBtn.setTextSize(12);
        clearBtn.setTextColor(Color.rgb(210, 48, 60));
        clearBtn.setPadding(20, 8, 20, 8);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ChatLogStore.clear(MainActivity.this);
                updateStatus();
            }
        });
        logHeader.addView(clearBtn);

        chatLogCard = makeCard();
        chatLogCard.setTextIsSelectable(true);
        root.addView(chatLogCard);

        // Configuration Fields
        etGeminiKey = addField(root, "Gemini API Key（必填，用于实时语音问答）",
                sp.getString("gemini_key", ""), true);
        etGeminiModel = addField(root, "Gemini 模型名",
                sp.getString("gemini_model", "gemini-2.5-flash"), false);
        etBusUrl = addField(root, "Agent Bus 地址（选填，例如 https://你的域名）",
                sp.getString("bus_url", ""), false);
        etBusKey = addField(root, "Agent Bus API Key（选填，派单给 Muse 用）",
                sp.getString("bus_key", ""), true);

        addBtn(root, "保存配置并启动后台桥接", Color.rgb(32, 118, 228), new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveConfig();
                requestNeededPermissions();
                startServiceSafe();
                testResult.setText("配置已保存，后台服务运行中。");
                updateStatus();
            }
        });

        addBtn(root, "测试 Gemini 连通性", Color.rgb(22, 152, 82), new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveConfig();
                testResult.setText("正在测试连接 Gemini API…");
                final String key = etGeminiKey.getText().toString().trim();
                final String model = etGeminiModel.getText().toString().trim();
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String[] r = VoiceRelayService.callGemini(
                                key, model, "请只回复：连接正常", null);
                        ChatLogStore.append(MainActivity.this, "Gemini测试", "本机",
                                "连通性测试", r[1], "OK".equals(r[0]));
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                testResult.setText(("OK".equals(r[0]) ? "测试成功：" : "测试失败：") + r[1]);
                                updateStatus();
                            }
                        });
                    }
                }).start();
            }
        });

        testResult = new TextView(this);
        testResult.setTextSize(13);
        testResult.setTextColor(Color.rgb(60, 80, 105));
        testResult.setPadding(8, 20, 8, 8);
        root.addView(testResult);

        setContentView(scroll);

        requestNeededPermissions();
        startServiceSafe();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refreshTask);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshTask);
    }

    private TextView makeCard() {
        TextView tv = new TextView(this);
        tv.setTextSize(13);
        tv.setTextColor(Color.rgb(25, 40, 58));
        tv.setPadding(30, 24, 30, 24);
        GradientDrawable cb = new GradientDrawable();
        cb.setColor(Color.WHITE);
        cb.setCornerRadius(20f);
        cb.setStroke(2, Color.rgb(218, 228, 240));
        tv.setBackground(cb);
        return tv;
    }

    private EditText addField(LinearLayout root, String label, String val, boolean secret) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(13);
        tv.setTextColor(Color.rgb(65, 82, 105));
        tv.setPadding(4, 24, 4, 6);
        root.addView(tv);

        EditText et = new EditText(this);
        et.setText(val);
        et.setSingleLine(true);
        et.setTextSize(14);
        et.setPadding(24, 22, 24, 22);
        if (secret) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(14f);
        bg.setStroke(2, Color.rgb(205, 218, 232));
        et.setBackground(bg);
        root.addView(et);
        return et;
    }

    private void addBtn(LinearLayout root, String label, int bgColor, View.OnClickListener l) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(15);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(24, 28, 24, 28);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 22;
        btn.setLayoutParams(lp);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(20f);
        btn.setBackground(d);
        btn.setOnClickListener(l);
        root.addView(btn);
    }

    private void saveConfig() {
        String model = etGeminiModel.getText().toString().trim();
        if (model.isEmpty()) model = "gemini-2.5-flash";
        getSharedPreferences("va_phone_cfg", Context.MODE_PRIVATE).edit()
                .putString("gemini_key", etGeminiKey.getText().toString().trim())
                .putString("gemini_model", model)
                .putString("bus_url", etBusUrl.getText().toString().trim())
                .putString("bus_key", etBusKey.getText().toString().trim())
                .apply();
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
            requestPermissions(perms.toArray(new String[0]), 201);
        }
    }

    private void startServiceSafe() {
        Intent svc = new Intent(this, VoiceRelayService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
        } catch (Exception ignored) {}
    }

    private void updateStatus() {
        statusCard.setText("服务状态：" + (VoiceRelayService.running ? "运行中" : "未启动")
                + "\n蓝牙通道：" + (VoiceRelayService.btListening ? "已就绪（无WiFi可用）" : "未就绪（请开蓝牙并授权）")
                + "\nWiFi通道：" + (VoiceRelayService.wifiListening ? "已就绪（端口 45679）" : "未启动")
                + "\n最近状态：" + VoiceRelayService.lastLog);
        chatLogCard.setText(ChatLogStore.formatAll(this));
    }
}
