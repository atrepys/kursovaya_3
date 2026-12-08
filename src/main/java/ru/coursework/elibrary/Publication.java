package ru.coursework.elibrary;

import java.net.URI;

/**
 * Одна публикация из списка автора.
 * @param id идентификатор публикации
 * @param title наименование
 * @param venue место публикации
 * @param citations число цитирований; -1 означает отсутствие сведений
 * @param reference признак библиографической записи вне основной базы публикаций
 * @param link адрес карточки, если он присутствует в HTML
 */
public record Publication(long id, String title, String venue, int citations, boolean reference, URI link) {
    /** Проверяет обязательные поля библиографической записи. */
    public Publication {
        if (id <= 0 || title == null || title.isBlank() || citations < -1) {
            throw new IllegalArgumentException("Неверная запись публикации");
        }
        title = title.strip();
        venue = venue == null || venue.isBlank() ? "Место публикации не указано" : venue.strip();
        if (link != null && !SiteClient.sameService(URI.create("https://elibrary.ru/"), link)) {
            throw new IllegalArgumentException("Карточка публикации должна находиться на eLIBRARY");
        }
    }

    /** Создаёт обычную запись с карточкой по идентификатору публикации. */
    public Publication(long id, String title, String venue, int citations) {
        this(id, title, venue, citations, false, URI.create("https://elibrary.ru/item.asp?id=" + id));
    }

    /** Различает идентификаторы публикаций и библиографических ссылок. */
    public String key() {
        return (reference ? "reference:" : "publication:") + id;
    }

    /** Возвращает представление счётчика для интерфейса и отчёта. */
    public String citationText() {
        return citations < 0 ? "Нет данных" : Integer.toString(citations);
    }
}
