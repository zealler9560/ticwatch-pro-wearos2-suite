package com.ticwatch.findphone.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.Vibrator;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Lightweight background foreground service on the phone.
 * Listens simultaneously on Bluetooth RFCOMM SPP and Wi-Fi UDP 45678.
 * Rings at max STREAM_ALARM volume (bypasses silent/vibrate) + vibration.
 */
public class FindPhoneService extends Service {

    static final String ACTION_TEST_RING = "com.ticwatch.findphone.ACTION_TEST_RING";
    static final String ACTION_STOP_RING = "com.ticwatch.findphone.ACTION_STOP_RING";

    private static final UUID SERVICE_UUID =
            UUID.fromString("7e57f10d-1234-4a5b-8c9d-0123456789ab");
    private static final int UDP_PORT = 45678;
    private static final String CHANNEL_ID = "find_phone_bg";
    private static final int NOTIF_ID = 1001;

    static volatile boolean running = false;
    static volatile boolean btListening = false;
    static volatile boolean udpListening = false;
    static volatile boolean ringing = false;
    static volatile String lastEvent = "等待手表呼叫…";

    private volatile boolean stopRequested = false;
    private BluetoothServerSocket btServer;
    private DatagramSocket udpSocket;

    private MediaPlayer mediaPlayer;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private int savedAlarmVolume = -1;

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        startAsForeground("正在后台监听手表查找请求（蓝牙+WiFi）");
        startUdpListener();
        startBluetoothListener();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String act = intent.getAction();
            if (ACTION_TEST_RING.equals(act)) {
                startRinging("本机测试");
            } else if (ACTION_STOP_RING.equals(act)) {
                stopRinging();
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopRequested = true;
        running = false;
        btListening = false;
        udpListening = false;
        stopRinging();
        if (btServer != null) try { btServer.close(); } catch (Exception ignored) {}
        if (udpSocket != null) try { udpSocket.close(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startAsForeground(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "手表查找手机服务", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        int piFlags = Build.VERSION.SDK_INT >= 23
                ? (PendingIntent.FLAG_UPDATE_CURRENT | 0x04000000 /* FLAG_IMMUTABLE */)
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class), piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setContentTitle("查找手机伴侣")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_launcher)
                .setOngoing(true)
                .setContentIntent(openPi);
        startForeground(NOTIF_ID, b.build());
    }

    private void startUdpListener() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    udpSocket = new DatagramSocket(UDP_PORT);
                    udpSocket.setBroadcast(true);
                    udpListening = true;
                    byte[] buf = new byte[256];
                    while (!stopRequested) {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        udpSocket.receive(pkt);
                        String cmd = new String(pkt.getData(), 0, pkt.getLength(),
                                StandardCharsets.UTF_8).trim();
                        String ack = handleCommand(cmd, "WiFi");
                        if (ack != null) {
                            byte[] out = (ack + "\n").getBytes(StandardCharsets.UTF_8);
                            DatagramPacket resp = new DatagramPacket(
                                    out, out.length, pkt.getAddress(), pkt.getPort());
                            udpSocket.send(resp);
                        }
                    }
                } catch (Exception e) {
                    udpListening = false;
                }
            }
        }).start();
    }

    private void startBluetoothListener() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                while (!stopRequested) {
                    try {
                        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                        if (adapter == null || !adapter.isEnabled()) {
                            btListening = false;
                            Thread.sleep(5000);
                            continue;
                        }
                        btServer = adapter.listenUsingInsecureRfcommWithServiceRecord(
                                "TicWatchFindPhone", SERVICE_UUID);
                        btListening = true;
                        while (!stopRequested) {
                            BluetoothSocket sock = btServer.accept();
                            try {
                                BufferedReader br = new BufferedReader(
                                        new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                                String cmd = br.readLine();
                                String ack = handleCommand(cmd != null ? cmd.trim() : "", "蓝牙");
                                if (ack != null) {
                                    OutputStream os = sock.getOutputStream();
                                    os.write((ack + "\n").getBytes(StandardCharsets.UTF_8));
                                    os.flush();
                                }
                            } catch (Exception ignored) {
                            } finally {
                                try { sock.close(); } catch (Exception ignored) {}
                            }
                        }
                    } catch (SecurityException se) {
                        btListening = false;
                        lastEvent = "缺少蓝牙权限，请在主界面授权";
                        try { Thread.sleep(6000); } catch (InterruptedException ignored) {}
                    } catch (Exception e) {
                        btListening = false;
                        try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
                    } finally {
                        if (btServer != null) try { btServer.close(); } catch (Exception ignored) {}
                    }
                }
            }
        }).start();
    }

    private String handleCommand(String cmd, String via) {
        if ("FIND_RING".equals(cmd)) {
            startRinging(via);
            return "ACK_RING";
        } else if ("FIND_STOP".equals(cmd)) {
            stopRinging();
            lastEvent = "手表已停止响铃 (" + via + ")";
            return "ACK_STOP";
        }
        return null;
    }

    private synchronized void startRinging(String via) {
        stopRinging();
        ringing = true;
        lastEvent = "正在响铃！来源: " + via;

        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "findphone:ring");
                wakeLock.acquire(120000L);
            }
        } catch (Exception ignored) {}

        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                savedAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM);
                int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                am.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0);
            }
        } catch (Exception ignored) {}

        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(this, uri);
            mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            mediaPlayer.setLooping(true);
            mediaPlayer.prepare();
            mediaPlayer.start();
        } catch (Exception ignored) {}

        try {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null) {
                vibrator.vibrate(new long[]{0, 600, 400}, 0);
            }
        } catch (Exception ignored) {}

        try {
            Intent ui = new Intent(this, RingAlertActivity.class);
            ui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(ui);
        } catch (Exception ignored) {}
    }

    private synchronized void stopRinging() {
        ringing = false;
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
            vibrator = null;
        }
        if (savedAlarmVolume >= 0) {
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.setStreamVolume(AudioManager.STREAM_ALARM, savedAlarmVolume, 0);
            } catch (Exception ignored) {}
            savedAlarmVolume = -1;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
            wakeLock = null;
        }
    }
}
