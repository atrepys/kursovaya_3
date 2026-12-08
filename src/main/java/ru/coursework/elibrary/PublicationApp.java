package ru.coursework.elibrary;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.stage.Screen;
import javafx.stage.Stage;
import org.apache.logging.log4j.LogManager;

/** Главное окно JavaFX. */
public final class PublicationApp extends Application {
    /** Создаёт приложение для стандартного загрузчика JavaFX. */
    public PublicationApp() { }

    /** Запускает графический режим из отдельного стартового класса. */
    public static void open(String[] args) {
        launch(args);
    }

    /** Создаёт окно и ограничивает его размер доступной областью экрана. */
    @Override public void start(Stage stage) {
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            LogManager.getLogger(PublicationApp.class).error("Unhandled UI exception", error);
            Platform.runLater(() -> new Alert(Alert.AlertType.ERROR, "Не удалось выполнить действие. Подробности сохранены в журнале.").showAndWait());
        });
        MainView view = new MainView(stage, uri -> getHostServices().showDocument(uri));
        var screen = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view, Math.min(1240, screen.getWidth() - 24), Math.min(920, screen.getHeight() - 30));
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
        stage.setTitle("Анализ публикаций eLIBRARY");
        stage.setMinWidth(Math.min(1000, screen.getWidth() - 24));
        stage.setMinHeight(Math.min(750, screen.getHeight() - 30));
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> view.cancel());
        stage.show();
        LogManager.getLogger(PublicationApp.class).info("Application window opened");
    }
}
