package ru.coursework.elibrary;

import io.restassured.RestAssured;
import io.restassured.config.HttpClientConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.config.SSLConfig;
import io.restassured.filter.cookie.CookieFilter;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Выполняет GET-запросы к eLIBRARY в общей с окном подключения сессии. */
public final class SiteClient implements PageSource {
    private static final Logger LOG = LogManager.getLogger(SiteClient.class);
    private final URI base;
    private final String cookie;
    private final long intervalMillis;
    private final int timeoutMillis;
    private final CookieFilter cookies = new CookieFilter();
    private SSLConfig tls;
    private long previousRequest;
    private boolean sessionReady;
    private URI responseLocation;
    private BrowserSession browserSession;

    /** Получает публикации с подключением, установленным во встроенном браузере. */
    SiteClient(BrowserSession session) {
        this(session.origin(), session, 2000, 15000, null);
    }

    /** Позволяет проверить перенос браузерной сессии на локальном HTTP-сервере. */
    SiteClient(URI base, BrowserSession session, long intervalMillis, int timeoutMillis, SSLConfig tls) {
        this(base, "", intervalMillis, timeoutMillis, tls);
        browserSession = session;
    }

    /** Создаёт соединение с eLIBRARY; сессия хранится только до завершения запуска. */
    public SiteClient(String cookie) {
        this(URI.create("https://elibrary.ru/"), cookie, 2000, 15000);
    }

    /** Задаёт локальный адрес и интервалы для проверок сетевого обмена. */
    SiteClient(URI base, String cookie, long intervalMillis, int timeoutMillis) {
        this(base, cookie, intervalMillis, timeoutMillis, null);
    }

    /** Позволяет проверить HTTPS с отдельным хранилищем тестового центра сертификации. */
    SiteClient(URI base, String cookie, long intervalMillis, int timeoutMillis, SSLConfig tls) {
        if (cookie != null && (cookie.contains("\r") || cookie.contains("\n"))) {
            throw new IllegalArgumentException("Сессия должна быть записана в одну строку.");
        }
        this.base = base;
        String value = cookie == null ? "" : cookie.strip();
        this.cookie = value.regionMatches(true, 0, "Cookie:", 0, 7) ? value.substring(7).strip() : value;
        this.intervalMillis = intervalMillis;
        this.timeoutMillis = timeoutMillis;
        this.tls = tls;
    }

    /** Получает страницу; ограничение доступа и сбой HTTPS не становятся нулевой статистикой. */
    @Override public Page load(long authorId, int page) throws IOException, InterruptedException {
        try {
            prepareSession();
            URI address = base.resolve("author_items.asp?authorid=" + authorId + "&pagenum=" + page
                    + "&show_option=1&show_hash=0&show_refs=1&hide_doubles=1&sortorder=0&order=1");
            Response response = follow(address, authorId, page);
            byte[] bytes = content(response, false);
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Обработка отменена");
            return new Page(bytes, charset(response.contentType()), responseLocation);
        } catch (InterruptedException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (TlsSupport.isTlsFailure(e)) {
                LOG.warn("HTTPS connection failed for authorId=" + authorId, e);
                throw TlsSupport.connectionFailure(e);
            }
            if (e instanceof IOException io) throw io;
            throw new IOException("Не удалось получить страницу. Проверьте подключение к интернету или повторите позже.", e);
        }
    }

    /** Получает обычные гостевые cookies с главной страницы один раз за обработку списка авторов. */
    private void prepareSession() throws IOException, InterruptedException {
        if (sessionReady) return;
        if (browserSession != null) {
            LOG.info("Using the in-app browser connection");
        } else if (cookie.isEmpty()) {
            LOG.info("Opening guest session");
            content(follow(base.resolve("/"), 0, 0), true);
        } else {
            LOG.info("Using an existing HTTP session");
        }
        sessionReady = true;
    }

    /** Обрабатывает до трёх перенаправлений внутри сервиса, сохраняя выданные сервером cookies. */
    private Response follow(URI address, long authorId, int page) throws IOException, InterruptedException {
        URI target = requestAddress(address);
        for (int attempt = 0; attempt <= 3; attempt++) {
            waitForInterval();
            Response response = request(target).get(target);
            if (browserSession != null) {
                var headers = response.headers().asList().stream().filter(header -> header.getName().equalsIgnoreCase("Set-Cookie"))
                        .map(io.restassured.http.Header::getValue).toList();
                browserSession.accept(target, java.util.Map.of("Set-Cookie", headers));
            }
            responseLocation = target;
            int status = response.statusCode();
            LOG.info("GET {}{}: HTTP={}, authorId={}, page={}", target.getHost(), target.getRawPath(), status, authorId, page);
            if (!List.of(301, 302, 303, 307, 308).contains(status)) return response;
            String location = response.header("Location");
            try (InputStream ignored = response.asInputStream()) { }
            URI next = location == null ? null : requestAddress(target.resolve(location));
            if (next == null || !sameService(base, next)) {
                throw new AccessException("Получено перенаправление за пределы eLIBRARY. Данные не загружены.");
            }
            LOG.info("Redirect to {}{}", next.getHost(), next.getRawPath());
            String restriction = restrictionAt(next);
            if (restriction != null) throw new AccessException(restriction);
            target = next;
        }
        throw new AccessException("Сайт повторяет перенаправления. Нажмите «Подключиться», откройте список публикаций и повторите анализ.");
    }

