package dev.akkord.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Настройки телефона: выбранные источники и адрес ПК для ИИ. */
final class PhoneSettings {
    private static final String FILE = "akkord-mobile-settings";
    private static final String DISABLED = "disabled_sources";
    private static final String AI_SERVER = "ai_server";

    private final SharedPreferences prefs;

    PhoneSettings(Context context) {
        prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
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
