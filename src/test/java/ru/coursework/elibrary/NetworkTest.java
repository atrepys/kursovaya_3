package ru.coursework.elibrary;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Проверки реальных HTTP-запросов RestAssured на локальном сервере. */
class NetworkTest {
    private HttpServer server;

    /** Освобождает серверный порт после проверки. */
    @AfterEach void close() {
        if (server != null) server.stop(0);
    }

    /** Проверяет метод GET, query-параметры, сессию и чтение ответа с кодировкой. */
    @Test void sendsGetWithAuthorAndPage() throws Exception {
        AtomicReference<String> request = new AtomicReference<>();
        AtomicReference<String> cookie = new AtomicReference<>();
        start(200, "<html><meta charset='utf-8'>Пример</html>", request, cookie);
        SiteClient client = new SiteClient(base(), "sid=example-session", 0, 1000);
        PageSource.Page page = client.load(679517, 2);
        assertTrue(request.get().startsWith("GET "));
        assertTrue(request.get().contains("authorid=679517"));
        assertTrue(request.get().contains("pagenum=2"));
        assertTrue(request.get().contains("show_option=1"));
        assertTrue(request.get().contains("show_hash=0"));
        assertEquals("sid=example-session", cookie.get());
        assertEquals("UTF-8", page.charset());
        assertTrue(new String(page.bytes(), StandardCharsets.UTF_8).contains("Пример"));
    }

    /** HTTP-отказ обрабатывается как ограничение доступа. */
    @Test void recognizesHttpAccessFailure() throws Exception {
        start(403, "Access denied", new AtomicReference<>(), new AtomicReference<>());
        assertThrows(PageSource.AccessException.class, () -> new SiteClient(base(), "", 0, 1000).load(10, 1));
    }

    /** Ошибка сервера не становится автором с нулевыми показателями. */
    @Test void handlesServerError() throws Exception {
        start(503, "Unavailable", new AtomicReference<>(), new AtomicReference<>());
        assertThrows(IOException.class, () -> new SiteClient(base(), "", 0, 1000).load(10, 1));
    }

    /** Не позволяет поместить перевод строки в заголовок сессии. */
    @Test void rejectsHeaderInjection() {
        assertThrows(IllegalArgumentException.class, () -> new SiteClient("sid=x\r\nX-Test: y"));
    }

    /** Получает гостевые cookies с главной страницы один раз и отправляет их при следующих GET. */
    @Test void createsAndReusesGuestSession() throws Exception {
        AtomicInteger homeRequests = new AtomicInteger();
        AtomicInteger publicationRequests = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            homeRequests.incrementAndGet();
            exchange.getResponseHeaders().set("Set-Cookie", "guest=ready; Path=/; HttpOnly");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.createContext("/author_items.asp", exchange -> {
            publicationRequests.incrementAndGet();
            String header = exchange.getRequestHeaders().getFirst("Cookie");
            byte[] body = "publications".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(header != null && header.contains("guest=ready") ? 200 : 403, body.length);
            try (var stream = exchange.getResponseBody()) { stream.write(body); }
        });
        server.start();
        var client = new SiteClient(base(), "", 0, 1000);
        assertTrue(new String(client.load(10, 1).bytes(), StandardCharsets.UTF_8).contains("publications"));
        client.load(20, 1);
        assertEquals(1, homeRequests.get());
        assertEquals(2, publicationRequests.get());
    }

