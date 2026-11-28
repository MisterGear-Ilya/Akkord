package dev.akkord.mobile;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Реестр встроенных и пользовательских источников. */
final class Sources {
    private final Context context;
    private final PhoneSettings settings;
    private final List<SourceAdapter> adapters = new ArrayList<>();

    Sources(Context context, PhoneSettings settings) {
        this.context = context;
        this.settings = settings;
        reload();
    }

    synchronized void reload() {
        adapters.clear();
        adapters.add(new RemangaAdapter());
        adapters.add(new MangaDexAdapter());
        adapters.add(new MangaPillAdapter());
        adapters.add(new WikisourceAdapter("ru"));
        adapters.add(new WikisourceAdapter("en"));
        adapters.add(new GutenbergAdapter(new File(context.getFilesDir(), "books")));
        for (PhoneSettings.CustomSource custom : settings.customSources()) {
            SourceAdapter adapter = createCustom(custom);
            if (adapter != null) adapters.add(adapter);
        }
    }

    synchronized SourceAdapter test(String type, String name, String url) {
        PhoneSettings.CustomSource custom = new PhoneSettings.CustomSource();
        custom.id = "test-" + Integer.toHexString((type + "|" + url).hashCode());
        custom.type = type;
        custom.name = name == null || name.isEmpty() ? type : name;
        custom.url = url;
        return createCustom(custom);
    }

    private SourceAdapter createCustom(PhoneSettings.CustomSource custom) {        String type = custom.type == null ? "" : custom.type.toLowerCase();
        String url = custom.url == null ? "" : custom.url.trim();
        if (url.isEmpty()) return null;
        switch (type) {
            case "remanga":
                return new RemangaAdapter(custom.id, custom.name,
                        "https://remanga.org", url);
            case "mangadex":
                return new MangaDexAdapter(custom.id, custom.name, url);
            case "gutenberg":
                return new GutenbergAdapter(
                        new File(context.getFilesDir(), "books-" + custom.id),
                        custom.id, custom.name,
                        "https://www.gutenberg.org", url);
            case "wikisource": {
                String site = url.replaceFirst("/w/api\\.php$", "");
                String language = site.contains("en.wikisource") ? "en" : "ru";
                return new WikisourceAdapter(language, custom.id, custom.name, site, url);
            }
            case "suwayomi":
                return new SuwayomiAdapter(custom.id, custom.name, url);
            default:
                return null;
        }
    }

    synchronized List<SourceAdapter> all() {
        return new ArrayList<>(adapters);
    }

    synchronized SourceAdapter byId(String id) {
        if (id == null) return null;
        for (SourceAdapter adapter : adapters) {
            if (adapter.id().equals(id)) return adapter;
        }
        return null;
    }
}
