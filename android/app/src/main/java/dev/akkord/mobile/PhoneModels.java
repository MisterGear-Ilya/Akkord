package dev.akkord.mobile;

import java.util.ArrayList;
import java.util.List;

/** Модели данных, которые телефон хранит и отдаёт мобильной читалке. */
final class PhoneModels {
    private PhoneModels() {
    }

    static final class Title {
        String id = "";
        String sourceId = "";
        String url = "";
        String title = "";
        String author = "";
        String description = "";
        String kind = "MANGA";
        String format = "UNKNOWN";
        String cover = "";
        long addedAt = System.currentTimeMillis();
        List<Chapter> chapters = new ArrayList<>();

        Title copyMeta() {
            Title copy = new Title();
            copy.id = id;
            copy.sourceId = sourceId;
            copy.url = url;
            copy.title = title;
            copy.author = author;
            copy.description = description;
            copy.kind = kind;
            copy.format = format;
            copy.cover = cover;
            copy.addedAt = addedAt;
            return copy;
        }
    }

    static final class Chapter {
        String id = "";
        String name = "";
        String url = "";
        double number = -1;
        double volume = -1;
        int pageCount = 0;
        boolean downloaded = false;
        long downloadedAt = 0;
        boolean read = false;
        long lastReadAt = 0;

        Chapter copy() {
            Chapter copy = new Chapter();
            copy.id = id;
            copy.name = name;
            copy.url = url;
            copy.number = number;
            copy.volume = volume;
            copy.pageCount = pageCount;
            copy.downloaded = downloaded;
            copy.downloadedAt = downloadedAt;
            copy.read = read;
            copy.lastReadAt = lastReadAt;
            return copy;
        }
    }

    static final class Block {
        String type = "PARAGRAPH";
        String text = "";

        Block() {
        }

        Block(String type, String text) {
            this.type = type;
            this.text = text;
        }
    }

    static final class Content {
        String kind = "MANGA";
        List<String> images = new ArrayList<>();
        List<Block> blocks = new ArrayList<>();
        int pageCount = 0;
    }

    static final class Owned {
        Title title;
        Chapter chapter;

        Owned(Title title, Chapter chapter) {
            this.title = title;
            this.chapter = chapter;
        }
    }
}
