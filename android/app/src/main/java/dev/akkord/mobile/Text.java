package dev.akkord.mobile;

import java.util.List;

/** Мелочи, совместимые со старыми версиями Android. */
final class Text {
    private Text() {
    }

    static String join(String delimiter, List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (value == null || value.isEmpty()) continue;
            if (builder.length() > 0) builder.append(delimiter);
            builder.append(value);
        }
        return builder.toString();
    }

    static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
