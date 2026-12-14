package uz.airbot;

import java.nio.file.Path;

/**
 * Точка входа. Настройки передаются через переменные окружения:
 * BOT_TOKEN (обязательно), IQAIR_KEY (по желанию), DATA_FILE (по желанию).
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        String token = System.getenv("BOT_TOKEN");
        if (token == null || token.isBlank()) {
            System.err.println("""
                    Не задан токен бота.
                    1. Создайте бота у @BotFather в Telegram и скопируйте токен.
                    2. (По желанию) создайте бесплатный ключ IQAir на dashboard.iqair.com.
                    3. Запустите с переменными окружения:
                       macOS/Linux:  BOT_TOKEN=123:ABC IQAIR_KEY=ваш_ключ java -jar uz-air-bot.jar
                       Windows:      set BOT_TOKEN=123:ABC
                                     set IQAIR_KEY=ваш_ключ
                                     java -jar uz-air-bot.jar""");
            System.exit(1);
        }

        String iqAirKey = System.getenv("IQAIR_KEY");
        IqAirService iqAir = (iqAirKey == null || iqAirKey.isBlank()) ? null : new IqAirService(iqAirKey.trim());

        String dataFile = System.getenv().getOrDefault("DATA_FILE", "users.txt");

        // Для тестов можно направить бота на свой сервер вместо api.telegram.org
        String apiRoot = System.getenv().getOrDefault("TELEGRAM_API_URL", "https://api.telegram.org");

        AirBot bot = new AirBot(
                new TelegramApi(token.trim(), apiRoot),
                new AirDataService(iqAir, new OpenMeteoService()),
                new UserStore(Path.of(dataFile)));
        bot.run();
    }
}
