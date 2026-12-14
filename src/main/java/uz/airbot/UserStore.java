package uz.airbot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Хранит настройки каждого чата (личного или группы) в текстовом файле.
 * Формат строки: chat_id;ГОРОД;подписка(1/0);ЯЗЫК, например {@code 123456789;SAMARKAND;1;UZ}.
 * Город «-» — ещё не выбран. Строки старого формата (без языка) тоже читаются.
 */
public final class UserStore {

    private record User(City city, boolean subscribed, Lang lang) {}

    private final Path file;
    private final Map<Long, User> users = new LinkedHashMap<>();

    public UserStore(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] parts = line.trim().split(";");
            if (parts.length < 3) continue;
            try {
                City city = City.fromName(parts[1]);
                Lang lang = parts.length >= 4 ? Lang.fromName(parts[3]) : null;
                users.put(Long.parseLong(parts[0]), new User(city, "1".equals(parts[2]), lang));
            } catch (NumberFormatException ignored) {
                // повреждённая строка — пропускаем
            }
        }
    }

    /** Город чата или null, если ещё не выбран. */
    public synchronized City getCity(long chatId) {
        User u = users.get(chatId);
        return u == null ? null : u.city();
    }

    public synchronized void setCity(long chatId, City city) throws IOException {
        User old = users.get(chatId);
        users.put(chatId, new User(city, old != null && old.subscribed(), old == null ? null : old.lang()));
        save();
    }

    /** Язык чата или null, если ещё не определён. */
    public synchronized Lang getLang(long chatId) {
        User u = users.get(chatId);
        return u == null ? null : u.lang();
    }

    public synchronized void setLang(long chatId, Lang lang) throws IOException {
        User old = users.get(chatId);
        if (old != null && old.lang() == lang) return;
        users.put(chatId, new User(old == null ? null : old.city(), old != null && old.subscribed(), lang));
        save();
    }

    public synchronized boolean isSubscribed(long chatId) {
        User u = users.get(chatId);
        return u != null && u.subscribed();
    }

    public synchronized void setSubscribed(long chatId, boolean subscribed) throws IOException {
        User u = users.get(chatId);
        if (u == null || u.subscribed() == subscribed) return;
        users.put(chatId, new User(u.city(), subscribed, u.lang()));
        save();
    }

    /** Все подписчики конкретного города. */
    public synchronized List<Long> subscribersOf(City city) {
        List<Long> result = new ArrayList<>();
        users.forEach((id, u) -> {
            if (u.subscribed() && u.city() == city) result.add(id);
        });
        return result;
    }

    public synchronized String stats() {
        StringBuilder sb = new StringBuilder("чатов: " + users.size());
        for (City c : City.values()) {
            sb.append(", подписчиков в ").append(c.inCity).append(": ").append(subscribersOf(c).size());
        }
        return sb.toString();
    }

    private void save() throws IOException {
        StringBuilder sb = new StringBuilder();
        users.forEach((id, u) -> sb.append(id).append(';')
                .append(u.city() == null ? "-" : u.city().name()).append(';')
                .append(u.subscribed() ? '1' : '0').append(';')
                .append(u.lang() == null ? "-" : u.lang().name()).append('\n'));
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        // Пишем во временный файл и подменяем, чтобы не испортить данные при сбое.
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
