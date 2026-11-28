package dev.akkord.mobile;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Akkord Mobile — самостоятельное приложение для телефона.
 *
 * Источники, библиотека и скачанные главы работают на самом телефоне.
 * Компьютер больше не нужен: локальный сервер внутри приложения отдаёт
 * интерфейс и API только на 127.0.0.1.
 */
public class MainActivity extends Activity {
    private static final int INK = Color.rgb(10, 9, 18);
    private static final int ACCENT = Color.rgb(255, 143, 190);

    private WebView web;
    private ProgressBar progress;
    private LocalWebServer localServer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(INK);
        getWindow().setNavigationBarColor(INK);

        localServer = new LocalWebServer(getApplicationContext());
        int port = localServer.start();
        if (port <= 0) {
            showError("Не удалось запустить внутренний сервер приложения. Перезапусти Akkord.");
            return;
        }
        buildUi(port);
    }

    private void buildUi(int port) {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(INK);

        web = new WebView(this);
        web.setBackgroundColor(INK);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setTextZoom(100);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progress == null) return;
                progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                progress.setProgress(newProgress);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    Toast.makeText(MainActivity.this,
                            "Не удалось открыть Akkord. Перезапусти приложение.",
                            Toast.LENGTH_LONG).show();
                }
            }
        });

        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(5);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(29, 24, 43)));
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2), Gravity.TOP);
        root.addView(progress, progressParams);

        setContentView(root);
        web.loadUrl("http://127.0.0.1:" + port + "/mobile.html?v=60");
    }

    private void showError(String message) {
        TextView text = new TextView(this);
        text.setText(message);
        text.setTextColor(Color.rgb(246, 238, 248));
        text.setTextSize(16);
        text.setGravity(Gravity.CENTER);
        text.setPadding(dp(28), dp(28), dp(28), dp(28));
        text.setBackgroundColor(INK);
        text.setTypeface(Typeface.DEFAULT);
        setContentView(text);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript(
                "(function(){try{return !!(window.akkordBack&&window.akkordBack())}catch(e){return false}})()",
                value -> {
                    if (!"true".equals(value)) {
                        finish();
                    }
                });
    }

    @Override
    protected void onDestroy() {
        if (localServer != null) localServer.stop();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
