package dev.akkord.mobile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Небольшой HTTP-клиент для источников и картинок. */
final class HttpText {
    static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36 Akkord/6.0";

    private HttpText() {
    }

    static String get(String url, Map<String, String> headers) throws IOException {
        byte[] bytes = bytes(url, headers, 20 * 1024 * 1024);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    static String get(String url) throws IOException {
        return get(url, new HashMap<>());
    }

    static byte[] bytes(String url) throws IOException {
        return bytes(url, new HashMap<>(), 40 * 1024 * 1024);
    }

    static byte[] bytes(String url, Map<String, String> headers) throws IOException {
        return bytes(url, headers, 40 * 1024 * 1024);
    }

    static byte[] bytes(String url, Map<String, String> headers, int limit) throws IOException {
        HttpURLConnection connection = open(url, headers);
        try {
            return readResponse(connection, limit);
        } finally {
            connection.disconnect();
        }
    }

    static String postJson(String url, String json, Map<String, String> headers) throws IOException {
        HttpURLConnection connection = open(url, headers);
        try {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] payload = (json == null ? "{}" : json).getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload);
            }
            byte[] bytes = readResponse(connection, 4 * 1024 * 1024);
            return new String(bytes, StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readResponse(HttpURLConnection connection, int limit) throws IOException {
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) {
            String body = "";
            InputStream error = connection.getErrorStream();
            if (error != null) {
                try (InputStream input = error) {
                    body = new String(readLimited(input, 2048), StandardCharsets.UTF_8);
                }
            }
            throw new IOException("HTTP " + status + ": " + body.replaceAll("\\s+", " ").trim());
        }
        long declared = connection.getContentLengthLong();
        if (declared > limit) throw new IOException("Ответ слишком большой");
        try (InputStream input = connection.getInputStream()) {
            return readLimited(input, limit);
        }
    }

    private static HttpURLConnection open(String url, Map<String, String> headers) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(30_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Accept-Encoding", "identity");
        for (Map.Entry<String, String> header : headers.entrySet()) {
            if (header.getKey() != null && header.getValue() != null) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
        }
        return connection;
    }

    private static byte[] readLimited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int read;
        int total = 0;
        while ((read = input.read(buffer)) > 0) {
            total += read;
            if (total > limit) throw new IOException("Ответ превысил лимит " + (limit / 1024 / 1024) + " МБ");
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }
}
