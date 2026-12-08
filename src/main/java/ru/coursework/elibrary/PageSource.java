package ru.coursework.elibrary;

import java.io.IOException;
import java.net.URI;

/** Получение страницы автора по сети или из выбранной папки. */
public interface PageSource {
    /** Возвращает страницу с указанным номером. */
    Page load(long authorId, int page) throws IOException, InterruptedException;

    /**
     * Содержимое ответа без предположения о кодировке HTML.
     * @param bytes байты страницы
     * @param charset кодировка HTTP, если она указана
     * @param location адрес источника
     */
    record Page(byte[] bytes, String charset, URI location) {
        /** Создаёт независимую копию полученных байтов. */
        public Page {
            bytes = bytes.clone();
        }
    }

    /** Отказ сайта в предоставлении страницы. */
    final class AccessException extends IOException {
        /** Сохраняет причину ограничения доступа. */
        public AccessException(String message) {
            super(message);
        }
    }

    /** Ошибка подключения, при которой повторять тот же запрос для других авторов бессмысленно. */
    final class ConnectionException extends IOException {
        /** Сохраняет понятное пояснение и исходную техническую причину. */
        public ConnectionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
