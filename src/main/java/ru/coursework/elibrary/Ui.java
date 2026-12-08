package ru.coursework.elibrary;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import java.util.function.Function;

/** Общие элементы оформления двух частей интерфейса. */
final class Ui {
    /** Запрещает создание экземпляров. */
    private Ui() { }

    /** Создаёт кнопку и привязывает действие. */
    static Button button(String text, Runnable action, boolean primary) {
        Button button = new Button(text);
        if (primary) button.getStyleClass().add("primary");
        button.setOnAction(event -> action.run());
        return button;
    }

    /** Создаёт подпись с указанным классом стилей. */
    static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        return label;
    }

    /** Создаёт промежуток, занимающий свободную ширину строки. */
    static Region spacer() {
        Region region = new Region();
        HBox.setHgrow(region, Priority.ALWAYS);
        return region;
    }

    /** Создаёт колонку с типизированным значением для правильной сортировки. */
    static <T, R> TableColumn<T, R> column(String title, Function<T, R> value, double width) {
        TableColumn<T, R> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }

    /** Создаёт числовую колонку, обозначающую неизвестное значение прочерком. */
    static <T, N extends Number> TableColumn<T, N> number(String title, Function<T, N> value, double width) {
        TableColumn<T, N> column = column(title, value, width);
        column.setStyle("-fx-alignment: CENTER-RIGHT;");
        column.setCellFactory(c -> new TableCell<>() {
            /** Обновляет числовую ячейку с учётом пустых строк таблицы. */
            @Override protected void updateItem(N item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item == null ? "—" : item.toString());
            }
        });
        return column;
    }

    /** Настраивает таблицу без редактирования и с растягиваемыми колонками. */
    static <T> void table(TableView<T> table) {
        table.setEditable(false);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }
}
