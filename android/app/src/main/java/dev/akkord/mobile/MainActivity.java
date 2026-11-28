package dev.akkord.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

/**
 * Akkord Mobile — тонкая WebView-оболочка вокруг сервера Akkord.
 * Пользователь один раз вводит адрес компьютера, дальше приложение открывает
 * мобильную библиотеку и сохраняет сервер в настройках.
 */
public class MainActivity extends Activity {
    private static final String PREFS = "akkord";
    private static final String KEY = "server_url";
    private static final int INK = Color.rgb(10, 9, 18);
    private static final int SURFACE = Color.rgb(20, 17, 31);
    private static final int BORDER = Color.rgb(51, 43, 70);
    private static final int TEXT = Color.rgb(246, 238, 248);
    private static final int DIM = Color.rgb(169, 155, 181);
    private static final int ACCENT = Color.rgb(255, 143, 190);
    private static final int ACCENT2 = Color.rgb(114, 214, 208);

    private SharedPreferences prefs;
    private WebView web;
    private ProgressBar pageProgress;
    private LinearLayout setup;
    private EditText input;
    private TextView status;
    private boolean discovering = false;
    private LocalWebServer localServer;
    private int localPort = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(INK);
        getWindow().setNavigationBarColor(INK);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        localServer = new LocalWebServer(getApplicationContext());
        localPort = localServer.start();
        buildUi();
        String saved = prefs.getString(KEY, "");
        if (saved == null || saved.trim().isEmpty()) {
            showSetup(null);
        } else {
            input.setText(saved);
            load(saved);
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(INK);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(10), dp(10), dp(10));
        GradientDrawable headerBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(30, 24, 46), SURFACE});
        header.setBackground(headerBg);

        TextView logo = new TextView(this);
        logo.setText("A");
        logo.setTextColor(Color.rgb(22, 15, 27));
        logo.setTextSize(16);
        logo.setTypeface(Typeface.DEFAULT_BOLD);
        logo.setGravity(Gravity.CENTER);
        GradientDrawable logoBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{ACCENT, ACCENT2});
        logoBg.setCornerRadius(dp(9));
        logo.setBackground(logoBg);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(dp(32), dp(32));
        logoParams.rightMargin = dp(9);
        header.addView(logo, logoParams);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleBoxParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(titleBox, titleBoxParams);

        TextView title = new TextView(this);
        title.setText("Akkord");
        title.setTextColor(TEXT);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleBox.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("библиотека с компьютера");
        subtitle.setTextColor(DIM);
        subtitle.setTextSize(10);
        titleBox.addView(subtitle);

        Button server = new Button(this);
        server.setText("Сервер");
        server.setAllCaps(false);
        server.setTextColor(ACCENT);
        server.setTextSize(13);
        server.setBackgroundColor(Color.TRANSPARENT);
        server.setOnClickListener(v -> showSetup(null));
        header.addView(server);

        root.addView(header);

        pageProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pageProgress.setMax(100);
        pageProgress.setVisibility(View.GONE);
        pageProgress.setProgressTintList(ColorStateList.valueOf(ACCENT));
        pageProgress.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE));
        root.addView(pageProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));

        FrameLayout content = new FrameLayout(this);
        content.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        web = new WebView(this);
        web.setBackgroundColor(INK);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (pageProgress == null) return;
                pageProgress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                pageProgress.setProgress(newProgress);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (status != null) status.setText("Подключено: " + url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    Toast.makeText(MainActivity.this,
                            "Сервер не ответил. Проверь адрес и Wi-Fi.", Toast.LENGTH_LONG).show();
                    showSetup("Не удалось открыть " + request.getUrl());
                }
            }
        });
        content.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setup = buildSetup();
        content.addView(setup, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(content);
        setContentView(root);
    }

    private LinearLayout buildSetup() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable setupBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(24, 18, 38), INK});
        panel.setBackground(setupBg);
        panel.setPadding(dp(22), dp(24), dp(22), dp(24));
        panel.setVisibility(View.GONE);

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView heroLogo = new TextView(this);
        heroLogo.setText("A");
        heroLogo.setTextColor(Color.rgb(22, 15, 27));
        heroLogo.setTextSize(30);
        heroLogo.setTypeface(Typeface.DEFAULT_BOLD);
        heroLogo.setGravity(Gravity.CENTER);
        GradientDrawable heroBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{ACCENT, ACCENT2});
        heroBg.setCornerRadius(dp(20));
        heroLogo.setBackground(heroBg);
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(dp(72), dp(72));
        heroParams.bottomMargin = dp(18);
        box.addView(heroLogo, heroParams);

        TextView mark = new TextView(this);
        mark.setText("AKKORD MOBILE");
        mark.setTextColor(ACCENT);
        mark.setTextSize(11);
        mark.setLetterSpacing(0.12f);
        box.addView(mark);

        TextView h = new TextView(this);
        h.setText("Библиотека с компьютера");
        h.setTextColor(TEXT);
        h.setTextSize(26);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, dp(4), 0, dp(8));
        box.addView(h);

        TextView sub = new TextView(this);
        sub.setText("Запусти Akkord на компьютере и включи сервер для телефона. Телефон и компьютер должны быть в одной Wi-Fi сети. Уже скачанные главы читаются офлайн.");
        sub.setTextColor(DIM);
        sub.setTextSize(14);
        sub.setLineSpacing(dp(3), 1f);
        box.addView(sub);

        input = new EditText(this);
        input.setHint("http://192.168.1.42:8787/mobile");
        input.setHintTextColor(Color.rgb(110, 99, 125));
        input.setTextColor(TEXT);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setBackgroundTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputParams.topMargin = dp(18);
        box.addView(input, inputParams);

        Button open = new Button(this);
        open.setText("Открыть библиотеку");
        open.setAllCaps(false);
        open.setTextColor(Color.rgb(22, 15, 27));
        open.setTextSize(15);
        open.setTypeface(Typeface.DEFAULT_BOLD);
        open.setBackgroundTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        openParams.topMargin = dp(12);
        box.addView(open, openParams);
        open.setOnClickListener(v -> openFromInput());

        Button discover = new Button(this);
        discover.setText("Найти сервер в Wi-Fi");
        discover.setAllCaps(false);
        discover.setTextColor(ACCENT2);
        discover.setBackgroundColor(Color.TRANSPARENT);
        discover.setOnClickListener(v -> discoverServer());
        box.addView(discover);

        Button offline = new Button(this);
        offline.setText("Офлайн-полка");
        offline.setAllCaps(false);
        offline.setTextColor(ACCENT);
        offline.setBackgroundColor(Color.TRANSPARENT);
        offline.setOnClickListener(v -> loadShell(""));
        box.addView(offline);

        Button help = new Button(this);
        help.setText("Как подключить");
        help.setAllCaps(false);
        help.setTextColor(ACCENT2);
        help.setBackgroundColor(Color.TRANSPARENT);
        help.setOnClickListener(v -> showHelp());
        box.addView(help);

        status = new TextView(this);
        status.setTextColor(DIM);
        status.setTextSize(12);
        status.setPadding(0, dp(10), 0, 0);
        box.addView(status);

        TextView tip = new TextView(this);
        tip.setText("Совет: в Chrome нажми ⋮ → «Добавить на главный экран», чтобы Akkord открывался как приложение.");
        tip.setTextColor(DIM);
        tip.setTextSize(12);
        tip.setPadding(0, dp(18), 0, 0);
        box.addView(tip);

        scroll.addView(box);
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return panel;
    }

    private void openFromInput() {
        String url = normalize(input.getText().toString());
        if (url.isEmpty()) {
            status.setText("Введи адрес сервера");
            input.requestFocus();
            return;
        }
        prefs.edit().putString(KEY, url).apply();
        input.setText(url);
        load(url);
    }

    private String normalize(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return "";
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "http://" + value;
        }
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (!value.endsWith("/mobile")) value = value + "/mobile";
        return value;
    }

    private void load(String url) {
        setup.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        if (status != null) status.setText("Проверяю сервер…");
        final String base = baseOf(url);
        new Thread(() -> {
            boolean embedded = checkEmbeddedServer(base);
            runOnUiThread(() -> {
                prefs.edit().putString(KEY, url).apply();
                if (status != null) {
                    status.setText(embedded ? "Сервер найден: " + base : "Сервер не отвечает — открываю офлайн-полку");
                }
                if (!embedded) {
                    Toast.makeText(MainActivity.this,
                            "Сервер не отвечает. Скачанные главы доступны в разделе «Офлайн».",
                            Toast.LENGTH_LONG).show();
                }
                loadShell(base);
            });
        }).start();
    }

    /** Оболочка всегда открывается с локального адреса, поэтому офлайн-полка не зависит от сервера. */
    private void loadShell(String base) {
        setup.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        if (localPort <= 0) {
            if (base == null || base.isEmpty()) {
                showSetup("Не удалось открыть встроенную оболочку. Перезапусти приложение.");
                return;
            }
            web.loadUrl(base + (base.contains("?") ? "&" : "?") + "v=54");
            return;
        }
        String shell = "http://127.0.0.1:" + localPort + "/mobile.html";
        if (base != null && !base.isEmpty()) {
            try {
                shell += "?server=" + java.net.URLEncoder.encode(base, "UTF-8");
            } catch (Exception ignored) {
            }
        }
        web.loadUrl(shell);
    }

    private String baseOf(String url) {
        String base = url == null ? "" : url.trim();
        int mobileIndex = base.indexOf("/mobile");
        if (mobileIndex >= 0) base = base.substring(0, mobileIndex);
        int queryIndex = base.indexOf('?');
        if (queryIndex >= 0) base = base.substring(0, queryIndex);
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base;
    }

    private boolean checkEmbeddedServer(String base) {
        if (base == null || base.isEmpty()) return false;
        try {
            HttpURLConnection connection = (HttpURLConnection) new URL(base + "/health").openConnection();
            connection.setConnectTimeout(3500);
            connection.setReadTimeout(3500);
            connection.setRequestMethod("GET");
            if (connection.getResponseCode() != 200) return false;
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            return body.toString().contains("\"embedded\":true");
        } catch (Exception ignored) {
            return false;
        }
    }

    private void showSetup(String message) {
        setup.setVisibility(View.VISIBLE);
        web.setVisibility(View.GONE);
        if (status != null) {
            status.setText(message == null ? "Введи адрес сервера Akkord." : message);
        }
        String saved = prefs.getString(KEY, "");
        if (input != null && (input.getText().toString().isEmpty()) && saved != null) {
            input.setText(saved);
        }
    }

    private void discoverServer() {
        if (discovering) return;
        discovering = true;
        if (status != null) status.setText("Ищу Akkord в Wi-Fi…");
        new Thread(() -> {
            String found = null;
            try (DatagramSocket socket = new DatagramSocket()) {
                socket.setBroadcast(true);
                socket.setSoTimeout(1800);
                byte[] payload = "AKKORD_DISCOVER".getBytes(StandardCharsets.UTF_8);
                DatagramPacket request = new DatagramPacket(
                        payload, payload.length,
                        InetAddress.getByName("255.255.255.255"), 8788);
                socket.send(request);
                byte[] buffer = new byte[256];
                DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
                socket.receive(reply);
                found = new String(reply.getData(), 0, reply.getLength(), StandardCharsets.UTF_8).trim();
            } catch (Exception ignored) {
            }
            final String result = found;
            runOnUiThread(() -> {
                discovering = false;
                if (result != null && result.startsWith("http")) {
                    input.setText(result);
                    load(result);
                    Toast.makeText(MainActivity.this, "Сервер найден", Toast.LENGTH_SHORT).show();
                } else if (status != null) {
                    status.setText("Сервер не найден. Введи адрес вручную или проверь, что Akkord открыт на компьютере.");
                }
            });
        }).start();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Подключение")
                .setMessage("1. Открой Akkord на компьютере.\n\n" +
                        "2. Настройки → Данные → Телефон. Там будет адрес сервера.\n\n" +
                        "3. Введи адрес здесь или нажми «Найти сервер в Wi-Fi».\n\n" +
                        "4. Телефон и компьютер — в одной Wi-Fi сети.\n\n" +
                        "Скачанные главы остаются на телефоне и открываются без компьютера в разделе «Офлайн».")
                .setPositiveButton("Понятно", null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.getVisibility() == View.VISIBLE) {
            web.evaluateJavascript(
                    "(function(){try{return !!(window.akkordBack&&window.akkordBack())}catch(e){return false}})()",
                    value -> {
                        if (!"true".equals(value)) {
                            if (setup != null && setup.getVisibility() == View.VISIBLE) {
                                finish();
                            } else {
                                showSetup(null);
                            }
                        }
                    });
            return;
        }
        if (setup != null && setup.getVisibility() == View.VISIBLE) {
            super.onBackPressed();
        } else {
            showSetup(null);
        }
    }

    @Override
    protected void onDestroy() {
        if (localServer != null) localServer.stop();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
