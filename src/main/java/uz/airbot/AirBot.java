package uz.airbot;

import java.io.IOException;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Логика бота: личные чаты и группы, кнопки под сообщениями,
 * утренняя сводка и предупреждения по городам.
 *
 * <p>В личных чатах внизу экрана есть постоянное меню (reply-клавиатура).
 * В группах её нет: там бот отвечает только на свои команды, а всё остальное
 * делается кнопками под сообщениями (inline-кнопки), которые работают при любых
 * настройках приватности группы.
 */
public final class AirBot {

    /** Ташкент и Самарканд живут в одном часовом поясе. */
    private static final ZoneId UZ_TIME = ZoneId.of("Asia/Tashkent");
    private static final int MORNING_HOUR = 8;
    /** С какого уровня рассылать предупреждения. */
    private static final AqiLevel ALERT_LEVEL = AqiLevel.UNHEALTHY;


    // Данные inline-кнопок (callback_data)
    private static final String CB_AIR = "air";
    private static final String CB_FORECAST = "forecast";
    private static final String CB_SUB = "sub:";      // sub:air или sub:forecast — какой экран показывает сообщение
    private static final String CB_CITIES = "cities";
    private static final String CB_CITY = "city:";    // city:TASHKENT
    private static final String CB_LANG = "lang:";    // lang:UZ

    /** Что показывает сообщение с кнопками. */
    private enum View { AIR, FORECAST }

    /** Постоянное меню внизу экрана — только для личных чатов, на языке чата. */
    private static Map<String, Object> mainKeyboard(Lang l) {
        return Map.of(
                "keyboard", List.of(
                        List.of(key(l, "btn.now"), key(l, "btn.forecast")),
                        List.of(key(l, "btn.subscribe"), key(l, "btn.about")),
                        List.of(key(l, "btn.city"), key(l, "btn.lang"))),
                "resize_keyboard", true,
                "is_persistent", true);
    }

    private static Map<String, Object> key(Lang l, String textKey) {
        return Map.of("text", I18n.t(l, textKey));
    }

