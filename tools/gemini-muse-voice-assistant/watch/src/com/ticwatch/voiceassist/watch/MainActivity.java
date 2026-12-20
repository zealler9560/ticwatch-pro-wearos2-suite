package com.ticwatch.voiceassist.watch;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Native Wear OS 2 Voice Assistant v1.1 (Gemini real-time + Muse async dispatch).
 * Displays both the recognized transcript ("我：...") and the assistant's reply ("答：...").
 */
public class MainActivity extends Activity {

    private static final UUID VOICE_UUID =
            UUID.fromString("7e57a101-1234-4a5b-8c9d-0123456789ab");
    private static final int PORT = 45679;
    private static final int SAMPLE_RATE = 16000;
    private static final int MAX_RECORD_MS = 20000;

    private TextView tabGemini;
    private TextView tabMuse;
    private TextView micBtn;
    private TextView statusText;
    private TextView transcriptText;
    private TextView replyText;
    private TextView speakBtn;
    private ScrollView replyScroll;

    private String mode = "GEMINI";
    private volatile boolean recording = false;
    private volatile boolean busy = false;
    private long recordStartMs = 0L;
    private String lastReply = "";

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private final Handler handler = new Handler();

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (!recording) return;
            long elapsed = System.currentTimeMillis() - recordStartMs;
            if (elapsed >= MAX_RECORD_MS) {
                stopRecordingAndSend();
                return;
            }
            statusText.setText(String.format(Locale.US, "录音中 %.1f 秒（点击发送）", elapsed / 1000f));
            handler.postDelayed(this, 200);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences sp = getSharedPreferences("va_cfg", Context.MODE_PRIVATE);
        mode = sp.getString("mode", "GEMINI");

        int w = getResources().getDisplayMetrics().widthPixels;
        int pad = Math.round(w * 0.11f);
        int btnSize = Math.round(w * 0.42f);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(Color.rgb(10, 14, 24));
        root.setPadding(pad, Math.round(w * 0.08f), pad, Math.round(w * 0.09f));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        root.addView(tabs);

