package ru.coursework.elibrary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Читает контрольные HTML-страницы из ресурсов JUnit. */
final class FixturePages implements PageSource {
    private final Path directory;

    /** Проверяет выбранную папку страниц. */
    FixturePages(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) throw new IOException("Папка HTML-страниц не найдена.");
        this.directory = directory.toAbsolutePath().normalize();
    }

    /** Ищет authorId-номер.html; для первой страницы допускает authorId.html. */
    @Override public Page load(long authorId, int page) throws IOException {
        Path file = directory.resolve(authorId + "-" + page + ".html");
        if (page == 1 && !Files.isRegularFile(file)) file = directory.resolve(authorId + ".html");
        if (!Files.isRegularFile(file)) throw new IOException("Не найдена страница " + authorId + "-" + page + ".html");
        if (Files.size(file) > 10_485_760) throw new IOException("HTML-страница превышает 10 МБ.");
        return new Page(Files.readAllBytes(file), null, file.toUri());
    }
}
