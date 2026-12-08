package ru.coursework.elibrary;

import io.restassured.config.SSLConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertPathBuilderException;
import java.security.cert.CertificateException;
import java.util.List;
import java.util.Locale;

/** Подключает доверенные корневые сертификаты Java и Windows к HTTPS-клиенту. */
final class TlsSupport {
    private static final Logger LOG = LogManager.getLogger(TlsSupport.class);

    /** Запрещает создание экземпляров. */
    private TlsSupport() { }

    /** Создаёт настройки с проверкой цепочки сертификатов и имени узла. */
    static SSLConfig configuration() throws IOException {
        return configuration(readRoots());
    }

    /** Применяет те же доверенные корни к встроенному браузеру без отключения проверки HTTPS. */
    static void configureBrowser() throws IOException {
        try {
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(readRoots());
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trust.getTrustManagers(), null);
            SSLContext.setDefault(context);
            HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
        } catch (GeneralSecurityException e) {
            throw new PageSource.ConnectionException("Не удалось настроить HTTPS для окна подключения.", e);
        }
    }

    /** Объединяет корни Java и Windows, не меняя системные хранилища. */
    private static KeyStore readRoots() throws IOException {
        try {
            KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
            roots.load(null, null);
            TrustManagerFactory javaTrust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            javaTrust.init((KeyStore) null);
            for (TrustManager manager : javaTrust.getTrustManagers()) {
                if (manager instanceof X509TrustManager x509) {
                    for (var certificate : x509.getAcceptedIssuers()) {
                        roots.setCertificateEntry("java-" + roots.size(), certificate);
                    }
                }
            }
            int javaCount = roots.size();
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                    && System.getProperty("javax.net.ssl.trustStore") == null) addWindowsRoots(roots);
            LOG.info("HTTPS trust certificates: Java={}, Windows={}", javaCount, roots.size() - javaCount);
            return roots;
        } catch (GeneralSecurityException e) {
            throw new PageSource.ConnectionException("Не удалось прочитать доверенные сертификаты для HTTPS.", e);
        }
    }

    /** Читает только корневые хранилища Windows, не обращаясь к личным ключам пользователя. */
    private static void addWindowsRoots(KeyStore target) {
        for (String type : List.of("Windows-ROOT", "Windows-ROOT-LOCALMACHINE")) {
            try {
                KeyStore store = KeyStore.getInstance(type);
                store.load(null, null);
                var aliases = store.aliases();
                while (aliases.hasMoreElements()) {
                    var certificate = store.getCertificate(aliases.nextElement());
                    if (certificate != null) target.setCertificateEntry("windows-" + target.size(), certificate);
                }
            } catch (GeneralSecurityException | IOException e) {
                LOG.debug("Certificate store unavailable: " + type, e);
            }
        }
    }

    /** Применяет явно заданное хранилище, сохраняя проверку имени сервера. */
    static SSLConfig configuration(KeyStore roots) {
        return SSLConfig.sslConfig().trustStore(roots).strictHostnames();
    }

    /** Находит ошибку TLS, в том числе внутри исключения сетевой библиотеки. */
    static boolean isTlsFailure(Throwable error) {
        for (int level = 0; error != null && level < 30; level++, error = error.getCause()) {
            if (error instanceof SSLException || error instanceof CertificateException || error instanceof CertPathBuilderException) return true;
        }
        return false;
    }

    /** Объясняет пользователю причину отказа, сохраняя техническую ошибку для журнала. */
    static PageSource.ConnectionException connectionFailure(Throwable error) {
        return new PageSource.ConnectionException("Не удалось подтвердить сертификат eLIBRARY. Данные автора не загружены. "
                + "Проверьте доверенные сертификаты Windows и используйте актуальную версию Java 17 или новее.", error);
    }
}
