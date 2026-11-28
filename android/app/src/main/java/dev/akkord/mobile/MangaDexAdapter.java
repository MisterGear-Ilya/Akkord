package dev.akkord.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** MangaDex API v5 прямо с телефона. */
final class MangaDexAdapter implements SourceAdapter {
    private static final String DEFAULT_API = "https://api.mangadex.org";
    private static final int PAGE_SIZE = 24;
    private static final Object RATE_LOCK = new Object();
    private static long lastRequestAt = 0L;

    private final String id;
    private final String name;
    private final String api;

    MangaDexAdapter() {
        this("mangadex", "MangaDex", DEFAULT_API);
    }

    MangaDexAdapter(String id, String name, String api) {
        this.id = id;
        this.name = name;
        this.api = api == null || api.isEmpty() ? DEFAULT_API : api.replaceAll("/+$", "");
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
        return "multi";
    }

    @Override
    public String description() {
        return "Многоязычная манга, манхва и маньхуа. Официальный API, чтение и скачивание на телефон.";
    }

    @Override
    public List<PhoneModels.Title> popular(int page) throws Exception {
        return catalog(buildListUrl(page, null, "followedCount"));
    }

    @Override
    public List<PhoneModels.Title> search(String query, int page) throws Exception {
        String clean = query == null ? "" : query.trim();
        if (clean.length() < 2) return new ArrayList<>();
        return catalog(buildListUrl(page, clean, "relevance"));
    }

    private String buildListUrl(int page, String query, String order) {
        int safePage = Math.max(0, page);
        StringBuilder url = new StringBuilder(api).append("/manga?limit=").append(PAGE_SIZE)
                .append("&offset=").append(safePage * PAGE_SIZE)
                .append("&includes%5B%5D=cover_art")
                .append("&includes%5B%5D=author")
                .append("&contentRating%5B%5D=safe")
                .append("&contentRating%5B%5D=suggestive")
                .append("&order%5B").append(encode(order)).append("%5D=desc");
        if (query != null && !query.trim().isEmpty()) url.append("&title=").append(encode(query));
        return url.toString();
    }

