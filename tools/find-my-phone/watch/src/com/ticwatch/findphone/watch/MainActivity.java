package com.ticwatch.findphone.watch;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TicWatch Pro (Wear OS 2) Find My Phone client.
 * Triggers phone alarm over BOTH Bluetooth RFCOMM (works without Wi-Fi)
 * and Wi-Fi LAN UDP broadcast (works when on same Wi-Fi).
 */
public class MainActivity extends Activity {

    private static final UUID SERVICE_UUID =
            UUID.fromString("7e57f10d-1234-4a5b-8c9d-0123456789ab");
    private static final int UDP_PORT = 45678;

    private TextView actionBtn;
    private TextView statusText;
    private TextView subText;
    private volatile boolean isRinging = false;
    private volatile boolean isBusy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int w = getResources().getDisplayMetrics().widthPixels;
        int btnSize = Math.round(w * 0.48f);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.rgb(10, 16, 26));
        int pad = Math.round(w * 0.10f);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("查找手机");
        title.setTextColor(Color.rgb(160, 185, 210));
        title.setTextSize(14);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, Math.round(w * 0.03f));
        root.addView(title);

        actionBtn = new TextView(this);
        actionBtn.setGravity(Gravity.CENTER);
        actionBtn.setTextColor(Color.WHITE);
        actionBtn.setTextSize(20);
        actionBtn.setLayoutParams(new LinearLayout.LayoutParams(btnSize, btnSize));
        actionBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isBusy) return;
                sendCommand(isRinging ? "FIND_STOP" : "FIND_RING");
            }
        });
        root.addView(actionBtn);

        statusText = new TextView(this);
        statusText.setText("点击按钮让手机响铃");
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(13);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, Math.round(w * 0.04f), 0, 2);
        root.addView(statusText);

        subText = new TextView(this);
        subText.setText("蓝牙 + WiFi 双通道");
        subText.setTextColor(Color.rgb(120, 140, 165));
        subText.setTextSize(11);
        subText.setGravity(Gravity.CENTER);
        root.addView(subText);

        setContentView(root);
        updateButtonUi();
    }

    private void updateButtonUi() {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        if (isBusy) {
            d.setColor(Color.rgb(230, 145, 20));
            d.setStroke(5, Color.rgb(255, 210, 110));
            actionBtn.setText("呼叫中…");
        } else if (isRinging) {
            d.setColor(Color.rgb(220, 38, 52));
            d.setStroke(5, Color.rgb(255, 130, 140));
            actionBtn.setText("停止\n响铃");
        } else {
            d.setColor(Color.rgb(20, 122, 228));
            d.setStroke(5, Color.rgb(110, 190, 255));
            actionBtn.setText("响铃\n找手机");
        }
        actionBtn.setBackground(d);
    }

    private void vibrateOnce(long ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(ms);
        } catch (Exception ignored) {}
    }

    private void sendCommand(final String cmd) {
        isBusy = true;
        updateButtonUi();
        statusText.setText("FIND_RING".equals(cmd) ? "正在呼叫手机…" : "正在停止响铃…");
        subText.setText("同时尝试蓝牙与 WiFi");
        vibrateOnce(35);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final AtomicBoolean ok = new AtomicBoolean(false);
                final StringBuilder channel = new StringBuilder();

                // Channel 1: Wi-Fi LAN UDP Broadcast (fast)
                Thread udpThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        if (sendViaUdp(cmd)) {
                            synchronized (channel) {
                                if (channel.length() > 0) channel.append("+");
                                channel.append("WiFi");
                            }
                            ok.set(true);
                        }
                    }
                });

                // Channel 2: Bluetooth RFCOMM SPP (works without Wi-Fi!)
                Thread btThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String devName = sendViaBluetooth(cmd);
                        if (devName != null) {
                            synchronized (channel) {
                                if (channel.length() > 0) channel.append("+");
                                channel.append("蓝牙(").append(devName).append(")");
                            }
                            ok.set(true);
                        }
                    }
                });

                udpThread.start();
                btThread.start();
                try { udpThread.join(2200); } catch (InterruptedException ignored) {}
                try { btThread.join(4500); } catch (InterruptedException ignored) {}

                final boolean success = ok.get();
                final String chInfo = channel.toString();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        isBusy = false;
                        if (success) {
                            isRinging = "FIND_RING".equals(cmd);
                            statusText.setText(isRinging ? "手机正在响铃！" : "已停止手机响铃");
                            subText.setText("通道: " + chInfo);
                            vibrateOnce(80);
                        } else {
                            statusText.setText("未收到手机回应");
                            subText.setText("请确认手机端已开启监听服务");
                            vibrateOnce(200);
                        }
                        updateButtonUi();
                    }
                });
            }
        }).start();
    }

    private boolean sendViaUdp(String cmd) {
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket();
            sock.setBroadcast(true);
            sock.setSoTimeout(1600);
            // Bind to Wi-Fi network if available (Wear OS 2 often routes default via BT proxy)
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                for (Network net : cm.getAllNetworks()) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        try { net.bindSocket(sock); } catch (Exception ignored) {}
                        break;
                    }
                }
            }
            byte[] data = (cmd + "\n").getBytes(StandardCharsets.UTF_8);
            DatagramPacket pkt = new DatagramPacket(data, data.length,
                    InetAddress.getByName("255.255.255.255"), UDP_PORT);
            sock.send(pkt);
            // Send twice for UDP reliability
            sock.send(pkt);

            byte[] buf = new byte[128];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            sock.receive(resp);
            String reply = new String(resp.getData(), 0, resp.getLength(), StandardCharsets.UTF_8).trim();
            return reply.startsWith("ACK_");
        } catch (Exception e) {
            return false;
        } finally {
            if (sock != null) try { sock.close(); } catch (Exception ignored) {}
        }
    }

    private String sendViaBluetooth(String cmd) {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return null;
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) return null;

            for (BluetoothDevice dev : bonded) {
                BluetoothSocket sock = null;
                try {
                    sock = dev.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID);
                    sock.connect();
                    OutputStream os = sock.getOutputStream();
                    os.write((cmd + "\n").getBytes(StandardCharsets.UTF_8));
                    os.flush();

                    BufferedReader br = new BufferedReader(
                            new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                    String reply = br.readLine();
                    if (reply != null && reply.trim().startsWith("ACK_")) {
                        String name = dev.getName();
                        return (name != null && name.length() > 0) ? name : "手机";
                    }
                } catch (Exception ignored) {
                } finally {
                    if (sock != null) try { sock.close(); } catch (Exception ignored) {}
                }
            }
        } catch (SecurityException ignored) {
        }
        return null;
    }
}
