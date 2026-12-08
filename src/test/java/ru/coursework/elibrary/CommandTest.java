package ru.coursework.elibrary;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Проверки параметров, сохранения общего отчёта и сообщений консольного режима. */
class CommandTest {
    @TempDir Path directory;

    /** Проверяет полный консольный анализ на изолированном наборе HTML-ответов. */
    @Test void runsFullConsoleAnalysis() throws Exception {
        Path out = directory.resolve("result.html");
        assertEquals(0, Main.runCommand(new String[]{"--ids", "src/test/resources/authors.txt", "--out", out.toString()},
                new FixturePages(Path.of("src/test/resources/pages"))));
        String text = Files.readString(out);
        assertTrue(text.contains("Иванов Сергей Петрович"));
        assertTrue(text.contains("Петрова Анна Викторовна"));
        assertTrue(text.contains("Смирнов Алексей Игоревич"));
        assertTrue(text.contains("Визуализация публикационной активности"));
    }

    /** Проверяет отказ при неверных параметрах без неперехваченного исключения. */
    @Test void handlesInvalidArguments() {
        assertEquals(0, Main.runCommand(new String[]{"--help"}));
        assertEquals(1, Main.runCommand(new String[]{"--bad"}));
        assertEquals(1, Main.runCommand(new String[]{"--ids", "missing.txt", "--out", directory.resolve("x.html").toString()}));
        assertEquals(1, Main.runCommand(new String[]{"--ids", "a", "--ids", "b", "--out", "c"}));
        assertEquals(1, Main.runCommand(new String[]{"--ids", "a", "--html", "b", "--out", "c"}));
    }

    /** Сохраняет отказ сайта для всех авторов с отдельным кодом завершения. */
    @Test void exportsFailuresAsFailures() throws Exception {
        Path out = directory.resolve("errors.html");
        PageSource denied = (id, page) -> { throw new PageSource.AccessException("Требуется сессия браузера"); };
        assertEquals(2, Main.runCommand(new String[]{"--ids", "src/test/resources/authors.txt", "--out", out.toString()}, denied));
        String text = Files.readString(out);
        assertTrue(text.contains("Требуется сессия браузера"));
        assertTrue(text.contains("Полностью обработано: 0 из 3"));
    }

    /** Консольные сообщения остаются английскими при русском имени выходного файла и ошибке ввода. */
    @Test void consoleMessagesUseEnglish() throws Exception {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PrintStream captured = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(captured);
            System.setErr(captured);
            assertEquals(0, Main.runCommand(new String[]{"--ids", "src/test/resources/authors.txt", "--out", directory.resolve("Публикации.html").toString()},
                    new FixturePages(Path.of("src/test/resources/pages"))));
            assertEquals(1, Main.runCommand(new String[]{"--bad"}));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
        String text = output.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("Report saved"));
        assertFalse(text.matches("(?s).*[А-Яа-яЁё].*"), text);
    }
}