    private List<PhoneModels.Title> catalog(String url) throws Exception {
        String body = get(url);
        JSONObject root = new JSONObject(body);
        JSONArray data = root.optJSONArray("data");
        if (data == null) return new ArrayList<>();
        JSONArray included = root.optJSONArray("included");
        Map<String, JSONObject> includedById = new HashMap<>();
        if (included != null) {
            for (int i = 0; i < included.length(); i++) {
                JSONObject item = included.optJSONObject(i);
                if (item != null) includedById.put(item.optString("id"), item);
            }
        }
        List<PhoneModels.Title> result = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            PhoneModels.Title title = mapTitle(item, includedById);
            if (title != null) result.add(title);
        }
        return result;
    }

    private PhoneModels.Title mapTitle(JSONObject item, Map<String, JSONObject> includedById) {
        if (item == null) return null;
        String id = item.optString("id");
        if (id.isEmpty()) return null;
        JSONObject attributes = item.optJSONObject("attributes");
        if (attributes == null) return null;
        String name = localized(attributes.optJSONObject("title"));
        if (name == null || name.trim().isEmpty()) return null;
        PhoneModels.Title title = new PhoneModels.Title();
        title.id = "mangadex:" + id;
        title.sourceId = id();
        title.url = id;
        title.title = name;
        title.kind = "MANGA";
        title.format = formatFromLanguage(attributes.optString("originalLanguage"));
        title.description = localized(attributes.optJSONObject("description"));
        JSONArray tags = attributes.optJSONArray("tags");
        if (tags != null) {
            List<String> genres = new ArrayList<>();
            for (int t = 0; t < tags.length(); t++) {
                JSONObject tag = tags.optJSONObject(t);
                String tagName = tag == null ? null : localized(tag.optJSONObject("attributes") == null
                        ? null : tag.optJSONObject("attributes").optJSONObject("name"));
                if (tagName != null && !tagName.trim().isEmpty() && genres.size() < 8) genres.add(tagName);
            }
            if (!genres.isEmpty()) title.description = (title.description == null ? "" : title.description + " · ") + Text.join(" · ", genres);
        }
        JSONArray relationships = item.optJSONArray("relationships");
        List<String> authors = new ArrayList<>();
        if (relationships != null) {
            for (int r = 0; r < relationships.length(); r++) {
                JSONObject relation = relationships.optJSONObject(r);
                if (relation == null) continue;
                String type = relation.optString("type");
                if ("author".equals(type)) {
                    JSONObject relAttributes = relation.optJSONObject("attributes");
                    if (relAttributes == null) {
                        JSONObject full = includedById.get(relation.optString("id"));
                        relAttributes = full == null ? null : full.optJSONObject("attributes");
                    }
                    String author = relAttributes == null ? "" : relAttributes.optString("name").trim();
                    if (!author.isEmpty() && !authors.contains(author)) authors.add(author);
                } else if ("cover_art".equals(type)) {
                    JSONObject relAttributes = relation.optJSONObject("attributes");
                    if (relAttributes == null) {
                        JSONObject full = includedById.get(relation.optString("id"));
                        relAttributes = full == null ? null : full.optJSONObject("attributes");
                    }
                    String fileName = relAttributes == null ? "" : relAttributes.optString("fileName");
                    if (!fileName.isEmpty()) {
                        title.cover = "https://uploads.mangadex.org/covers/" + id + "/" + fileName;
                    }
                }
            }
        }
        title.author = Text.join(", ", authors);
        return title;
    }

    @Override
    public List<PhoneModels.Chapter> chapters(PhoneModels.Title title) throws Exception {
        List<PhoneModels.Chapter> preferred = feed(title, true);
        if (!preferred.isEmpty()) return preferred;
        return feed(title, false);
    }

    private List<PhoneModels.Chapter> feed(PhoneModels.Title title, boolean localized) throws Exception {
        LinkedHashMap<String, PhoneModels.Chapter> found = new LinkedHashMap<>();
        for (int offset = 0; offset <= 1000; offset += 500) {
            StringBuilder url = new StringBuilder(api)
                    .append("/manga/").append(encode(title.url))
                    .append("/feed?limit=500&offset=").append(offset)
                    .append("&includes%5B%5D=scanlation_group")
                    .append("&contentRating%5B%5D=safe")
                    .append("&contentRating%5B%5D=suggestive")
                    .append("&order%5Bvolume%5D=asc")
                    .append("&order%5Bchapter%5D=asc");
            if (localized) {
                url.append("&translatedLanguage%5B%5D=ru")
                        .append("&translatedLanguage%5B%5D=en");
            }
            JSONObject root = new JSONObject(get(url.toString()));
            JSONArray data = root.optJSONArray("data");
            if (data == null || data.length() == 0) break;
            for (int i = 0; i < data.length(); i++) {
                PhoneModels.Chapter chapter = mapChapter(data.optJSONObject(i), title);
                if (chapter != null) found.putIfAbsent(chapter.id, chapter);
            }
            if (data.length() < 500) break;
        }
        List<PhoneModels.Chapter> result = new ArrayList<>(found.values());
        result.sort((a, b) -> {
            int byVolume = Double.compare(a.volume, b.volume);
            if (byVolume != 0) return byVolume;
            return Double.compare(a.number, b.number);
        });
        return result;
    }

    private PhoneModels.Chapter mapChapter(JSONObject item, PhoneModels.Title title) {
        if (item == null) return null;
        String chapterId = item.optString("id");
        JSONObject attributes = item.optJSONObject("attributes");
        if (chapterId.isEmpty() || attributes == null) return null;
        int pages = Math.max(0, parseInt(attributes.optString("pages"), 0));
        if (pages <= 0) return null;
        PhoneModels.Chapter chapter = new PhoneModels.Chapter();
        chapter.id = title.id + "/" + chapterId;
        chapter.url = chapterId;
        chapter.number = parseDouble(attributes.optString("chapter"), -1);
        chapter.volume = parseDouble(attributes.optString("volume"), -1);
        chapter.pageCount = pages;
        String name = "Глава " + trimNumber(chapter.number);
        String extra = attributes.optString("title").trim();
        if (!extra.isEmpty()) name += " — " + extra;
        chapter.name = name;
        JSONArray relationships = item.optJSONArray("relationships");
        if (relationships != null) {
            for (int i = 0; i < relationships.length(); i++) {
                JSONObject relation = relationships.optJSONObject(i);
                if (relation != null && "scanlation_group".equals(relation.optString("type"))) {
                    JSONObject attrs = relation.optJSONObject("attributes");
                    String group = attrs == null ? "" : attrs.optString("name").trim();
                    if (!group.isEmpty()) chapter.name += " · " + group;
                    break;
                }
            }
        }
        return chapter;
    }

    @Override
    public PhoneModels.Content load(PhoneModels.Title title, PhoneModels.Chapter chapter) throws Exception {
        JSONObject root = new JSONObject(get(api + "/at-home/server/" + encode(chapter.url)));
        String base = root.optString("baseUrl");
        JSONObject data = root.optJSONObject("chapter");
        if (base.isEmpty() || data == null) throw new Exception("MangaDex не вернул сервер изображений");
        String hash = data.optString("hash");
        JSONArray files = data.optJSONArray("data");
        if (hash.isEmpty() || files == null || files.length() == 0) {
            throw new Exception("В этой главе MangaDex нет страниц");
        }
        PhoneModels.Content content = new PhoneModels.Content();
        content.kind = "MANGA";
        for (int i = 0; i < files.length(); i++) {
            String file = files.optString(i);
            if (!file.isEmpty()) content.images.add(base + "/data/" + hash + "/" + file);
        }
        return content;
    }

    private static String get(String url) throws Exception {
        synchronized (RATE_LOCK) {
            long now = System.currentTimeMillis();
            long wait = lastRequestAt + 220L - now;
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            lastRequestAt = System.currentTimeMillis();
        }
        String body = HttpText.get(url, headers());
        String clean = body == null ? "" : body.trim();
        if (!clean.startsWith("{") && !clean.startsWith("[")) {
            throw new Exception("MangaDex вернул не JSON. Проверь интернет или VPN.");
        }
        return body;
    }

    private static Map<String, String> headers() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json");
        headers.put("User-Agent", "Akkord-Mobile/6.0 (Android)");
        return headers;
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String localized(JSONObject names) {
        if (names == null) return null;
        String[] order = {"ru", "en", "ja-ro", "ja", "ko", "zh", "zh-hk"};
        for (String key : order) {
            String value = names.optString(key).trim();
            if (!value.isEmpty()) return value;
        }
        java.util.Iterator<String> keys = names.keys();
        while (keys.hasNext()) {
            String value = names.optString(keys.next()).trim();
            if (!value.isEmpty()) return value;
        }
        return null;
    }

    private static String formatFromLanguage(String lang) {
        if (lang == null) return "UNKNOWN";
        switch (lang.toLowerCase()) {
            case "ko":
                return "MANHWA";
            case "zh":
            case "zh-hk":
            case "zh-tw":
                return "MANHUA";
            case "ja":
                return "MANGA";
            default:
                return "UNKNOWN";
        }
    }

    private static double parseDouble(String value, double fallback) {
        try {
            return Double.parseDouble(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static String trimNumber(double value) {
        if (value < 0) return "?";
        if (value == Math.floor(value)) return String.valueOf((long) value);
        return String.valueOf(value);
    }
}
