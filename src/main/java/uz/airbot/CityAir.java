package uz.airbot;

import uz.airbot.OpenMeteoService.ModelReport;

import java.time.LocalDateTime;

/**
 * Всё, что бот знает о воздухе в городе: реальное измерение IQAir (если есть)
 * и оценка модели Open-Meteo (для прогноза и концентраций). Любая часть может быть null,
 * но хотя бы одна есть всегда.
 */
public record CityAir(City city, IqAirService.Reading measured, ModelReport model) {

    public boolean isMeasured() {
        return measured != null;
    }

    /** Главный AQI: измеренный, если есть, иначе модельный. */
    public int aqi() {
        return measured != null ? measured.aqi() : model.aqi();
    }

    public AqiLevel level() {
        return AqiLevel.of(aqi());
    }

    public LocalDateTime time() {
        return measured != null ? measured.time() : model.time();
    }
}
