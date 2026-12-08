package ru.coursework.elibrary;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Все результаты одного запуска.
 * @param authors результаты в порядке входного списка
 * @param input исходный файл идентификаторов
 * @param created время завершения
 */
public record BatchResult(List<AuthorResult> authors, Path input, LocalDateTime created) {
    /** Защищает сохранённые результаты от изменения через интерфейс. */
    public BatchResult {
        authors = List.copyOf(authors);
    }

    /** Возвращает человекочитаемое название источника. */
    public String sourceText() {
        return "eLIBRARY.RU";
    }

    /** Возвращает количество успешно и полностью обработанных авторов. */
    public long completeCount() {
        return authors.stream().filter(a -> a.status() == AuthorResult.Status.COMPLETE).count();
    }
}
