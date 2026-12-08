package ru.coursework.elibrary;

import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Управление входными файлами, фоновым анализом и сохранением результата. */
public final class MainView extends BorderPane {
    private static final Logger LOG = LogManager.getLogger(MainView.class);
    private final Stage owner;
    private final Consumer<String> openDocument;
    private final TextField inputField = new TextField();
    private final Label status = Ui.label("Выберите файл с authorId и нажмите «Анализировать».", "muted");
    private final ProgressBar progress = new ProgressBar();
    private final Button analyzeButton = Ui.button("Анализировать", this::analyze, true);
    private final Button saveButton = Ui.button("Сохранить отчёт", this::chooseReport, true);
    private final Button cancelButton = Ui.button("Отмена", this::cancel, false);
    private final Button inputButton = Ui.button("Открыть файл…", this::chooseInput, false);
    private final Button settingsButton = Ui.button("Подключиться", this::connectionSettings, false);
    private final ResultsPane results;
    private Task<?> activeTask;
    private BatchResult batch;
    private volatile List<Long> pendingIds = List.of();
    private final BrowserSession session = new BrowserSession();
    private final BrowserConnection connection;

    /** Собирает элементы управления и область результатов. */
    public MainView(Stage owner, Consumer<String> openDocument) {
        this.owner = owner;
        this.openDocument = openDocument;
        this.connection = new BrowserConnection(owner, session);
        this.results = new ResultsPane(id -> openDocument.accept("https://elibrary.ru/author_items.asp?authorid=" + id));
        setPadding(new Insets(20, 24, 14, 24));
        setTop(new VBox(16, header(), inputPanel()));
        setCenter(results);
        setBottom(footer());
        BorderPane.setMargin(results, new Insets(8, 0, 12, 0));
        inputField.setId("inputField");
        analyzeButton.setId("analyzeButton");
        saveButton.setId("saveButton");
        cancelButton.setId("cancelButton");
        settingsButton.setId("connectButton");
        Path authors = AppPaths.directory().resolve("examples/authors.txt");
        if (Files.isRegularFile(authors)) inputField.setText(authors.toString());
        setBusy(false, false);
    }

    /** Создаёт заголовок без технических параметров сборки. */
    private Node header() {
        VBox title = new VBox(4, Ui.label("Анализ публикаций", "app-title"),
                Ui.label("eLIBRARY · публикации, цитирование и индекс Хирша", "muted"));
        HBox row = new HBox(10, title, Ui.spacer(), settingsButton, saveButton);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    /** Создаёт выбор списка авторов для запросов к eLIBRARY. */
    private Node inputPanel() {
        inputField.setPromptText("Путь к TXT со списком authorId");
        HBox.setHgrow(inputField, Priority.ALWAYS);
        HBox input = new HBox(10, inputField, inputButton, analyzeButton);
        VBox card = new VBox(10, Ui.label("Список авторов", "section-title"), input);
        card.getStyleClass().add("input-card");
        inputField.setOnAction(event -> analyze());
        return card;
    }

    /** Создаёт строку состояния и индикатор фоновой работы. */
    private Node footer() {
        status.setWrapText(true);
        progress.setPrefWidth(140);
        progress.setMaxHeight(8);
        HBox row = new HBox(12, status, Ui.spacer(), progress, cancelButton);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    /** Открывает выбор текстового файла, сохраняя значение при отмене. */
    private void chooseInput() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Список авторов");
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("Текстовые файлы", "*.txt"), new FileChooser.ExtensionFilter("Все файлы", "*.*"));
        Path examples = AppPaths.directory().resolve("examples");
        if (Files.isDirectory(examples)) chooser.setInitialDirectory(examples.toFile());
        File selected = chooser.showOpenDialog(owner);
        if (selected != null) inputField.setText(selected.getAbsolutePath());
    }

    /** Проверяет параметры и запускает чтение и анализ за пределами потока интерфейса. */
    private void analyze() {
        if (activeTask != null) return;
        try {
            Path input = path(inputField.getText(), "Выберите файл со списком authorId.");
            List<Long> ids = new AuthorFile().read(input);
            if (!session.connected() && !connection.show(ids.get(0))) return;
            startAnalysis(input);
        } catch (java.io.IOException | RuntimeException e) {
            showError(e.getMessage());
        }
    }

    /** Создаёт задачу и обработчики её завершения. */
    private void startAnalysis(Path input) {
        batch = null;
        pendingIds = List.of();
        results.clear();
        Task<BatchResult> task = analysisTask(input);
        activeTask = task;
        status.textProperty().bind(task.messageProperty());
        task.setOnSucceeded(event -> {
            batch = task.getValue();
            results.showBatch(batch);
            boolean allFailed = batch.authors().stream().allMatch(a -> a.status() == AuthorResult.Status.ERROR);
            finish(allFailed ? "Не удалось получить данные авторов. Причина показана в результатах."
                    : "Полностью обработано: " + batch.completeCount() + " из " + batch.authors().size() + " авторов.");
        });
        task.setOnFailed(event -> failed(task.getException()));
        task.setOnCancelled(event -> cancelled(input));
        setBusy(true, true);
        Thread thread = new Thread(task, "publication-analysis");
        thread.setDaemon(true);
        thread.start();
    }

