package uz.airbot;

import java.util.Locale;

/** Языки бота. Тексты лежат в src/main/resources/i18n/&lt;code&gt;.properties. */
public enum Lang {

    RU("ru", "🇷🇺 Русский"),
    UZ("uz", "🇺🇿 Ўзбекча");

    /** Код языка, как его передаёт Telegram (language_code). */
    public final String code;
    /** Текст кнопки выбора языка. */
    public final String label;

    Lang(String code, String label) {
        this.code = code;
        this.label = label;
    }

    /** Язык по настройкам Telegram пользователя; всё, кроме узбекского, — русский. */
    public static Lang fromTelegram(String languageCode) {
        return languageCode != null && languageCode.toLowerCase(Locale.ROOT).startsWith("uz") ? UZ : RU;
    }

    public static Lang fromName(String name) {
        try {
            return valueOf(name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }
}
