package uz.airbot;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Реальные измерения со станций IQAir (бесплатный тариф Community).
 * Используется метод nearest_city: IQAir сам находит ближайший город со станциями.
 * Если он слишком далеко или данные устарели, возвращаем null — тогда бот
 * берёт оценку модели Open-Meteo.
 *
 * Лимиты бесплатного тарифа: 5 запросов в минуту, 500 в день, 10 000 в месяц.
 * Кэш на 30 минут даёт около 96 запросов в день на два города.
 */
public final class IqAirService {

    /** Одно измерение. mainPollutant — код IQAir (p2, p1, o3, n2, s2, co). */
    public record Reading(String stationCity, double distanceKm, LocalDateTime time, int aqi,
                          String mainPollutant, Double tempC, Double humidity, Double windMs) {}

    private record CacheEntry(Reading reading, Instant expires) {}

    private static final Duration CACHE_TTL = Duration.ofMinutes(30);
    /** После ошибки ждём меньше, но не долбим API каждую минуту. */
    private static final Duration ERROR_TTL = Duration.ofMinutes(10);
    /** Если ближайший город IQAir дальше — считаем, что станций рядом нет. */
    private static final double MAX_DISTANCE_KM = 40;
    /** Измерение старше этого времени не показываем как «сейчас». */
    private static final Duration MAX_AGE = Duration.ofHours(3);
    private static final ZoneId UZ_TIME = ZoneId.of("Asia/Tashkent");

    private final String key;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    private final Map<City, CacheEntry> cache = new EnumMap<>(City.class);

    public IqAirService(String key) {
        this.key = key;
    }

    /** Измерение для города или null, если станций рядом нет либо IQAir недоступен. */
    public synchronized Reading getReading(City city) throws InterruptedException {
        CacheEntry entry = cache.get(city);
        if (entry != null && Instant.now().isBefore(entry.expires())) {
            return entry.reading();
        }

        Reading reading = null;
        Duration ttl = CACHE_TTL;
        try {
            reading = fetch(city);
        } catch (IOException e) {
            AirBot.log("IQAir (" + city.title + "): " + e.getMessage());
            ttl = ERROR_TTL;
        }
        cache.put(city, new CacheEntry(reading, Instant.now().plus(ttl)));
        return reading;
    }

    private Reading fetch(City city) throws IOException, InterruptedException {
        String url = String.format(Locale.US,
                "https://api.airvisual.com/v2/nearest_city?lat=%.4f&lon=%.4f&key=%s",
                city.latitude, city.longitude, URLEncoder.encode(key, StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        // При ошибках IQAir тоже присылает JSON с описанием, поэтому разбираем тело при любом коде.
        return parse(city, response.body(), response.statusCode(), Instant.now());
    }

    /** Разбор ответа IQAir. Вынесено отдельно, чтобы проверить без сети. */
    static Reading parse(City city, String body, int httpStatus, Instant now) throws IOException {
        Map<String, Object> root;
        try {
            root = Json.map(Json.parse(body));
        } catch (RuntimeException e) {
            throw new IOException("IQAir вернул не JSON, HTTP " + httpStatus);
        }

        if (!"success".equals(root.get("status"))) {
            Object data = root.get("data");
            Object message = data instanceof Map<?, ?> m ? m.get("message") : data;
            throw new IOException(explainError(String.valueOf(message)));
        }

        Map<String, Object> data = Json.map(root.get("data"));
        String stationCity = String.valueOf(data.get("city"));

        // Координаты в формате GeoJSON: [долгота, широта]
        List<Object> coords = Json.list(Json.map(data.get("location")).get("coordinates"));
        double lon = Json.asDouble(coords.get(0));
        double lat = Json.asDouble(coords.get(1));
        double distance = distanceKm(city.latitude, city.longitude, lat, lon);
        if (distance > MAX_DISTANCE_KM) {
            AirBot.log(String.format(Locale.US, "IQAir (%s): ближайший город со станциями — %s, %.0f км. "
                    + "Слишком далеко, используем модель.", city.title, stationCity, distance));
            return null;
        }

        Map<String, Object> current = Json.map(data.get("current"));
        Map<String, Object> pollution = Json.map(current.get("pollution"));
        Instant measuredAt;
        try {
            measuredAt = Instant.parse(String.valueOf(pollution.get("ts")));
        } catch (DateTimeParseException e) {
            throw new IOException("IQAir: непонятное время измерения " + pollution.get("ts"));
        }
        if (measuredAt.isBefore(now.minus(MAX_AGE))) {
            AirBot.log("IQAir (" + city.title + "): данные устарели (" + measuredAt + "), используем модель.");
            return null;
        }

        Map<String, Object> weather = Json.map(current.get("weather"));
        return new Reading(
                stationCity,
                distance,
                LocalDateTime.ofInstant(measuredAt, UZ_TIME),
                (int) Json.asLong(pollution.get("aqius")),
                String.valueOf(pollution.get("mainus")), // код: p2, p1, o3 ... (название — в i18n)
                weather == null ? null : Json.asDouble(weather.get("tp")),
                weather == null ? null : Json.asDouble(weather.get("hu")),
                weather == null ? null : Json.asDouble(weather.get("ws")));
    }

    static String explainError(String message) {
        return switch (message.toLowerCase(Locale.ROOT)) {
            case "call_limit_reached", "too_many_requests" -> "превышен лимит запросов бесплатного тарифа";
            case "api_key_expired" -> "срок действия ключа истёк — продлите его на dashboard.iqair.com";
            case "incorrect_api_key", "permission_denied", "forbidden" -> "неверный ключ IQAIR_KEY";
            case "no_nearest_station", "city_not_found" -> "рядом нет станций";
            default -> "ошибка " + message;
        };
    }

    /** Расстояние между двумя точками на Земле (формула гаверсинусов). */
    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
