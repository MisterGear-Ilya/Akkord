package dev.akkord.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Project Gutenberg через Gutendex. Книга скачивается на телефон и делится на части. */
final class GutenbergAdapter implements SourceAdapter {
    private static final String DEFAULT_SITE = "https://www.gutenberg.org";
    private static final String DEFAULT_API = "https://gutendex.com/books";
    private static final Pattern HEADING = Pattern.compile(
            "^(CHAPTER|CHAP\\.|PART|BOOK|VOLUME|ACT|SCENE|CANTO|ГЛАВА|ЧАСТЬ|КНИГА)\\b.*",
            Pattern.CASE_INSENSITIVE);

    private final File booksDir;
    private final String id;
    private final String name;
    private final String site;
    private final String api;
    private final Map<String, List<Part>> partsCache = new ConcurrentHashMap<>();

    GutenbergAdapter(File booksDir) {
        this(booksDir, "gutenberg", "Project Gutenberg", DEFAULT_SITE, DEFAULT_API);
    }

    GutenbergAdapter(File booksDir, String id, String name, String site, String api) {
        this.booksDir = booksDir;
        this.id = id;
        this.name = name;
        this.site = site == null || site.isEmpty() ? DEFAULT_SITE : site.replaceAll("/+$", "");
        this.api = api == null || api.isEmpty() ? DEFAULT_API : api.replaceAll("/+$", "");
        //noinspection ResultOfMethodCallIgnored
        this.booksDir.mkdirs();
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
        return "en";
    }

    @Override
    public String description() {
        return "Тысячи книг в общественном достоянии. Книга скачивается на телефон и делится на главы.";
    }

    @Override
    public List<PhoneModels.Title> popular(int page) throws Exception {
        return catalog(api + "/?sort=popular&page=" + (Math.max(0, page) + 1));
    }

