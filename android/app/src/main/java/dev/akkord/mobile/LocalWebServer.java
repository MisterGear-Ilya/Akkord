package dev.akkord.mobile;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Локальный сервер приложения. Он отдаёт интерфейс, библиотеку, источники,
 * скачанные главы и картинки. Работает только на 127.0.0.1, поэтому снаружи
 * телефон недоступен.
 */
final class LocalWebServer {
    private final Context context;
    private final PhoneStore store;
    private final PhoneSettings settings;
    private final Sources sources;
    private final File downloadsDir;
    private final File pagesCacheDir;
    private final File coversCacheDir;

    private final Map<String, PhoneModels.Owned> sessions = new ConcurrentHashMap<>();
    private final Map<String, PhoneModels.Title> sessionTitles = new ConcurrentHashMap<>();
    private final Map<String, List<PhoneModels.Chapter>> sessionChapters = new ConcurrentHashMap<>();
    private final Map<String, PhoneModels.Content> contentCache = new ConcurrentHashMap<>();
    private final Set<String> downloading =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final Map<String, CatalogCache> catalogCache = new ConcurrentHashMap<>();
    private final Map<String, DownloadState> downloadStates = new ConcurrentHashMap<>();
    private final ExecutorService downloadQueue = Executors.newSingleThreadExecutor();

    private ServerSocket server;
    private Thread thread;
    private int port = -1;
    private final ExecutorService connections = Executors.newFixedThreadPool(8);