    /** Убирает фрагмент страницы и пустой знак вопроса, который RestAssured не принимает в конце URI. */
    private URI requestAddress(URI address) {
        String text = address.toASCIIString();
        int fragment = text.indexOf('#');
        if (fragment >= 0) text = text.substring(0, fragment);
        if ("".equals(address.getRawQuery()) && text.endsWith("?")) text = text.substring(0, text.length() - 1);
        return URI.create(text);
    }

    /** Разрешает только исходный узел или два официальных адреса eLIBRARY с тем же протоколом и портом. */
    static boolean sameService(URI origin, URI target) {
        if (target.getHost() == null || target.getUserInfo() != null || !origin.getScheme().equalsIgnoreCase(target.getScheme())) return false;
        boolean sameHost = origin.getHost().equalsIgnoreCase(target.getHost());
        boolean aliases = officialHost(origin.getHost()) && officialHost(target.getHost());
        return (sameHost || aliases) && effectivePort(origin) == effectivePort(target);
    }

    /** Проверяет фиксированный список адресов сервиса. */
    private static boolean officialHost(String host) {
        return "elibrary.ru".equalsIgnoreCase(host) || "www.elibrary.ru".equalsIgnoreCase(host);
    }

    /** Сравнивает явный порт с портом протокола по умолчанию. */
    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /** Отличает страницу ограничения гостевого доступа от обычных служебных переходов сайта. */
    private String restrictionAt(URI address) {
        String path = address.getPath().toLowerCase(Locale.ROOT);
        if (path.contains("ip_restricted") || path.contains("blockedip")) {
            return "eLIBRARY ограничил гостевой доступ для текущего подключения. Откройте сайт кнопкой «Подключиться»; если требуется вход, выполните его в окне сайта.";
        }
        if (path.contains("captcha") || path.contains("capcha")) {
            return "Сайт запросил проверку. Выполните её в окне «Подключиться», затем повторите анализ.";
        }
        return null;
    }

    /** Проверяет HTTP-статус; отсутствие главной страницы локального тестового сервера не мешает GET списка. */
    private byte[] content(Response response, boolean homepage) throws IOException {
        int status = response.statusCode();
        if (status == 200) return readBody(response);
        try (InputStream ignored = response.asInputStream()) { }
        if (homepage && status == 404) return new byte[0];
        if (status == 401 || status == 403 || status == 429) {
            throw new AccessException("eLIBRARY ограничил доступ (HTTP " + status + "). Откройте сайт через «Подключиться» и повторите анализ после входа или проверки сайта.");
        }
        throw new IOException("Сайт вернул HTTP " + status + ".");
    }

    /** Формирует GET-запрос без вывода сессионных данных в журнал. */
    private RequestSpecification request(URI target) throws IOException {
        RestAssuredConfig config = RestAssuredConfig.config().httpClient(HttpClientConfig.httpClientConfig()
                .setParam("http.connection.timeout", timeoutMillis).setParam("http.socket.timeout", timeoutMillis));
        if (base.getScheme().equalsIgnoreCase("https")) {
            if (tls == null) tls = TlsSupport.configuration();
            config = config.sslConfig(tls);
        }
        RequestSpecification request = RestAssured.given().config(config).redirects().follow(false)
                .header("User-Agent", browserSession == null ? "PublicationAnalyzer/1.0" : browserSession.userAgent())
                .header("Accept", "text/html");
        if (browserSession != null) {
            String header = browserSession.header(target);
            return header.isEmpty() ? request : request.header("Cookie", header);
        }
        return cookie.isEmpty() ? request.filter(cookies) : request.header("Cookie", cookie);
    }

    /** Соблюдает паузу между обращениями и поддерживает отмену ожидания. */
    private void waitForInterval() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Обработка отменена");
        long remaining = intervalMillis - (System.nanoTime() - previousRequest) / 1_000_000;
        if (previousRequest != 0 && remaining > 0) Thread.sleep(remaining);
        previousRequest = System.nanoTime();
    }

    /** Читает ограниченное число байтов и закрывает поток ответа. */
    private byte[] readBody(Response response) throws IOException {
        try (InputStream stream = response.asInputStream()) {
            byte[] bytes = stream.readNBytes(10_485_761);
            if (bytes.length > 10_485_760) throw new IOException("Ответ сайта превышает 10 МБ.");
            return bytes;
        }
    }

    /** Извлекает кодировку из HTTP-заголовка, оставляя автоопределение при её отсутствии. */
    private String charset(String contentType) {
        if (contentType == null) return null;
        Matcher match = Pattern.compile("(?i)charset\\s*=\\s*[\"']?([^;\\s\"']+)").matcher(contentType);
        return match.find() ? match.group(1) : null;
    }
}
