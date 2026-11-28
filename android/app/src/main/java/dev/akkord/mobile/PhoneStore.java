package dev.akkord.mobile;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Библиотека и список скачанных глав, которые живут на телефоне. */
final class PhoneStore {
    private final File file;
    private final LinkedHashMap<String, PhoneModels.Title> titles = new LinkedHashMap<>();

    PhoneStore(Context context) {
        file = new File(context.getFilesDir(), "phone-library.json");
        load();
    }

    synchronized List<PhoneModels.Title> titles() {
        return new ArrayList<>(titles.values());
    }

    synchronized PhoneModels.Title title(String id) {
        return titles.get(id);
    }

    synchronized PhoneModels.Owned chapter(String chapterId) {
        if (chapterId == null || chapterId.isEmpty()) return null;
        for (PhoneModels.Title title : titles.values()) {
            for (PhoneModels.Chapter chapter : title.chapters) {
                if (chapter.id.equals(chapterId)) return new PhoneModels.Owned(title, chapter);
            }
        }
        return null;
    }

    synchronized List<PhoneModels.Owned> downloads() {
        List<PhoneModels.Owned> result = new ArrayList<>();
        for (PhoneModels.Title title : titles.values()) {
            for (PhoneModels.Chapter chapter : title.chapters) {
                if (chapter.downloaded) result.add(new PhoneModels.Owned(title, chapter));
            }
        }
        result.sort((a, b) -> Long.compare(b.chapter.downloadedAt, a.chapter.downloadedAt));
        return result;
    }

    synchronized void saveTitle(PhoneModels.Title incoming) {
        if (incoming == null || incoming.id == null || incoming.id.isEmpty()) return;
        PhoneModels.Title existing = titles.get(incoming.id);
        PhoneModels.Title merged = incoming.copyMeta();
        if (existing != null) {
            if (merged.cover == null || merged.cover.isEmpty()) merged.cover = existing.cover;
            if (merged.description == null || merged.description.isEmpty()) merged.description = existing.description;
            merged.addedAt = existing.addedAt > 0 ? existing.addedAt : merged.addedAt;
        }
        Map<String, PhoneModels.Chapter> previous = new LinkedHashMap<>();
        if (existing != null) {
            for (PhoneModels.Chapter chapter : existing.chapters) previous.put(chapter.id, chapter);
        }
        for (PhoneModels.Chapter chapter : incoming.chapters) {
            PhoneModels.Chapter old = previous.get(chapter.id);
            if (old != null && old.downloaded) {
                chapter.downloaded = true;
                chapter.downloadedAt = old.downloadedAt;
                chapter.pageCount = old.pageCount;
            }
            if (old != null) {
                chapter.read = old.read;
                chapter.lastReadAt = old.lastReadAt;
            }
        }
        titles.put(merged.id, merged);
        save();
    }

    synchronized void markRead(String chapterId, boolean read) {
        PhoneModels.Owned owned = chapter(chapterId);
        if (owned == null) return;
        owned.chapter.read = read;
        owned.chapter.lastReadAt = read ? System.currentTimeMillis() : 0;
        save();
    }

    synchronized PhoneModels.Owned lastRead() {
        PhoneModels.Owned best = null;
        for (PhoneModels.Owned owned : allChapters()) {
            if (owned.chapter.lastReadAt > 0) {
                if (best == null || owned.chapter.lastReadAt > best.chapter.lastReadAt) best = owned;
            }
        }
        return best;
    }

    private List<PhoneModels.Owned> allChapters() {
        List<PhoneModels.Owned> result = new ArrayList<>();
        for (PhoneModels.Title title : titles.values()) {
            for (PhoneModels.Chapter chapter : title.chapters) {
                result.add(new PhoneModels.Owned(title, chapter));
            }
        }
        return result;
    }

    synchronized void markDownloaded(String chapterId, int pageCount) {        PhoneModels.Owned owned = chapter(chapterId);
        if (owned == null) return;
        owned.chapter.downloaded = true;
        owned.chapter.downloadedAt = System.currentTimeMillis();
        owned.chapter.pageCount = pageCount;
        save();
    }

