package com.ticwatch.voiceassist.phone;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Persists up to 50 recent watch Q&A chat logs in private SharedPreferences.
 */
final class ChatLogStore {

    private static final String PREF = "va_chat_logs";
    private static final String KEY = "entries";
    private static final int MAX_ENTRIES = 50;

    private ChatLogStore() {}

    static synchronized void append(Context ctx, String mode, String via,
                                    String question, String answer, boolean ok) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(KEY, "[]"));
            JSONArray next = new JSONArray();

            String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            JSONObject item = new JSONObject()
                    .put("ts", ts)
                    .put("mode", mode)
                    .put("via", via)
                    .put("q", question != null ? question : "")
                    .put("a", answer != null ? answer : "")
                    .put("ok", ok);
            next.put(item);

            for (int i = 0; i < arr.length() && next.length() < MAX_ENTRIES; i++) {
                next.put(arr.get(i));
            }
            sp.edit().putString(KEY, next.toString()).apply();
        } catch (Exception ignored) {}
    }

    static synchronized String formatAll(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(KEY, "[]"));
            if (arr.length() == 0) return "暂无聊天记录，在手表上提问后会自动记录在这里。";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (i > 0) sb.append("\n────────────────────\n");
                sb.append("[").append(o.optString("ts"))
                        .append(" · ").append(o.optString("mode"))
                        .append(" · ").append(o.optString("via"))
                        .append(o.optBoolean("ok", true) ? "" : " · 失败")
                        .append("]\n");
                String q = o.optString("q", "");
                if (!q.isEmpty()) {
                    sb.append("我：").append(q).append("\n");
                }
                sb.append("答：").append(o.optString("a", ""));
            }
            return sb.toString();
        } catch (Exception e) {
            return "读取记录失败";
        }
    }

    static synchronized void clear(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY).apply();
    }
}
