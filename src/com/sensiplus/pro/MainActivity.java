package com.sensiplus.pro;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

public class MainActivity extends Activity {

    private WebView webView;
    private static final int REQ_NOTIF = 402;
    private String pendingOverlayGamePkg = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.parseColor("#0B0F12"));
        w.setNavigationBarColor(Color.parseColor("#0B0F12"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0B0F12"));
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setMediaPlaybackRequiresUserGesture(false);

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        setContentView(webView);
        webView.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(),
                        insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(),
                        insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        webView.loadUrl("file:///android_asset/index.html");

        requestNotifPermissionIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.post(() -> webView.evaluateJavascript("window.onNativeResume && window.onNativeResume();", null));
        }
        if (pendingOverlayGamePkg != null && Settings.canDrawOverlays(this)) {
            String pkg = pendingOverlayGamePkg;
            pendingOverlayGamePkg = null;
            startOverlayService();
            if (!pkg.isEmpty()) {
                SystemOptimizer.launchPackage(this, pkg);
            }
        }
    }

    private void requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            }
        }
    }

    private void startOverlayService() {
        Intent svc = new Intent(this, FloatingBallService.class);
        svc.setAction(FloatingBallService.ACTION_SHOW);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private void stopOverlayService() {
        Intent svc = new Intent(this, FloatingBallService.class);
        svc.setAction(FloatingBallService.ACTION_STOP);
        stopService(svc);
    }

    private void notifyOverlayRefresh() {
        if (!Settings.canDrawOverlays(this)) return;
        if (!FloatingBallService.isRunning) return;
        Intent svc = new Intent(this, FloatingBallService.class);
        svc.setAction(FloatingBallService.ACTION_REFRESH);
        startService(svc);
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript("window.handleAndroidBack && window.handleAndroidBack();", val -> {
                if (!"true".equals(val) && !isFinishing()) {
                    finish();
                }
            });
        } else {
            super.onBackPressed();
        }
    }

    public class Bridge {

        @JavascriptInterface
        public String getDeviceInfo() {
            return SystemOptimizer.getDeviceInfo(MainActivity.this).toString();
        }

        @JavascriptInterface
        public String getSavedSettings() {
            return PrefsStore.load(MainActivity.this).toString();
        }

        @JavascriptInterface
        public void syncSettings(String json) {
            try {
                JSONObject o = new JSONObject(json);
                PrefsStore.save(MainActivity.this, o);
                notifyOverlayRefresh();
            } catch (Throwable ignored) {}
        }

        @JavascriptInterface
        public String cleanCacheNow() {
            SystemOptimizer.CleanResult r = SystemOptimizer.cleanMemoryAndCache(MainActivity.this);
            JSONObject out = new JSONObject();
            try {
                out.put("freedMb", Math.max(12, Math.round(r.freedBytes / (1024.0 * 1024.0))));
                out.put("appsTrimmed", r.appsTrimmed);
                out.put("freeRamMb", r.freeRamMb);
                out.put("totalRamMb", r.totalRamMb);
            } catch (Throwable ignored) {}
            return out.toString();
        }

        @JavascriptInterface
        public boolean hasOverlayPermission() {
            return Settings.canDrawOverlays(MainActivity.this);
        }

        @JavascriptInterface
        public void requestOverlayPermission() {
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Ative 'Sobrepor a outros apps' para a Bola Flutuante", Toast.LENGTH_LONG).show();
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            });
        }

        @JavascriptInterface
        public boolean startFloatingBall() {
            if (!Settings.canDrawOverlays(MainActivity.this)) {
                pendingOverlayGamePkg = "";
                requestOverlayPermission();
                return false;
            }
            runOnUiThread(() -> {
                startOverlayService();
                Toast.makeText(MainActivity.this, "Bola flutuante ativada!", Toast.LENGTH_SHORT).show();
            });
            return true;
        }

        @JavascriptInterface
        public void stopFloatingBall() {
            runOnUiThread(() -> {
                stopOverlayService();
                Toast.makeText(MainActivity.this, "Bola flutuante desativada", Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface
        public boolean isFloatingBallRunning() {
            return FloatingBallService.isRunning;
        }

        @JavascriptInterface
        public boolean launchGameWithBall(String pkg, boolean cleanFirst) {
            if (cleanFirst) {
                SystemOptimizer.cleanMemoryAndCache(MainActivity.this);
            }
            if (PrefsStore.load(MainActivity.this).optBoolean("ballEnabled", true)) {
                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    pendingOverlayGamePkg = pkg;
                    requestOverlayPermission();
                    return false;
                }
                startOverlayService();
            }
            boolean launched = SystemOptimizer.launchPackage(MainActivity.this, pkg);
            if (!launched) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Jogo não instalado — abrindo Game Space de teste!", Toast.LENGTH_SHORT).show());
            }
            return launched;
        }

        @JavascriptInterface
        public void setVolume(int pct) {
            SystemOptimizer.setVolumePercent(MainActivity.this, pct);
        }

        @JavascriptInterface
        public int getVolume() {
            return SystemOptimizer.getVolumePercent(MainActivity.this);
        }

        @JavascriptInterface
        public void copyText(String label, String text) {
            SystemOptimizer.copyToClipboard(MainActivity.this, label, text);
            runOnUiThread(() -> Toast.makeText(MainActivity.this, "Copiado para a área de transferência!", Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public String getAdbScript() {
            return SystemOptimizer.buildAdbScript(PrefsStore.load(MainActivity.this));
        }

        @JavascriptInterface
        public void toast(String msg) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show());
        }
    }
}