    synchronized void markNotDownloaded(String chapterId) {
        PhoneModels.Owned owned = chapter(chapterId);
        if (owned == null) return;
        owned.chapter.downloaded = false;
        owned.chapter.downloadedAt = 0;
        save();
    }

    synchronized void removeTitle(String titleId) {
        if (titles.remove(titleId) != null) save();
    }

    private void load() {
        if (!file.isFile()) return;
        try (InputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) buf.write(chunk, 0, read);
            JSONObject root = new JSONObject(new String(buf.toByteArray(), StandardCharsets.UTF_8));
            JSONArray items = root.optJSONArray("titles");
            if (items == null) return;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                PhoneModels.Title title = new PhoneModels.Title();
                title.id = item.optString("id");
                title.sourceId = item.optString("sourceId");
                title.url = item.optString("url");
                title.title = item.optString("title");
                title.author = item.optString("author");
                title.description = item.optString("description");
                title.kind = item.optString("kind", "MANGA");
                title.format = item.optString("format", "UNKNOWN");
                title.cover = item.optString("cover");
                title.addedAt = item.optLong("addedAt", System.currentTimeMillis());
                JSONArray chapters = item.optJSONArray("chapters");
                if (chapters != null) {
                    for (int c = 0; c < chapters.length(); c++) {
                        JSONObject row = chapters.optJSONObject(c);
                        if (row == null) continue;
                        PhoneModels.Chapter chapter = new PhoneModels.Chapter();
                        chapter.id = row.optString("id");
                        chapter.name = row.optString("name");
                        chapter.url = row.optString("url");
                        chapter.number = row.optDouble("number", -1);
                        chapter.volume = row.optDouble("volume", -1);
                        chapter.pageCount = row.optInt("pageCount", 0);
                        chapter.downloaded = row.optBoolean("downloaded", false);
                        chapter.downloadedAt = row.optLong("downloadedAt", 0);
                        chapter.read = row.optBoolean("read", false);
                        chapter.lastReadAt = row.optLong("lastReadAt", 0);
                        title.chapters.add(chapter);
                    }
                }
                if (!title.id.isEmpty()) titles.put(title.id, title);
            }
        } catch (Exception ignored) {
        }
    }

    private static double safeNumber(double value) {
        return Double.isNaN(value) || Double.isInfinite(value) ? -1 : value;
    }

    private void save() {
        try {
            JSONArray items = new JSONArray();
            for (PhoneModels.Title title : titles.values()) {
                JSONObject item = new JSONObject();
                item.put("id", title.id);
                item.put("sourceId", title.sourceId);
                item.put("url", title.url);
                item.put("title", title.title);
                item.put("author", title.author);
                item.put("description", title.description);
                item.put("kind", title.kind);
                item.put("format", title.format);
                item.put("cover", title.cover);
                item.put("addedAt", title.addedAt);
                JSONArray chapters = new JSONArray();
                for (PhoneModels.Chapter chapter : title.chapters) {
                    JSONObject row = new JSONObject();
                    row.put("id", chapter.id);
                    row.put("name", chapter.name);
                    row.put("url", chapter.url);
                    row.put("number", safeNumber(chapter.number));
                    row.put("volume", safeNumber(chapter.volume));
                    row.put("pageCount", chapter.pageCount);
                    row.put("downloaded", chapter.downloaded);
                    row.put("downloadedAt", chapter.downloadedAt);
                    row.put("read", chapter.read);
                    row.put("lastReadAt", chapter.lastReadAt);
                    chapters.put(row);
                }
                item.put("chapters", chapters);
                items.put(item);
            }
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("titles", items);
            File temp = new File(file.getParentFile(), file.getName() + ".tmp");
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(root.toString().getBytes(StandardCharsets.UTF_8));
                output.flush();
                output.getFD().sync();
            }
            if (!temp.renameTo(file)) {
                try (FileOutputStream output = new FileOutputStream(file)) {
                    output.write(root.toString().getBytes(StandardCharsets.UTF_8));
                }
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
