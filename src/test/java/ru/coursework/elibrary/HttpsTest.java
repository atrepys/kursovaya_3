package ru.coursework.elibrary;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Настоящие TLS-соединения: доверенный центр, неизвестный центр, срок и имя сертификата. */
class HttpsTest {
    @TempDir static Path directory;
    private static final String PASSWORD = "test-password";
    private HttpsServer server;

    /** Создаёт временный учебный центр сертификации и сертификаты без публикации закрытых ключей. */
    @BeforeAll static void certificates() throws Exception {
        keytool("-genkeypair", "-alias", "root", "-dname", "CN=Coursework Test CA", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "365", "-ext", "bc=ca:true", "-keystore", "root.p12");
        keytool("-exportcert", "-alias", "root", "-keystore", "root.p12", "-rfc", "-file", "root.pem");
        keytool("-genkeypair", "-alias", "server", "-dname", "CN=localhost", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "10", "-keystore", "server.p12");
        keytool("-certreq", "-alias", "server", "-keystore", "server.p12", "-file", "server.csr");
        sign("valid.pem", "-1d", "10");
        keytool("-importcert", "-alias", "root", "-keystore", "server.p12", "-file", "root.pem", "-noprompt");
        keytool("-importcert", "-alias", "server", "-keystore", "server.p12", "-file", "valid.pem", "-noprompt");
        Files.copy(directory.resolve("server.p12"), directory.resolve("expired.p12"));
        sign("expired.pem", "-3d", "1");
        keytool("-importcert", "-alias", "server", "-keystore", "expired.p12", "-file", "expired.pem", "-noprompt");
    }

    /** Закрывает сервер и освобождает порт после проверки. */
    @AfterEach void close() {
        if (server != null) server.stop(0);
    }

    /** RestAssured получает HTML через TLS, если цепочка завершается доверенным центром. */
    @Test void acceptsTrustedIssuer() throws Exception {
        start("server.p12");
        var client = new SiteClient(base("localhost"), "", 0, 1500, TlsSupport.configuration(roots()));
        var page = client.load(138239, 1);
        assertTrue(new String(page.bytes(), StandardCharsets.UTF_8).contains("HTML over TLS"));
    }

    /** Неизвестный центр отклоняется, ошибка понятна пользователю, остальные авторы не запрашиваются. */
    @Test void rejectsUnknownIssuerAndStopsBatch() throws Exception {
        start("server.p12");
        var client = new SiteClient(base("localhost"), "", 0, 1500);
        AtomicInteger attempts = new AtomicInteger();
        PageSource source = (id, page) -> { attempts.incrementAndGet(); return client.load(id, page); };
        var results = new AnalysisService().analyze(List.of(138239L, 679517L), source, text -> { }, author -> { });
        assertEquals(1, attempts.get());
        assertEquals(2, results.size());
        assertTrue(results.stream().allMatch(a -> a.status() == AuthorResult.Status.ERROR && a.hIndex() == null));
        assertTrue(results.get(0).message().contains("сертификат"));
        assertFalse(results.get(0).message().contains("PKIX"));
    }

    /** Доверие центру не отменяет проверку имени узла в сертификате. */
    @Test void rejectsDifferentHostname() throws Exception {
        start("server.p12");
        var client = new SiteClient(base("127.0.0.1"), "", 0, 1500, TlsSupport.configuration(roots()));
        assertThrows(PageSource.ConnectionException.class, () -> client.load(138239, 1));
    }

    /** Просроченный сертификат отклоняется даже при доверенном центре. */
    @Test void rejectsExpiredCertificate() throws Exception {
        start("expired.p12");
        var client = new SiteClient(base("localhost"), "", 0, 1500, TlsSupport.configuration(roots()));
        assertThrows(PageSource.ConnectionException.class, () -> client.load(138239, 1));
    }

    /** Создаёт HTTPS-сервер с указанным временным ключом. */
    private void start(String storeName) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(directory.resolve(storeName))) { store.load(input, PASSWORD.toCharArray()); }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, PASSWORD.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        server = HttpsServer.create(new InetSocketAddress(0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        server.createContext("/author_items.asp", exchange -> {
            byte[] body = "<html>HTML over TLS</html>".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
    }

    /** Возвращает адрес локального сервера с выбранным именем. */
    private URI base(String host) {
        return URI.create("https://" + host + ":" + server.getAddress().getPort() + "/");
    }

    /** Создаёт хранилище, доверяющее только временному учебному центру. */
    private KeyStore roots() throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        try (InputStream input = Files.newInputStream(directory.resolve("root.pem"))) {
            store.setCertificateEntry("test-root", CertificateFactory.getInstance("X.509").generateCertificate(input));
        }
        return store;
    }

    /** Подписывает сертификат localhost с заданным сроком действия. */
    private static void sign(String file, String start, String validity) throws Exception {
        keytool("-gencert", "-alias", "root", "-keystore", "root.p12", "-infile", "server.csr", "-outfile", file,
                "-rfc", "-startdate", start, "-validity", validity, "-ext", "SAN=dns:localhost", "-ext", "EKU=serverAuth");
    }

    /** Запускает keytool текущей JDK, сохраняя временные файлы в папке проверки. */
    private static void keytool(String... options) throws Exception {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", executable).toString());
        command.addAll(Arrays.asList(options));
        command.addAll(List.of("-storetype", "PKCS12", "-storepass", PASSWORD, "-keypass", PASSWORD));
        Path log = directory.resolve("keytool.log");
        Process process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!process.waitFor(25, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("keytool did not finish"); }
        assertEquals(0, process.exitValue(), Files.readString(log));
    }
}
