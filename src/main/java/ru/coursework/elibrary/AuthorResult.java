package ru.coursework.elibrary;

import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Результат обработки одного автора.
 * @param authorId идентификатор автора
 * @param name ФИО
 * @param publications загруженные публикации
 * @param expectedCount число записей, заявленное на странице; -1, если неизвестно
 * @param status полнота результата
 * @param message пояснение
 */
public record AuthorResult(long authorId, String name, List<Publication> publications,
                           int expectedCount, Status status, String message) {
    /** Возможные состояния результата. */
    public enum Status {
        COMPLETE, PARTIAL, ERROR
    }

    /** Сохраняет неизменяемый список и нормализует необязательные подписи. */
    public AuthorResult {
        publications = List.copyOf(publications);
        name = name == null || name.isBlank() ? "Автор " + authorId : name;
        message = message == null ? "" : message;
    }

    /** Возвращает публикации с явно указанным нулевым цитированием. */
    public List<Publication> uncited() {
        return publications.stream().filter(p -> p.citations() == 0).toList();
    }

    /** Суммирует известные счётчики цитирований. */
    public long totalCitations() {
        return publications.stream().filter(p -> p.citations() >= 0).mapToLong(Publication::citations).sum();
    }

    /** Возвращает число записей без сведений о цитировании. */
    public long unknownCitations() {
        return publications.stream().filter(p -> p.citations() < 0).count();
    }

    /** Вычисляет h-индекс только по полному списку с известными счётчиками. */
    public Integer hIndex() {
        if (status != Status.COMPLETE || unknownCitations() != 0) return null;
        return calculateHIndex(publications.stream().map(Publication::citations).toList());
    }

    /** Рассчитывает максимальное h, для которого хотя бы h работ имеют не менее h цитирований. */
    public static int calculateHIndex(List<Integer> citations) {
        if (citations.stream().anyMatch(c -> c == null || c < 0)) {
            throw new IllegalArgumentException("Для h-индекса нужны известные неотрицательные счётчики");
        }
        List<Integer> sorted = citations.stream().sorted(Comparator.reverseOrder()).toList();
        return IntStream.rangeClosed(1, sorted.size()).takeWhile(i -> sorted.get(i - 1) >= i).max().orElse(0);
    }

    /** Возвращает краткое название состояния. */
    public String statusText() {
        return switch (status) {
            case COMPLETE -> "Готово";
            case PARTIAL -> "Неполные данные";
            case ERROR -> "Ошибка";
        };
    }

    /** Создаёт результат отказа без вымышленных нулевых показателей. */
    public static AuthorResult error(long id, String message) {
        return new AuthorResult(id, "", List.of(), -1, Status.ERROR, message);
    }
}
