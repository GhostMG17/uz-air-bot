package uz.airbot;

import uz.airbot.OpenMeteoService.ModelReport;

import java.io.IOException;

/**
 * Объединяет два источника:
 * <ul>
 *   <li>IQAir — реальный текущий AQI со станций (если задан ключ и станции рядом есть);</li>
 *   <li>Open-Meteo — прогноз и концентрации PM2.5/PM10/NO₂/O₃ (оценка модели).</li>
 * </ul>
 */
public final class AirDataService {

    private final IqAirService iqAir; // null, если ключ IQAir не задан
    private final OpenMeteoService openMeteo;

    public AirDataService(IqAirService iqAir, OpenMeteoService openMeteo) {
        this.iqAir = iqAir;
        this.openMeteo = openMeteo;
    }

    public boolean hasIqAir() {
        return iqAir != null;
    }

    /** Бросает IOException, только если недоступны оба источника. */
    public CityAir get(City city) throws IOException, InterruptedException {
        IqAirService.Reading measured = iqAir == null ? null : iqAir.getReading(city);

        ModelReport model = null;
        IOException modelError = null;
        try {
            model = openMeteo.getReport(city);
        } catch (IOException e) {
            modelError = e;
            AirBot.log("Open-Meteo (" + city.title + "): " + e.getMessage());
        }

        if (measured == null && model == null) {
            throw modelError;
        }
        return new CityAir(city, measured, model);
    }
}
