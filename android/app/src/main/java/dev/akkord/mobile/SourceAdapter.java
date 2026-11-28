package dev.akkord.mobile;

import java.util.List;

/** Источник контента, работающий прямо на телефоне. */
interface SourceAdapter {
    String id();

    String name();

    String lang();

    String description();

    List<PhoneModels.Title> popular(int page) throws Exception;

    List<PhoneModels.Title> search(String query, int page) throws Exception;

    List<PhoneModels.Chapter> chapters(PhoneModels.Title title) throws Exception;

    PhoneModels.Content load(PhoneModels.Title title, PhoneModels.Chapter chapter) throws Exception;
}
