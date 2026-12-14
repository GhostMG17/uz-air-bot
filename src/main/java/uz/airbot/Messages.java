package uz.airbot;

import uz.airbot.OpenMeteoService.HourPoint;
import uz.airbot.OpenMeteoService.ModelReport;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Собирает сообщения бота (HTML-разметка Telegram) на нужном языке.
 * Сами тексты — в i18n/ru.properties и i18n/uz.properties.
 */
public final class Messages {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    /** Рекомендация ВОЗ (2021): среднесуточный PM2.5 не выше 15 мкг/м³. */
    private static final int WHO_PM25_DAILY = 15;

    private Messages() {}

    public static String welcome(Lang l) {
        return I18n.t(l, "welcome");
    }

    public static String groupWelcome(Lang l) {
        return I18n.t(l, "group.welcome");
    }

    public static String chooseCity(Lang l) {
        return I18n.t(l, "choose.city");
    }

    public static String chooseLang() {
        return I18n.t(Lang.RU, "choose.lang");
    }

    public static String langChosen(Lang l) {
        return I18n.t(l, "lang.chosen");
    }

    public static String cityChosen(Lang l, City city, boolean subscribed, boolean group) {
        StringBuilder text = new StringBuilder();
        text.append(I18n.t(l, group ? "city.chosen.group" : "city.chosen", city.title(l))).append("\n\n");
        text.append(I18n.t(l, "city.chosen.hint"));
        if (subscribed) {
            text.append('\n').append(I18n.t(l, "city.chosen.subscribed", city.title(l)));
        } else if (group) {
            text.append('\n').append(I18n.t(l, "city.chosen.group.subhint"));
        }
        return text.toString();
    }

    public static String current(Lang l, CityAir a) {
        AqiLevel level = a.level();
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t(l, "current.header", a.city().in(l), a.city().title(l))).append("\n\n");
        sb.append(level.emoji).append(" AQI: <b>").append(a.aqi()).append("</b> — ")
                .append(level.title(l)).append('\n');

        IqAirService.Reading m = a.measured();
        if (m != null) {
            sb.append(I18n.t(l, "current.measured", m.time().format(HH_MM))).append('\n');
            String pollutantKey = "pollutant." + m.mainPollutant();
            if (I18n.has(Lang.RU, pollutantKey)) {
                sb.append(I18n.t(l, "current.main", I18n.t(l, pollutantKey))).append('\n');
            }
            String weather = weatherLine(l, m);
            if (weather != null) sb.append(weather).append('\n');
        } else {
            sb.append(I18n.t(l, "current.model", a.time().format(HH_MM))).append('\n');
        }

        ModelReport model = a.model();
        if (model != null) {
            String unit = I18n.t(l, "unit");
            sb.append('\n');
            if (m != null) sb.append(I18n.t(l, "current.conc.header")).append('\n');
            if (model.pm25() != null) {
                long pm25 = Math.round(model.pm25());
                sb.append("PM2.5: <b>").append(pm25).append("</b> ").append(unit);
                if (pm25 > WHO_PM25_DAILY) {
                    sb.append(I18n.t(l, "current.who", String.format(Locale.US, "%.1f", model.pm25() / WHO_PM25_DAILY)));
                }
                sb.append('\n');
            }
            appendValue(sb, "PM10", model.pm10(), unit);
            appendValue(sb, "NO₂", model.no2(), unit);
            appendValue(sb, "O₃", model.ozone(), unit);
        }