    /** Следует переходу на defaultx.asp с пустым query и фрагментом, сохраняя cookies обоих ответов. */
    @Test void followsHomeRedirectAndKeepsCookies() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Set-Cookie", "first=one; Path=/");
            exchange.getResponseHeaders().set("Location", "/defaultx.asp?#top");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/defaultx.asp", exchange -> {
            exchange.getResponseHeaders().set("Set-Cookie", "second=two; Path=/");
            exchange.sendResponseHeaders(200, -1); exchange.close();
        });
        server.createContext("/author_items.asp", exchange -> {
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            boolean ready = cookie != null && cookie.contains("first=one") && cookie.contains("second=two");
            exchange.sendResponseHeaders(ready ? 200 : 403, -1); exchange.close();
        });
        server.start();
        assertDoesNotThrow(() -> new SiteClient(base(), "", 0, 1000).load(10, 1));
    }

    /** Разрешает служебный переход внутри сайта и обновление гостевой сессии. */
    @Test void followsInternalSessionRedirect() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            if (cookie == null || !cookie.contains("ready=yes")) {
                exchange.getResponseHeaders().set("Location", "/session_ready.asp");
                exchange.sendResponseHeaders(302, -1);
            } else exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.createContext("/session_ready.asp", exchange -> {
            exchange.getResponseHeaders().set("Set-Cookie", "ready=yes; Path=/");
            exchange.getResponseHeaders().set("Location", "/author_items.asp?authorid=10");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.start();
        assertDoesNotThrow(() -> new SiteClient(base(), "", 0, 1000).load(10, 1));
    }

    /** Сообщает именно об ограничении гостевого доступа, не требуя входа без проверки причины. */
    @Test void identifiesIpRestrictionRedirect() throws Exception {
        AtomicInteger restrictedRequests = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            exchange.getResponseHeaders().set("Location", "/ip_restricted.asp?rpage=private-value");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/ip_restricted.asp", exchange -> {
            restrictedRequests.incrementAndGet(); exchange.sendResponseHeaders(403, -1); exchange.close();
        });
        server.start();
        var error = assertThrows(PageSource.AccessException.class, () -> new SiteClient(base(), "", 0, 1000).load(10, 1));
        assertTrue(error.getMessage().contains("гостевой доступ"));
        assertFalse(error.getMessage().contains("private-value"));
        assertEquals(0, restrictedRequests.get());
    }

    /** Сравнивает стандартные порты и не разрешает посторонние узлы, иной порт или понижение HTTPS. */
    @Test void restrictsRedirectOrigins() {
        URI origin = URI.create("https://elibrary.ru/");
        assertTrue(SiteClient.sameService(origin, URI.create("https://www.elibrary.ru:443/defaultx.asp")));
        assertFalse(SiteClient.sameService(origin, URI.create("https://elibrary.ru.example.org/author_items.asp")));
        assertFalse(SiteClient.sameService(origin, URI.create("https://elibrary.ru:8443/author_items.asp")));
        assertFalse(SiteClient.sameService(origin, URI.create("http://elibrary.ru/author_items.asp")));
        assertFalse(SiteClient.sameService(origin, URI.create("https://user@elibrary.ru/author_items.asp")));
    }

    /** Получает несколько HTML-страниц через RestAssured и рассчитывает статистику полного набора авторов. */
    @Test void analyzesAuthorsFromHttpPages() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            requests.incrementAndGet();
            String query = exchange.getRequestURI().getQuery();
            String author = java.util.regex.Pattern.compile("authorid=([0-9]+)").matcher(query).results().findFirst().orElseThrow().group(1);
            String page = java.util.regex.Pattern.compile("pagenum=([0-9]+)").matcher(query).results().findFirst().orElseThrow().group(1);
            byte[] body = Files.readAllBytes(Path.of("src/test/resources/pages", author + "-" + page + ".html"));
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (var stream = exchange.getResponseBody()) { stream.write(body); }
        });
        server.start();
        var ids = new AuthorFile().read(Path.of("src/test/resources/authors.txt"));
        var result = new AnalysisService().analyze(ids, new SiteClient(base(), "", 0, 1000), text -> { }, author -> { });
        assertEquals(4, requests.get());
        assertTrue(result.stream().allMatch(a -> a.status() == AuthorResult.Status.COMPLETE));
        assertEquals(java.util.List.of(4, 2, 0), result.stream().map(AuthorResult::hIndex).toList());
        assertEquals(java.util.List.of(2, 1, 0), result.stream().map(a -> a.uncited().size()).toList());
    }

    /** Переходит на тот же список публикаций после нормального перенаправления. */
    @Test void followsSameSitePublicationRedirect() throws Exception {
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            if (requests.incrementAndGet() == 1) {
                exchange.getResponseHeaders().set("Location", "/author_items.asp?authorid=10&pagenum=1&ready=1");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            } else {
                byte[] body = "<html>Страница публикаций</html>".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (var stream = exchange.getResponseBody()) { stream.write(body); }
            }
        });
        server.start();
        var page = new SiteClient(base(), "sid=example-session", 0, 1000).load(10, 1);
        assertTrue(new String(page.bytes(), StandardCharsets.UTF_8).contains("Страница публикаций"));
        assertEquals(2, requests.get());
    }

    /** Не отправляет сессию на чужой адрес и страницу входа. */
    @Test void rejectsUnrelatedRedirects() throws Exception {
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().set("Location", "https://example.com/author_items.asp");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        assertThrows(PageSource.AccessException.class, () -> new SiteClient(base(), "sid=example-session", 0, 1000).load(10, 1));
        assertEquals(1, requests.get());
    }

    /** Останавливает зацикленное перенаправление после ограниченного числа обращений. */
    @Test void stopsRedirectLoop() throws Exception {
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().set("Location", "/author_items.asp?authorid=10");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        assertThrows(PageSource.AccessException.class, () -> new SiteClient(base(), "", 0, 1000).load(10, 1));
        assertEquals(4, requests.get());
    }

    /** Создаёт небольшой локальный HTTP-источник. */
    private void start(int status, String html, AtomicReference<String> request, AtomicReference<String> cookie) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            request.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(status, body.length);
            try (var stream = exchange.getResponseBody()) { stream.write(body); }
        });
        server.start();
    }

    /** Возвращает адрес локального сервера. */
    private URI base() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }
}
