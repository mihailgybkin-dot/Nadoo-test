package com.solvehelp.nadoo;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.WebViewListener;

public class MainActivity extends BridgeActivity {

    private static final String PREFS = "nadoo";
    private static final String SKIP_WEBGL = "skip_webgl";
    private static long lastRendererRestartMs;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        applySkipWebGlCookie();
        registerPlugin(RuStorePushPlugin.class);
        super.onCreate(savedInstanceState);
        if (bridge == null) return;
        bridge.addWebViewListener(new WebViewListener() {
            @Override
            public boolean onRenderProcessGone(WebView webView, RenderProcessGoneDetail detail) {
                // Capacitor возвращает false, и Android закрывает процесс.
                // Карта и 3D на части Samsung так и падают. Запоминаем это и открываем приложение без WebGL.
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(SKIP_WEBGL, true).apply();
                new Handler(Looper.getMainLooper()).post(() -> {
                    long now = SystemClock.elapsedRealtime();
                    if (isFinishing() || now - lastRendererRestartMs < 8000L) return;
                    lastRendererRestartMs = now;
                    Intent restart = new Intent(MainActivity.this, MainActivity.class);
                    restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(restart);
                    finish();
                });
                return true;
            }
        });
    }

    private void applySkipWebGlCookie() {
        try {
            boolean skip = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(SKIP_WEBGL, false);
            CookieManager cookies = CookieManager.getInstance();
            cookies.setAcceptCookie(true);
            String value = skip
                    ? "nadoo_skip_webgl=1; Path=/"
                    : "nadoo_skip_webgl=; Path=/; Max-Age=0";
            cookies.setCookie("https://localhost", value);
            cookies.flush();
        } catch (Throwable ignored) {
            // Сбой cookie не должен закрывать приложение на старте.
        }
    }
}
