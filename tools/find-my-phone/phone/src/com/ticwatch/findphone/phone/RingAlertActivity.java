package com.ticwatch.findphone.phone;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Full-screen lock-screen alert displayed when the watch rings the phone.
 */
public class RingAlertActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.rgb(185, 24, 36));
        root.setPadding(64, 64, 64, 64);

        TextView title = new TextView(this);
        title.setText("手表正在查找此手机！");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, 24);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("已忽略静音模式最大音量响铃");
        sub.setTextColor(Color.rgb(255, 220, 220));
        sub.setTextSize(15);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, 0, 0, 72);
        root.addView(sub);

        TextView stopBtn = new TextView(this);
        stopBtn.setText("我找到了，停止响铃");
        stopBtn.setTextColor(Color.rgb(185, 24, 36));
        stopBtn.setTextSize(20);
        stopBtn.setGravity(Gravity.CENTER);
        stopBtn.setPadding(64, 36, 64, 36);
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.WHITE);
        d.setCornerRadius(48f);
        stopBtn.setBackground(d);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent stop = new Intent(RingAlertActivity.this, FindPhoneService.class);
                stop.setAction(FindPhoneService.ACTION_STOP_RING);
                startService(stop);
                finish();
            }
        });
        root.addView(stopBtn);

        setContentView(root);
    }
}
