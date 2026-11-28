package dev.akkord.mobile;

import android.content.Context;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Крошечный локальный сервер, который отдаёт саму оболочку Akkord Mobile.
 *
 * Благодаря постоянному адресу http://127.0.0.1:8799 у приложения стабильный
 * origin: скачанные главы в IndexedDB не пропадают, даже если компьютер
 * выключен. Сами данные при этом запрашиваются у сервера Akkord на компьютере.
 */
final class LocalWebServer {
    private final Context context;

    private ServerSocket server;
    private Thread thread;
    private int port = -1;

    LocalWebServer(Context context) {
        this.context = context;
    }

    int start() {
        if (server != null) return port;
        for (int candidate = 8799; candidate <= 8809; candidate++) {
            try {
                ServerSocket socket = new ServerSocket();
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), candidate));
                server = socket;
                port = candidate;
                thread = new Thread(this::loop, "akkord-local-web");
                thread.setDaemon(true);
                thread.start();
                return port;
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    private void loop() {
        while (server != null && !server.isClosed()) {
            try (Socket client = server.accept()) {
                handle(client);
            } catch (Exception ignored) {
            }
        }
    }

    private void handle(Socket client) throws IOException {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        String request = reader.readLine();
        if (request == null) return;
        String[] parts = request.split(" ");
        String path = parts.length > 1 ? parts[1] : "/mobile.html";
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);

        String asset;
        String type;
        if (path.equals("/") || path.equals("/mobile") || path.equals("/mobile.html")) {
            asset = "mobile.html";
            type = "text/html; charset=utf-8";
        } else if (path.equals("/mobile/manifest.webmanifest")) {
            asset = "mobile.webmanifest";
            type = "application/manifest+json";
        } else if (path.equals("/mobile/icon.svg")) {
            asset = "mobile-icon.svg";
            type = "image/svg+xml";
        } else if (path.equals("/health")) {
            respond(client, 200, "application/json; charset=utf-8",
                    "{\"ok\":true,\"local\":true}".getBytes(StandardCharsets.UTF_8));
            return;
        } else {
            respond(client, 404, "text/plain; charset=utf-8",
                    "not found".getBytes(StandardCharsets.UTF_8));
            return;
        }

        try {
            byte[] body = readAsset(asset);
            respond(client, 200, type, body);
        } catch (IOException error) {
            respond(client, 404, "text/plain; charset=utf-8",
                    "asset not found".getBytes(StandardCharsets.UTF_8));
        }
    }

    private byte[] readAsset(String name) throws IOException {
        try (InputStream input = context.getAssets().open(name);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            return output.toByteArray();
        }
    }

    private void respond(Socket client, int code, String type, byte[] body) throws IOException {
        OutputStream output = client.getOutputStream();
        String reason = code == 200 ? "OK" : "Not Found";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n" +
                "Content-Type: " + type + "\r\n" +
                "Content-Length: " + body.length + "\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n";
        output.write(head.getBytes(StandardCharsets.UTF_8));
        output.write(body);
        output.flush();
    }

    void stop() {
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {
        }
        server = null;
        if (thread != null) thread.interrupt();
        thread = null;
    }
}
