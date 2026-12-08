package ru.coursework.elibrary;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.text.Text;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Сводная диаграмма, таблица авторов и подробный список публикаций. */
public final class ResultsPane extends BorderPane {
    private final ObservableList<AuthorResult> authors = FXCollections.observableArrayList();
    private final TableView<AuthorResult> authorsTable = new TableView<>(authors);
    private final TableView<Publication> publicationsTable = new TableView<>();
    private final ComboBox<AuthorResult> authorChoice = new ComboBox<>(authors);
    private final CheckBox uncitedOnly = new CheckBox("Только без цитирований");
    private final TextField search = new TextField();
    private final Label authorsValue = Ui.label("—", "metric-value");
    private final Label publicationsValue = Ui.label("—", "metric-value");
    private final Label uncitedValue = Ui.label("—", "metric-value");
    private final Label citationsValue = Ui.label("—", "metric-value");
    private final Label authorNotice = Ui.label("Выберите автора, чтобы посмотреть его публикации.", "muted");
    private final Label publicationDetails = Ui.label("", "muted");
    private final Label listCount = Ui.label("", "muted");
    private final NumberAxis numbers = new NumberAxis();
    private final BarChart<String, Number> chart = new BarChart<>(new CategoryAxis(), numbers);
    private final TabPane tabs = new TabPane();
    private final Consumer<Long> openAuthor;

