package io.github.hyechinee.moneynote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.lang.ref.WeakReference;

/**
 * 머니 노트 웹(고정 주소)을 그대로 띄웁니다. 화면과 해석 규칙은 모두 웹에 있어서,
 * 웹을 고치면 앱을 다시 설치하지 않아도 바로 바뀝니다.
 */
public class MainActivity extends Activity {
    static final String HOME = "https://hyechinee.github.io/money-note/";
    private static final int REQ_FILE = 1, REQ_SMS = 2;
    private static WeakReference<MainActivity> live = new WeakReference<>(null);

    WebView web;
    volatile boolean trusted = false; // 지금 화면이 머니 노트 주소일 때만 다리(Bridge)가 동작
    private ValueCallback<Uri[]> fileCb;

    /** 새 원문이 생기면 열려 있는 화면에 알려 줍니다 */
    static void ping() {
        MainActivity a = live.get();
        if (a != null) a.runOnUiThread(() -> a.js("window.mnNative&&mnNative()"));
    }

    static boolean ours(String url) {
        return url != null && url.startsWith(HOME);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportMultipleWindows(false);
        s.setTextZoom(100);
        s.setCacheMode(online() ? WebSettings.LOAD_DEFAULT : WebSettings.LOAD_CACHE_ELSE_NETWORK);
        web.addJavascriptInterface(new Bridge(this), "MoneyNoteApp");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (ours(u)) return false;
                // 머니 노트 밖의 링크(드라이브 등)는 폰 브라우저로
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap f) { trusted = ours(url); }

            @Override
            public void doUpdateVisitedHistory(WebView v, String url, boolean reload) { trusted = ours(url); }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try {
                    startActivityForResult(p.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });
        if (b != null) web.restoreState(b);
        else web.loadUrl(HOME);
    }

    void js(String code) {
        if (web != null && trusted) web.evaluateJavascript(code, null);
    }

    private boolean online() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    void askSms() {
        if (checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED) { js("window.mnNative&&mnNative('perm')"); return; }
        requestPermissions(new String[]{Manifest.permission.RECEIVE_SMS}, REQ_SMS);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == REQ_SMS) js("window.mnNative&&mnNative('perm')");
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == REQ_FILE && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCb = null;
            return;
        }
        super.onActivityResult(code, result, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = new WeakReference<>(this);
        web.onResume();
        Sender.kick(this);
        js("window.mnNative&&mnNative('perm')"); // 설정 화면에서 돌아왔을 때 권한 상태 새로고침
    }

    @Override
    protected void onPause() {
        if (live.get() == this) live = new WeakReference<>(null);
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.setVisibility(View.GONE);
            web.destroy();
        }
        super.onDestroy();
    }
}
