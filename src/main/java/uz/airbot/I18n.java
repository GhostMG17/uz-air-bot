package uz.airbot;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

/**
 * Тексты бота на разных языках. Берутся из файлов i18n/ru.properties и i18n/uz.properties.
 * Если в узбекском файле нет какого-то ключа, используется русский текст.
 */
public final class I18n {

    private static final Map<Lang, Properties> BUNDLES = new EnumMap<>(Lang.class);

    static {
        for (Lang lang : Lang.values()) {
            BUNDLES.put(lang, load("/i18n/" + lang.code + ".properties"));
        }
    }

    private I18n() {}

    private static Properties load(String path) {
        try (InputStream in = I18n.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Не найден файл текстов " + path);
            Properties p = new Properties();
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return p;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Текст по ключу с подстановкой {0}, {1}, ... */
    public static String t(Lang lang, String key, Object... args) {
        String s = BUNDLES.get(lang).getProperty(key);
        if (s == null) s = BUNDLES.get(Lang.RU).getProperty(key);
        if (s == null) return key;
        for (int i = 0; i < args.length; i++) {
            s = s.replace("{" + i + "}", String.valueOf(args[i]));
        }
        return s;
    }

    /** Есть ли текст именно для этого языка (без подстановки русского). */
    public static boolean has(Lang lang, String key) {
        return BUNDLES.get(lang).getProperty(key) != null;
    }

    /**
     * Ищет, какой кнопке (ключу с префиксом prefix) на любом языке соответствует текст.
     * Нужно, чтобы понимать нажатия меню, даже если пользователь сменил язык.
     */
    public static String keyOf(String text, String prefix) {
        for (Properties p : BUNDLES.values()) {
            for (String key : p.stringPropertyNames()) {
                if (key.startsWith(prefix) && text.equals(p.getProperty(key))) return key;
            }
        }
        return null;
    }

    /** Ключи, которые есть в русском файле, но отсутствуют в файле языка (для проверки перевода). */
    public static Set<String> missingKeys(Lang lang) {
        Set<String> missing = new TreeSet<>(BUNDLES.get(Lang.RU).stringPropertyNames());
        missing.removeAll(BUNDLES.get(lang).stringPropertyNames());
        return missing;
    }
}