        sb.append('\n').append(I18n.t(l, "advice.all")).append(' ').append(level.adviceForAll(l)).append('\n');
        sb.append(I18n.t(l, "advice.sensitive")).append(' ').append(level.adviceForSensitive(l)).append('\n');
        sb.append("\n<i>").append(sourcesLine(l, a)).append("</i>");
        return sb.toString();
    }

    public static String forecast(Lang l, CityAir a) {
        ModelReport model = a.model();
        if (model == null) {
            return I18n.t(l, "forecast.unavailable");
        }
        // Начинаем со следующего часа: «сейчас» показываем отдельно (по станциям, если есть).
        LocalDateTime from = model.time().truncatedTo(ChronoUnit.HOURS).plusHours(1);
        LocalDateTime to = from.plusHours(24);
        List<HourPoint> next24 = model.hourly().stream()
                .filter(p -> !p.time().isBefore(from) && p.time().isBefore(to))
                .toList();
        if (next24.isEmpty()) {
            return I18n.t(l, "forecast.unavailable");
        }

        StringBuilder sb = new StringBuilder(
                I18n.t(l, "forecast.header", a.city().in(l), a.city().title(l))).append("\n\n");
        if (a.isMeasured()) {
            AqiLevel now = a.level();
            sb.append(I18n.t(l, "forecast.now")).append(' ').append(now.emoji).append(' ')
                    .append(a.aqi()).append(" — ").append(now.title(l)).append("\n\n");
        }
        for (int k = 0; k < next24.size(); k += 3) {
            HourPoint p = next24.get(k);
            AqiLevel level = AqiLevel.of(p.aqi());
            sb.append(timeLabel(l, p.time(), model.time())).append("  ")
                    .append(level.emoji).append(' ').append(p.aqi())
                    .append(" — ").append(level.title(l)).append('\n');
        }

        // Лучшее время для прогулки — только активное время суток (7:00–21:00).
        Optional<HourPoint> best = next24.stream()
                .filter(p -> p.time().getHour() >= 7 && p.time().getHour() <= 21)
                .min(Comparator.comparingInt(HourPoint::aqi));
        HourPoint worst = next24.stream().max(Comparator.comparingInt(HourPoint::aqi)).get();

        sb.append('\n');
        best.ifPresent(p -> sb.append(I18n.t(l, "forecast.best", timeLabel(l, p.time(), model.time()), p.aqi()))
                .append('\n'));
        sb.append(I18n.t(l, "forecast.worst", timeLabel(l, worst.time(), model.time()), worst.aqi())).append('\n');
        sb.append("\n<i>").append(I18n.t(l, "forecast.note")).append("</i>");
        return sb.toString();
    }

    public static String morning(Lang l, CityAir a) {
        return I18n.t(l, "morning") + "\n\n" + current(l, a);
    }

    public static String alert(Lang l, CityAir a) {
        AqiLevel level = a.level();
        return I18n.t(l, "alert.header", a.city().in(l), a.city().title(l)) + "\n\n"
                + level.emoji + " AQI: <b>" + a.aqi() + "</b> — " + level.title(l)
                + I18n.t(l, a.isMeasured() ? "alert.measured" : "alert.model") + "\n\n"
                + "👥 " + level.adviceForAll(l) + "\n"
                + "🫁 " + level.adviceForSensitive(l);
    }

    public static String improved(Lang l, CityAir a) {
        AqiLevel level = a.level();
        return I18n.t(l, "improved.header", a.city().in(l), a.city().title(l)) + "\n\n"
                + level.emoji + " AQI: <b>" + a.aqi() + "</b> — " + level.title(l) + "\n"
                + I18n.t(l, "improved.tail");
    }

    public static String subscribed(Lang l, City city) {
        return I18n.t(l, "subscribed", city.title(l));
    }

    public static String unsubscribed(Lang l) {
        return I18n.t(l, "unsubscribed");
    }

    public static String aboutAqi(Lang l) {
        StringBuilder sb = new StringBuilder(I18n.t(l, "about.intro")).append("\n\n");
        for (AqiLevel level : AqiLevel.values()) {
            String range = level.max == Integer.MAX_VALUE ? level.min + "+" : level.min + "–" + level.max;
            sb.append(level.emoji).append(' ').append(range).append(" — ").append(level.title(l)).append('\n');
        }
        sb.append('\n').append(I18n.t(l, "about.sources"));
        return sb.toString();
    }

    public static String error(Lang l) {
        return I18n.t(l, "error");
    }

    public static String notUnderstood(Lang l) {
        return I18n.t(l, "not.understood");
    }

    public static String onlyText(Lang l) {
        return I18n.t(l, "only.text");
    }

    private static String weatherLine(Lang l, IqAirService.Reading m) {
        StringBuilder sb = new StringBuilder();
        if (m.tempC() != null) {
            long t = Math.round(m.tempC());
            sb.append("🌡 ").append(t > 0 ? "+" : "").append(t).append("°C");
        }
        if (m.humidity() != null) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(I18n.t(l, "weather.humidity", Math.round(m.humidity())));
        }
        if (m.windMs() != null) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(I18n.t(l, "weather.wind", Math.round(m.windMs())));
            if (m.windMs() < 1.5) sb.append(I18n.t(l, "weather.calm"));
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String sourcesLine(Lang l, CityAir a) {
        if (a.isMeasured() && a.model() != null) return I18n.t(l, "sources.both");
        if (a.isMeasured()) return I18n.t(l, "sources.iq");
        return I18n.t(l, "sources.model");
    }

    private static void appendValue(StringBuilder sb, String name, Double value, String unit) {
        if (value != null) {
            sb.append(name).append(": ").append(Math.round(value)).append(' ').append(unit).append('\n');
        }
    }

    private static String timeLabel(Lang l, LocalDateTime t, LocalDateTime today) {
        String hhmm = t.format(HH_MM);
        return t.toLocalDate().isAfter(today.toLocalDate()) ? I18n.t(l, "forecast.tomorrow") + " " + hhmm : hhmm;
    }
}
