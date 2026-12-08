package ru.coursework.elibrary;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.CookieHandler;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет обмен между браузерной сессией и GET-клиентом без ручного ввода заголовков. */
class BrowserSessionTest {
    private final CookieHandler previous = CookieHandler.getDefault();
    private HttpServer server;

    /** Восстанавливает глобальную настройку и освобождает порт. */
    @AfterEach void close() {
        CookieHandler.setDefault(previous);
        if (server != null) server.stop(0);
    }

    /** RestAssured использует сессию браузера и получает её обновления от сервера. */
    @Test void sharesBrowserSessionAndRefreshesIt() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/author_items.asp", exchange -> {
            int number = requests.incrementAndGet();
            String header = exchange.getRequestHeaders().getFirst("Cookie");
            String agent = exchange.getRequestHeaders().getFirst("User-Agent");
            boolean ready = header != null && header.contains(number == 1 ? "sid=from-browser" : "sid=refreshed")
                    && "ActualTestWebView/1.0".equals(agent);
            exchange.getResponseHeaders().set("Set-Cookie", "sid=refreshed; Path=/; HttpOnly");
            exchange.sendResponseHeaders(ready ? 200 : 403, -1);
            exchange.close();
        });
        server.start();
        URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        BrowserSession session = new BrowserSession(origin);
        session.setUserAgent("ActualTestWebView/1.0");
        session.accept(origin, Map.of("Set-Cookie", List.of("sid=from-browser; Path=/; HttpOnly")));
        SiteClient client = new SiteClient(origin, session, 0, 1000, null);
        client.load(10, 1);
        client.load(10, 2);
        assertEquals(2, requests.get());
        assertTrue(session.header(origin).contains("sid=refreshed"));
    }

    /** Соблюдает домен, путь и Secure при отправке запроса; не принимает чужие cookies. */
    @Test void respectsCookieScope() throws Exception {
        URI origin = URI.create("https://elibrary.ru/");
        BrowserSession session = new BrowserSession(origin);
        session.accept(origin, Map.of("Set-Cookie", List.of("sid=private; Secure; HttpOnly; Path=/author_items.asp")));
        assertTrue(session.header(origin.resolve("author_items.asp")).contains("sid=private"));
        assertEquals("", session.header(origin.resolve("other.asp")));
        assertEquals("", session.header(URI.create("http://elibrary.ru/author_items.asp")));
        assertEquals("", session.header(URI.create("https://example.com/author_items.asp")));
        session.accept(URI.create("https://example.com/"), Map.of("Set-Cookie", List.of("foreign=bad; Domain=elibrary.ru; Path=/")));
        assertFalse(session.header(origin.resolve("author_items.asp")).contains("foreign"));
    }

    /** WebKit видит Secure cookie в JavaScript, но не получает HttpOnly cookie. */
    @Test void supportsWebKitScriptCookieRules() throws Exception {
        URI origin = URI.create("https://elibrary.ru/");
        BrowserSession session = new BrowserSession(origin);
        session.install();
        session.accept(origin, Map.of("Set-Cookie", List.of("visible=one; Secure; Path=/", "hidden=two; HttpOnly; Path=/")));
        CookieHandler handler = CookieHandler.getDefault();
        String visible = handler.get(URI.create("javascripts://elibrary.ru/"), Map.of()).toString();
        assertTrue(visible.contains("visible=one"));
        assertFalse(visible.contains("hidden=two"));
        assertFalse(handler.get(URI.create("javascript://elibrary.ru/"), Map.of()).toString().contains("visible=one"));
        handler.put(URI.create("javascripts://elibrary.ru/"), Map.of("Set-Cookie", List.of("script=three; Secure; Path=/", "fake=four; HttpOnly; Path=/")));
        assertTrue(session.header(origin).contains("script=three"));
        assertFalse(session.header(origin).contains("fake=four"));
    }

    /** Подтверждение подключения не требует передачи значения Cookie пользователем. */
    @Test void confirmsConnectionAndValidatesAgent() {
        BrowserSession session = new BrowserSession();
        assertFalse(session.connected());
        session.confirm();
        assertTrue(session.connected());
        assertThrows(IllegalArgumentException.class, () -> session.setUserAgent("agent\r\nHeader: value"));
    }
}
