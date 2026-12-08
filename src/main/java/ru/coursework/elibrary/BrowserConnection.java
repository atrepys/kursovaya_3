package ru.coursework.elibrary;

import javafx.concurrent.Worker;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.Modality;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** Открывает настоящий сайт и подтверждает подключение без копирования сессионных данных. */
final class BrowserConnection {
    private final Stage owner;
    private final BrowserSession session;
    private final URI origin;
    private WebView browser;
    private WebEngine engine;
    private Label message;
    private Stage window;
    private long authorId;
    private boolean accepted;

    /** Связывает окно сайта с сессией сетевого клиента. */
    BrowserConnection(Stage owner, BrowserSession session) {
        this(owner, session, URI.create("https://elibrary.ru/"));
    }

    /** Подставляет локальный сервер только при проверке браузерного подключения. */
    BrowserConnection(Stage owner, BrowserSession session, URI origin) {
        this.owner = owner;
        this.session = session;
        this.origin = origin;
    }

    /** Показывает список автора; продолжение доступно после открытия настоящих данных сайта. */
    boolean show(long id) throws IOException {
        authorId = id;
        accepted = false;
        if (browser == null) {
            createBrowser();
            createWindow();
        }
        engine.load(publicationsAddress());
        window.showAndWait();
        engine.getLoadWorker().cancel();
        return accepted;
    }

    /** Готовит проверенное HTTPS-подключение до запуска WebKit. */
    private void createBrowser() throws IOException {
        TlsSupport.configureBrowser();
        session.install();
        browser = new WebView();
        browser.setId("connectionBrowser");
        browser.setZoom(0.9);
        engine = browser.getEngine();
        engine.setJavaScriptEnabled(true);
        session.setUserAgent(engine.getUserAgent());
        engine.setOnAlert(event -> siteAlert(event.getData()));
        engine.setConfirmHandler(text -> {
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION, text);
            alert.initOwner(window);
            return alert.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL) == javafx.scene.control.ButtonType.OK;
        });
        engine.locationProperty().addListener((observable, before, location) -> checkLocation(location));
        engine.getLoadWorker().stateProperty().addListener((observable, before, state) -> updateState(state));
    }

    /** Собирает обычное окно сайта с кнопкой возврата к анализу. */
    private void createWindow() {
        window = new Stage();
        window.initOwner(owner);
        window.initModality(Modality.WINDOW_MODAL);
        window.setTitle("Подключение к eLIBRARY");
        Label hint = Ui.label("Откройте список публикаций. Если сайт просит вход или проверку, выполните их здесь. Затем нажмите «Продолжить».", "muted");
        hint.setWrapText(true);
        Button publications = Ui.button("К публикациям", () -> engine.load(publicationsAddress()), false);
        Button home = Ui.button("Главная eLIBRARY", () -> engine.load(origin.toString()), false);
        Button refresh = Ui.button("Обновить", () -> engine.reload(), false);
        HBox navigation = new HBox(10, publications, home, refresh);
        VBox top = new VBox(10, Ui.label("Подключение к eLIBRARY", "section-title"), hint, navigation);
        top.setPadding(new Insets(16));
        message = Ui.label("Загрузка сайта…", "muted");
        message.setId("connectionMessage");
        message.setWrapText(true);
        HBox.setHgrow(message, Priority.ALWAYS);
        ProgressBar loading = new ProgressBar();
        loading.setPrefWidth(85);
        loading.progressProperty().bind(engine.getLoadWorker().progressProperty());
        Button proceed = Ui.button("Продолжить", this::continueAnalysis, true);
        proceed.setId("continueConnection");
        Button close = Ui.button("Отмена", () -> window.close(), false);
        HBox footer = new HBox(12, message, Ui.spacer(), loading, close, proceed);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.setPadding(new Insets(12, 16, 12, 16));
        BorderPane root = new BorderPane(browser, top, null, footer, null);
        var bounds = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(root, Math.min(1100, bounds.getWidth() - 24), Math.min(820, bounds.getHeight() - 36));
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
        window.setScene(scene);
        window.setMinWidth(Math.min(850, bounds.getWidth() - 24));
        window.setMinHeight(Math.min(640, bounds.getHeight() - 36));
    }

    /** Не позволяет открыть внешний адрес в окне подключения к научной библиотеке. */
    private void checkLocation(String location) {
        if (location == null || location.isBlank() || location.equals("about:blank")) return;
        try {
            if (SiteClient.sameService(origin, URI.create(location))) return;
        } catch (IllegalArgumentException ignored) { }
        engine.getLoadWorker().cancel();
        if (message != null) message.setText("Этот адрес не относится к eLIBRARY. Нажмите «К публикациям».");
    }

    /** Обновляет подсказку по фактическому состоянию загрузки сайта. */
    private void updateState(Worker.State state) {
        if (message == null) return;
        if (state == Worker.State.RUNNING) message.setText("Загрузка сайта…");
        else if (state == Worker.State.SUCCEEDED) message.setText("Когда список публикаций откроется, нажмите «Продолжить».");
        else if (state == Worker.State.FAILED) message.setText("Страница не загрузилась. Проверьте интернет и нажмите «Обновить».");
    }

    /** Подтверждает наличие списка, сохраняя сессию для последующих GET через RestAssured. */
    private void continueAnalysis() {
        try {
            URI location = URI.create(engine.getLocation());
            if (!SiteClient.sameService(origin, location)
                    || !location.getPath().equalsIgnoreCase("/author_items.asp")) throw new IOException("Откройте список кнопкой «К публикациям».");
            String html = (String) engine.executeScript("document.documentElement.outerHTML");
            var page = new PageSource.Page(html.getBytes(StandardCharsets.UTF_8), "UTF-8", location);
            HtmlParser.ParsedPage parsed = new HtmlParser().parse(page, authorId, 1);
            if (parsed.total() < 0 || parsed.name().isBlank()) throw new IOException("Список автора ещё не открылся. Дождитесь загрузки или выполните вход, если его просит сайт.");
            session.confirm();
            accepted = true;
            window.close();
        } catch (IOException | RuntimeException e) {
            message.setText(e.getMessage() == null ? "Не удалось подтвердить подключение. Откройте список публикаций." : e.getMessage());
        }
    }

    /** Возвращает адрес публикаций выбранного автора без фильтров по типам работ. */
    private String publicationsAddress() {
        return origin.resolve("author_items.asp?authorid=" + authorId
                + "&show_option=1&show_hash=0&show_refs=1&hide_doubles=1&sortorder=0&order=1").toString();
    }

    /** Показывает штатное уведомление сайта без чтения содержимого форм входа. */
    private void siteAlert(String text) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION, text);
        alert.initOwner(window);
        alert.setHeaderText(null);
        alert.setTitle("eLIBRARY");
        alert.showAndWait();
    }
}
