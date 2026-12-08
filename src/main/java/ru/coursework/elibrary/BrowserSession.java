package ru.coursework.elibrary;

import java.io.IOException;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Общая сессия окна eLIBRARY и GET-запросов; хранится в памяти приложения. */
final class BrowserSession {
    private final URI origin;
    private final CookieManager cookies = new SessionCookies();
    private String userAgent = "PublicationAnalyzer/1.0";
    private boolean connected;

    /** Создаёт сессию официального сайта. */
    BrowserSession() {
        this(URI.create("https://elibrary.ru/"));
    }

    /** Задаёт исходный адрес для проверки обмена с локальным сервером. */
    BrowserSession(URI origin) {
        this.origin = origin;
    }

    /** Подключает сессию до создания WebView. */
    void install() {
        CookieHandler.setDefault(cookies);
    }

    /** Возвращает исходный адрес общего подключения. */
    URI origin() {
        return origin;
    }

    /** Запоминает настоящий User-Agent встроенного браузера для запросов этой же сессии. */
    synchronized void setUserAgent(String value) {
        if (value == null || value.isBlank() || value.contains("\r") || value.contains("\n")) {
            throw new IllegalArgumentException("Invalid browser user agent");
        }
        userAgent = value;
    }

    /** Возвращает User-Agent сессии. */
    synchronized String userAgent() {
        return userAgent;
    }

    /** Возвращает только подходящие адресу cookies, не раскрывая их в интерфейсе или журнале. */
    synchronized String header(URI address) throws IOException {
        if (!SiteClient.sameService(origin, address)) return "";
        return cookies.get(address, Map.of()).entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase("Cookie"))
                .flatMap(entry -> entry.getValue().stream()).collect(java.util.stream.Collectors.joining("; "));
    }

    /** Принимает обновления сессии только от исходного сервиса. */
    synchronized void accept(URI address, Map<String, List<String>> headers) throws IOException {
        if (SiteClient.sameService(origin, address)) cookies.put(address, headers);
    }

    /** Отмечает подтверждённое открытие списка публикаций в браузере. */
    void confirm() {
        connected = true;
    }

    /** Проверяет, подтверждено ли подключение пользователем. */
    boolean connected() {
        return connected;
    }

    /** Сохраняет правила Secure и HttpOnly при служебных JavaScript-адресах WebKit. */
    private static final class SessionCookies extends CookieManager {
        /** Принимает cookies только от сервера соответствующего домена. */
        SessionCookies() {
            super(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        }

        /** Отдаёт JavaScript только доступные ему cookies с подходящими доменом и путём. */
        @Override public Map<String, List<String>> get(URI uri, Map<String, List<String>> headers) throws IOException {
            if (!isScript(uri)) return super.get(uri, headers);
            URI address = scriptAddress(uri);
            CookieManager visible = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
            getCookieStore().get(address).stream().filter(cookie -> !cookie.isHttpOnly())
                    .forEach(cookie -> visible.getCookieStore().add(address, cookie));
            return visible.get(address, headers);
        }

        /** Не позволяет JavaScript установить HttpOnly cookie. */
        @Override public void put(URI uri, Map<String, List<String>> headers) throws IOException {
            if (!isScript(uri)) {
                super.put(uri, headers);
                return;
            }
            Map<String, List<String>> accepted = new LinkedHashMap<>();
            for (var entry : headers.entrySet()) {
                if (!"Set-Cookie".equalsIgnoreCase(entry.getKey())) continue;
                List<String> values = new ArrayList<>();
                for (String value : entry.getValue()) {
                    try {
                        if (HttpCookie.parse(value).stream().noneMatch(HttpCookie::isHttpOnly)) values.add(value);
                    } catch (IllegalArgumentException ignored) { }
                }
                accepted.put(entry.getKey(), values);
            }
            super.put(scriptAddress(uri), accepted);
        }

        /** Определяет служебный протокол JavaFX WebKit. */
        private boolean isScript(URI uri) {
            return "javascript".equalsIgnoreCase(uri.getScheme()) || "javascripts".equalsIgnoreCase(uri.getScheme());
        }

        /** Восстанавливает HTTP-протокол для стандартной проверки пути и флага Secure. */
        private URI scriptAddress(URI uri) {
            String scheme = "javascripts".equalsIgnoreCase(uri.getScheme()) ? "https" : "http";
            return URI.create(scheme + ":" + uri.getRawSchemeSpecificPart());
        }
    }
}
