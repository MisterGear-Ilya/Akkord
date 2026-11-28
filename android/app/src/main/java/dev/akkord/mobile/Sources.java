package dev.akkord.mobile;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** Реестр источников, доступных на телефоне. */
final class Sources {
    private final List<SourceAdapter> adapters = new ArrayList<>();

    Sources(Context context) {
        adapters.add(new RemangaAdapter());
        adapters.add(new MangaDexAdapter());
        adapters.add(new WikisourceAdapter("ru"));
        adapters.add(new WikisourceAdapter("en"));
        adapters.add(new GutenbergAdapter(new java.io.File(context.getFilesDir(), "books")));
    }

    List<SourceAdapter> all() {
        return adapters;
    }

    SourceAdapter byId(String id) {
        if (id == null) return null;
        for (SourceAdapter adapter : adapters) {
            if (adapter.id().equals(id)) return adapter;
        }
        return null;
    }
}