    /** Создаёт фоновую задачу с доставкой готовых авторов в поток JavaFX. */
    private Task<BatchResult> analysisTask(Path input) {
        return new Task<>() {
            /** Читает входной файл и последовательно обрабатывает авторов. */
            @Override protected BatchResult call() throws Exception {
                updateMessage("Чтение списка авторов…");
                List<Long> ids = new AuthorFile().read(input);
                pendingIds = ids;
                PageSource source = new SiteClient(session);
                List<AuthorResult> values = new AnalysisService().analyze(ids, source, this::updateMessage, author -> {
                    Platform.runLater(() -> {
                        if (!isCancelled()) results.addAuthor(author);
                    });
                });
                return new BatchResult(values, input, LocalDateTime.now());
            }
        };
    }

    /** Сохраняет уже полученные результаты и явно отмечает необработанных авторов при отмене. */
    private void cancelled(Path input) {
        List<AuthorResult> values = new ArrayList<>(results.snapshot());
        Set<Long> completed = values.stream().map(AuthorResult::authorId).collect(Collectors.toSet());
        pendingIds.stream().filter(id -> !completed.contains(id)).map(id -> AuthorResult.error(id, "Обработка отменена пользователем.")).forEach(values::add);
        batch = values.isEmpty() ? null : new BatchResult(values, input, LocalDateTime.now());
        if (batch != null) results.showBatch(batch);
        finish("Обработка отменена. Полученные сведения сохранены в окне.");
    }

    /** Запрашивает файл назначения единого HTML-отчёта. */
    private void chooseReport() {
        if (batch == null || activeTask != null) return;
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Сохранить общий отчёт");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("HTML-отчёт", "*.html"));
        chooser.setInitialFileName("Публикационная_активность.html");
        File selected = chooser.showSaveDialog(owner);
        if (selected == null) return;
        Path destination = selected.toPath();
        if (!destination.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".html")) destination = Path.of(destination + ".html");
        save(destination);
    }

    /** Записывает отчёт в фоне, используя весь набор результатов без фильтра таблицы. */
    private void save(Path destination) {
        BatchResult snapshot = batch;
        Task<Void> task = new Task<>() {
            /** Формирует и сохраняет единый файл. */
            @Override protected Void call() throws Exception {
                new HtmlReport().write(destination, snapshot);
                return null;
            }
        };
        activeTask = task;
        status.setText("Сохранение отчёта…");
        task.setOnSucceeded(event -> finish("Отчёт сохранён: " + destination.getFileName()));
        task.setOnFailed(event -> failed(task.getException()));
        setBusy(true, false);
        Thread thread = new Thread(task, "report-export");
        thread.setDaemon(true);
        thread.start();
    }

    /** Останавливает активную задачу по запросу пользователя. */
    public void cancel() {
        if (activeTask != null) activeTask.cancel(true);
    }

    /** Снимает занятость, не удаляя последний результат. */
    private void finish(String message) {
        status.textProperty().unbind();
        status.setText(message);
        activeTask = null;
        setBusy(false, false);
    }

    /** Показывает ошибку операции и возвращает управление пользователю. */
    private void failed(Throwable error) {
        LOG.error("Operation failed", error);
        String message = error == null || error.getMessage() == null ? "Не удалось выполнить действие." : error.getMessage();
        finish(message);
        showError(message);
    }

    /** Обновляет доступность кнопок на время анализа или записи. */
    private void setBusy(boolean busy, boolean cancellable) {
        List.of(analyzeButton, inputButton, settingsButton).forEach(button -> button.setDisable(busy));
        inputField.setDisable(busy);
        saveButton.setDisable(busy || batch == null);
        cancelButton.setVisible(busy && cancellable);
        cancelButton.setManaged(busy && cancellable);
        progress.setVisible(busy);
        progress.setManaged(busy);
    }

    /** Открывает подключение к настоящему сайту для первого автора из выбранного файла. */
    private void connectionSettings() {
        try {
            Path input = path(inputField.getText(), "Выберите файл со списком authorId.");
            long id = new AuthorFile().read(input).get(0);
            if (connection.show(id)) status.setText("Подключение установлено. Нажмите «Анализировать».");
        } catch (java.io.IOException | RuntimeException e) {
            showError(e.getMessage());
        }
    }

    /** Преобразует введённый путь, допуская кавычки из проводника Windows. */
    private Path path(String text, String emptyMessage) {
        String value = text.strip();
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() > 1) value = value.substring(1, value.length() - 1);
        if (value.isBlank()) throw new IllegalArgumentException(emptyMessage);
        return Path.of(value).toAbsolutePath().normalize();
    }

    /** Показывает понятное сообщение без технического стека исключения. */
    private void showError(String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR, message == null ? "Проверьте введённые данные." : message);
        alert.initOwner(owner);
        alert.setTitle("Не удалось выполнить действие");
        alert.setHeaderText(null);
        alert.showAndWait();
    }
}
