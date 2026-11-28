package dev.akkord.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** ReManga API v2 прямо с телефона: русская манга, манхва и маньхуа. */
final class RemangaAdapter implements SourceAdapter {
    private static final String DEFAULT_SITE = "https://remanga.org";
    private static final String DEFAULT_API = "https://api.remanga.org/api/v2";
    private static final int PAGE_SIZE = 24;

    private final String id;
    private final String name;
    private final String site;
    private final String api;

    RemangaAdapter() {
        this("remanga", "Remanga", DEFAULT_SITE, DEFAULT_API);
    }

    RemangaAdapter(String id, String name, String site, String api) {
        this.id = id;
        this.name = name;
        this.site = site == null || site.isEmpty() ? DEFAULT_SITE : site.replaceAll("/+$", "");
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
        return "ru";
    }

    @Override
    public String description() {
        return "Русскоязычная манга и манхва. Каталог, главы и картинки загружаются прямо на телефон.";
    }

    @Override
    public List<PhoneModels.Title> popular(int page) throws Exception {
        String url = api + "/search/catalog/?page=" + (Math.max(0, page) + 1)
                + "&count=" + PAGE_SIZE + "&ordering=-views&content=manga";
        return parseCatalog(get(url));
    }

    @Override
    public List<PhoneModels.Title> search(String query, int page) throws Exception {
        String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) return popular(page);
        String url = api + "/search/?query=" + encode(clean)
                + "&field=titles&page=" + (Math.max(0, page) + 1) + "&count=" + PAGE_SIZE;
        return parseCatalog(get(url));
    }

    private List<PhoneModels.Title> parseCatalog(String raw) throws Exception {
        JSONArray items = resultArray(new JSONObject(raw));
        List<PhoneModels.Title> result = new ArrayList<>();
        if (items == null) return result;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String dir = item.optString("dir").trim();
            if (dir.isEmpty() || item.optBoolean("is_forbidden")) continue;
            String name = firstNonEmpty(item.optString("rus_name"), item.optString("main_name"),
                    item.optString("en_name"), dir);
            PhoneModels.Title title = new PhoneModels.Title();
            title.id = "remanga:" + dir;
            title.sourceId = id();
            title.url = dir;
            title.title = name;
            title.kind = "MANGA";
            title.format = formatFromType(item.opt("type"));
            title.cover = normalizeUrl(firstNonEmpty(imageValue(item.opt("img")), imageValue(item.opt("cover"))));
            title.author = creatorNames(item.opt("creators"));
            String description = item.optString("description").trim();
            if (description.isEmpty()) {
                String type = typeName(item.opt("type"));
                String year = item.optString("issue_year").trim();
                String rating = item.optString("avg_rating").trim();
                StringBuilder note = new StringBuilder();
                if (!type.isEmpty()) note.append(type);
                if (!year.isEmpty() && !"0".equals(year)) {
                    if (note.length() > 0) note.append(" · ");
                    note.append(year);
                }
                if (!rating.isEmpty() && !"0.0".equals(rating)) {
                    if (note.length() > 0) note.append(" · ");
                    note.append("★ ").append(rating);
                }
                description = note.toString();
            }
            title.description = description;
            result.add(title);
        }
        return result;
    }

    @Override
    public List<PhoneModels.Chapter> chapters(PhoneModels.Title title) throws Exception {
        String dir = titleDir(title);
        JSONObject root = new JSONObject(get(api + "/titles/" + encode(dir) + "/"));
        JSONObject info = root.optJSONObject("content");
        if (info == null) info = root;
        JSONArray branches = branches(info.opt("branches"));
        if (branches == null || branches.length() == 0) {
            throw new Exception("Remanga не вернула ветки перевода для этого тайтла");
        }
        JSONObject best = null;
        int bestCount = -1;
        for (int i = 0; i < branches.length(); i++) {
            JSONObject branch = branches.optJSONObject(i);
            if (branch == null) continue;
            int count = firstInt(branch, "count_chapters", "chapters_count", "chapters");
            if (count > bestCount) {
                bestCount = count;
                best = branch;
            }
        }
        if (best == null) throw new Exception("Remanga не вернула главы");
        String branchId = firstNonEmpty(best.optString("id"), best.optString("branch_id"));
        if (branchId.isEmpty()) throw new Exception("Remanga не вернула номер ветки");

        List<PhoneModels.Chapter> result = new ArrayList<>();
        for (int page = 1; page <= 10; page++) {
            String url = api + "/titles/chapters/?branch_id=" + encode(branchId)
                    + "&ordering=index&page=" + page + "&count=50&user_data=1";
            JSONArray content = resultArray(new JSONObject(get(url)));
            if (content == null || content.length() == 0) break;
            for (int i = 0; i < content.length(); i++) {
                PhoneModels.Chapter chapter = mapChapter(content.optJSONObject(i), title);
                if (chapter != null) result.add(chapter);
            }
            if (content.length() < 50) break;
        }
        result.sort((a, b) -> {
            int byVolume = Double.compare(a.volume, b.volume);
            if (byVolume != 0) return byVolume;
            return Double.compare(a.number, b.number);
        });
        return result;
    }

    private PhoneModels.Chapter mapChapter(JSONObject item, PhoneModels.Title title) {
        if (item == null) return null;
        if (item.optBoolean("is_hidden") || item.optBoolean("is_deleted") || item.optBoolean("is_paid")) return null;
        String idValue = item.optString("id").trim();
        if (idValue.isEmpty()) return null;
        double number = parseDouble(item.optString("chapter"), -1);
        if (number < 0) number = parseDouble(item.optString("index"), -1);
        if (number < 0) number = parseDouble(idValue, -1);
        PhoneModels.Chapter chapter = new PhoneModels.Chapter();
        chapter.id = title.id + "/" + idValue;
        chapter.url = idValue;
        chapter.number = number;
        chapter.volume = parseDouble(item.optString("tome"), -1);
        String extra = item.optString("name").trim();
        chapter.name = "Глава " + trimNumber(number) + (extra.isEmpty() ? "" : " — " + extra);
        chapter.pageCount = 0;
        return chapter;
    }

    @Override
    public PhoneModels.Content load(PhoneModels.Title title, PhoneModels.Chapter chapter) throws Exception {
        JSONObject root = new JSONObject(get(api + "/titles/chapters/" + encode(chapter.url) + "/"));
        JSONObject content = root.optJSONObject("content");
        if (content == null) content = root;
        List<JSONObject> images = new ArrayList<>();
        collectImages(content.opt("pages"), images);
        if (images.isEmpty()) throw new Exception("В главе нет картинок (возможно, она платная)");
        images.sort((a, b) -> {
            long left = parseLong(a.optString("id"), Long.MAX_VALUE);
            long right = parseLong(b.optString("id"), Long.MAX_VALUE);
            return Long.compare(left, right);
        });
        PhoneModels.Content result = new PhoneModels.Content();
        result.kind = "MANGA";
        for (JSONObject image : images) {
            String link = firstNonEmpty(image.optString("link"), image.optString("url"), image.optString("src"));
            String normalized = normalizeUrl(link);
            if (!normalized.isEmpty() && !result.images.contains(normalized)) result.images.add(normalized);
        }
        if (result.images.isEmpty()) throw new Exception("Remanga не вернула ссылки на страницы");
        return result;
    }

    private static void collectImages(Object value, List<JSONObject> out) {
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) collectImages(array.opt(i), out);
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            if (!firstNonEmpty(object.optString("link"), object.optString("url"), object.optString("src")).isEmpty()) {
                out.add(object);
            }
            JSONArray names = object.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectImages(object.opt(names.optString(i)), out);
                }
            }
        }
    }

    private static JSONArray branches(Object value) {
        if (value instanceof JSONArray) return (JSONArray) value;
        if (value instanceof JSONObject) {
            JSONArray array = new JSONArray();
            array.put(value);
            return array;
        }
        return null;
    }

    private static JSONArray resultArray(JSONObject root) {
        JSONArray results = root.optJSONArray("results");
        if (results != null) return results;
        return root.optJSONArray("content");
    }

    private String get(String url) throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json");
        headers.put("Origin", site);
        headers.put("Referer", site + "/");
        headers.put("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.7");
        return HttpText.get(url, headers);
    }

    private static String titleDir(PhoneModels.Title title) {
        String raw = title.url == null || title.url.trim().isEmpty()
                ? title.id.replaceFirst("^remanga:", "")
                : title.url;
        try {
            String path = new URI(raw).getPath();
            if (path != null && !path.isEmpty()) raw = path;
        } catch (Exception ignored) {
        }
        raw = raw.replaceAll("/+$", "");
        String segment = raw.contains("/") ? raw.substring(raw.lastIndexOf('/') + 1) : raw;
        try {
            return URLDecoder.decode(segment, StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
            return segment;
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String imageValue(Object value) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (String key : new String[]{"high", "mid", "low", "url", "original"}) {
                String found = object.optString(key).trim();
                if (!found.isEmpty()) return found;
            }
            return "";
        }
        return value instanceof String ? ((String) value).trim() : "";
    }

    private static String creatorNames(Object value) {
        List<String> names = new ArrayList<>();
        collectCreators(value, names);
        return Text.join(", ", names);
    }

    private static void collectCreators(Object value, List<String> names) {
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) collectCreators(array.opt(i), names);
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String name = object.optString("name").trim();
            if (!name.isEmpty() && !names.contains(name)) names.add(name);
            JSONArray keys = object.names();
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    String key = keys.optString(i);
                    if (!"name".equals(key)) collectCreators(object.opt(key), names);
                }
            }
        }
    }

    private static String typeName(Object value) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            return firstNonEmpty(object.optString("name"), object.optString("id"));
        }
        return value instanceof String ? ((String) value).trim() : "";
    }

    private static String formatFromType(Object value) {
        String type = typeName(value).toLowerCase();
        switch (type) {
            case "1":
            case "manga":
            case "манга":
                return "MANGA";
            case "2":
            case "manhwa":
            case "манхва":
                return "MANHWA";
            case "3":
            case "manhua":
            case "маньхуа":
                return "MANHUA";
            case "webtoon":
            case "вебтун":
                return "WEBTOON";
            case "4":
            case "5":
            case "6":
            case "7":
            case "comic":
            case "комикс":
                return "COMIC";
            default:
                return "UNKNOWN";
        }
    }

    private String normalizeUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return "";
        if (value.startsWith("https://")) return value;
        if (value.startsWith("http://")) return "https://" + value.substring(7);
        if (value.startsWith("//")) return "https:" + value;
        if (value.startsWith("/")) return site + value;
        if (value.startsWith("media/")) return site + "/" + value;
        return site + "/media/" + value;
    }

    private static int firstInt(JSONObject object, String... keys) {
        for (String key : keys) {
            int value = object.optInt(key, Integer.MIN_VALUE);
            if (value != Integer.MIN_VALUE) return value;
        }
        return 0;
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return "";
    }

    private static double parseDouble(String value, double fallback) {
        try {
            return Double.parseDouble(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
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
