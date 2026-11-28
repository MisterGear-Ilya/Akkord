package dev.akkord.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Настройки телефона: выбранные источники, свои источники и адрес ПК для ИИ. */
final class PhoneSettings {
    private static final String FILE = "akkord-mobile-settings";
    private static final String DISABLED = "disabled_sources";
    private static final String CUSTOM = "custom_sources";
    private static final String AI_SERVER = "ai_server";

    private final SharedPreferences prefs;

    PhoneSettings(Context context) {
        prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static final class CustomSource {
        String id = "";
        String type = "";
        String name = "";
        String url = "";
    }

    List<CustomSource> customSources() {
        List<CustomSource> result = new ArrayList<>();
        String raw = prefs.getString(CUSTOM, "");
        if (raw == null || raw.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                CustomSource source = new CustomSource();
                source.id = item.optString("id");
                source.type = item.optString("type");
                source.name = item.optString("name");
                source.url = item.optString("url");
                if (!source.id.isEmpty() && !source.url.isEmpty()) result.add(source);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    void addCustomSource(String type, String name, String url) {
        String cleanType = type == null ? "" : type.trim().toLowerCase();
        String cleanUrl = url == null ? "" : url.trim().replaceAll("/+$", "");
        String cleanName = name == null ? "" : name.trim();
        if (cleanType.isEmpty() || cleanUrl.isEmpty()) return;
        if (cleanName.isEmpty()) cleanName = cleanType;
        List<CustomSource> sources = customSources();
        String id = "custom-" + Integer.toHexString((cleanType + "|" + cleanUrl).hashCode());
        for (CustomSource existing : sources) {
            if (existing.id.equals(id)) {
                existing.name = cleanName;
                saveCustom(sources);
                return;
            }
        }
        CustomSource source = new CustomSource();
        source.id = id;
        source.type = cleanType;
        source.name = cleanName;
        source.url = cleanUrl;
        sources.add(source);
        saveCustom(sources);
    }

    void removeCustomSource(String id) {
        if (id == null || id.isEmpty()) return;
        List<CustomSource> sources = customSources();
        boolean removed = sources.removeIf(source -> source.id.equals(id));
        if (removed) {
            saveCustom(sources);
            Set<String> disabled = new HashSet<>(prefs.getStringSet(DISABLED, new HashSet<>()));
            disabled.remove(id);
            prefs.edit().putStringSet(DISABLED, disabled).apply();
        }
    }

    private void saveCustom(List<CustomSource> sources) {
        JSONArray array = new JSONArray();
        for (CustomSource source : sources) {
            JSONObject item = new JSONObject();
            try {
                item.put("id", source.id);
                item.put("type", source.type);
                item.put("name", source.name);
                item.put("url", source.url);
                array.put(item);
            } catch (Exception ignored) {
            }
        }
        prefs.edit().putString(CUSTOM, array.toString()).apply();
    }

    boolean sourceEnabled(String sourceId) {
        if (sourceId == null) return false;
        return !prefs.getStringSet(DISABLED, new HashSet<>()).contains(sourceId);
    }

    void setSourceEnabled(String sourceId, boolean enabled) {
        if (sourceId == null || sourceId.isEmpty()) return;
        Set<String> disabled = new HashSet<>(prefs.getStringSet(DISABLED, new HashSet<>()));
        if (enabled) disabled.remove(sourceId);
        else disabled.add(sourceId);
        prefs.edit().putStringSet(DISABLED, disabled).apply();
    }

    String aiServer() {
        String value = prefs.getString(AI_SERVER, "");
        return value == null ? "" : value.trim().replaceAll("/+$", "").replaceFirst("/mobile(\\?.*)?$", "");
    }

    void setAiServer(String value) {
        String clean = value == null ? "" : value.trim().replaceAll("/+$", "");
        if (!clean.isEmpty() && !clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "http://" + clean;
        }
        clean = clean.replaceFirst("/mobile(\\?.*)?$", "");
        prefs.edit().putString(AI_SERVER, clean).apply();
    }
}