    LocalWebServer(Context context) {
        this.context = context;
        this.store = new PhoneStore(context);
        this.settings = new PhoneSettings(context);
        this.sources = new Sources(context, settings);
        this.downloadsDir = new File(context.getFilesDir(), "downloads");
        this.pagesCacheDir = new File(context.getCacheDir(), "pages");
        this.coversCacheDir = new File(context.getCacheDir(), "covers");
        //noinspection ResultOfMethodCallIgnored
        downloadsDir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        pagesCacheDir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        coversCacheDir.mkdirs();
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
            try {
                Socket client = server.accept();
                connections.submit(() -> {
                    try (Socket socket = client) {
                        handle(socket);
                    } catch (Exception ignored) {
                    }
                });
            } catch (Exception ignored) {
            }
        }
    }

    private void handle(Socket client) {
        try {
            client.setSoTimeout(30_000);
            InputStream input = client.getInputStream();
            while (true) {
                RawRequest request = readRequest(input);
                if (request == null) break;
                if (request.path.startsWith("/api/")) {
                    api(client, request.path, request.query, request.method, request.body);
                } else {
                    staticAsset(client, request.path);
                }
                if (!request.keepAlive) break;
            }
        } catch (Exception ignored) {
        }
    }

    private static RawRequest readRequest(InputStream input) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int read;
        while ((read = input.read()) != -1) {
            head.write(read);
            byte[] bytes = head.toByteArray();
            int size = bytes.length;
            if (size >= 4 && bytes[size - 4] == '\r' && bytes[size - 3] == '\n'
                    && bytes[size - 2] == '\r' && bytes[size - 1] == '\n') break;
            if (size >= 2 && bytes[size - 2] == '\n' && bytes[size - 1] == '\n') break;
            if (size > 32_768) break;
        }
        if (head.size() == 0) return null;
        String text = new String(head.toByteArray(), StandardCharsets.UTF_8);
        String[] lines = text.split("\r?\n");
        if (lines.length == 0) return null;
        String[] parts = lines[0].split(" ");
        if (parts.length < 2) return null;
        String method = parts[0].toUpperCase();
        String target = parts[1];
        String protocol = parts.length > 2 ? parts[2] : "HTTP/1.0";
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            headers.put(lines[i].substring(0, colon).trim().toLowerCase(),
                    lines[i].substring(colon + 1).trim());
        }
        int length = parseInt(headers.get("content-length"), 0);
        byte[] body = new byte[Math.max(0, Math.min(length, 2 * 1024 * 1024))];
        int offset = 0;
        while (offset < body.length) {
            int count = input.read(body, offset, body.length - offset);
            if (count < 0) break;
            offset += count;
        }
        String path = target;
        String rawQuery = "";
        int queryIndex = target.indexOf('?');
        if (queryIndex >= 0) {
            path = target.substring(0, queryIndex);
            rawQuery = target.substring(queryIndex + 1);
        }
        return new RawRequest(method, path, parseQuery(rawQuery), body,
                protocol.contains("1.1")
                        ? !"close".equalsIgnoreCase(headers.get("connection"))
                        : "keep-alive".equalsIgnoreCase(headers.get("connection")));
    }

    private void api(Socket client, String path, Map<String, String> query, String method, byte[] rawBody) throws Exception {
        try {
            if (path.equals("/api/health")) {
                JSONObject body = new JSONObject();
                body.put("ok", true);
                body.put("local", true);
                body.put("embedded", true);
                body.put("version", "6.8");
                body.put("titles", store.titles().size());
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/settings")) {
                sendJson(client, 200, settingsJson());
                return;
            }
            if (path.equals("/api/settings/source/test")) {
                SourceAdapter adapter = sources.test(
                        value(query.get("type")),
                        value(query.get("name")),
                        value(query.get("url")));
                if (adapter == null) {
                    sendJson(client, 400, error("Неизвестный тип источника"));
                    return;
                }
                List<PhoneModels.Title> items = adapter.popular(0);
                JSONObject body = new JSONObject();
                body.put("ok", true);
                body.put("count", items.size());
                if (!items.isEmpty()) body.put("sample", items.get(0).title);
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/settings/source/add")) {
                settings.addCustomSource(
                        value(query.get("type")),
                        value(query.get("name")),
                        value(query.get("url")));
                sources.reload();
                catalogCache.clear();
                sendJson(client, 200, settingsJson());
                return;
            }
            if (path.equals("/api/settings/source/remove")) {
                settings.removeCustomSource(value(query.get("id")));
                sources.reload();
                catalogCache.clear();
                sendJson(client, 200, settingsJson());
                return;
            }
            if (path.equals("/api/settings/source")) {
                settings.setSourceEnabled(value(query.get("id")), !"0".equals(value(query.get("enabled"))));
                catalogCache.clear();
                sendJson(client, 200, settingsJson());
                return;
            }
            if (path.equals("/api/settings/ai")) {
                settings.setAiServer(value(query.get("url")));
                sendJson(client, 200, settingsJson());
                return;
            }
            if (path.equals("/api/ai/status")) {
                sendJson(client, 200, aiStatus());
                return;
            }
            if (path.equals("/api/discover")) {
                sendJson(client, 200, discoverDesktop());
                return;
            }
            if (path.equals("/api/ai/chat")) {
                sendJson(client, 200, aiChat(rawBody));
                return;
            }
            if (path.equals("/api/ai/music")) {
                sendJson(client, 200, aiMusic(rawBody));
                return;
            }
            if (path.equals("/api/score")) {
                sendJson(client, 200, aiScore(rawBody));
                return;
            }
            if (path.equals("/api/library")) {
                JSONArray items = new JSONArray();
                for (PhoneModels.Title title : store.titles()) {
                    JSONObject item = titleJson(title, title.chapters.size(), false);
                    int unread = 0;
                    int downloaded = 0;
                    long lastReadAt = 0;
                    for (PhoneModels.Chapter chapter : title.chapters) {
                        if (!chapter.read) unread++;
                        if (chapter.downloaded) downloaded++;
                        if (chapter.lastReadAt > lastReadAt) lastReadAt = chapter.lastReadAt;
                    }
                    item.put("unread", unread);
                    item.put("downloadedCount", downloaded);
                    item.put("lastReadAt", lastReadAt);
                    items.put(item);
                }
                JSONObject body = new JSONObject();
                body.put("items", items);
                PhoneModels.Owned last = store.lastRead();
                if (last != null) {
                    JSONObject continuation = new JSONObject();
                    continuation.put("titleId", last.title.id);
                    continuation.put("title", last.title.title);
                    continuation.put("chapterId", last.chapter.id);
                    continuation.put("chapterName", last.chapter.name);
                    continuation.put("cover", "/api/cover/" + encode(last.title.id));
                    body.put("continue", continuation);
                }
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/sources")) {
                JSONArray items = new JSONArray();
                for (SourceAdapter adapter : sources.all()) {
                    items.put(sourceJson(adapter));
                }
                JSONObject body = new JSONObject();
                body.put("items", items);
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/catalog")) {
                String sourceId = value(query.get("source"));
                int page = parseInt(query.get("page"), 0);
                String key = "catalog:" + sourceId + ":" + page;
                CatalogCache cached = catalogCache.get(key);
                if (cached != null && System.currentTimeMillis() - cached.createdAt < 120_000) {
                    JSONObject body = new JSONObject();
                    body.put("items", cached.items);
                    body.put("cached", true);
                    sendJson(client, 200, body);
                    return;
                }
                JSONArray items = catalogAll(sourceId, page);
                catalogCache.put(key, new CatalogCache(System.currentTimeMillis(), items));
                JSONObject body = new JSONObject();
                body.put("items", items);
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/browse")) {
                SourceAdapter adapter = sources.byId(query.get("source"));
                if (adapter == null) {
                    sendJson(client, 404, error("Источник не найден"));
                    return;
                }
                if (!settings.sourceEnabled(adapter.id())) {
                    sendJson(client, 403, error("Источник выключен. Включи его в настройках источников."));
                    return;
                }
                int page = parseInt(query.get("page"), 0);
                String key = "browse:" + adapter.id() + ":" + page;
                CatalogCache cached = catalogCache.get(key);
                if (cached != null && System.currentTimeMillis() - cached.createdAt < 120_000) {
                    JSONObject body = new JSONObject();
                    body.put("items", cached.items);
                    body.put("cached", true);
                    sendJson(client, 200, body);
                    return;
                }
                List<PhoneModels.Title> titles = adapter.popular(page);
                JSONArray items = titlesJson(titles);
                catalogCache.put(key, new CatalogCache(System.currentTimeMillis(), items));
                JSONObject body = new JSONObject();
                body.put("items", items);
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/search")) {
                String text = value(query.get("q"));
                if (text.trim().isEmpty()) {
                    JSONObject body = new JSONObject();
                    body.put("items", new JSONArray());
                    sendJson(client, 200, body);
                    return;
                }
                SourceAdapter only = sources.byId(query.get("source"));
                if (only != null && !settings.sourceEnabled(only.id())) {
                    sendJson(client, 403, error("Источник выключен"));
                    return;
                }
                String key = "search:" + (only == null ? "*" : only.id()) + ":" + text.toLowerCase();
                CatalogCache cached = catalogCache.get(key);
                if (cached != null && System.currentTimeMillis() - cached.createdAt < 90_000) {
                    JSONObject body = new JSONObject();
                    body.put("items", cached.items);
                    body.put("cached", true);
                    sendJson(client, 200, body);
                    return;
                }
                SearchResult result = search(text, only);
                JSONArray items = titlesJson(result.items);
                catalogCache.put(key, new CatalogCache(System.currentTimeMillis(), items));
                JSONObject body = new JSONObject();
                body.put("items", items);
                body.put("errors", new JSONArray(result.errors));
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/open") || path.equals("/api/add")) {
                RemoteTitle remote = readRemote(query);
                if (remote.adapter == null) {
                    sendJson(client, 404, error("Источник не найден"));
                    return;
                }
                List<PhoneModels.Chapter> chapters;
                try {
                    chapters = remote.adapter.chapters(remote.title);
                } catch (Exception error) {
                    sendJson(client, 502, error(friendly(error)));
                    return;
                }
                rememberSession(remote.title, chapters);
                if (path.equals("/api/add")) {
                    PhoneModels.Title copy = remote.title.copyMeta();
                    copy.chapters = new ArrayList<>(chapters);
                    store.saveTitle(copy);
                }
                sendJson(client, 200, detailsJson(remote.title, chapters, path.equals("/api/open")));
                return;
            }
            if (path.equals("/api/manga/refresh")) {
                String id = value(query.get("id"));
                PhoneModels.Title title = store.title(id);
                if (title == null) {
                    sendJson(client, 404, error("Тайтл не найден в библиотеке"));
                    return;
                }
                SourceAdapter adapter = sources.byId(title.sourceId);
                if (adapter == null) {
                    sendJson(client, 404, error("Источник этого тайтла не подключён"));
                    return;
                }
                List<PhoneModels.Chapter> chapters = adapter.chapters(title);
                if (chapters.isEmpty()) {
                    sendJson(client, 502, error("Источник не вернул главы"));
                    return;
                }
                PhoneModels.Title copy = title.copyMeta();
                copy.chapters = new ArrayList<>(chapters);
                store.saveTitle(copy);
                PhoneModels.Title saved = store.title(id);
                sendJson(client, 200, detailsJson(saved, saved.chapters, false));
                return;
            }
            if (path.startsWith("/api/manga/")) {
                String id = decode(path.substring("/api/manga/".length()));
                PhoneModels.Title title = store.title(id);
                if (title == null) {
                    sendJson(client, 404, error("Тайтл не найден в библиотеке"));
                    return;
                }
                sendJson(client, 200, detailsJson(title, title.chapters, false));
                return;
            }
            if (path.equals("/api/read")) {
                String id = value(query.get("id"));
                boolean read = !"0".equals(value(query.get("read")));
                store.markRead(id, read);
                JSONObject body = new JSONObject();
                body.put("ok", true);
                body.put("read", read);
                sendJson(client, 200, body);
                return;
            }
            if (path.startsWith("/api/chapter/")) {
                String id = decode(path.substring("/api/chapter/".length()));
                PhoneModels.Owned owned = resolve(id);
                if (owned == null) {
                    sendJson(client, 404, error("Глава не найдена"));
                    return;
                }
                PhoneModels.Content content = content(owned);
                if (store.chapter(id) != null) store.markRead(id, true);
                JSONObject body = new JSONObject();
                body.put("chapterId", id);
                body.put("name", owned.chapter.name);
                body.put("mangaId", owned.title.id);
                body.put("mangaTitle", owned.title.title);
                body.put("kind", content.kind);
                body.put("pageCount", content.kind.equals("MANGA") ? content.pageCount : 0);
                body.put("downloaded", owned.chapter.downloaded);
                JSONArray blocks = new JSONArray();
                for (PhoneModels.Block block : content.blocks) {
                    JSONObject row = new JSONObject();
                    row.put("type", block.type);
                    row.put("text", block.text);
                    blocks.put(row);
                }
                body.put("blocks", blocks);
                sendJson(client, 200, body);
                return;
            }
            if (path.startsWith("/api/page/")) {
                String tail = path.substring("/api/page/".length());
                int slash = tail.lastIndexOf('/');
                if (slash <= 0) {
                    sendJson(client, 404, error("Страница не найдена"));
                    return;
                }
                String chapterId = decode(tail.substring(0, slash));
                int index = parseInt(tail.substring(slash + 1), -1);
                servePage(client, chapterId, index);
                return;
            }
            if (path.startsWith("/api/cover/")) {
                String id = decode(path.substring("/api/cover/".length()));
                PhoneModels.Title title = store.title(id);
                if (title == null) title = sessionTitles.get(id);
                if (title == null || title.cover == null || title.cover.isEmpty()) {
                    sendJson(client, 404, error("Обложка не найдена"));
                    return;
                }
                byte[] bytes = cachedImage(title.cover, coversCacheDir);
                if (bytes == null) sendJson(client, 404, error("Обложка не загрузилась"));
                else sendBytes(client, 200, mime(bytes, title.cover), bytes, true);
                return;
            }
            if (path.equals("/api/image")) {
                String url = value(query.get("url"));
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    sendJson(client, 400, error("Некорректная ссылка"));
                    return;
                }
                byte[] bytes = cachedImage(url, coversCacheDir);
                if (bytes == null) sendJson(client, 404, error("Картинка не загрузилась"));
                else sendBytes(client, 200, mime(bytes, url), bytes, true);
                return;
            }
            if (path.equals("/api/download")) {
                startDownload(client, value(query.get("id")));
                return;
            }
            if (path.equals("/api/download/status")) {
                sendJson(client, 200, downloadStatus(value(query.get("id"))));
                return;
            }
            if (path.equals("/api/download/cancel")) {
                DownloadState state = downloadStates.get(value(query.get("id")));
                if (state != null) state.cancelled = true;
                JSONObject body = new JSONObject();
                body.put("ok", true);
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/downloads")) {
                JSONArray items = new JSONArray();
                for (PhoneModels.Owned owned : store.downloads()) {
                    JSONObject item = new JSONObject();
                    item.put("id", owned.chapter.id);
                    item.put("mangaId", owned.title.id);
                    item.put("mangaTitle", owned.title.title);
                    item.put("chapterName", owned.chapter.name);
                    item.put("kind", owned.title.kind);
                    item.put("pageCount", owned.chapter.pageCount);
                    item.put("savedAt", owned.chapter.downloadedAt);
                    items.put(item);
                }
                JSONObject body = new JSONObject();
                body.put("items", items);
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/delete")) {
                String id = value(query.get("id"));
                PhoneModels.Owned owned = store.chapter(id);
                if (owned != null) {
                    deleteChapterFiles(id);
                    store.markNotDownloaded(id);
                }
                contentCache.remove(id);
                JSONObject body = new JSONObject();
                body.put("ok", true);
                sendJson(client, 200, body);
                return;
            }
            if (path.equals("/api/remove")) {
                String id = value(query.get("id"));
                PhoneModels.Title title = store.title(id);
                if (title != null) {
                    for (PhoneModels.Chapter chapter : title.chapters) {
                        deleteChapterFiles(chapter.id);
                        contentCache.remove(chapter.id);
                    }
                }
                store.removeTitle(id);
                sessionTitles.remove(id);
                JSONObject body = new JSONObject();
                body.put("ok", true);
                sendJson(client, 200, body);
                return;
            }
            sendJson(client, 404, error("Неизвестный запрос"));
        } catch (Exception error) {
            sendJson(client, 502, error(friendly(error)));
        }
    }

    private void startDownload(Socket client, String id) throws Exception {
        PhoneModels.Owned owned = resolve(id);
        if (owned == null) {
            sendJson(client, 404, error("Сначала открой главу"));
            return;
        }
        DownloadState existing = downloadStates.get(id);
        if (existing != null && ("queued".equals(existing.status) || "running".equals(existing.status))) {
            JSONObject body = downloadStatusJson(existing);
            body.put("started", false);
            sendJson(client, 200, body);
            return;
        }
        DownloadState state = new DownloadState(id);
        downloadStates.put(id, state);
        downloadQueue.submit(() -> runDownload(id, state));
        JSONObject body = downloadStatusJson(state);
        body.put("started", true);
        sendJson(client, 200, body);
    }

    private void runDownload(String id, DownloadState state) {
        try {
            state.status = "running";
            state.startedAt = System.currentTimeMillis();
            PhoneModels.Owned owned = resolve(id);
            if (owned == null) throw new Exception("Глава не найдена");
            PhoneModels.Title title = owned.title.copyMeta();
            List<PhoneModels.Chapter> all = sessionChapters.get(title.id);
            if (all == null || all.isEmpty()) all = title.chapters;
            if (all == null || all.isEmpty()) all = Collections.singletonList(owned.chapter);
            title.chapters = new ArrayList<>(all);
            store.saveTitle(title);

            PhoneModels.Content content = content(owned);
            File dir = chapterDir(id);
            deleteRecursively(dir);
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            int pages;
            if ("MANGA".equals(content.kind)) {
                if (content.images.isEmpty() && content.pageCount > 0) {
                    pages = content.pageCount;
                    state.total = pages;
                    state.done = pages;
                } else {
                    state.total = content.images.size();
                    for (int i = 0; i < content.images.size(); i++) {
                        if (state.cancelled) throw new Exception("Скачивание отменено");
                        byte[] bytes = HttpText.bytes(content.images.get(i), imageHeaders(content.images.get(i)));
                        try (FileOutputStream output = new FileOutputStream(new File(dir, i + ".img"))) {
                            output.write(bytes);
                        }
                        state.done = i + 1;
                    }
                    pages = content.images.size();
                }
            } else {
                state.total = content.blocks.size();
                JSONObject saved = new JSONObject();
                JSONArray blocks = new JSONArray();
                for (PhoneModels.Block block : content.blocks) {
                    JSONObject row = new JSONObject();
                    row.put("type", block.type);
                    row.put("text", block.text);
                    blocks.put(row);
                }
                saved.put("kind", "BOOK");
                saved.put("blocks", blocks);
                try (FileOutputStream output = new FileOutputStream(new File(dir, "content.json"))) {
                    output.write(saved.toString().getBytes(StandardCharsets.UTF_8));
                }
                pages = content.blocks.size();
                state.done = pages;
            }
            if (state.cancelled) throw new Exception("Скачивание отменено");
            store.markDownloaded(id, pages);
            contentCache.put(id, content);
            state.pageCount = pages;
            state.status = "done";
        } catch (Exception error) {
            deleteChapterFiles(id);
            if (state.cancelled) {
                state.status = "cancelled";
                state.error = "Отменено";
            } else {
                state.status = "error";
                state.error = friendly(error);
            }
        }
    }

    private JSONObject downloadStatus(String id) throws Exception {
        DownloadState state = downloadStates.get(id);
        if (state != null) return downloadStatusJson(state);
        JSONObject result = new JSONObject();
        PhoneModels.Owned owned = store.chapter(id);
        if (owned != null && owned.chapter.downloaded) {
            result.put("ok", true);
            result.put("status", "done");
            result.put("done", owned.chapter.pageCount);
            result.put("total", owned.chapter.pageCount);
            result.put("pageCount", owned.chapter.pageCount);
        } else {
            result.put("ok", true);
            result.put("status", "none");
        }
        return result;
    }

    private JSONObject downloadStatusJson(DownloadState state) throws Exception {
        JSONObject body = new JSONObject();
        body.put("ok", true);
        body.put("id", state.id);
        body.put("status", state.status);
        body.put("done", state.done);
        body.put("total", state.total);
        body.put("pageCount", state.pageCount);
        body.put("error", state.error == null ? "" : state.error);
        return body;
    }

    private void servePage(Socket client, String chapterId, int index) throws Exception {
        if (index < 0) {
            sendJson(client, 404, error("Страница не найдена"));
            return;
        }
        PhoneModels.Owned owned = resolve(chapterId);
        if (owned == null) {
            sendJson(client, 404, error("Глава не найдена"));
            return;
        }
        File local = new File(chapterDir(chapterId), index + ".img");
        if (owned.chapter.downloaded && local.isFile()) {
            byte[] bytes = readFile(local);
            sendBytes(client, 200, mime(bytes, local.getName()), bytes, true);
            return;
        }
        PhoneModels.Content content = content(owned);
        if (!"MANGA".equals(content.kind) || index >= content.images.size()) {
            sendJson(client, 404, error("Страница не найдена"));
            return;
        }
        String url = content.images.get(index);
        File cached = new File(new File(pagesCacheDir, hash(chapterId)), index + ".img");
        if (cached.isFile()) {
            byte[] bytes = readFile(cached);
            sendBytes(client, 200, mime(bytes, url), bytes, true);
            return;
        }
        byte[] bytes = HttpText.bytes(url, imageHeaders(url));
        //noinspection ResultOfMethodCallIgnored
        cached.getParentFile().mkdirs();
        try (FileOutputStream output = new FileOutputStream(cached)) {
            output.write(bytes);
        }
        sendBytes(client, 200, mime(bytes, url), bytes, true);
    }

    private PhoneModels.Content content(PhoneModels.Owned owned) throws Exception {
        String id = owned.chapter.id;
        if (owned.chapter.downloaded) {
            PhoneModels.Content local = localContent(id);
            if (local != null) return local;
        }
        PhoneModels.Content cached = contentCache.get(id);
        if (cached != null) return cached;
        SourceAdapter adapter = sources.byId(owned.title.sourceId);
        if (adapter == null) throw new Exception("Источник не найден");
        PhoneModels.Content loaded = adapter.load(owned.title, owned.chapter);
        loaded.pageCount = "MANGA".equals(loaded.kind) ? loaded.images.size() : loaded.blocks.size();
        contentCache.put(id, loaded);
        return loaded;
    }

    private PhoneModels.Content localContent(String chapterId) {
        File dir = chapterDir(chapterId);
        if (!dir.isDirectory()) return null;
        PhoneModels.Content content = new PhoneModels.Content();
        File book = new File(dir, "content.json");
        if (book.isFile()) {
            try {
                JSONObject root = new JSONObject(new String(readFile(book), StandardCharsets.UTF_8));
                content.kind = root.optString("kind", "BOOK");
                JSONArray blocks = root.optJSONArray("blocks");
                if (blocks != null) {
                    for (int i = 0; i < blocks.length(); i++) {
                        JSONObject row = blocks.optJSONObject(i);
                        if (row == null) continue;
                        content.blocks.add(new PhoneModels.Block(
                                row.optString("type", "PARAGRAPH"),
                                row.optString("text", "")));
                    }
                }
                content.pageCount = content.blocks.size();
                return content;
            } catch (Exception ignored) {
                return null;
            }
        }
        int count = 0;
        while (new File(dir, count + ".img").isFile()) count++;
        if (count == 0) return null;
        content.kind = "MANGA";
        content.pageCount = count;
        return content;
    }

    private PhoneModels.Owned resolve(String chapterId) {
        if (chapterId == null || chapterId.isEmpty()) return null;
        PhoneModels.Owned owned = store.chapter(chapterId);
        if (owned != null) return owned;
        return sessions.get(chapterId);
    }

    private void rememberSession(PhoneModels.Title title, List<PhoneModels.Chapter> chapters) {
        sessionTitles.put(title.id, title);
        sessionChapters.put(title.id, new ArrayList<>(chapters));
        for (PhoneModels.Chapter chapter : chapters) {
            sessions.put(chapter.id, new PhoneModels.Owned(title, chapter));
        }
    }

    private RemoteTitle readRemote(Map<String, String> query) {
        String sourceId = value(query.get("source"));
        SourceAdapter adapter = sources.byId(sourceId);
        PhoneModels.Title title = new PhoneModels.Title();
        title.sourceId = sourceId;
        title.id = value(query.get("id"));
        title.url = value(query.get("url"));
        title.title = value(query.get("title"));
        title.kind = value(query.get("kind")).isEmpty() ? "MANGA" : value(query.get("kind"));
        title.format = value(query.get("format")).isEmpty() ? "UNKNOWN" : value(query.get("format"));
        title.cover = value(query.get("cover"));
        if (title.title.isEmpty()) title.title = "Без названия";
        if (title.id.isEmpty()) title.id = sourceId + ":" + title.url;
        return new RemoteTitle(adapter, title);
    }

    private JSONArray catalogAll(String sourceId, int page) throws Exception {
        List<SourceAdapter> adapters = new ArrayList<>();
        if (sourceId == null || sourceId.isEmpty()) {
            for (SourceAdapter adapter : sources.all()) {
                if (settings.sourceEnabled(adapter.id())) adapters.add(adapter);
            }
        } else {
            SourceAdapter only = sources.byId(sourceId);
            if (only != null && settings.sourceEnabled(only.id())) adapters.add(only);
        }
        if (adapters.isEmpty()) return new JSONArray();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Math.min(8, adapters.size())));
        List<List<PhoneModels.Title>> groups = new ArrayList<>();
        try {
            List<Future<List<PhoneModels.Title>>> futures = new ArrayList<>();
            for (SourceAdapter adapter : adapters) {
                futures.add(pool.submit(() -> adapter.popular(Math.max(0, page))));
            }
            for (Future<List<PhoneModels.Title>> future : futures) {
                try {
                    List<PhoneModels.Title> list = future.get(16, TimeUnit.SECONDS);
                    groups.add(list == null ? new ArrayList<>() : list);
                } catch (Exception ignored) {
                    groups.add(new ArrayList<>());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        JSONArray result = new JSONArray();
        int max = 0;
        for (List<PhoneModels.Title> group : groups) max = Math.max(max, group.size());
        LinkedHashMap<String, PhoneModels.Title> seen = new LinkedHashMap<>();
        for (int i = 0; i < max && result.length() < 72; i++) {
            for (List<PhoneModels.Title> group : groups) {
                if (i >= group.size()) continue;
                PhoneModels.Title title = group.get(i);
                if (title == null || title.id == null || title.id.isEmpty()) continue;
                String key = title.sourceId + ":" + title.id;
                if (seen.putIfAbsent(key, title) != null) continue;
                result.put(titleJson(title, 0, true));
                if (result.length() >= 72) break;
            }
        }
        return result;
    }

    private SearchResult search(String text, SourceAdapter only) {
        List<SourceAdapter> adapters;
        if (only == null) {
            adapters = new ArrayList<>();
            for (SourceAdapter adapter : sources.all()) {
                if (settings.sourceEnabled(adapter.id())) adapters.add(adapter);
            }
        } else {
            adapters = Collections.singletonList(only);
        }
        List<PhoneModels.Title> items = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, adapters.size()));
        try {
            List<Future<List<PhoneModels.Title>>> futures = new ArrayList<>();
            for (SourceAdapter adapter : adapters) {
                futures.add(pool.submit(() -> adapter.search(text, 0)));
            }
            for (int i = 0; i < futures.size(); i++) {
                SourceAdapter adapter = adapters.get(i);
                try {
                    List<PhoneModels.Title> found = futures.get(i).get(18, TimeUnit.SECONDS);
                    if (found != null) items.addAll(found);
                } catch (Exception error) {
                    errors.add(adapter.name() + ": " + friendly(error));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        LinkedHashMap<String, PhoneModels.Title> unique = new LinkedHashMap<>();
        for (PhoneModels.Title title : items) {
            if (title != null && title.id != null && !title.id.isEmpty()) unique.putIfAbsent(title.id, title);
        }
        return new SearchResult(new ArrayList<>(unique.values()), errors);
    }

    private JSONObject sourceJson(SourceAdapter adapter) throws Exception {
        JSONObject item = new JSONObject();
        item.put("id", adapter.id());
        item.put("name", adapter.name());
        item.put("lang", adapter.lang());
        item.put("description", adapter.description());
        item.put("online", true);
        item.put("enabled", settings.sourceEnabled(adapter.id()));
        item.put("custom", adapter.id().startsWith("custom-"));
        JSONArray kinds = new JSONArray();
        boolean book = adapter.id().startsWith("gutenberg") || adapter.id().startsWith("wikisource");
        kinds.put(book ? "BOOK" : "MANGA");
        item.put("kinds", kinds);
        return item;
    }

    private JSONObject settingsJson() throws Exception {
        JSONObject body = new JSONObject();
        JSONArray items = new JSONArray();
        for (SourceAdapter adapter : sources.all()) items.put(sourceJson(adapter));
        body.put("sources", items);
        body.put("aiServer", settings.aiServer());
        return body;
    }

    private JSONObject discoverDesktop() {
        JSONObject result = new JSONObject();
        try (java.net.DatagramSocket socket = new java.net.DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(2500);
            byte[] payload = "AKKORD_DISCOVER".getBytes(StandardCharsets.UTF_8);
            java.net.DatagramPacket request = new java.net.DatagramPacket(
                    payload, payload.length,
                    java.net.InetAddress.getByName("255.255.255.255"), 8788);
            socket.send(request);
            byte[] buffer = new byte[512];
            java.net.DatagramPacket reply = new java.net.DatagramPacket(buffer, buffer.length);
            socket.receive(reply);
            String url = new String(reply.getData(), 0, reply.getLength(), StandardCharsets.UTF_8).trim();
            if (url.startsWith("http")) {
                result.put("ok", true);
                result.put("url", url);
            } else {
                result.put("ok", false);
                result.put("error", "Компьютер ответил неверно");
            }
        } catch (Exception error) {
            try {
                result.put("ok", false);
                result.put("error", "Компьютер не найден. Введи адрес вручную.");
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    private JSONObject aiStatus() {
        JSONObject result = new JSONObject();
        try {
            String server = settings.aiServer();
            if (server.isEmpty()) {
                result.put("ok", false);
                result.put("error", "Укажи адрес компьютера с Akkord");
                return result;
            }
            String body = HttpText.get(server + "/api/ai/status", jsonHeaders());
            JSONObject remote = new JSONObject(body);
            remote.put("server", server);
            return remote;
        } catch (Exception error) {
            try {
                result.put("ok", false);
                String hint = aiError(error);
                String server = settings.aiServer();
                if (!server.isEmpty()) {
                    try {
                        JSONObject health = new JSONObject(HttpText.get(server + "/health", jsonHeaders()));
                        if (health.optBoolean("embedded")) {
                            hint = "Компьютер отвечает, но это старая версия Akkord без ИИ. Запусти Akkord из папки AKKORD_6.1 на компьютере.";
                        } else {
                            hint = "На этом адресе работает старый AkkordServer.exe. Закрой его и запусти Akkord на компьютере.";
                        }
                    } catch (Exception ignored) {
                    }
                }
                result.put("error", hint);
            } catch (Exception ignored) {
            }
            return result;
        }
    }

    private JSONObject aiMusic(byte[] rawBody) {
        JSONObject result = new JSONObject();
        String context = "";
        try {
            JSONObject request = new JSONObject(new String(rawBody, StandardCharsets.UTF_8));
            context = request.optString("context");
            if (context.length() > 8000) context = context.substring(0, 8000);
        } catch (Exception ignored) {
        }
        try {
            String server = settings.aiServer();
            if (!server.isEmpty()) {
                JSONObject payload = new JSONObject();
                payload.put("context", context);
                String body = HttpText.postJson(server + "/api/ai/music", payload.toString(), jsonHeaders());
                JSONObject remote = new JSONObject(body);
                if (remote.optBoolean("ok")) {
                    remote.put("source", "pc");
                    return remote;
                }
            }
        } catch (Exception ignored) {
        }
        try {
            result.put("ok", true);
            result.put("mood", moodFromText(context));
            result.put("reason", "локальная оценка");
            result.put("source", "local");
        } catch (Exception ignored) {
        }
        return result;
    }

    private JSONObject aiScore(byte[] rawBody) {
        JSONObject result = new JSONObject();
        String context = "";
        try {
            JSONObject request = new JSONObject(new String(rawBody, StandardCharsets.UTF_8));
            context = request.optString("context");
            if (context.length() > 12_000) context = context.substring(0, 12_000);
        } catch (Exception ignored) {
        }
        try {
            String server = settings.aiServer();
            if (!server.isEmpty()) {
                JSONObject payload = new JSONObject();
                payload.put("context", context);
                String body = HttpText.postJson(server + "/api/score", payload.toString(), jsonHeaders());
                JSONObject remote = new JSONObject(body);
                if (remote.optBoolean("ok")) {
                    remote.put("source", "pc");
                    return remote;
                }
            }
        } catch (Exception ignored) {
        }
        try {
            JSONArray segments = localScore(context);
            result.put("ok", true);
            result.put("segments", segments);
            result.put("source", "local");
        } catch (Exception ignored) {
        }
        return result;
    }

    private static JSONArray localScore(String text) throws Exception {
        String[] chunks = splitChunks(text, 6);
        JSONArray segments = new JSONArray();
        for (int i = 0; i < chunks.length; i++) {
            JSONObject segment = new JSONObject();
            segment.put("from", i);
            segment.put("to", i);
            String mood = moodFromText(chunks[i]);
            segment.put("mood", mood);
            segment.put("label", moodLabel(mood));
            segments.put(segment);
        }
        return segments;
    }

    private static String[] splitChunks(String text, int count) {
        if (text == null) text = "";
        String clean = text.trim();
        if (clean.isEmpty()) return new String[]{"CALM"};
        int part = Math.max(1, clean.length() / count);
        String[] chunks = new String[count];
        int start = 0;
        for (int i = 0; i < count; i++) {
            int end = i == count - 1 ? clean.length() : Math.min(clean.length(), start + part);
            chunks[i] = clean.substring(start, end);
            start = end;
        }
        return chunks;
    }

    private static String moodLabel(String mood) {
        switch (mood) {
            case "DAWN": return "Рассвет";
            case "MYSTERY": return "Тайна";
            case "TENSION": return "Тревога";
            case "CHASE": return "Погоня";
            case "SORROW": return "Грусть";
            default: return "Спокойно";
        }
    }

    private static String moodFromText(String text) {
        String lower = text == null ? "" : text.toLowerCase();
        if (containsAny(lower, "погон", "бег", "битв", "атак", "chase", "fight", "battle")) return "CHASE";
        if (containsAny(lower, "смерт", "потер", "груст", "печал", "слез", "sorrow", "sad", "death")) return "SORROW";
        if (containsAny(lower, "ужас", "страх", "тревог", "опасн", "кров", "tension", "fear")) return "TENSION";
        if (containsAny(lower, "тайн", "загад", "мрак", "ноч", "mystery", "dark", "secret")) return "MYSTERY";
        if (containsAny(lower, "рассвет", "утро", "надежд", "свет", "dawn", "morning", "hope")) return "DAWN";
        return "CALM";
    }

    private static boolean containsAny(String text, String... values) {
        for (String value : values) {
            if (text.contains(value)) return true;
        }
        return false;
    }

    private JSONObject aiChat(byte[] rawBody) {
        JSONObject result = new JSONObject();
        try {
            String server = settings.aiServer();
            if (server.isEmpty()) {
                result.put("ok", false);
                result.put("error", "Сначала укажи адрес компьютера с Akkord");
                return result;
            }
            JSONObject request = new JSONObject(new String(rawBody, StandardCharsets.UTF_8));
            String question = request.optString("q").trim();
            if (question.isEmpty()) {
                result.put("ok", false);
                result.put("error", "Пустой вопрос");
                return result;
            }
            String context = request.optString("context");
            if (context.length() > 12_000) context = context.substring(0, 12_000);
            JSONObject payload = new JSONObject();
            payload.put("q", question);
            payload.put("context", context);
            String body = HttpText.postJson(server + "/api/ai/chat", payload.toString(), jsonHeaders());
            return new JSONObject(body);
        } catch (Exception error) {
            try {
                result.put("ok", false);
                result.put("error", aiError(error));
            } catch (Exception ignored) {
            }
            return result;
        }
    }

    private static Map<String, String> jsonHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json");
        headers.put("User-Agent", "Akkord-Mobile/6.1");
        return headers;
    }

    private static String aiError(Exception error) {
        String message = friendly(error);
        if (message.contains("404")) {
            return "Компьютер не знает запрос ИИ. Обнови Akkord на компьютере.";
        }
        if (message.contains("Connection refused") || message.contains("Failed to connect")
                || message.contains("ECONNREFUSED")) {
            return "Компьютер не отвечает. Проверь адрес и Wi-Fi.";
        }
        return message;
    }

    private JSONArray titlesJson(List<PhoneModels.Title> titles) throws Exception {
        JSONArray items = new JSONArray();
        for (PhoneModels.Title title : titles) {
            items.put(titleJson(title, 0, true));
        }
        return items;
    }

    private JSONObject titleJson(PhoneModels.Title title, int chapters, boolean searchable) throws Exception {
        JSONObject item = new JSONObject();
        item.put("id", title.id);
        item.put("sourceId", title.sourceId);
        item.put("url", title.url);
        item.put("title", title.title);
        item.put("author", title.author == null ? "" : title.author);
        item.put("description", title.description == null ? "" : title.description);
        item.put("kind", title.kind);
        item.put("format", title.format);
        item.put("chapters", chapters);
        item.put("searchable", searchable);
        item.put("addedAt", title.addedAt);
        item.put("coverRaw", title.cover == null ? "" : title.cover);
        if (title.cover != null && !title.cover.isEmpty()) {
            if (searchable) item.put("cover", "/api/image?url=" + encode(title.cover));
            else item.put("cover", "/api/cover/" + encode(title.id));
        } else {
            item.put("cover", "");
        }
        return item;
    }

    private JSONObject detailsJson(PhoneModels.Title title, List<PhoneModels.Chapter> chapters,
                                   boolean searchable) throws Exception {
        JSONObject body = new JSONObject();
        body.put("manga", titleJson(title, chapters.size(), searchable));
        JSONArray rows = new JSONArray();
        for (PhoneModels.Chapter chapter : chapters) {
            if (chapter.name != null && chapter.name.contains("платно")) continue;
            JSONObject row = new JSONObject();
            row.put("id", chapter.id);
            row.put("mangaId", title.id);
            row.put("name", chapter.name);
            row.put("number", chapter.number);
            row.put("read", false);
            row.put("pageCount", chapter.pageCount);
            row.put("downloaded", chapter.downloaded);
            row.put("read", chapter.read);
            row.put("lastReadAt", chapter.lastReadAt);
            rows.put(row);
        }
        body.put("chapters", rows);
        return body;
    }

    private void staticAsset(Socket client, String path) throws Exception {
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
        } else {
            sendBytes(client, 404, "text/plain; charset=utf-8",
                    "not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        try (InputStream input = context.getAssets().open(asset)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            sendBytes(client, 200, type, output.toByteArray());
        }
    }

    private byte[] cachedImage(String url, File cacheDir) {
        File cached = new File(cacheDir, hash(url));
        if (cached.isFile()) {
            try {
                return readFile(cached);
            } catch (Exception ignored) {
            }
        }
        try {
            byte[] bytes = HttpText.bytes(url, imageHeaders(url));
            try (FileOutputStream output = new FileOutputStream(cached)) {
                output.write(bytes);
            }
            return bytes;
        } catch (Exception ignored) {
            return null;
        }
    }

    private Map<String, String> imageHeaders(String url) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
        try {
            java.net.URL parsed = new java.net.URL(url);
            String host = parsed.getHost() == null ? "" : parsed.getHost().toLowerCase();
            if (host.contains("reimg") || host.contains("remanga")) {
                headers.put("Referer", "https://remanga.org/");
            } else if (host.contains("mangadex")) {
                headers.put("Referer", "https://mangadex.org/");
            } else {
                headers.put("Referer", parsed.getProtocol() + "://" + parsed.getHost() + "/");
            }
        } catch (Exception ignored) {
        }
        return headers;
    }

    private File chapterDir(String chapterId) {
        return new File(downloadsDir, hash(chapterId));
    }

    private void deleteChapterFiles(String chapterId) {
        deleteRecursively(chapterDir(chapterId));
        deleteRecursively(new File(pagesCacheDir, hash(chapterId)));
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static byte[] readFile(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            return output.toByteArray();
        }
    }

    private static String mime(byte[] bytes, String name) {
        if (bytes != null && bytes.length >= 12) {
            if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8) return "image/jpeg";
            if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') return "image/png";
            if (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') return "image/gif";
            if (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                    && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return "image/webp";
            if (bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') return "image/avif";
        }
        String lower = name == null ? "" : name.toLowerCase();
        if (lower.contains(".png")) return "image/png";
        if (lower.contains(".webp")) return "image/webp";
        if (lower.contains(".gif")) return "image/gif";
        return "image/jpeg";
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> result = new HashMap<>();
        if (raw == null || raw.isEmpty()) return result;
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            String key = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : pair;
            String value = pair.contains("=") ? pair.substring(pair.indexOf('=') + 1) : "";
            key = decode(key);
            if (!key.isEmpty()) result.put(key, decode(value));
        }
        return result;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value == null ? "" : value, StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
            return value == null ? "" : value;
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String value(String value) {
        return value == null ? "" : value.trim();
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value == null ? "" : value.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (byte b : bytes) builder.append(String.format("%02x", b));
            return builder.toString();
        } catch (Exception ignored) {
            return Integer.toHexString((value == null ? "" : value).hashCode());
        }
    }

    private static String friendly(Throwable error) {
        if (error == null) return "Неизвестная ошибка";
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        String message = cause.getMessage();
        if (message == null || message.trim().isEmpty()) message = cause.getClass().getSimpleName();
        return message.length() > 240 ? message.substring(0, 240) : message;
    }

    private static JSONObject error(String message) throws Exception {
        JSONObject body = new JSONObject();
        body.put("error", message == null ? "Ошибка" : message);
        return body;
    }

    private void sendJson(Socket client, int code, JSONObject body) throws IOException {
        sendBytes(client, code, "application/json; charset=utf-8",
                body.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void sendBytes(Socket client, int code, String type, byte[] body) throws IOException {
        sendBytes(client, code, type, body, false);
    }

    private void sendBytes(Socket client, int code, String type, byte[] body, boolean cache) throws IOException {
        OutputStream output = client.getOutputStream();
        String reason = code == 200 ? "OK" : code == 404 ? "Not Found" : "Error";
        String cacheHeader = cache ? "public, max-age=86400" : "no-store";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n" +
                "Content-Type: " + type + "\r\n" +
                "Content-Length: " + body.length + "\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Cache-Control: " + cacheHeader + "\r\n" +
                "Connection: keep-alive\r\n\r\n";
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
        connections.shutdownNow();
        downloadQueue.shutdownNow();
    }

    private static final class CatalogCache {
        final long createdAt;
        final JSONArray items;

        CatalogCache(long createdAt, JSONArray items) {
            this.createdAt = createdAt;
            this.items = items;
        }
    }

    private static final class DownloadState {
        final String id;
        volatile String status = "queued";
        volatile int done = 0;
        volatile int total = 0;
        volatile int pageCount = 0;
        volatile String error = "";
        volatile boolean cancelled = false;
        volatile long startedAt = 0;

        DownloadState(String id) {
            this.id = id;
        }
    }

    private static final class RawRequest {
        final String method;
        final String path;
        final Map<String, String> query;
        final byte[] body;
        final boolean keepAlive;

        RawRequest(String method, String path, Map<String, String> query, byte[] body, boolean keepAlive) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.body = body;
            this.keepAlive = keepAlive;
        }
    }

    private static final class RemoteTitle {
        final SourceAdapter adapter;
        final PhoneModels.Title title;

        RemoteTitle(SourceAdapter adapter, PhoneModels.Title title) {
            this.adapter = adapter;
            this.title = title;
        }
    }

    private static final class SearchResult {
        final List<PhoneModels.Title> items;
        final List<String> errors;

        SearchResult(List<PhoneModels.Title> items, List<String> errors) {
            this.items = items;
            this.errors = errors;
        }
    }
}