    private final TelegramApi telegram;
    private final AirDataService air;
    private final UserStore users;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "air-scheduler");
        t.setDaemon(true); // не мешает программе завершиться
        return t;
    });

    /** Для каждого города: уровень, о котором подписчики уже знают (чтобы не слать одно и то же). */
    private final Map<City, AqiLevel> notifiedLevel = new EnumMap<>(City.class);

    /** Имя бота без @, в нижнем регистре. */
    private String username = "";

    public AirBot(TelegramApi telegram, AirDataService air, UserStore users) {
        this.telegram = telegram;
        this.air = air;
        this.users = users;
    }

    /** Запускает фоновые задачи и бесконечный цикл получения сообщений. */
    public void run() throws InterruptedException {
        if (!loadUsername()) return;
        publishProfile();
        scheduleJobs();
        log("Бот @" + username + " запущен: " + users.stats());
        log(air.hasIqAir()
                ? "Источники: IQAir (текущий AQI) + Open-Meteo (прогноз и концентрации)."
                : "IQAIR_KEY не задан: используем только модель Open-Meteo.");

        long offset = 0;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                for (Object u : telegram.getUpdates(offset, 30)) {
                    Map<String, Object> update = Json.map(u);
                    // Сначала сдвигаем offset: даже если сообщение вызовет ошибку,
                    // Telegram не пришлёт его снова.
                    offset = Json.asLong(update.get("update_id")) + 1;
                    try {
                        handleUpdate(update);
                    } catch (Exception e) {
                        log("Ошибка обработки: " + e);
                    }
                }
            } catch (TelegramApi.TelegramException e) {
                log(e.getMessage());
                if (e.code == 401) {
                    log("Неверный BOT_TOKEN. Проверьте токен у @BotFather.");
                    return;
                }
                if (e.code == 409) {
                    log("Этот бот уже запущен в другом месте (например, на вашем Mac). "
                            + "Остановите вторую копию: одновременно может работать только одна.");
                    Thread.sleep(15000);
                    continue;
                }
                Thread.sleep(5000);
            } catch (IOException e) {
                log("Нет связи с Telegram: " + e.getMessage() + ". Повтор через 5 секунд.");
                Thread.sleep(5000);
            }
        }
    }

    /** Узнаём своё имя (getMe). Повторяем, пока нет связи; при неверном токене — выходим. */
    private boolean loadUsername() throws InterruptedException {
        while (true) {
            try {
                username = telegram.getUsername().toLowerCase(Locale.ROOT);
                return true;
            } catch (TelegramApi.TelegramException e) {
                log(e.getMessage());
                if (e.code == 401) {
                    log("Неверный BOT_TOKEN. Проверьте токен у @BotFather.");
                    return false;
                }
            } catch (IOException e) {
                log("Нет связи с Telegram: " + e.getMessage() + ". Повтор через 5 секунд.");
            }
            Thread.sleep(5000);
        }
    }

    /** Меню команд на обоих языках и узбекское описание бота (русское задаётся в @BotFather). */
    private void publishProfile() throws InterruptedException {
        try {
            for (Lang l : Lang.values()) {
                List<Map<String, Object>> commands = new ArrayList<>();
                for (String c : List.of("air", "forecast", "subscribe", "city", "lang", "aqi", "start")) {
                    commands.add(Map.of("command", c, "description", I18n.t(l, "cmd." + c)));
                }
                telegram.setMyCommands(commands, l == Lang.RU ? null : l.code);
                if (I18n.has(l, "bot.description")) telegram.setMyDescription(I18n.t(l, "bot.description"), l.code);
                if (I18n.has(l, "bot.short")) telegram.setMyShortDescription(I18n.t(l, "bot.short"), l.code);
            }
        } catch (IOException e) {
            log("Не удалось обновить меню команд/описание: " + e.getMessage());
        }
    }

    /** Язык чата: сохранённый или по настройкам Telegram того, кто пишет (и сразу запоминаем). */
    private Lang langOf(long chatId, Map<String, Object> from) throws IOException {
        Lang lang = users.getLang(chatId);
        if (lang == null) {
            String code = from == null ? null : (String) from.get("language_code");
            lang = Lang.fromTelegram(code);
            users.setLang(chatId, lang);
        }
        return lang;
    }

    /** Язык для рассылок: сохранённый или русский. */
    private Lang storedLang(long chatId) {
        Lang lang = users.getLang(chatId);
        return lang == null ? Lang.RU : lang;
    }

    private void handleUpdate(Map<String, Object> update) throws IOException, InterruptedException {
        if (update.get("message") != null) {
            handleMessage(Json.map(update.get("message")));
        } else if (update.get("callback_query") != null) {
            handleCallback(Json.map(update.get("callback_query")));
        } else if (update.get("my_chat_member") != null) {
            handleMembership(Json.map(update.get("my_chat_member")));
        }
    }

    // ---------- Текстовые сообщения и команды ----------

    private void handleMessage(Map<String, Object> message) throws IOException, InterruptedException {
        Map<String, Object> chat = Json.map(message.get("chat"));
        String type = String.valueOf(chat.get("type"));
        if ("channel".equals(type)) return;
        boolean group = isGroup(type);
        long chatId = Json.asLong(chat.get("id"));
        String text = (String) message.get("text");

        if (group) {
            // В группе реагируем только на свои команды, всё остальное — не наше дело.
            if (text == null || !text.trim().startsWith("/")) return;
            String target = commandTarget(text);
            if (target != null && !target.equals(username)) return; // команда другому боту
        }
        Lang l = langOf(chatId, Json.map(message.get("from")));
        Map<String, Object> menu = group ? null : mainKeyboard(l);
        if (text == null) {
            send(chatId, Messages.onlyText(l), menu);
            return;
        }

        String command = normalize(text);
        if (!group) {
            // Кнопка с городом из старой версии меню
            City chosen = cityFromButton(command);
            if (chosen != null) {
                chooseCity(chatId, chosen, false, l);
                return;
            }
            // Кнопки меню внизу экрана — на любом из языков
            String buttonKey = I18n.keyOf(command, "btn.");
            if (buttonKey != null) command = "/" + buttonKey.substring("btn.".length());
        }

        switch (command) {
            case "/start" -> send(chatId, group ? Messages.groupWelcome(l) : Messages.welcome(l), cityButtons(l));
            case "/city" -> send(chatId, Messages.chooseCity(l), cityButtons(l));
            case "/lang" -> send(chatId, Messages.chooseLang(), langButtons());
            case "/help" -> send(chatId, group ? Messages.groupWelcome(l) : Messages.welcome(l),
                    group ? cityButtons(l) : menu);
            case "/aqi", "/about" -> send(chatId, Messages.aboutAqi(l), menu);
            case "/air", "/now" -> withCity(chatId, l, city -> sendView(chatId, city, View.AIR, l));
            case "/forecast" -> withCity(chatId, l, city -> sendView(chatId, city, View.FORECAST, l));
            case "/subscribe" -> withCity(chatId, l, city -> toggleSubscription(chatId, city, group, l));
            default -> {
                // В группе на неизвестные команды молчим, в личке подсказываем.
                if (!group) send(chatId, Messages.notUnderstood(l), menu);
            }
        }
    }

    private static City cityFromButton(String text) {
        for (City c : City.values()) {
            for (Lang l : Lang.values()) {
                if (c.button(l).equals(text)) return c;
            }
        }
        return null;
    }

    // ---------- Нажатия inline-кнопок ----------

    private void handleCallback(Map<String, Object> callback) throws InterruptedException {
        String callbackId = String.valueOf(callback.get("id"));
        String data = String.valueOf(callback.get("data"));
        String toast = null;
        Lang l = Lang.RU;
        try {
            Map<String, Object> message = Json.map(callback.get("message"));
            if (message == null) return; // слишком старое сообщение
            Map<String, Object> chat = Json.map(message.get("chat"));
            long chatId = Json.asLong(chat.get("id"));
            long messageId = Json.asLong(message.get("message_id"));
            boolean group = isGroup(String.valueOf(chat.get("type")));
            l = langOf(chatId, Json.map(callback.get("from")));

            if (data.startsWith(CB_LANG)) {
                Lang chosen = Lang.fromName(data.substring(CB_LANG.length()));
                if (chosen != null) {
                    users.setLang(chatId, chosen);
                    l = chosen;
                    toast = chosen.label;
                    send(chatId, Messages.langChosen(chosen), group ? null : mainKeyboard(chosen));
                }
                return;
            }
            if (data.startsWith(CB_CITY)) {
                City city = City.fromName(data.substring(CB_CITY.length()));
                if (city != null) {
                    toast = "📍 " + city.title(l);
                    chooseCity(chatId, city, group, l);
                }
                return;
            }
            if (CB_CITIES.equals(data)) {
                send(chatId, Messages.chooseCity(l), cityButtons(l));
                return;
            }

            City city = users.getCity(chatId);
            if (city == null) {
                send(chatId, Messages.chooseCity(l), cityButtons(l));
                return;
            }
            switch (data) {
                case CB_AIR -> toast = editView(chatId, messageId, city, View.AIR, l);
                case CB_FORECAST -> toast = editView(chatId, messageId, city, View.FORECAST, l);
                default -> {
                    if (data.startsWith(CB_SUB)) {
                        View view = data.endsWith("forecast") ? View.FORECAST : View.AIR;
                        boolean nowSubscribed = toggleSubscription(chatId, city, group, l);
                        toast = I18n.t(l, nowSubscribed ? "toast.sub.on" : "toast.sub.off");
                        // Обновляем только кнопку подписки под сообщением
                        try {
                            telegram.editMessageReplyMarkup(chatId, messageId, viewButtons(view, chatId, l));
                        } catch (TelegramApi.TelegramException ignored) {
                            // сообщение могли удалить — не страшно
                        }
                    }
                }
            }
        } catch (IOException e) {
            log("Ошибка кнопки " + data + ": " + e.getMessage());
            toast = I18n.t(l, "toast.fail");
        } finally {
            try {
                telegram.answerCallbackQuery(callbackId, toast);
            } catch (IOException e) {
                log("answerCallbackQuery: " + e.getMessage());
            }
        }
    }

    // ---------- Бота добавили в группу / удалили / заблокировали ----------

    private void handleMembership(Map<String, Object> update) throws IOException, InterruptedException {
        Map<String, Object> chat = Json.map(update.get("chat"));
        long chatId = Json.asLong(chat.get("id"));
        String oldStatus = String.valueOf(Json.map(update.get("old_chat_member")).get("status"));
        String newStatus = String.valueOf(Json.map(update.get("new_chat_member")).get("status"));
        boolean wasIn = isActive(oldStatus);
        boolean nowIn = isActive(newStatus);

        if (!wasIn && nowIn && isGroup(String.valueOf(chat.get("type")))) {
            log("Бота добавили в группу " + chat.get("title"));
            Lang l = langOf(chatId, Json.map(update.get("from")));
            send(chatId, Messages.groupWelcome(l), cityButtons(l));
        } else if (wasIn && !nowIn) {
            // Удалили из группы или заблокировали в личке — больше не пишем туда.
            users.setSubscribed(chatId, false);
        }
    }

    private static boolean isActive(String status) {
        return "member".equals(status) || "administrator".equals(status)
                || "creator".equals(status) || "restricted".equals(status);
    }

    // ---------- Общие действия ----------

    private interface CityAction {
        void run(City city) throws IOException, InterruptedException;
    }

    /** Выполняет действие для города чата; если город не выбран, просит выбрать. */
    private void withCity(long chatId, Lang l, CityAction action) throws IOException, InterruptedException {
        City city = users.getCity(chatId);
        if (city == null) {
            send(chatId, Messages.chooseCity(l), cityButtons(l));
        } else {
            action.run(city);
        }
    }

    private void chooseCity(long chatId, City city, boolean group, Lang l) throws IOException, InterruptedException {
        users.setCity(chatId, city);
        Map<String, Object> markup = group
                ? inline(List.of(List.of(button(I18n.t(l, "ibtn.now.long"), CB_AIR),
                        button(I18n.t(l, "ibtn.forecast"), CB_FORECAST))))
                : mainKeyboard(l);
        send(chatId, Messages.cityChosen(l, city, users.isSubscribed(chatId), group), markup);
    }

    /** Отправляет новое сообщение «воздух сейчас» или «прогноз» с кнопками. */
    private void sendView(long chatId, City city, View view, Lang l) throws IOException, InterruptedException {
        CityAir data;
        try {
            data = air.get(city);
        } catch (IOException e) {
            log("Нет данных о воздухе (" + city.title + "): " + e.getMessage());
            send(chatId, Messages.error(l), null);
            return;
        }
        send(chatId, render(view, data, l), viewButtons(view, chatId, l));
    }

    /** Перерисовывает сообщение по нажатию кнопки. Возвращает текст всплывающей подсказки. */
    private String editView(long chatId, long messageId, City city, View view, Lang l)
            throws IOException, InterruptedException {
        CityAir data;
        try {
            data = air.get(city);
        } catch (IOException e) {
            return I18n.t(l, "toast.nodata");
        }
        try {
            telegram.editMessageText(chatId, messageId, render(view, data, l), viewButtons(view, chatId, l));
            return null;
        } catch (TelegramApi.TelegramException e) {
            if (e.getMessage().contains("message is not modified")) {
                return I18n.t(l, "toast.actual");
            }
            throw e;
        }
    }

    private static String render(View view, CityAir data, Lang l) {
        return view == View.AIR ? Messages.current(l, data) : Messages.forecast(l, data);
    }

    /** @return true, если после нажатия чат подписан */
    private boolean toggleSubscription(long chatId, City city, boolean group, Lang l)
            throws IOException, InterruptedException {
        boolean subscribe = !users.isSubscribed(chatId);
        users.setSubscribed(chatId, subscribe);
        send(chatId, subscribe ? Messages.subscribed(l, city) : Messages.unsubscribed(l), group ? null : mainKeyboard(l));
        return subscribe;
    }

    private void send(long chatId, String html, Map<String, Object> markup) throws IOException, InterruptedException {
        telegram.sendMessage(chatId, html, markup);
    }

    // ---------- Кнопки ----------

    private static Map<String, Object> button(String text, String data) {
        return Map.of("text", text, "callback_data", data);
    }

    private static Map<String, Object> inline(List<List<Map<String, Object>>> rows) {
        return Map.of("inline_keyboard", rows);
    }

    /** Кнопки выбора города, по два в ряд. */
    private static Map<String, Object> cityButtons(Lang l) {
        List<List<Map<String, Object>>> rows = new ArrayList<>();
        List<Map<String, Object>> row = new ArrayList<>();
        for (City c : City.values()) {
            row.add(button(c.button(l), CB_CITY + c.name()));
            if (row.size() == 2) {
                rows.add(row);
                row = new ArrayList<>();
            }
        }
        if (!row.isEmpty()) rows.add(row);
        return inline(rows);
    }

    private static Map<String, Object> langButtons() {
        List<Map<String, Object>> row = new ArrayList<>();
        for (Lang l : Lang.values()) row.add(button(l.label, CB_LANG + l.name()));
        return inline(List.of(row));
    }

    /** Кнопки под сообщением «воздух сейчас» / «прогноз». */
    private Map<String, Object> viewButtons(View view, long chatId, Lang l) {
        List<Map<String, Object>> first = view == View.AIR
                ? List.of(button(I18n.t(l, "ibtn.refresh"), CB_AIR), button(I18n.t(l, "ibtn.forecast"), CB_FORECAST))
                : List.of(button(I18n.t(l, "ibtn.now"), CB_AIR), button(I18n.t(l, "ibtn.refresh"), CB_FORECAST));
        String subData = CB_SUB + (view == View.AIR ? "air" : "forecast");
        List<Map<String, Object>> second = List.of(
                button(I18n.t(l, users.isSubscribed(chatId) ? "ibtn.unsubscribe" : "ibtn.subscribe"), subData),
                button(I18n.t(l, "ibtn.city"), CB_CITIES));
        return inline(List.of(first, second));
    }

    // ---------- Разбор команд ----------

    private static boolean isGroup(String chatType) {
        return "group".equals(chatType) || "supergroup".equals(chatType);
    }

    /** "/air@MyBot" → "mybot"; "/air" → null. */
    private static String commandTarget(String text) {
        String first = text.trim().split("\\s+")[0];
        int at = first.indexOf('@');
        return at > 0 ? first.substring(at + 1).toLowerCase(Locale.ROOT) : null;
    }

    /** "/start@MyBot payload" → "/start"; текст кнопок оставляем как есть. */
    private static String normalize(String text) {
        text = text.trim();
        if (!text.startsWith("/")) return text;
        String first = text.split("\\s+")[0];
        int at = first.indexOf('@');
        return (at > 0 ? first.substring(0, at) : first).toLowerCase(Locale.ROOT);
    }

    // ---------- Фоновые задачи ----------

    private void scheduleJobs() {
        ZonedDateTime now = ZonedDateTime.now(UZ_TIME);
        ZonedDateTime nextMorning = now.withHour(MORNING_HOUR).withMinute(0).withSecond(0).withNano(0);
        if (!nextMorning.isAfter(now)) nextMorning = nextMorning.plusDays(1);
        long delay = Duration.between(now, nextMorning).toMillis();

        scheduler.scheduleAtFixedRate(safe(this::sendMorningReports),
                delay, TimeUnit.DAYS.toMillis(1), TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(safe(this::checkAllCities),
                0, 30, TimeUnit.MINUTES);

        log("Утренняя сводка: " + nextMorning.toLocalDateTime() + ", проверка воздуха каждые 30 минут.");
    }

    private void sendMorningReports() throws InterruptedException {
        for (City city : City.values()) {
            List<Long> subs = users.subscribersOf(city);
            if (subs.isEmpty()) continue;
            try {
                CityAir data = air.get(city);
                broadcast(subs, l -> Messages.morning(l, data));
            } catch (IOException e) {
                log("Утренняя сводка для " + city.title + " не отправлена: " + e.getMessage());
            }
        }
    }

    private void checkAllCities() throws InterruptedException {
        for (City city : City.values()) {
            try {
                checkForAlerts(city);
            } catch (IOException e) {
                log("Проверка воздуха " + city.title + " не удалась: " + e.getMessage());
            }
        }
    }

    /** Предупреждаем, когда воздух становится вредным, и сообщаем, когда он снова нормальный. */
    private void checkForAlerts(City city) throws IOException, InterruptedException {
        CityAir report = air.get(city);
        AqiLevel level = report.level();
        AqiLevel known = notifiedLevel.get(city);

        if (known == null) {
            // Первый запуск: запоминаем текущий уровень, чтобы не рассылать
            // предупреждение при каждом перезапуске бота.
            notifiedLevel.put(city, level);
            String source = report.isMeasured()
                    ? "IQAir, станции: " + report.measured().stationCity()
                    + String.format(Locale.US, ", %.0f км", report.measured().distanceKm())
                    : "модель Open-Meteo";
            log(city.title + ": AQI " + report.aqi() + " (" + level.title(Lang.RU) + ") — " + source);
            return;
        }

        if (level.isAtLeast(ALERT_LEVEL) && level.isWorseThan(known)) {
            broadcast(users.subscribersOf(city), l -> Messages.alert(l, report));
            notifiedLevel.put(city, level);
        } else if (known.isAtLeast(ALERT_LEVEL) && !level.isWorseThan(AqiLevel.MODERATE)) {
            broadcast(users.subscribersOf(city), l -> Messages.improved(l, report));
            notifiedLevel.put(city, level);
        } else if (level.isAtLeast(ALERT_LEVEL) && known.isWorseThan(level)) {
            // Стало немного лучше, но всё ещё вредно: тихо запоминаем,
            // чтобы предупредить снова, если уровень опять поднимется.
            notifiedLevel.put(city, level);
        }
    }

    private void broadcast(List<Long> chatIds, java.util.function.Function<Lang, String> text) throws InterruptedException {
        if (chatIds.isEmpty()) return;
        log("Рассылка " + chatIds.size() + " подписчикам");
        for (long chatId : chatIds) {
            try {
                Lang l = storedLang(chatId);
                send(chatId, text.apply(l), viewButtons(View.AIR, chatId, l));
            } catch (TelegramApi.TelegramException e) {
                if (e.code == 403) {
                    // Бота заблокировали или удалили из группы — убираем из рассылки.
                    try {
                        users.setSubscribed(chatId, false);
                    } catch (IOException ignored) {
                        // не критично
                    }
                } else {
                    log("Не отправлено " + chatId + ": " + e.getMessage());
                }
            } catch (IOException e) {
                log("Не отправлено " + chatId + ": " + e.getMessage());
            }
            Thread.sleep(50); // лимит Telegram — около 30 сообщений в секунду
        }
    }

    private interface Job {
        void run() throws Exception;
    }

    /** Ошибка в фоновой задаче не должна останавливать расписание. */
    private static Runnable safe(Job job) {
        return () -> {
            try {
                job.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log("Ошибка фоновой задачи: " + e.getMessage());
            }
        };
    }

    static void log(String msg) {
        System.out.println("[" + ZonedDateTime.now(UZ_TIME).toLocalTime().withNano(0) + "] " + msg);
    }
}