    @Override
    public List<PhoneModels.Title> search(String query, int page) throws Exception {
        String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) return popular(page);
        return catalog(api + "/?search=" + urlEncode(clean)
                + "&page=" + (Math.max(0, page) + 1));
    }

    private List<PhoneModels.Title> catalog(String url) throws Exception {
        JSONObject root = new JSONObject(HttpText.get(url, headers()));
        JSONArray results = root.optJSONArray("results");
        List<PhoneModels.Title> items = new ArrayList<>();
        if (results == null) return items;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            int gid = item.optInt("id", 0);
            String name = item.optString("title").trim();
            if (gid <= 0 || name.isEmpty()) continue;
            PhoneModels.Title title = new PhoneModels.Title();
            title.id = "gutenberg:" + gid;
            title.sourceId = id();
            title.url = String.valueOf(gid);
            title.title = name;
            title.kind = "BOOK";
            title.format = "BOOK";
            title.cover = site + "/cache/epub/" + gid + "/pg" + gid + ".cover.medium.jpg";
            JSONArray authors = item.optJSONArray("authors");
            List<String> authorNames = new ArrayList<>();
            if (authors != null) {
                for (int a = 0; a < authors.length(); a++) {
                    JSONObject author = authors.optJSONObject(a);
                    String authorName = author == null ? "" : author.optString("name").trim();
                    if (!authorName.isEmpty() && !authorNames.contains(authorName)) authorNames.add(authorName);
                }
            }
            title.author = Text.join(", ", authorNames);
            JSONArray subjects = item.optJSONArray("subjects");
            List<String> notes = new ArrayList<>();
            if (subjects != null) {
                for (int s = 0; s < subjects.length() && notes.size() < 8; s++) {
                    String subject = subjects.optString(s).trim();
                    if (!subject.isEmpty()) notes.add(subject);
                }
            }
            title.description = Text.join(" · ", notes);
            items.add(title);
        }
        return items;
    }

    @Override
    public List<PhoneModels.Chapter> chapters(PhoneModels.Title title) throws Exception {
        List<Part> parts = parts(title);
        List<PhoneModels.Chapter> chapters = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            PhoneModels.Chapter chapter = new PhoneModels.Chapter();
            chapter.id = title.id + "/" + i;
            chapter.url = String.valueOf(i);
            chapter.number = i + 1;
            chapter.name = part.title;
            chapter.pageCount = part.blocks.size();
            chapters.add(chapter);
        }
        return chapters;
    }

    @Override
    public PhoneModels.Content load(PhoneModels.Title title, PhoneModels.Chapter chapter) throws Exception {
        int index;
        try {
            index = Integer.parseInt(chapter.url);
        } catch (Exception ignored) {
            index = 0;
        }
        List<Part> parts = parts(title);
        if (index < 0 || index >= parts.size()) throw new Exception("Часть книги не найдена");
        PhoneModels.Content content = new PhoneModels.Content();
        content.kind = "BOOK";
        for (String paragraph : parts.get(index).blocks) {
            boolean heading = HEADING.matcher(paragraph).matches()
                    || (paragraph.length() < 70 && paragraph.equals(paragraph.toUpperCase()));
            content.blocks.add(new PhoneModels.Block(heading ? "HEADING" : "PARAGRAPH", paragraph));
        }
        return content;
    }

    private List<Part> parts(PhoneModels.Title title) throws Exception {
        String id = title.url == null || title.url.trim().isEmpty()
                ? title.id.replaceFirst("^gutenberg:", "")
                : title.url;
        return partsCache.computeIfAbsent(id, key -> {
            try {
                return split(strip(bookText(key)));
            } catch (Exception error) {
                throw new RuntimeException(error);
            }
        });
    }

    private String bookText(String id) throws Exception {
        File cache = new File(booksDir, "gutenberg-" + id + ".txt");
        if (cache.isFile() && cache.length() > 1024) {
            try (InputStream input = new FileInputStream(cache)) {
                return new String(readAll(input), StandardCharsets.UTF_8);
            }
        }
        String[] candidates = {
                site + "/cache/epub/" + id + "/pg" + id + ".txt",
                site + "/files/" + id + "/" + id + "-0.txt",
        };
        Exception last = null;
        for (String url : candidates) {
            try {
                String text = HttpText.get(url, headers());
                if (text != null && text.length() > 1024) {
                    try (FileOutputStream output = new FileOutputStream(cache)) {
                        output.write(text.getBytes(StandardCharsets.UTF_8));
                    }
                    return text;
                }
            } catch (Exception error) {
                last = error;
            }
        }
        throw last == null ? new Exception("Не удалось скачать книгу") : last;
    }

    private static byte[] readAll(InputStream input) throws Exception {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
        return output.toByteArray();
    }

    private static String strip(String raw) {
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        int start = text.indexOf("*** START OF");
        int end = text.lastIndexOf("*** END OF");
        if (start >= 0 && end > start) {
            int after = text.indexOf('\n', start);
            text = text.substring(after > 0 ? after + 1 : start, end);
        }
        return text;
    }

    private static List<Part> split(String raw) {
        List<String> paragraphs = new ArrayList<>();
        for (String chunk : raw.split("\n\\s*\n")) {
            String clean = chunk.replaceAll("[ \\t]+", " ").replace('\n', ' ').trim();
            if (clean.length() < 2) continue;
            if (clean.startsWith("***")) continue;
            paragraphs.add(clean);
        }
        if (paragraphs.isEmpty()) {
            String clean = raw.replaceAll("\\s+", " ").trim();
            paragraphs.add(clean);
        }
        List<Part> parts = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int size = 0;
        int partIndex = 0;
        for (String paragraph : paragraphs) {
            if (!current.isEmpty() && size + paragraph.length() > 4200) {
                parts.add(new Part(partTitle(current, ++partIndex), current));
                current = new ArrayList<>();
                size = 0;
            }
            current.add(paragraph);
            size += paragraph.length();
            if (parts.size() >= 400) break;
        }
        if (!current.isEmpty()) parts.add(new Part(partTitle(current, ++partIndex), current));
        if (parts.isEmpty()) parts.add(new Part("Книга", paragraphs));
        return parts;
    }

    private static String partTitle(List<String> paragraphs, int index) {
        String first = paragraphs.isEmpty() ? "" : paragraphs.get(0);
        if (first.length() <= 90 && HEADING.matcher(first).matches()) return first;
        if (first.length() <= 60 && first.equals(first.toUpperCase())) return first;
        return "Часть " + index;
    }

    private Map<String, String> headers() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json,text/plain,*/*");
        headers.put("Referer", site + "/");
        return headers;
    }

    private static String urlEncode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static final class Part {
        final String title;
        final List<String> blocks;

        Part(String title, List<String> blocks) {
            this.title = title;
            this.blocks = new ArrayList<>(blocks);
        }
    }
}
