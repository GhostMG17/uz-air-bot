package uz.airbot;

/**
 * Уровни индекса качества воздуха (US AQI).
 * Названия и советы на разных языках — в i18n/*.properties (ключи level.&lt;УРОВЕНЬ&gt;.*).
 */
public enum AqiLevel {

    GOOD(0, 50, "🟢"),
    MODERATE(51, 100, "🟡"),
    UNHEALTHY_FOR_SENSITIVE(101, 150, "🟠"),
    UNHEALTHY(151, 200, "🔴"),
    VERY_UNHEALTHY(201, 300, "🟣"),
    HAZARDOUS(301, Integer.MAX_VALUE, "🟤");

    public final int min;
    public final int max;
    public final String emoji;

    AqiLevel(int min, int max, String emoji) {
        this.min = min;
        this.max = max;
        this.emoji = emoji;
    }

    public String title(Lang lang) {
        return I18n.t(lang, "level." + name() + ".title");
    }

    public String adviceForAll(Lang lang) {
        return I18n.t(lang, "level." + name() + ".all");
    }

    public String adviceForSensitive(Lang lang) {
        return I18n.t(lang, "level." + name() + ".sensitive");
    }

    public static AqiLevel of(int aqi) {
        for (AqiLevel level : values()) {
            if (aqi <= level.max) return level;
        }
        return HAZARDOUS;
    }

    public boolean isWorseThan(AqiLevel other) {
        return ordinal() > other.ordinal();
    }

    public boolean isAtLeast(AqiLevel other) {
        return ordinal() >= other.ordinal();
    }
}
