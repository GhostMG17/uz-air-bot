package uz.airbot;

/**
 * Города, для которых бот показывает качество воздуха.
 * Чтобы добавить новый город, достаточно дописать строку с его координатами.
 */
public enum City {

    TASHKENT("Ташкент", "Ташкенте", 41.2995, 69.2401),
    SAMARKAND("Самарканд", "Самарканде", 39.6542, 66.9597);

    /** Название по-русски (для журнала): «Ташкент». */
    public final String title;
    /** По-русски «в Ташкенте» (для журнала). Тексты для пользователей — в i18n. */
    public final String inCity;
    public final double latitude;
    public final double longitude;

    City(String title, String inCity, double latitude, double longitude) {
        this.title = title;
        this.inCity = inCity;
        this.latitude = latitude;
        this.longitude = longitude;
    }

    /** Название на языке пользователя: «Ташкент» / «Тошкент». */
    public String title(Lang lang) {
        return I18n.t(lang, "city." + name());
    }

    /** «в Ташкенте» / «Тошкентда» — для фраз вроде «Воздух в {0} сейчас». */
    public String in(Lang lang) {
        return I18n.t(lang, "city." + name() + ".in");
    }

    /** Текст кнопки выбора города (русский вариант; нужен для старого меню). */
    public String button() {
        return "📍 " + title;
    }

    public String button(Lang lang) {
        return "📍 " + title(lang);
    }

    public static City fromButton(String text) {
        for (City c : values()) {
            if (c.button().equals(text)) return c;
        }
        return null;
    }

    public static City fromName(String name) {
        try {
            return valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
