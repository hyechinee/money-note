package io.github.hyechinee.moneynote;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 쌓인 원문을 내 Apps Script 서버(action: add)로 보냅니다.
 * 서버 주소·비밀키가 없으면 보내지 않고, 앱을 열 때 웹이 직접 가져갑니다.
 */
final class Sender {
    private static final ExecutorService ONE = Executors.newSingleThreadExecutor();

    private Sender() {}

    static void kick(Context ctx) {
        final Context c = ctx.getApplicationContext();
        ONE.execute(() -> send(c));
    }

    private static void send(Context c) {
        JSONObject cfg = Store.cfg(c);
        String url = cfg.optString("url"), key = cfg.optString("key");
        if (!url.startsWith("https://") || key.isEmpty() || Store.pendingCount(c) == 0) return;
        JSONArray items = Store.take(c);
        if (items.length() == 0) return;
        boolean ok = false;
        try {
            JSONObject body = new JSONObject().put("action", "add").put("key", key).put("items", items);
            JSONObject r = new JSONObject(post(url, body.toString()));
            ok = r.optBoolean("ok");
        } catch (Exception ignored) {}
        if (!ok) Store.putBack(c, items);
        else MainActivity.ping(); // 앱이 열려 있으면 바로 받아 가게
    }

    /** Apps Script는 POST 뒤 다른 주소로 넘기므로(302) 그 주소를 GET으로 따라갑니다 */
    private static String post(String url, String body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setInstanceFollowRedirects(false);
        h.setConnectTimeout(20000);
        h.setReadTimeout(45000);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "text/plain;charset=utf-8");
        try (OutputStream o = h.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
        int code = h.getResponseCode();
        for (int i = 0; i < 5 && code >= 300 && code < 400; i++) {
            String loc = h.getHeaderField("Location");
            h.disconnect();
            if (loc == null) break;
            h = (HttpURLConnection) new URL(new URL(url), loc).openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(20000);
            h.setReadTimeout(45000);
            code = h.getResponseCode();
        }
        try (InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while (in != null && (n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }
}
