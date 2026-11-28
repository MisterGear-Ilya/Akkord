package dev.akkord.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Викитека: свободные книги и классика. Работает через MediaWiki API. */
final class WikisourceAdapter implements SourceAdapter {
    private final String language;
    private final String site;
    private final String api;
    private final String id;
    private final String name;
    private final Map<String, List<Part>> cache = new ConcurrentHashMap<>();

    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
            "содержание", "примечания", "литература", "ссылки", "источники",
            "навигация", "библиография", "комментарии", "приложение", "оглавление",
            "notes", "references", "sources", "links", "navigation", "bibliography",
            "contents", "see also", "external links"
    ));

    WikisourceAdapter(String language) {
        this(
                language,
                "ru".equals(language) ? "wikisource" : "wikisource-" + language,
                "ru".equals(language) ? "Викитека (RU)" : "Wikisource (EN)",
                "https://" + language + ".wikisource.org",
                "https://" + language + ".wikisource.org/w/api.php"
        );
    }

    WikisourceAdapter(String language, String id, String name, String site, String api) {
        this.language = language;
        this.id = id;
        this.name = name;
        this.site = site == null || site.isEmpty()
                ? "https://" + language + ".wikisource.org"
                : site.replaceAll("/+$", "");
        this.api = api == null || api.isEmpty()
                ? this.site + "/w/api.php"
                : api.replaceAll("/+$", "");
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
        return language;
    }

    @Override
    public String description() {
        return "Свободные книги и классика из Викитеки. Текст открывается по главам.";
    }

    @Override
    public List<PhoneModels.Title> popular(int page) throws Exception {
        return search("ru".equals(language) ? "incategory:\"Романы\"" : "incategory:\"Novels\"", page);
    }

    @Override
    public List<PhoneModels.Title> search(String query, int page) throws Exception {
        String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) clean = "ru".equals(language) ? "роман" : "novel";
        String url = api + "?action=query&list=search&srsearch=" + encode(clean)
                + "&srlimit=32&sroffset=" + (Math.max(0, page) * 32)
                + "&srnamespace=0&format=json&formatversion=2";
        JSONObject root = new JSONObject(HttpText.get(url, headers()));
        JSONObject queryObject = root.optJSONObject("query");
        JSONArray search = queryObject == null ? null : queryObject.optJSONArray("search");
        List<PhoneModels.Title> items = new ArrayList<>();
        if (search == null) return items;
        for (int i = 0; i < search.length(); i++) {
            JSONObject item = search.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("title").trim();
            if (name.isEmpty()) continue;
            if (name.startsWith("Автор:") || name.startsWith("Категория:")
                    || name.startsWith("Author:") || name.startsWith("Category:")) continue;
            if (name.length() > 180) continue;
            PhoneModels.Title title = new PhoneModels.Title();
            title.id = id() + ":" + name;
            title.sourceId = id();
            title.url = name;
            title.title = name;
            title.kind = "BOOK";
            title.format = "BOOK";
            String snippet = Jsoup.parse(item.optString("snippet")).text().trim();
            title.description = snippet;
            items.add(title);
        }
        return items;
    }

    @Override
    public List<PhoneModels.Chapter> chapters(PhoneModels.Title title) throws Exception {
        String html = fetchHtml(title.url);
        List<Part> direct = parseParts(html);
        List<String> subpages = subpageLinks(html, title.url);
        if (!subpages.isEmpty() && textLength(direct) < 800) {
            List<PhoneModels.Chapter> chapters = new ArrayList<>();
            for (int i = 0; i < subpages.size(); i++) {
                String subpage = subpages.get(i);
                PhoneModels.Chapter chapter = new PhoneModels.Chapter();
                chapter.id = title.id + "/" + i;
                chapter.url = subpage + "#0";
                chapter.number = i + 1;
                chapter.name = leafName(subpage);
                chapter.pageCount = 0;
                chapters.add(chapter);
            }
            if (!chapters.isEmpty()) return chapters;
        }
        List<Part> parts = parts(title.url);
        List<PhoneModels.Chapter> chapters = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            PhoneModels.Chapter chapter = new PhoneModels.Chapter();
            chapter.id = title.id + "/" + i;
            chapter.url = title.url + "#" + i;
            chapter.number = i + 1;
            chapter.name = part.title;
            chapter.pageCount = part.blocks.size();
            chapters.add(chapter);
        }
        return chapters;
    }

    @Override
    public PhoneModels.Content load(PhoneModels.Title title, PhoneModels.Chapter chapter) throws Exception {
        int index = 0;
        try {
            index = Integer.parseInt(chapter.url.substring(chapter.url.lastIndexOf('#') + 1));
        } catch (Exception ignored) {
        }
        String page = chapter.url.contains("#")
                ? chapter.url.substring(0, chapter.url.lastIndexOf('#'))
                : chapter.url;
        List<Part> parts;
        if (!page.equals(title.url)) {
            parts = parseParts(fetchHtml(page));
        } else {
            parts = parts(page);
        }
        if (index < 0 || index >= parts.size()) {
            if (!parts.isEmpty()) index = 0;
            else throw new Exception("Глава Викитеки не найдена");
        }
        PhoneModels.Content content = new PhoneModels.Content();
        content.kind = "BOOK";
        content.blocks = new ArrayList<>(parts.get(index).blocks);
        content.pageCount = content.blocks.size();
        return content;
    }

    private List<Part> parts(String page) {
        return cache.computeIfAbsent(page, key -> {
            try {
                List<Part> parts = parseParts(fetchHtml(key));
                if (parts.isEmpty()) throw new Exception("На странице нет текста");
                return parts;
            } catch (Exception error) {
                throw new RuntimeException(error);
            }
        });
    }

    private static String leafName(String page) {
        String[] segments = page.split("/");
        if (segments.length >= 2) {
            String parent = segments[segments.length - 2];
            String leaf = segments[segments.length - 1];
            if (parent.length() <= 40) return parent + " / " + leaf;
            return leaf;
        }
        return page;
    }

    private String fetchHtml(String page) throws Exception {
        String url = api + "?action=parse&page=" + encode(page)
                + "&prop=text&format=json&formatversion=2&disableeditsection=1&disabletoc=1";
        JSONObject root = new JSONObject(HttpText.get(url, headers()));
        JSONObject parse = root.optJSONObject("parse");
        String html = parse == null ? "" : parse.optString("text");
        if (html.isEmpty()) throw new Exception("Викитека не отдала текст страницы");
        return html;
    }

    private static List<String> subpageLinks(String html, String page) {
        Document doc = Jsoup.parse(html);
        List<String> all = new ArrayList<>();
        for (Element anchor : doc.select("div.mw-parser-output a[title]")) {
            String title = anchor.attr("title").trim();
            if (title.isEmpty() || title.equals(page)) continue;
            if (!title.startsWith(page + "/")) continue;
            if (!all.contains(title)) all.add(title);
        }
        List<String> leaves = new ArrayList<>();
        for (String candidate : all) {
            boolean parent = false;
            for (String other : all) {
                if (!other.equals(candidate) && other.startsWith(candidate + "/")) {
                    parent = true;
                    break;
                }
            }
            if (!parent) leaves.add(candidate);
        }
        return leaves.size() > 120 ? leaves.subList(0, 120) : leaves;
    }

    private static int textLength(List<Part> parts) {
        int size = 0;
        for (Part part : parts) size += textLength(part);
        return size;
    }

    private static int textLength(Part part) {
        int size = 0;
        for (PhoneModels.Block block : part.blocks) {
            if (!"HEADING".equals(block.type)) size += block.text == null ? 0 : block.text.length();
        }
        return size;
    }

    private List<Part> parseParts(String html) {
        Document doc = Jsoup.parse(html);
        doc.select("style, script, sup.reference, .mw-editsection, .navbox, .infobox, " +
                ".ws-noexport, .licenseContainer, table, .mw-empty-elt").remove();
        Element root = doc.selectFirst("div.mw-parser-output");
        if (root == null) root = doc.body();
        if (root == null) return new ArrayList<>();

        List<Part> parts = new ArrayList<>();
        String currentTitle = null;
        List<PhoneModels.Block> blocks = new ArrayList<>();
        Elements elements = root.select("h2, h3, h4, p, blockquote");
        for (Element element : elements) {
            if (element.parents().stream().anyMatch(parent ->
                    parent.hasClass("navbox") || parent.hasClass("infobox"))) continue;
            String tag = element.tagName();
            if ("h2".equals(tag) || "h3".equals(tag) || "h4".equals(tag)) {
                String heading = element.text().replaceAll("\\[.*?]", "").trim();
                if (heading.isEmpty() || SKIP.contains(heading.toLowerCase())) continue;
                flush(parts, currentTitle, blocks);
                blocks = new ArrayList<>();
                currentTitle = heading.length() > 90 ? heading.substring(0, 90) : heading;
                blocks.add(new PhoneModels.Block("HEADING", heading));
            } else if ("blockquote".equals(tag)) {
                String text = element.text().trim();
                if (text.length() >= 2) blocks.add(new PhoneModels.Block("QUOTE", text));
            } else {
                String text = element.text().replace('\u00A0', ' ')
                        .replaceAll("[ \\t]+", " ").trim();
                if (text.length() < 2 || SKIP.contains(text.toLowerCase())) continue;
                blocks.add(new PhoneModels.Block("PARAGRAPH", text));
            }
        }
        flush(parts, currentTitle, blocks);
        if (parts.isEmpty()) {
            String flat = root.text().trim();
            if (!flat.isEmpty()) return splitPlain(flat);
        }
        return parts;
    }

    private static void flush(List<Part> parts, String title, List<PhoneModels.Block> blocks) {
        if (blocks.isEmpty()) return;
        String name = title == null || title.trim().isEmpty() ? "Текст" : title;
        parts.add(new Part(name, new ArrayList<>(blocks)));
    }

    private static List<Part> splitPlain(String text) {
        List<Part> parts = new ArrayList<>();
        List<PhoneModels.Block> blocks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String paragraph : text.split("\\n\\s*\\n")) {
            String clean = paragraph.replaceAll("\\s+", " ").trim();
            if (clean.isEmpty()) continue;
            if (current.length() > 0 && current.length() + clean.length() > 4200) {
                blocks.add(new PhoneModels.Block("PARAGRAPH", current.toString()));
                parts.add(new Part("Часть " + (parts.size() + 1), new ArrayList<>(blocks)));
                blocks = new ArrayList<>();
                current = new StringBuilder();
            }
            if (current.length() > 0) current.append(' ');
            current.append(clean);
        }
        if (current.length() > 0) blocks.add(new PhoneModels.Block("PARAGRAPH", current.toString()));
        if (!blocks.isEmpty()) parts.add(new Part("Часть " + (parts.size() + 1), blocks));
        return parts;
    }

    private Map<String, String> headers() {
        Map<String, String> headers = new java.util.HashMap<>();
        headers.put("Accept", "application/json");
        headers.put("Referer", site + "/");
        headers.put("User-Agent", "Akkord-Mobile/6.0 (Android reader)");
        return headers;
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8.name())
                    .replace("+", "%20");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static final class Part {
        final String title;
        final List<PhoneModels.Block> blocks;

        Part(String title, List<PhoneModels.Block> blocks) {
            this.title = title;
            this.blocks = blocks;
        }
    }
}
