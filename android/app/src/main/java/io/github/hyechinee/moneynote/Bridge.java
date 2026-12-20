package io.github.hyechinee.moneynote;

import android.Manifest;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** 웹(window.MoneyNoteApp)에서 부르는 기능. 머니 노트 주소가 떠 있을 때만 동작합니다. */
final class Bridge {
    private final MainActivity a;

    Bridge(MainActivity a) { this.a = a; }

    private boolean ok() { return a.trusted; }

    /** { v, noti: 알림 접근 허용, sms: 문자 권한, pending } */
    @JavascriptInterface
    public String info() {
        if (!ok()) return "{}";
        try {
            String v = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
            return new JSONObject().put("v", v).put("noti", notiOn()).put("sms",
                    a.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED)
                    .put("pending", Store.pendingCount(a)).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private boolean notiOn() {
        String list = Settings.Secure.getString(a.getContentResolver(), "enabled_notification_listeners");
        return list != null && list.contains(new ComponentName(a, NotiListener.class).flattenToString());
    }

    /** 웹이 서버 주소·비밀키와 허용 목록을 넘겨줌 */
    @JavascriptInterface
    public void setConfig(String json) {
        if (!ok()) return;
        Store.setCfg(a, json);
        Sender.kick(a);
    }

    /** 쌓인 원문 꺼내기 (서버에 못 보낸 것). 꺼낸 것은 폰에서 지워짐 */
    @JavascriptInterface
    public String take() {
        if (!ok()) return "[]";
        return Store.take(a).toString();
    }

    /** 허용할 앱 고르기: 최근 알림을 보낸 앱 먼저, 그다음 설치된 앱 [{ pkg, name, at }] */
    @JavascriptInterface
    public String apps() {
        if (!ok()) return "[]";
        PackageManager pm = a.getPackageManager();
        JSONObject recent = Store.recent(a);
        Map<String, String> names = new HashMap<>();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(i, 0)) names.put(r.activityInfo.packageName, String.valueOf(r.loadLabel(pm)));
        List<JSONObject> out = new ArrayList<>();
        try {
            for (Iterator<String> it = recent.keys(); it.hasNext(); ) {
                String p = it.next();
                out.add(new JSONObject().put("pkg", p).put("name", label(pm, names, p)).put("at", recent.optLong(p)));
            }
            for (Map.Entry<String, String> e : names.entrySet())
                if (!recent.has(e.getKey()) && !e.getKey().equals(a.getPackageName()))
                    out.add(new JSONObject().put("pkg", e.getKey()).put("name", e.getValue()).put("at", 0));
        } catch (Exception ignored) {}
        out.sort((x, y) -> x.optLong("at") != y.optLong("at") ? Long.compare(y.optLong("at"), x.optLong("at")) : x.optString("name").compareTo(y.optString("name")));
        JSONArray arr = new JSONArray();
        for (JSONObject o : out) arr.put(o);
        return arr.toString();
    }

    private static String label(PackageManager pm, Map<String, String> names, String p) {
        if (names.containsKey(p)) return names.get(p);
        try { return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(p, 0))); } catch (Exception e) { return p; }
    }

    @JavascriptInterface
    public void openNotiAccess() {
        if (!ok()) return;
        a.runOnUiThread(() -> {
            try { a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); } catch (Exception e) { openAppInfo(); }
        });
    }

    @JavascriptInterface
    public void askSms() {
        if (!ok()) return;
        a.runOnUiThread(a::askSms);
    }

    /** 앱 정보 화면 (안드로이드 13+: ⋮ › ‘제한된 설정 허용’이 여기 있음) */
    @JavascriptInterface
    public void openAppInfo() {
        if (!ok()) return;
        a.runOnUiThread(() -> {
            try { a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName()))); } catch (Exception ignored) {}
        });
    }

    /** JSON·CSV 저장: 다운로드 폴더에. 저장한 위치를 돌려줌 (실패하면 빈 글자) */
    @JavascriptInterface
    public String saveFile(String name, String text) {
        if (!ok()) return "";
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri u = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) return "";
                try (OutputStream o = a.getContentResolver().openOutputStream(u)) { if (o == null) return ""; o.write(bytes); }
                return "다운로드/" + name;
            }
            File f = new File(a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name);
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
            return f.getAbsolutePath();
        } catch (Exception e) {
            return "";
        }
    }
}
