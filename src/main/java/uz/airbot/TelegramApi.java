package uz.airbot;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Тонкая обёртка над Telegram Bot API (https://core.telegram.org/bots/api). */
public final class TelegramApi {

    /** Ошибка, которую вернул сам Telegram (например, 403, если пользователь заблокировал бота). */
    public static final class TelegramException extends IOException {
        private static final long serialVersionUID = 1L;
        public final int code;

        TelegramException(int code, String description) {
            super("Telegram " + code + ": " + description);
            this.code = code;
        }
    }

    private final String baseUrl;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    public TelegramApi(String token) {
        this(token, "https://api.telegram.org");
    }

    /** apiRoot можно подменить (например, на локальный сервер для тестов). */
    public TelegramApi(String token, String apiRoot) {
        this.baseUrl = apiRoot + "/bot" + token + "/";
    }

    public Object call(String method, Map<String, Object> params) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + method))
                .timeout(Duration.ofSeconds(70)) // больше, чем таймаут long polling
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(params)))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        Map<String, Object> body;
        try {
            body = Json.map(Json.parse(response.body()));
        } catch (RuntimeException e) {
            throw new IOException("Telegram вернул не JSON, HTTP " + response.statusCode());
        }
        if (!Boolean.TRUE.equals(body.get("ok"))) {
            Object code = body.get("error_code");
            int errorCode = code == null ? response.statusCode() : (int) Json.asLong(code);
            throw new TelegramException(errorCode, String.valueOf(body.get("description")));
        }
        return body.get("result");
    }

    /** Long polling: ждёт новые сообщения до timeoutSeconds секунд. */
    public List<Object> getUpdates(long offset, int timeoutSeconds) throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("offset", offset);
        params.put("timeout", timeoutSeconds);
        params.put("allowed_updates", List.of("message", "callback_query", "my_chat_member"));
        return Json.list(call("getUpdates", params));
    }

    /** Имя бота без @ (нужно, чтобы в группах отличать свои команды от чужих). */
    public String getUsername() throws IOException, InterruptedException {
        Object username = Json.map(call("getMe", new LinkedHashMap<>())).get("username");
        return username == null ? "" : username.toString();
    }

    /** Заменяет текст и кнопки уже отправленного сообщения. */
    public void editMessageText(long chatId, long messageId, String html, Map<String, Object> inlineMarkup)
            throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("chat_id", chatId);
        params.put("message_id", messageId);
        params.put("text", html);
        params.put("parse_mode", "HTML");
        params.put("disable_web_page_preview", true);
        if (inlineMarkup != null) params.put("reply_markup", inlineMarkup);
        call("editMessageText", params);
    }

    /** Меню команд. languageCode = null — для всех языков по умолчанию. */
    public void setMyCommands(List<Map<String, Object>> commands, String languageCode)
            throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("commands", commands);
        if (languageCode != null) params.put("language_code", languageCode);
        call("setMyCommands", params);
    }

    /** Текст в пустом чате до нажатия «Старт» для пользователей с этим языком Telegram. */
    public void setMyDescription(String description, String languageCode) throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("description", description);
        params.put("language_code", languageCode);
        call("setMyDescription", params);
    }

    /** Короткое описание в профиле бота для пользователей с этим языком Telegram. */
    public void setMyShortDescription(String shortDescription, String languageCode)
            throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("short_description", shortDescription);
        params.put("language_code", languageCode);
        call("setMyShortDescription", params);
    }

    /** Заменяет только кнопки под сообщением. */
    public void editMessageReplyMarkup(long chatId, long messageId, Map<String, Object> inlineMarkup)
            throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("chat_id", chatId);
        params.put("message_id", messageId);
        params.put("reply_markup", inlineMarkup);
        call("editMessageReplyMarkup", params);
    }

    /** Ответ на нажатие inline-кнопки (без него у кнопки крутятся «часики»). */
    public void answerCallbackQuery(String callbackId, String toast) throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("callback_query_id", callbackId);
        if (toast != null) params.put("text", toast);
        call("answerCallbackQuery", params);
    }

    public void sendMessage(long chatId, String html, Map<String, Object> replyMarkup)
            throws IOException, InterruptedException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("chat_id", chatId);
        params.put("text", html);
        params.put("parse_mode", "HTML");
        params.put("disable_web_page_preview", true);
        if (replyMarkup != null) params.put("reply_markup", replyMarkup);
        call("sendMessage", params);
    }
}
