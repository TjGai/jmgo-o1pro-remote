package com.jmgo.o1pro.remote;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * 坚果 O1 Pro 遥控器 · 安卓蓝牙版
 * 界面直接复用网页版（assets/index.html），控制通道改为手机蓝牙 HID（HidBridge），
 * 不需要后端服务、不走 WiFi。
 */
public class MainActivity extends Activity {

    private WebView web;
    private HidBridge bridge;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.setStatusBarColor(0xFF0F1320);
        w.setNavigationBarColor(0xFF0F1320);
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   // 当遥控器用时别自动锁屏，锁屏/切走可能让 HID 注册失效

        web = new WebView(this);
        web.setBackgroundColor(0xFF0F1320);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        web.setWebViewClient(new WebViewClient());
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        bridge = new HidBridge(this);
        web.addJavascriptInterface(bridge, "AndroidRemote");

        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bridge != null) bridge.init();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == HidBridge.REQ_RECORD && bridge != null) {
            boolean ok = grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            bridge.onRecordPermissionResult(ok);
            return;
        }
        if (bridge != null) bridge.onPermissionsResult(requestCode);
    }

    /** 原生层给网页回调权限结果用（在 UI 线程调用） */
    public void evalJs(final String js) {
        if (web == null) return;
        runOnUiThread(new Runnable() { public void run() {
            try { web.evaluateJavascript(js, null); } catch (Exception ignored) {}
        }});
    }

    @Override
    protected void onDestroy() {
        if (bridge != null) bridge.release();
        if (web != null) {
            web.removeJavascriptInterface("AndroidRemote");
            web.destroy();
        }
        super.onDestroy();
    }
}
