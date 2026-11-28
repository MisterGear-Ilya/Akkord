package dev.akkord.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Мост к Suwayomi — серверу, который запускает расширения Mihon/Tachiyomi.
 * Показывает библиотеку Suwayomi и читает главы через GraphQL.
 *
 * Это не загрузка APK-расширений внутри телефона: расширения выполняет
 * Suwayomi, а телефон получает готовый каталог.
 */
final class SuwayomiAdapter implements SourceAdapter {
    private final String id;
    private final String name;
    private final String base;

    SuwayomiAdapter(String id, String name, String base) {
        this.id = id;
        this.name = name;
        this.base = base == null ? "" : base.trim().replaceAll("/+$", "");
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String lang() {
        return "*";
    }

    @Override
    public String description() {
        return "Mihon/Tachiyomi библиотека через Suwayomi. Каталог и главы берутся с сервера Suwayomi.";
    }

    @Override
    public List<PhoneModels.Title> popular(int page) throws Exception {
        String query = "query { mangas(condition:{inLibrary:true}, first:30) { nodes { id title thumbnailUrl author description genre sourceId status } } }";
        JSONObject data = gql(query, new JSONObject());
        JSONObject mangas = data.optJSONObject("mangas");
        JSONArray nodes = mangas == null ? null : mangas.optJSONArray("nodes");
        return mapList(nodes);
    }

    @Override
    public List<PhoneModels.Title> search(String query, int page) throws Exception {
        String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) return popular(0);
        String gql = "query($q:String!){ mangas(filter:{title:{includesInsensitive:$q}}, first:30) { nodes { id title thumbnailUrl author description genre sourceId status } } }";
        JSONObject variables = new JSONObject();
        variables.put("q", clean);
        JSONObject data = gql(gql, variables);
        JSONObject mangas = data.optJSONObject("mangas");
        JSONArray nodes = mangas == null ? null : mangas.optJSONArray("nodes");
        return mapList(nodes);
    }

    private List<PhoneModels.Title> mapList(JSONArray nodes) {
        List<PhoneModels.Title> result = new ArrayList<>();
        if (nodes == null) return result;
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject item = nodes.optJSONObject(i);
            if (item == null) continue;
            int mangaId = item.optInt("id", 0);
            if (mangaId <= 0) continue;
            PhoneModels.Title title = new PhoneModels.Title();
            title.id = id + ":" + mangaId;
            title.sourceId = id;
            title.url = String.valueOf(mangaId);
            title.title = item.optString("title", "Без названия");
            title.author = item.optString("author");
            title.description = item.optString("description");
            title.kind = "MANGA";
            title.format = "MANGA";
            String cover = item.optString("thumbnailUrl");
            if (!cover.isEmpty() && !cover.startsWith("http")) {
                cover = base + (cover.startsWith("/") ? "" : "/") + cover;
            }
            title.cover = cover;
            result.add(title);
        }
        return result;
    }

    @Override
    public List<PhoneModels.Chapter> chapters(PhoneModels.Title title) throws Exception {
        int mangaId = parseInt(title.url);
        String query = "query($id:Int!){ manga(id:$id) { chapters { nodes { id name chapterNumber pageCount sourceOrder } } } }";
        JSONObject variables = new JSONObject();
        variables.put("id", mangaId);
        JSONObject data = gql(query, variables);
        JSONObject manga = data.optJSONObject("manga");
        JSONObject chapters = manga == null ? null : manga.optJSONObject("chapters");
        JSONArray nodes = chapters == null ? null : chapters.optJSONArray("nodes");
        List<PhoneModels.Chapter> result = new ArrayList<>();
        if (nodes == null) return result;
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject item = nodes.optJSONObject(i);
            if (item == null) continue;
            int chapterId = item.optInt("id", 0);
            if (chapterId <= 0) continue;
            PhoneModels.Chapter chapter = new PhoneModels.Chapter();
            chapter.id = title.id + "/" + chapterId;
            chapter.url = String.valueOf(chapterId);
            chapter.number = item.optDouble("chapterNumber", -1);
            chapter.name = item.optString("name").trim();
            if (chapter.name.isEmpty()) {
                chapter.name = "Глава " + (chapter.number >= 0 ? trimNumber(chapter.number) : "?");
            }
            chapter.pageCount = Math.max(0, item.optInt("pageCount", 0));
            result.add(chapter);
        }
        result.sort((a, b) -> {
            int order = Integer.compare(a.number < 0 ? Integer.MAX_VALUE : (int) a.number,
                    b.number < 0 ? Integer.MAX_VALUE : (int) b.number);
            return order;
        });
        return result;
    }

    @Override
    public PhoneModels.Content load(PhoneModels.Title title, PhoneModels.Chapter chapter) throws Exception {
        int chapterId = parseInt(chapter.url);
        String query = "mutation($id:Int!){ fetchChapterPages(input:{chapterId:$id}) { pages } }";
        JSONObject variables = new JSONObject();
        variables.put("id", chapterId);
        JSONObject data = gql(query, variables);
        JSONObject payload = data.optJSONObject("fetchChapterPages");
        JSONArray pages = payload == null ? null : payload.optJSONArray("pages");
        if (pages == null || pages.length() == 0) {
            throw new Exception("Suwayomi не вернул страницы главы");
        }
        PhoneModels.Content content = new PhoneModels.Content();
        content.kind = "MANGA";
        for (int i = 0; i < pages.length(); i++) {
            String page = pages.optString(i);
            if (page.isEmpty()) continue;
            if (!page.startsWith("http")) {
                page = base + (page.startsWith("/") ? "" : "/") + page;
            }
            content.images.add(page);
        }
        content.pageCount = content.images.size();
        return content;
    }

    private JSONObject gql(String query, JSONObject variables) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("query", query);
        payload.put("variables", variables);
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json");
        headers.put("Content-Type", "application/json");
        String body = HttpText.postJson(base + "/api/graphql", payload.toString(), headers);
        JSONObject root = new JSONObject(body);
        JSONArray errors = root.optJSONArray("errors");
        if (errors != null && errors.length() > 0) {
            JSONObject first = errors.optJSONObject(0);
            throw new Exception(first == null ? "Ошибка Suwayomi" : first.optString("message", "Ошибка Suwayomi"));
        }
        JSONObject data = root.optJSONObject("data");
        if (data == null) throw new Exception("Suwayomi вернул пустой ответ");
        return data;
    }

    private static int parseInt(String value) throws Exception {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            throw new Exception("Некорректный ID Suwayomi");
        }
    }

    private static String trimNumber(double value) {
        if (value == Math.floor(value)) return String.valueOf((long) value);
        return String.valueOf(value);
    }
}
