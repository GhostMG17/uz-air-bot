package uz.airbot;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Получает данные о качестве воздуха из бесплатного API Open-Meteo
 * (модель CAMS, ключ не нужен). Ответ для каждого города кэшируется
 * на 10 минут, чтобы не запрашивать API на каждое сообщение.
 */
public final class OpenMeteoService {

    /** Один час прогноза. */
    public record HourPoint(LocalDateTime time, int aqi) {}

    /** Оценка модели для города: текущие значения + почасовой прогноз. */
    public record ModelReport(City city, LocalDateTime time, int aqi, Double pm25, Double pm10,
                            Double no2, Double ozone, List<HourPoint> hourly) {
        public AqiLevel level() {
            return AqiLevel.of(aqi);
        }
    }

    private record CacheEntry(ModelReport report, Instant at) {}

    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    private final Map<City, CacheEntry> cache = new EnumMap<>(City.class);

    public synchronized ModelReport getReport(City city) throws IOException, InterruptedException {
        CacheEntry entry = cache.get(city);
        if (entry != null && Instant.now().isBefore(entry.at().plus(CACHE_TTL))) {
            return entry.report();
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(urlFor(city)))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "uz-air-bot/1.1")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Open-Meteo ответил HTTP " + response.statusCode());
        }
        ModelReport report = parse(city, response.body());
        cache.put(city, new CacheEntry(report, Instant.now()));
        return report;
    }

    static String urlFor(City city) {
        return String.format(Locale.US,
                "https://air-quality-api.open-meteo.com/v1/air-quality"
                        + "?latitude=%.4f&longitude=%.4f"
                        + "&current=us_aqi,pm2_5,pm10,nitrogen_dioxide,ozone"
                        + "&hourly=us_aqi"
                        + "&timezone=Asia%%2FTashkent"
                        + "&forecast_days=2",
                city.latitude, city.longitude);
    }

    /** Разбирает JSON-ответ Open-Meteo. Вынесено отдельно, чтобы можно было проверить без сети. */
    static ModelReport parse(City city, String json) throws IOException {
        Map<String, Object> root;
        try {
            root = Json.map(Json.parse(json));
        } catch (RuntimeException e) {
            throw new IOException("Не удалось разобрать ответ Open-Meteo", e);
        }

        Map<String, Object> current = Json.map(root.get("current"));
        if (current == null || current.get("us_aqi") == null) {
            throw new IOException("В ответе Open-Meteo нет текущего AQI");
        }

        List<HourPoint> hourly = new ArrayList<>();
        Map<String, Object> h = Json.map(root.get("hourly"));
        if (h != null) {
            List<Object> times = Json.list(h.get("time"));
            List<Object> values = Json.list(h.get("us_aqi"));
            for (int k = 0; k < times.size() && k < values.size(); k++) {
                Double v = Json.asDouble(values.get(k));
                if (v != null) {
                    hourly.add(new HourPoint(LocalDateTime.parse((String) times.get(k)), (int) Math.round(v)));
                }
            }
        }

        return new ModelReport(
                city,
                LocalDateTime.parse((String) current.get("time")),
                (int) Math.round(Json.asDouble(current.get("us_aqi"))),
                Json.asDouble(current.get("pm2_5")),
                Json.asDouble(current.get("pm10")),
                Json.asDouble(current.get("nitrogen_dioxide")),
                Json.asDouble(current.get("ozone")),
                hourly);
    }
}