    /** Собирает область результатов и привязывает переключатели просмотра. */
    public ResultsPane(Consumer<Long> openAuthor) {
        this.openAuthor = openAuthor;
        setCenter(tabs);
        tabs.getTabs().addAll(new Tab("Сводка", overview()), new Tab("Публикации", publications()));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        authorChoice.valueProperty().addListener((property, old, selected) -> updatePublications());
        uncitedOnly.setOnAction(event -> updatePublications());
        search.textProperty().addListener((property, old, value) -> updatePublications());
        authorsTable.getSelectionModel().selectedItemProperty().addListener((property, old, selected) -> {
            if (selected != null) authorChoice.setValue(selected);
        });
        authorsTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2 && authorsTable.getSelectionModel().getSelectedItem() != null) tabs.getSelectionModel().select(1);
        });
        publicationsTable.getSelectionModel().selectedItemProperty().addListener((property, old, selected) -> {
            publicationDetails.setText(selected == null ? "" : selected.title() + "\n" + selected.venue());
        });
    }

    /** Возвращает независимую копию отображённых авторов. */
    public List<AuthorResult> snapshot() {
        return List.copyOf(authors);
    }

    /** Очищает предыдущий запуск перед новым анализом. */
    public void clear() {
        authors.clear();
        publicationsTable.getItems().clear();
        authorChoice.setValue(null);
        publicationDetails.setText("");
        updateOverview();
    }

    /** Добавляет готового автора по мере выполнения анализа. */
    public void addAuthor(AuthorResult author) {
        authors.add(author);
        if (authorChoice.getValue() == null) authorChoice.setValue(author);
        updateOverview();
    }

    /** Устанавливает окончательные результаты одного запуска. */
    public void showBatch(BatchResult batch) {
        authors.setAll(batch.authors());
        if (!authors.isEmpty()) authorChoice.setValue(authors.get(0));
        updateOverview();
    }

    /** Создаёт четыре общих показателя и полноразмерную диаграмму. */
    private Node overview() {
        HBox metrics = new HBox(12, metric("Авторов в списке", authorsValue), metric("Публикаций загружено", publicationsValue),
                metric("Без цитирований", uncitedValue), metric("Цитирований учтено", citationsValue));
        configureChart();
        ScrollPane plot = new ScrollPane(chart);
        plot.setFitToWidth(true);
        plot.setFitToHeight(true);
        plot.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        plot.setPrefHeight(245);
        plot.setMinHeight(190);
        plot.getStyleClass().add("plot");
        configureAuthors();
        VBox content = new VBox(12, metrics, Ui.label("Публикации по авторам", "section-title"), plot, authorsTable);
        content.setPadding(new Insets(16, 0, 0, 0));
        VBox.setVgrow(authorsTable, Priority.ALWAYS);
        return scrollable(content);
    }

    /** Создаёт карточку одного общего показателя. */
    private VBox metric(String title, Label value) {
        VBox card = new VBox(4, Ui.label(title, "muted"), value);
        card.getStyleClass().add("metric");
        card.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(card, Priority.ALWAYS);
        return card;
    }

    /** Настраивает масштаб и подписи диаграммы. */
    private void configureChart() {
        chart.setId("comparisonChart");
        chart.setAnimated(false);
        chart.setCategoryGap(32);
        chart.setBarGap(5);
        chart.setLegendVisible(true);
        chart.setMinHeight(185);
        numbers.setLabel("Публикаций");
        numbers.setAutoRanging(false);
        numbers.setLowerBound(0);
        numbers.setUpperBound(4);
        numbers.setTickUnit(1);
    }

    /** Создаёт колонки, сохраняющие числовую сортировку показателей. */
    private void configureAuthors() {
        Ui.table(authorsTable);
        authorsTable.setId("authorsTable");
        authorsTable.setFixedCellSize(42);
        authorsTable.setMinHeight(135);
        authorsTable.setPrefHeight(195);
        authorsTable.getColumns().addAll(List.of(Ui.column("Автор", AuthorResult::name, 340),
                Ui.number("AuthorID", AuthorResult::authorId, 105),
                Ui.number("Публикаций", a -> a.status() == AuthorResult.Status.ERROR ? null : a.publications().size(), 105),
                Ui.number("Без цитирований", a -> a.status() == AuthorResult.Status.ERROR ? null : a.uncited().size(), 125),
                Ui.number("h-индекс", AuthorResult::hIndex, 85), Ui.column("Состояние", AuthorResult::statusText, 175)));
        authorsTable.setPlaceholder(empty("Загрузите список авторов", "Выберите TXT-файл с authorId и нажмите «Анализировать». Каждый номер записывается на отдельной строке."));
        authorsTable.setRowFactory(table -> authorRow());
    }

    /** Показывает пояснение состояния автора во всплывающей подсказке строки. */
    private TableRow<AuthorResult> authorRow() {
        return new TableRow<>() {
            /** Обновляет состояние строки без сохранения оформления предыдущего автора. */
            @Override protected void updateItem(AuthorResult item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("error-row", "partial-row");
                setTooltip(empty || item == null || item.message().isBlank() ? null : new Tooltip(item.message()));
                if (!empty && item != null && item.status() != AuthorResult.Status.COMPLETE) {
                    getStyleClass().add(item.status() == AuthorResult.Status.ERROR ? "error-row" : "partial-row");
                }
            }
        };
    }

    /** Обновляет итоговые показатели и диаграмму по полному списку результатов. */
    private void updateOverview() {
        List<AuthorResult> data = authors.stream().filter(a -> a.status() != AuthorResult.Status.ERROR).toList();
        authorsValue.setText(authors.isEmpty() ? "—" : Integer.toString(authors.size()));
        publicationsValue.setText(data.isEmpty() ? "—" : Long.toString(data.stream().mapToLong(a -> a.publications().size()).sum()));
        uncitedValue.setText(data.isEmpty() ? "—" : Long.toString(data.stream().mapToLong(a -> a.uncited().size()).sum()));
        citationsValue.setText(data.isEmpty() ? "—" : Long.toString(data.stream().mapToLong(AuthorResult::totalCitations).sum()));
        XYChart.Series<String, Number> all = new XYChart.Series<>();
        XYChart.Series<String, Number> zero = new XYChart.Series<>();
        all.setName("Всего загружено");
        zero.setName("Без цитирований");
        data.forEach(a -> {
            String label = shortName(a.name()) + "\n" + a.authorId();
            all.getData().add(new XYChart.Data<>(label, a.publications().size()));
            zero.getData().add(new XYChart.Data<>(label, a.uncited().size()));
        });
        chart.getData().setAll(List.of(all, zero));
        chart.setMinWidth(data.size() > 8 ? data.size() * 110 : 0);
        int maximum = data.stream().mapToInt(a -> a.publications().size()).max().orElse(4);
        int step = Math.max(1, (int) Math.ceil(maximum / 4.0));
        numbers.setTickUnit(step);
        numbers.setUpperBound(Math.max(4, (int) Math.ceil(maximum / (double) step) * step));
    }

    /** Сокращает имя для диаграммы, оставляя полное ФИО в таблице. */
    private String shortName(String name) {
        String[] parts = name.strip().split("\\s+");
        if (parts.length < 2) return name;
        StringBuilder text = new StringBuilder(parts[0]).append(' ');
        for (int i = 1; i < parts.length; i++) text.append(parts[i].charAt(0)).append('.');
        return text.toString();
    }

    /** Создаёт просмотр публикаций с независимыми фильтрами. */
    private Node publications() {
        authorChoice.setPrefWidth(390);
        authorChoice.setPromptText("Выберите автора");
        authorChoice.setConverter(new javafx.util.StringConverter<>() {
            /** Показывает ФИО и идентификатор в списке выбора. */
            @Override public String toString(AuthorResult author) { return author == null ? "" : author.name() + " · " + author.authorId(); }
            /** Не принимает текстовый ввод в нередактируемом списке. */
            @Override public AuthorResult fromString(String value) { return null; }
        });
        Button profile = Ui.button("Профиль на eLIBRARY", () -> {
            if (authorChoice.getValue() != null) openAuthor.accept(authorChoice.getValue().authorId());
        }, false);
        HBox select = new HBox(12, authorChoice, Ui.spacer(), profile);
        select.setAlignment(Pos.CENTER_LEFT);
        search.setPromptText("Найти по названию или месту публикации");
        HBox.setHgrow(search, Priority.ALWAYS);
        HBox filters = new HBox(14, search, uncitedOnly);
        filters.setAlignment(Pos.CENTER_LEFT);
        authorNotice.setWrapText(true);
        publicationDetails.setWrapText(true);
        configurePublications();
        VBox content = new VBox(12, select, authorNotice, filters, listCount, publicationsTable, publicationDetails);
        content.setPadding(new Insets(16, 0, 0, 0));
        VBox.setVgrow(publicationsTable, Priority.ALWAYS);
        publicationsTable.setMinHeight(190);
        return scrollable(content);
    }

    /** Настраивает перенос длинных названий и библиографических описаний. */
    private void configurePublications() {
        Ui.table(publicationsTable);
        publicationsTable.setId("publicationsTable");
        TableColumn<Publication, String> title = Ui.column("Наименование", Publication::title, 480);
        TableColumn<Publication, String> venue = Ui.column("Место публикации", Publication::venue, 470);
        title.setCellFactory(column -> wrappedCell(column));
        venue.setCellFactory(column -> wrappedCell(column));
        publicationsTable.getColumns().addAll(List.of(title, venue,
                Ui.number("Цитирований", (Publication p) -> p.citations() < 0 ? null : p.citations(), 120)));
        publicationsTable.setPlaceholder(empty("Нет записей для показа", "Выберите автора или измените фильтр."));
    }

    /** Создаёт ячейку переменной высоты с переносом текста. */
    private TableCell<Publication, String> wrappedCell(TableColumn<Publication, String> column) {
        return new TableCell<>() {
            private final Text text = new Text();
            {
                text.wrappingWidthProperty().bind(column.widthProperty().subtract(24));
                text.getStyleClass().add("publication-text");
            }
            /** Обновляет текст и подсказку выбранной публикации. */
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                text.setText(empty || item == null ? "" : item);
                setGraphic(empty ? null : text);
                setTooltip(empty || item == null ? null : new Tooltip(item));
            }
        };
    }

    /** Применяет фильтры только к представлению, сохраняя исходные данные для экспорта. */
    private void updatePublications() {
        AuthorResult author = authorChoice.getValue();
        authorNotice.getStyleClass().remove("connection-error");
        search.setDisable(author == null || author.status() == AuthorResult.Status.ERROR);
        uncitedOnly.setDisable(search.isDisabled());
        if (author == null) {
            publicationsTable.getItems().clear();
            authorNotice.setText("Выберите автора, чтобы посмотреть его публикации.");
            listCount.setText("");
            return;
        }
        if (author.status() == AuthorResult.Status.ERROR) {
            publicationsTable.getItems().clear();
            publicationsTable.setPlaceholder(empty("Данные автора не загружены", "Не удалось получить список публикаций. Причина указана выше."));
            authorNotice.setText(author.message());
            authorNotice.getStyleClass().add("connection-error");
            listCount.setText("Количество публикаций неизвестно");
            publicationDetails.setText("");
            return;
        }
        publicationsTable.setPlaceholder(empty("Нет записей для показа", "У автора нет публикаций либо нет совпадений по выбранному фильтру."));
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        List<Publication> filtered = author.publications().stream()
                .filter(p -> !uncitedOnly.isSelected() || p.citations() == 0)
                .filter(p -> query.isEmpty() || (p.title() + " " + p.venue()).toLowerCase(Locale.ROOT).contains(query)).toList();
        publicationsTable.setItems(FXCollections.observableArrayList(filtered));
        publicationsTable.sort();
        authorNotice.setText(author.statusText() + (author.message().isBlank() ? "" : ": " + author.message()));
        listCount.setText("Показано: " + filtered.size() + " из " + author.publications().size());
        publicationDetails.setText("");
    }

    /** Создаёт компактное пояснение для пустой таблицы. */
    private Node empty(String title, String detail) {
        Label description = Ui.label(detail, "muted");
        description.setWrapText(true);
        description.setMaxWidth(620);
        VBox box = new VBox(7, Ui.label(title, "section-title"), description);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(18));
        return box;
    }

    /** Сохраняет доступ к содержимому на экранах с небольшой высотой. */
    private Node scrollable(VBox content) {
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scroll.getStyleClass().add("content-scroll");
        return scroll;
    }
}
