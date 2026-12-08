package ru.coursework.elibrary;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;

/** Читает идентификаторы авторов из текстового файла. */
public final class AuthorFile {
    /** Создаёт обработчик списка авторов. */
    public AuthorFile() { }

    /** Читает положительные authorId, сохраняя порядок и исключая повторы. */
    public List<Long> read(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Файл со списком авторов не найден.");
        if (Files.size(path) > 1_048_576) throw new IOException("Список авторов превышает 1 МБ.");
        String text = decode(Files.readAllBytes(path)).replace("\uFEFF", "");
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        List<String> lines = text.lines().toList();
        for (int line = 0; line < lines.size(); line++) readLine(lines.get(line), line + 1, ids);
        if (ids.isEmpty()) throw new IOException("В файле нет authorId. Укажите по одному номеру на строку.");
        if (ids.size() > 100) throw new IOException("За один запуск можно обработать не более 100 авторов.");
        return List.copyOf(ids);
    }

    /** Разбирает одну строку, допускающую комментарий после знака #. */
    private void readLine(String line, int number, LinkedHashSet<Long> ids) throws IOException {
        String value = line.split("#", 2)[0].trim();
        if (value.isEmpty()) return;
        for (String token : value.split("[\\s,;]+")) {
            try {
                if (!token.matches("[0-9]+")) throw new NumberFormatException();
                long id = Long.parseLong(token);
                if (id <= 0) throw new NumberFormatException();
                ids.add(id);
            } catch (NumberFormatException e) {
                throw new IOException("Строка " + number + ": вместо authorId указан неверный номер.");
            }
        }
    }

    /** Распознаёт UTF-8 и резервную кодировку Windows-1251. */
    private String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return Charset.forName("windows-1251").decode(ByteBuffer.wrap(bytes)).toString();
        }
    }
}