        tabGemini = makeTab("Gemini", w);
        tabGemini.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setMode("GEMINI"); }
        });
        tabs.addView(tabGemini);

        tabMuse = makeTab("派给Muse", w);
        tabMuse.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setMode("MUSE"); }
        });
        tabs.addView(tabMuse);

        micBtn = new TextView(this);
        micBtn.setGravity(Gravity.CENTER);
        micBtn.setTextColor(Color.WHITE);
        micBtn.setTextSize(17);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(btnSize, btnSize);
        mlp.topMargin = Math.round(w * 0.03f);
        micBtn.setLayoutParams(mlp);
        micBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy) return;
                if (recording) {
                    stopRecordingAndSend();
                } else {
                    startRecording();
                }
            }
        });
        root.addView(micBtn);

        statusText = new TextView(this);
        statusText.setTextColor(Color.rgb(165, 190, 215));
        statusText.setTextSize(12);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, Math.round(w * 0.025f), 0, Math.round(w * 0.015f));
        root.addView(statusText);

        // Scrollable Q&A area
        replyScroll = new ScrollView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        replyScroll.setLayoutParams(slp);
        replyScroll.setVisibility(View.GONE);

        LinearLayout replyBox = new LinearLayout(this);
        replyBox.setOrientation(LinearLayout.VERTICAL);
        replyBox.setGravity(Gravity.CENTER_HORIZONTAL);
        replyScroll.addView(replyBox);

        // Recognized speech transcript box ("我：...")
        transcriptText = new TextView(this);
        transcriptText.setTextColor(Color.rgb(148, 214, 255));
        transcriptText.setTextSize(12);
        transcriptText.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = 8;
        transcriptText.setLayoutParams(tlp);
        GradientDrawable tBg = new GradientDrawable();
        tBg.setColor(Color.rgb(24, 34, 52));
        tBg.setCornerRadius(14f);
        tBg.setStroke(1, Color.rgb(58, 92, 134));
        transcriptText.setBackground(tBg);
        replyBox.addView(transcriptText);

        // Assistant answer text
        replyText = new TextView(this);
        replyText.setTextColor(Color.WHITE);
        replyText.setTextSize(14);
        replyText.setPadding(6, 4, 6, 12);
        replyBox.addView(replyText);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        replyBox.addView(btnRow);

        speakBtn = makeTab("朗读", w);
        speakBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { speakText(lastReply); }
        });
        btnRow.addView(speakBtn);

        TextView askAgainBtn = makeTab("继续问", w);
        stylePill(askAgainBtn, Color.rgb(30, 120, 224), Color.WHITE);
        askAgainBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMicView(); }
        });
        btnRow.addView(askAgainBtn);

        root.addView(replyScroll);
        setContentView(root);

        initTts();
        updateUi();

        if (checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, 10);
        }
    }

    @Override
    protected void onDestroy() {
        recording = false;
        handler.removeCallbacks(timerTick);
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS) {
                        int res = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                        ttsReady = (res != TextToSpeech.LANG_MISSING_DATA
                                && res != TextToSpeech.LANG_NOT_SUPPORTED);
                    }
                }
            });
        } catch (Exception ignored) {}
    }

    private void speakText(String text) {
        if (!ttsReady || tts == null || text == null || text.isEmpty()) return;
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "va_reply");
        } catch (Exception ignored) {}
    }

    private TextView makeTab(String label, int w) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Math.round(w * 0.30f), LinearLayout.LayoutParams.WRAP_CONTENT);
        int m = Math.round(w * 0.015f);
        lp.setMargins(m, 0, m, 0);
        tv.setLayoutParams(lp);
        tv.setPadding(0, Math.round(w * 0.02f), 0, Math.round(w * 0.02f));
        return tv;
    }

    private void stylePill(TextView tv, int bg, int fg) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(24f);
        tv.setBackground(d);
        tv.setTextColor(fg);
    }

    private void setMode(String m) {
        mode = m;
        getSharedPreferences("va_cfg", Context.MODE_PRIVATE).edit().putString("mode", m).apply();
        updateUi();
    }

    private void showMicView() {
        replyScroll.setVisibility(View.GONE);
        micBtn.setVisibility(View.VISIBLE);
        updateUi();
    }

    private void updateUi() {
        boolean isGem = "GEMINI".equals(mode);
        stylePill(tabGemini, isGem ? Color.rgb(42, 132, 240) : Color.rgb(34, 42, 56), Color.WHITE);
        stylePill(tabMuse, !isGem ? Color.rgb(142, 82, 236) : Color.rgb(34, 42, 56), Color.WHITE);
        stylePill(speakBtn, Color.rgb(44, 54, 72), Color.WHITE);

        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        if (busy) {
            d.setColor(Color.rgb(228, 138, 16));
            d.setStroke(5, Color.rgb(255, 212, 120));
            micBtn.setText("思考中…");
        } else if (recording) {
            d.setColor(Color.rgb(220, 38, 52));
            d.setStroke(5, Color.rgb(255, 140, 150));
            micBtn.setText("说完\n点击发送");
        } else {
            d.setColor(isGem ? Color.rgb(32, 118, 228) : Color.rgb(122, 68, 218));
            d.setStroke(5, isGem ? Color.rgb(120, 192, 255) : Color.rgb(194, 154, 255));
            micBtn.setText(isGem ? "按此问\nGemini" : "按此派给\nMuse");
            statusText.setText(isGem ? "实时语音问答（1-3秒）" : "语音转文字异步派给 Muse");
        }
        micBtn.setBackground(d);
    }

    private void vibrate(long ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(ms);
        } catch (Exception ignored) {}
    }

    private ByteArrayOutputStream pcmBuffer;

    private void startRecording() {
        if (checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) {
            statusText.setText("请先授予录音权限");
            requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, 10);
            return;
        }
        final int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            statusText.setText("麦克风初始化失败");
            return;
        }
        recording = true;
        recordStartMs = System.currentTimeMillis();
        pcmBuffer = new ByteArrayOutputStream();
        vibrate(40);
        updateUi();
        handler.post(timerTick);

        new Thread(new Runnable() {
            @Override
            public void run() {
                AudioRecord rec = null;
                try {
                    rec = new AudioRecord(MediaRecorder.AudioSource.MIC,
                            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf * 2, 4096));
                    rec.startRecording();
                    byte[] chunk = new byte[2048];
                    while (recording) {
                        int n = rec.read(chunk, 0, chunk.length);
                        if (n > 0) pcmBuffer.write(chunk, 0, n);
                    }
                    rec.stop();
                } catch (Exception e) {
                    recording = false;
                } finally {
                    if (rec != null) try { rec.release(); } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    private void stopRecordingAndSend() {
        recording = false;
        handler.removeCallbacks(timerTick);
        busy = true;
        vibrate(40);
        updateUi();
        statusText.setText("正在发送到手机…");

        final String curMode = mode;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                byte[] pcm = pcmBuffer != null ? pcmBuffer.toByteArray() : new byte[0];
                if (pcm.length < 3200) {
                    showError("录音太短，请说完再点发送");
                    return;
                }
                byte[] wav = wrapWav(pcm, SAMPLE_RATE, 1, 16);
                String[] resp = sendToPhoneWifi(curMode, wav);
                String via = "WiFi";
                if (resp == null) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { statusText.setText("WiFi未连，切换蓝牙通道…"); }
                    });
                    resp = sendToPhoneBluetooth(curMode, wav);
                    via = "蓝牙";
                }
                final String[] finalResp = resp;
                final String finalVia = via;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        if (finalResp == null) {
                            statusText.setText("连接手机伴侣失败，请检查服务");
                            updateUi();
                            vibrate(180);
                        } else {
                            String st = finalResp[0];
                            String transcript = finalResp[1];
                            String answer = finalResp[2];
                            lastReply = answer;
                            micBtn.setVisibility(View.GONE);
                            replyScroll.setVisibility(View.VISIBLE);
                            replyScroll.scrollTo(0, 0);

                            if (transcript != null && transcript.length() > 0) {
                                transcriptText.setVisibility(View.VISIBLE);
                                transcriptText.setText("我：" + transcript);
                            } else {
                                transcriptText.setVisibility(View.GONE);
                            }

                            if ("OK".equals(st)) {
                                statusText.setText(("GEMINI".equals(curMode) ? "Gemini" : "Muse")
                                        + " · " + finalVia);
                                replyText.setText(answer);
                                vibrate(60);
                                speakText(answer);
                            } else {
                                statusText.setText("手机返回错误 (" + finalVia + ")");
                                replyText.setText(answer);
                                vibrate(150);
                            }
                        }
                    }
                });
            }
        }).start();
    }

    private void showError(final String msg) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                busy = false;
                statusText.setText(msg);
                updateUi();
            }
        });
    }

    private Network findWifiNetwork() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return n;
        }
        return null;
    }

    private String[] sendToPhoneWifi(String curMode, byte[] wav) {
        DatagramSocket udp = null;
        Socket tcp = null;
        try {
            Network wifi = findWifiNetwork();
            udp = new DatagramSocket();
            udp.setBroadcast(true);
            udp.setSoTimeout(700);
            if (wifi != null) {
                try { wifi.bindSocket(udp); } catch (Exception ignored) {}
            }
            byte[] ping = "VOICE_PING".getBytes(StandardCharsets.UTF_8);
            udp.send(new DatagramPacket(ping, ping.length,
                    InetAddress.getByName("255.255.255.255"), PORT));

            byte[] buf = new byte[64];
            DatagramPacket pong = new DatagramPacket(buf, buf.length);
            udp.receive(pong);
            InetAddress phoneIp = pong.getAddress();

            runOnUiThread(new Runnable() {
                @Override public void run() { statusText.setText("已连手机(WiFi)，识别中…"); }
            });

            tcp = (wifi != null) ? wifi.getSocketFactory().createSocket() : new Socket();
            tcp.connect(new InetSocketAddress(phoneIp, PORT), 3000);
            tcp.setSoTimeout(35000);

            DataOutputStream dos = new DataOutputStream(tcp.getOutputStream());
            dos.writeUTF(curMode);
            dos.writeInt(wav.length);
            dos.write(wav);
            dos.flush();

            DataInputStream dis = new DataInputStream(tcp.getInputStream());
            String st = dis.readUTF();
            String transcript = dis.readUTF();
            String answer = dis.readUTF();
            return new String[]{st, transcript, answer};
        } catch (Exception e) {
            return null;
        } finally {
            if (udp != null) try { udp.close(); } catch (Exception ignored) {}
            if (tcp != null) try { tcp.close(); } catch (Exception ignored) {}
        }
    }

    private String[] sendToPhoneBluetooth(String curMode, byte[] wav) {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return null;
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null) return null;

            for (BluetoothDevice dev : bonded) {
                BluetoothSocket sock = null;
                try {
                    sock = dev.createInsecureRfcommSocketToServiceRecord(VOICE_UUID);
                    sock.connect();
                    runOnUiThread(new Runnable() {
                        @Override public void run() { statusText.setText("已连手机(蓝牙)，识别中…"); }
                    });
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    dos.writeUTF(curMode);
                    dos.writeInt(wav.length);
                    dos.write(wav);
                    dos.flush();

                    DataInputStream dis = new DataInputStream(sock.getInputStream());
                    String st = dis.readUTF();
                    String transcript = dis.readUTF();
                    String answer = dis.readUTF();
                    return new String[]{st, transcript, answer};
                } catch (Exception ignored) {
                } finally {
                    if (sock != null) try { sock.close(); } catch (Exception ignored) {}
                }
            }
        } catch (SecurityException ignored) {
        }
        return null;
    }

    private static byte[] wrapWav(byte[] pcm, int sampleRate, int channels, int bitsPerSample) {
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int totalDataLen = pcm.length + 36;
        byte[] header = new byte[44];
        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        header[4] = (byte) (totalDataLen & 0xff);
        header[5] = (byte) ((totalDataLen >> 8) & 0xff);
        header[6] = (byte) ((totalDataLen >> 16) & 0xff);
        header[7] = (byte) ((totalDataLen >> 24) & 0xff);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0;
        header[20] = 1; header[21] = 0;
        header[22] = (byte) channels; header[23] = 0;
        header[24] = (byte) (sampleRate & 0xff);
        header[25] = (byte) ((sampleRate >> 8) & 0xff);
        header[26] = (byte) ((sampleRate >> 16) & 0xff);
        header[27] = (byte) ((sampleRate >> 24) & 0xff);
        header[28] = (byte) (byteRate & 0xff);
        header[29] = (byte) ((byteRate >> 8) & 0xff);
        header[30] = (byte) ((byteRate >> 16) & 0xff);
        header[31] = (byte) ((byteRate >> 24) & 0xff);
        header[32] = (byte) (channels * bitsPerSample / 8); header[33] = 0;
        header[34] = (byte) bitsPerSample; header[35] = 0;
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        header[40] = (byte) (pcm.length & 0xff);
        header[41] = (byte) ((pcm.length >> 8) & 0xff);
        header[42] = (byte) ((pcm.length >> 16) & 0xff);
        header[43] = (byte) ((pcm.length >> 24) & 0xff);

        byte[] out = new byte[44 + pcm.length];
        System.arraycopy(header, 0, out, 0, 44);
        System.arraycopy(pcm, 0, out, 44, pcm.length);
        return out;
    }
}
