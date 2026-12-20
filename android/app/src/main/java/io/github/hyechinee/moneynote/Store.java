package io.github.hyechinee.moneynote;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 폰 안에만 있는 저장소 (SharedPreferences).
 *  cfg      웹이 넘겨준 설정 { url, key, rules: [{ t: 'app'|'sms', key, must, not }] }
 *  pending  아직 서버(또는 웹)로 못 넘긴 원문 [{ id, text, at, app, src }]
 *  seen     최근에 받은 원문 id (같은 알림이 다시 올라와도 한 번만)
 *  recent   최근 알림을 보낸 앱 { 패키지: 마지막 시각 } — 허용할 앱 고를 때만 씀, 내용은 저장 안 함
 *
 * 허용 목록에 없는 앱 알림·문자는 여기까지 오지 않고 버려집니다.
 */
final class Store {
    private static final String P = "money-note";
    private static final int SEEN_MAX = 300, RECENT_MAX = 40, PENDING_MAX = 500;

    private Store() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(P, Context.MODE_PRIVATE);
    }

    private static JSONObject obj(String s) {
        try { return new JSONObject(s); } catch (Exception e) { return new JSONObject(); }
    }

    private static JSONArray arr(String s) {
        try { return new JSONArray(s); } catch (Exception e) { return new JSONArray(); }
    }

    /* ---------- 설정 ---------- */
    static synchronized JSONObject cfg(Context c) { return obj(sp(c).getString("cfg", "{}")); }

    static synchronized void setCfg(Context c, String json) {
        JSONObject o = obj(json), keep = new JSONObject();
        try {
            keep.put("url", o.optString("url", ""));
            keep.put("key", o.optString("key", ""));
            JSONArray in = o.optJSONArray("rules"), out = new JSONArray();
            if (in != null) for (int i = 0; i < in.length(); i++) {
                JSONObject r = in.optJSONObject(i);
                if (r == null) continue;
                String t = r.optString("t"), key = norm(t, r.optString("key"));
                if (key.isEmpty() || !("app".equals(t) || "sms".equals(t))) continue;
                out.put(new JSONObject().put("t", t).put("key", key)
                        .put("must", r.optString("must", "")).put("not", r.optString("not", "")));
            }
            keep.put("rules", out);
        } catch (JSONException ignored) {}
        sp(c).edit().putString("cfg", keep.toString()).apply();
    }

    static String norm(String t, String key) {
        key = key == null ? "" : key.trim();
        return "sms".equals(t) ? key.replaceAll("\\D", "") : key;
    }

    static boolean hasRule(Context c, String t, String key) {
        JSONArray rules = cfg(c).optJSONArray("rules");
        if (rules == null) return false;
        for (int i = 0; i < rules.length(); i++) {
            JSONObject r = rules.optJSONObject(i);
            if (r != null && t.equals(r.optString("t")) && sameKey(t, r.optString("key"), key)) return true;
        }
        return false;
    }

    private static boolean sameKey(String t, String ruleKey, String key) {
        if (!"sms".equals(t)) return ruleKey.equals(key);
        key = norm(t, key);
        if (key.startsWith("82") && key.length() > 9) key = "0" + key.substring(2); // +82 10… → 010…
        return !ruleKey.isEmpty() && (key.equals(ruleKey) || key.endsWith(ruleKey) || ruleKey.endsWith(key));
    }

    /** 허용 목록 규칙 중 하나라도 맞으면 true. 포함 단어는 하나라도 있어야, 제외 단어는 하나라도 있으면 안 됨 (띄어쓰기 무시) */
    static boolean accept(Context c, String t, String key, String text) {
        JSONArray rules = cfg(c).optJSONArray("rules");
        if (rules == null) return false;
        String flat = squash(text);
        for (int i = 0; i < rules.length(); i++) {
            JSONObject r = rules.optJSONObject(i);
            if (r == null || !t.equals(r.optString("t")) || !sameKey(t, r.optString("key"), key)) continue;
            if (anyWord(r.optString("not"), flat)) continue;
            String must = r.optString("must").trim();
            if (must.isEmpty() || anyWord(must, flat)) return true;
        }
        return false;
    }

    private static String squash(String s) { return s == null ? "" : s.replaceAll("\\s+", ""); }

    private static boolean anyWord(String list, String flat) {
        for (String w : list.split("[,，]")) {
            String k = squash(w);
            if (!k.isEmpty() && flat.contains(k)) return true;
        }
        return false;
    }

    /* ---------- 받은 원문 ---------- */
    static synchronized boolean enqueue(Context c, String src, String app, String text, long at) {
        String id = src.charAt(0) + "-" + sha(src + "|" + app + "|" + text);
        SharedPreferences s = sp(c);
        JSONArray seen = arr(s.getString("seen", "[]"));
        for (int i = 0; i < seen.length(); i++) if (id.equals(seen.optString(i))) return false;
        seen.put(id);
        while (seen.length() > SEEN_MAX) seen.remove(0);
        JSONArray pend = arr(s.getString("pending", "[]"));
        try {
            pend.put(new JSONObject().put("id", id).put("text", text).put("at", iso(at)).put("app", app).put("src", src));
        } catch (JSONException ignored) {}
        while (pend.length() > PENDING_MAX) pend.remove(0);
        s.edit().putString("seen", seen.toString()).putString("pending", pend.toString()).apply();
        return true;
    }

    /** 쌓인 원문을 모두 꺼내고 비웁니다 (서버로 보내거나 웹이 가져갈 때) */
    static synchronized JSONArray take(Context c) {
        JSONArray pend = arr(sp(c).getString("pending", "[]"));
        sp(c).edit().putString("pending", "[]").apply();
        return pend;
    }

    /** 서버로 못 보낸 것을 다시 앞에 넣어 둡니다 */
    static synchronized void putBack(Context c, JSONArray items) {
        JSONArray pend = arr(sp(c).getString("pending", "[]")), all = new JSONArray();
        for (int i = 0; i < items.length(); i++) all.put(items.opt(i));
        for (int i = 0; i < pend.length(); i++) all.put(pend.opt(i));
        while (all.length() > PENDING_MAX) all.remove(0);
        sp(c).edit().putString("pending", all.toString()).apply();
    }

    static synchronized int pendingCount(Context c) { return arr(sp(c).getString("pending", "[]")).length(); }

    /* ---------- 최근 알림 보낸 앱 ---------- */
    static synchronized void noteApp(Context c, String pkg) {
        JSONObject m = obj(sp(c).getString("recent", "{}"));
        try { m.put(pkg, System.currentTimeMillis()); } catch (JSONException ignored) {}
        if (m.length() > RECENT_MAX) {
            String oldest = null; long t = Long.MAX_VALUE;
            for (Iterator<String> it = m.keys(); it.hasNext(); ) {
                String k = it.next(); long v = m.optLong(k);
                if (v < t) { t = v; oldest = k; }
            }
            if (oldest != null) m.remove(oldest);
        }
        sp(c).edit().putString("recent", m.toString()).apply();
    }

    static synchronized JSONObject recent(Context c) { return obj(sp(c).getString("recent", "{}")); }

    /* ---------- 도우미 ---------- */
    static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static String sha(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 8; i++) b.append(String.format(Locale.US, "%02x", h[i]));
            return b.toString();
        } catch (Exception e) {
            return Long.toHexString(s.hashCode() & 0xffffffffL);
        }
    }
}
