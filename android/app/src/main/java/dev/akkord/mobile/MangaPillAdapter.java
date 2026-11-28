package dev.akkord.mobile;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** MangaPill — англоязычная манга с прямыми страницами. */
final class MangaPillAdapter implements SourceAdapter {
    private static final String SITE = "https://mangapill.com";
    private static final Pattern NUMBER = Pattern.compile("(?i)(?:chapter|ch\\.?|глава)?\\s*([0-9]+(?:\\.[0-9]+)?)");

    @Override
    public String id() {
        return "mangapill";
    }

    @Override
    public String name() {
        return "MangaPill";
    }

    @Override
    public String lang() {
        return "en";
    }

    @Override
    public String description() {
        return "Англоязычная манга. Каталог, главы и страницы загружаются прямо на телефон.";
    }

    @Override
    public List<PhoneModels.Title> popular(int page) throws Exception {
        return catalog("q=&type=manga&page=" + (Math.max(0, page) + 1));
    }

    @Override
    public List<PhoneModels.Title> search(String query, int page) throws Exception {
        String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) return popular(page);
        return catalog("q=" + URLEncoder.encode(clean, StandardCharsets.UTF_8.name())
                + "&type=manga&page=" + (Math.max(0, page) + 1));
    }

    private List<PhoneModels.Title> catalog(String query) throws Exception {
        Document doc = fetch(SITE + "/search?" + query);
        LinkedHashMap<String, PhoneModels.Title> found = new LinkedHashMap<>();
        for (Element anchor : doc.select("a[href^=/manga/]")) {
            String href = anchor.attr("href").split("\\?")[0].split("#")[0];
            if (href.isEmpty() || href.chars().filter(ch -> ch == '/').count() < 3) continue;
            if (found.containsKey(href)) continue;
            Element container = anchor.parent();
            if (container == null) container = anchor;
            Element image = anchor.selectFirst("img");
            if (image == null) image = container.selectFirst("img");
            String title = firstNonEmpty(
                    container.selectFirst("div.font-black") == null ? "" : container.selectFirst("div.font-black").text(),
                    image == null ? "" : image.attr("alt"),
                    anchor.attr("title"),
                    anchor.text(),
                    titleFromSlug(href));
            PhoneModels.Title item = new PhoneModels.Title();
            item.id = "mangapill:" + href;
            item.sourceId = id();
            item.url = href;
            item.title = title;
            item.kind = "MANGA";
            item.format = "MANGA";
            item.cover = imageUrl(image);
            found.put(href, item);
        }
        return new ArrayList<>(found.values());
    }

    @Override
    public List<PhoneModels.Chapter> chapters(PhoneModels.Title title) throws Exception {
        Document doc = fetch(SITE + title.url);
        List<PhoneModels.Chapter> result = new ArrayList<>();
        LinkedHashMap<String, PhoneModels.Chapter> seen = new LinkedHashMap<>();
        for (Element anchor : doc.select("a[href^=/chapters/]")) {
            String href = anchor.attr("href").split("\\?")[0].split("#")[0];
            if (href.isEmpty() || seen.containsKey(href)) continue;
            String name = firstNonEmpty(anchor.attr("title"), anchor.text());
            if (name.isEmpty()) name = href.substring(href.lastIndexOf('/') + 1);
            double number = numberFrom(name, result.size() + 1);
            PhoneModels.Chapter chapter = new PhoneModels.Chapter();
            chapter.id = title.id + "/" + href.substring(href.lastIndexOf('/') + 1);
            chapter.url = href;
            chapter.name = name;
            chapter.number = number;
            chapter.volume = -1;
            result.add(chapter);
            seen.put(href, chapter);
        }
        result.sort((a, b) -> Double.compare(a.number, b.number));
        return result;
    }

    @Override
    public PhoneModels.Content load(PhoneModels.Title title, PhoneModels.Chapter chapter) throws Exception {
        Document doc = fetch(SITE + chapter.url);
        List<String> images = new ArrayList<>();
        for (Element image : doc.select("chapter-page img, img.js-page, picture img")) {
            String url = imageUrl(image);
            if (!url.isEmpty() && !images.contains(url)) images.add(url);
        }
        if (images.isEmpty()) throw new Exception("MangaPill не отдал страницы главы");
        PhoneModels.Content content = new PhoneModels.Content();
        content.kind = "MANGA";
        content.images = images;
        content.pageCount = images.size();
        return content;
    }

    private Document fetch(String url) throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "text/html,application/xhtml+xml");
        headers.put("Referer", SITE + "/");
        String html = HttpText.get(url, headers);
        if (html == null || html.trim().isEmpty()) throw new Exception("MangaPill вернул пустую страницу");
        if (html.contains("Just a moment") || html.contains("cf-challenge")) {
            throw new Exception("MangaPill просит проверку Cloudflare. Попробуй позже.");
        }
        return Jsoup.parse(html, url);
    }

    private static String imageUrl(Element image) {
        if (image == null) return "";
        String raw = image.attr("data-src").trim();
        if (raw.isEmpty()) raw = image.attr("src").trim();
        if (raw.isEmpty()) return "";
        if (raw.startsWith("http")) return raw;
        if (raw.startsWith("//")) return "https:" + raw;
        if (raw.startsWith("/")) return SITE + raw;
        return raw;
    }

    private static String titleFromSlug(String href) {
        String slug = href.replaceAll("/+$", "");
        slug = slug.substring(slug.lastIndexOf('/') + 1);
        String[] parts = slug.split("-");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (builder.length() > 0) builder.append(' ');
            builder.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return builder.length() == 0 ? "MangaPill" : builder.toString();
    }

    private static double numberFrom(String text, double fallback) {
        Matcher matcher = NUMBER.matcher(text == null ? "" : text);
        String last = null;
        while (matcher.find()) last = matcher.group(1);
        if (last != null) {
            try {
                return Double.parseDouble(last);
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return "";
    }
}
