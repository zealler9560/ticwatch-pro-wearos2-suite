package com.ticwatch.voiceassist.phone;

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
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Phone-side relay service v1.1:
 * Returns [status, transcript, answer] to watch and persists every Q&A to ChatLogStore.
 */
public class VoiceRelayService extends Service {

    private static final UUID VOICE_UUID =
            UUID.fromString("7e57a101-1234-4a5b-8c9d-0123456789ab");
    private static final int PORT = 45679;
    private static final String CH_BG = "va_bg";

    static volatile boolean running = false;
    static volatile boolean btListening = false;
    static volatile boolean wifiListening = false;
    static volatile String lastLog = "等待手表语音请求…";

    private volatile boolean stopRequested = false;
    private BluetoothServerSocket btServer;
    private ServerSocket tcpServer;
    private DatagramSocket udpSocket;

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        startAsForeground();
        startUdpDiscovery();
        startTcpServer();
        startBluetoothServer();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopRequested = true;
        running = false;
        btListening = false;
        wifiListening = false;
        if (btServer != null) try { btServer.close(); } catch (Exception ignored) {}
        if (tcpServer != null) try { tcpServer.close(); } catch (Exception ignored) {}
        if (udpSocket != null) try { udpSocket.close(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startAsForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CH_BG, "星语助手后台桥接", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        int piFlags = Build.VERSION.SDK_INT >= 23
                ? (PendingIntent.FLAG_UPDATE_CURRENT | 0x04000000)
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class), piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_BG)
                : new Notification.Builder(this);
        b.setContentTitle("星语助手伴侣")
                .setContentText("正在监听手表语音（蓝牙+WiFi）")
                .setSmallIcon(R.drawable.ic_launcher)
                .setOngoing(true)
                .setContentIntent(pi);
        startForeground(2001, b.build());
    }

    private void startUdpDiscovery() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    udpSocket = new DatagramSocket(PORT);
                    udpSocket.setBroadcast(true);
                    byte[] buf = new byte[64];
                    while (!stopRequested) {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        udpSocket.receive(pkt);
                        String msg = new String(pkt.getData(), 0, pkt.getLength(),
                                StandardCharsets.UTF_8).trim();
                        if ("VOICE_PING".equals(msg)) {
                            byte[] pong = "VOICE_PONG".getBytes(StandardCharsets.UTF_8);
                            udpSocket.send(new DatagramPacket(
                                    pong, pong.length, pkt.getAddress(), pkt.getPort()));
                        }
                    }
                } catch (Exception ignored) {}
            }
        }).start();
    }

    private void startTcpServer() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    tcpServer = new ServerSocket(PORT);
                    wifiListening = true;
                    while (!stopRequested) {
                        final Socket s = tcpServer.accept();
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    handleStream(s.getInputStream(), s.getOutputStream(), "WiFi");
                                } catch (Exception ignored) {
                                } finally {
                                    try { s.close(); } catch (Exception ignored) {}
                                }
                            }
                        }).start();
                    }
                } catch (Exception e) {
                    wifiListening = false;
                }
            }
        }).start();
    }

    private void startBluetoothServer() {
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
                                "TicWatchVoiceAssist", VOICE_UUID);
                        btListening = true;
                        while (!stopRequested) {
                            final BluetoothSocket sock = btServer.accept();
                            new Thread(new Runnable() {
                                @Override public void run() {
                                    try {
                                        handleStream(sock.getInputStream(), sock.getOutputStream(), "蓝牙");
                                    } catch (Exception ignored) {
                                    } finally {
                                        try { sock.close(); } catch (Exception ignored) {}
                                    }
                                }
                            }).start();
                        }
                    } catch (SecurityException se) {
                        btListening = false;
                        lastLog = "缺少蓝牙权限，请在主界面点击授权";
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

    private void handleStream(InputStream is, OutputStream os, String via) throws Exception {
        DataInputStream dis = new DataInputStream(is);
        DataOutputStream dos = new DataOutputStream(os);

        String mode = dis.readUTF();
        int len = dis.readInt();
        if (len <= 0 || len > 4 * 1024 * 1024) {
            dos.writeUTF("ERR");
            dos.writeUTF("");
            dos.writeUTF("音频大小异常");
            dos.flush();
            return;
        }
        byte[] wav = new byte[len];
        dis.readFully(wav);

        lastLog = "收到手表语音 (" + via + ", " + (len / 1024) + "KB, " + mode + ")";

        // Returns [status, transcript, answer]
        String[] result = "MUSE".equals(mode)
                ? handleMuseDispatch(wav)
                : handleGeminiAudio(wav);

        ChatLogStore.append(this,
                "MUSE".equals(mode) ? "Muse" : "Gemini",
                via, result[1], result[2], "OK".equals(result[0]));

        dos.writeUTF(result[0]);
        dos.writeUTF(result[1]);
        dos.writeUTF(result[2]);
        dos.flush();
        lastLog = ("MUSE".equals(mode) ? "Muse" : "Gemini") + " (" + via + ") 已完成";
    }

    private SharedPreferences cfg() {
        return getSharedPreferences("va_phone_cfg", Context.MODE_PRIVATE);
    }

    private String[] handleGeminiAudio(byte[] wav) {
        String apiKey = cfg().getString("gemini_key", "").trim();
        String model = cfg().getString("gemini_model", "gemini-2.5-flash").trim();
        if (apiKey.isEmpty()) {
            return new String[]{"ERR", "", "请先在手机「星语助手伴侣」里填入 Gemini API Key"};
        }
        String prompt = "你是用户的智能手表语音助手。请先准确转写用户语音内容，再用简洁口语化的中文回答"
                + "（控制在60-120字以内，不要用Markdown符号）。\n"
                + "请严格按以下两行格式输出：\n"
                + "[问] 用户刚才说的原话\n"
                + "[答] 你的回答";
        String[] raw = callGemini(apiKey, model, prompt, wav);
        if (!"OK".equals(raw[0])) {
            return new String[]{"ERR", "", raw[1]};
        }
        String text = raw[1];
        String q = "";
        String a = text;
        int qIdx = text.indexOf("[问]");
        int aIdx = text.indexOf("[答]");
        if (qIdx >= 0 && aIdx > qIdx) {
            q = text.substring(qIdx + 3, aIdx).trim();
            a = text.substring(aIdx + 3).trim();
        } else if (aIdx >= 0) {
            a = text.substring(aIdx + 3).trim();
        }
        return new String[]{"OK", q, a};
    }

    private String[] handleMuseDispatch(byte[] wav) {
        String apiKey = cfg().getString("gemini_key", "").trim();
        String model = cfg().getString("gemini_model", "gemini-2.5-flash").trim();
        String busUrl = cfg().getString("bus_url", "").trim();
        String busKey = cfg().getString("bus_key", "").trim();
        if (busUrl.isEmpty() || busKey.isEmpty()) {
            return new String[]{"ERR", "", "请先在手机伴侣中填入 Agent Bus 地址和 API Key"};
        }
        if (apiKey.isEmpty()) {
            return new String[]{"ERR", "", "语音转文字需要填入 Gemini API Key"};
        }
        String[] stt = callGemini(apiKey, model,
                "请准确把这段语音转写成纯文本，只输出转写结果本身，不要加任何前缀或解释。", wav);
        if (!"OK".equals(stt[0])) {
            return new String[]{"ERR", "", stt[1]};
        }
        String transcript = stt[1].trim();
        String err = postToAgentBus(busUrl, busKey, transcript);
        if (err != null) {
            return new String[]{"ERR", transcript, "转写成功但发给 Muse 失败: " + err};
        }
        return new String[]{"OK", transcript, "已派发给 Muse，稍候在 Muse 端查看回复。"};
    }

    static String[] callGemini(String apiKey, String model, String promptText, byte[] wavOrNull) {
        HttpURLConnection conn = null;
        try {
            String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/"
                    + model + ":generateContent?key=" + apiKey;
            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(28000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

            JSONArray parts = new JSONArray();
            parts.put(new JSONObject().put("text", promptText));
            if (wavOrNull != null && wavOrNull.length > 0) {
                String b64 = Base64.encodeToString(wavOrNull, Base64.NO_WRAP);
                parts.put(new JSONObject().put("inlineData",
                        new JSONObject().put("mimeType", "audio/wav").put("data", b64)));
            }
            JSONObject body = new JSONObject().put("contents",
                    new JSONArray().put(new JSONObject().put("parts", parts)));

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            InputStream respStream = (code >= 200 && code < 300)
                    ? conn.getInputStream() : conn.getErrorStream();
            String respText = readAll(respStream);
            if (code < 200 || code >= 300) {
                return new String[]{"ERR", "Gemini HTTP " + code + ": " + trimErr(respText)};
            }
            JSONObject root = new JSONObject(respText);
            JSONArray cands = root.optJSONArray("candidates");
            if (cands != null && cands.length() > 0) {
                JSONObject content = cands.getJSONObject(0).optJSONObject("content");
                if (content != null) {
                    JSONArray rParts = content.optJSONArray("parts");
                    if (rParts != null && rParts.length() > 0) {
                        String txt = rParts.getJSONObject(0).optString("text", "").trim();
                        if (!txt.isEmpty()) return new String[]{"OK", txt};
                    }
                }
            }
            return new String[]{"ERR", "Gemini 返回内容为空"};
        } catch (Exception e) {
            return new String[]{"ERR", "网络请求失败: " + e.getMessage()};
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String postToAgentBus(String baseUrl, String apiKey, String text) {
        HttpURLConnection conn = null;
        try {
            String url = baseUrl.endsWith("/") ? (baseUrl + "api/messages") : (baseUrl + "/api/messages");
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);

            JSONObject body = new JSONObject()
                    .put("from", "gemini")
                    .put("to", "muse")
                    .put("subject", "手表语音指令")
                    .put("body", text);

            OutputStream os = conn.getOutputStream();
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) return null;
            return "HTTP " + code;
        } catch (Exception e) {
            return e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String trimErr(String s) {
        if (s == null) return "";
        return s.length() > 140 ? s.substring(0, 140) : s;
    }
}
