package ru.coursework.elibrary;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Проверки чтения, парсинга, статистики и сохранения отчёта. */
class AnalysisTest {
    @TempDir Path temporary;

    /** Проверяет известные наборы цитирований, границу и отсутствие работ. */
    @Test void calculatesHIndex() {
        assertEquals(4, AuthorResult.calculateHIndex(List.of(0, 7, 12, 4, 5, 0)));
        assertEquals(2, AuthorResult.calculateHIndex(List.of(3, 2, 1, 0)));
        assertEquals(0, AuthorResult.calculateHIndex(List.of()));
        assertEquals(0, AuthorResult.calculateHIndex(List.of(0, 0)));
        assertEquals(3, AuthorResult.calculateHIndex(List.of(3, 3, 3)));
        assertThrows(IllegalArgumentException.class, () -> AuthorResult.calculateHIndex(List.of(-1)));
    }

    /** Проверяет BOM, комментарии, разделители, повторы и порядок идентификаторов. */
    @Test void readsAuthorIds() throws Exception {
        Path file = temporary.resolve("authors.txt");
        Files.writeString(file, "\uFEFF# Авторы\n679517\n138239;679517 # повтор\n 10,20\n");
        assertEquals(List.of(679517L, 138239L, 10L, 20L), new AuthorFile().read(file));
        Files.writeString(file, "# Список\n1001\n", java.nio.charset.Charset.forName("windows-1251"));
        assertEquals(List.of(1001L), new AuthorFile().read(file));
    }

    /** Проверяет отказ для отсутствующего, пустого и некорректного файла. */
    @Test void rejectsInvalidInput() throws Exception {
        AuthorFile reader = new AuthorFile();
        assertThrows(IOException.class, () -> reader.read(temporary.resolve("missing.txt")));
        Path file = temporary.resolve("ids.txt");
        for (String text : List.of("", "# comment", "-5", "0", "Иванов", "999999999999999999999999")) {
            Files.writeString(file, text);
            assertThrows(IOException.class, () -> reader.read(file), text);
        }
        Files.writeString(file, java.util.stream.LongStream.rangeClosed(1, 101).mapToObj(Long::toString).collect(java.util.stream.Collectors.joining("\n")));
        assertThrows(IOException.class, () -> reader.read(file));
    }

    /** Проверяет извлечение названия, места публикации, ФИО, счётчика и номера следующей страницы. */
    @Test void parsesPublicationPage() throws Exception {
        String text = page(10, "Иванов Иван Иванович", 2, row(5, "Название &amp; данные", "Журнал. 2025. № 1. С. 3–9.", "0"), "<a href='javascript:goto_page(2)'>2</a>");
        HtmlParser.ParsedPage parsed = parse(text, 10, 1);
        assertEquals("Иванов Иван Иванович", parsed.name());
        assertEquals(2, parsed.total());
        assertEquals(2, parsed.nextPage());
        assertEquals("Название & данные", parsed.publications().get(0).title());
        assertEquals("Журнал. 2025. № 1. С. 3–9.", parsed.publications().get(0).venue());
        assertEquals(0, parsed.publications().get(0).citations());
    }

    /** Распознаёт новый заголовок eLIBRARY без префикса, включая неразрывные пробелы. */
    @Test void parsesCurrentAuthorTitle() throws Exception {
        String html = page(10, "Рогов\u00a0Михаил   Алексеевич", 1, row(5, "Работа", "Журнал", "2"), "")
                .replace("eLIBRARY.RU - ", "");
        assertEquals("Рогов Михаил Алексеевич", parse(html, 10, 1).name());
    }

    /** Включает библиографические строки без item-ссылки и не смешивает разные пространства идентификаторов. */
    @Test void includesUnlinkedReferenceRowsInAuthorTotal() throws Exception {
        String reference = "<tr id='brw5'><td>2.</td><td><b>Книга вне основной базы</b><br><i>Соавторы</i><br>Москва: Издательство. 2024.</td><td>1</td></tr>";
        String html = page(10, "Рогов Михаил Алексеевич", 2, row(5, "Статья", "Журнал", "3") + reference, "")
                .replace("eLIBRARY.RU - ", "");
        AuthorResult result = analyze(List.of(10L), (id, number) -> bytes(html)).get(0);
        assertEquals(AuthorResult.Status.COMPLETE, result.status());
        assertEquals(2, result.publications().size());
        assertEquals(1, result.hIndex());
        Publication publication = result.publications().get(1);
        assertEquals("Книга вне основной базы", publication.title());
        assertEquals("Москва: Издательство. 2024.", publication.venue());
        assertTrue(publication.reference());
        assertNull(publication.link());
        BatchResult batch = new BatchResult(List.of(result), Path.of("authors.txt"), LocalDateTime.now());
        String report = new HtmlReport().render(batch);
        assertTrue(report.contains("<td>Книга вне основной базы</td>"));
    }

    /** Сохраняет реально заданную ссылку библиографической записи. */
    @Test void preservesReferenceCardAddress() throws Exception {
        String html = page(10, "Автор", 1,
                row(5, "Запись", "Сборник", "0").replace("arw5", "brw5").replace("item.asp?id=5", "refitem.asp?refid=5"), "");
        Publication result = parse(html, 10, 1).publications().get(0);
        assertTrue(result.reference());
        assertEquals(URI.create("https://elibrary.ru/refitem.asp?refid=5"), result.link());
    }

    /** Не теряет строку, когда название публикации задано текстом без гиперссылки. */
    @Test void acceptsPlainPublicationTitle() throws Exception {
        String html = page(10, "Автор", 1, row(5, "Название", "Место", "0")
                .replace("<a href='item.asp?id=5'>", "").replace("</a>", ""), "");
        Publication result = parse(html, 10, 1).publications().get(0);
        assertEquals("Название", result.title());
        assertEquals("Место", result.venue());
        assertNull(result.link());
    }

    /** Отмечает нераспознанную строку даже при совпадении числа уже загруженных уникальных работ. */
    @Test void doesNotHideUnrecognizedRows() throws Exception {
        String malformed = "<tr id='brw6'><td>2.</td><td>Неизвестная структура</td><td>0</td></tr>";
        String html = page(10, "Автор", 1, row(5, "Статья", "Журнал", "3") + malformed, "");
        AuthorResult result = analyze(List.of(10L), (id, number) -> bytes(html)).get(0);
        assertEquals(AuthorResult.Status.PARTIAL, result.status());
        assertTrue(result.message().contains("Не распознано строк"));
        assertNull(result.hIndex());
    }

    /** Не принимает неизвестный счётчик за ноль и не рассчитывает по нему точный h-индекс. */
    @Test void keepsMissingCitationsUnknown() throws Exception {
        String html = page(10, "Автор Пример", 1, row(5, "Текст", "Сборник", "—"), "");
        List<AuthorResult> authors = analyze(List.of(10L), (id, number) -> bytes(html));
        AuthorResult result = authors.get(0);
        assertEquals(AuthorResult.Status.PARTIAL, result.status());
        assertEquals(1, result.unknownCitations());
        assertTrue(result.uncited().isEmpty());
        assertNull(result.hIndex());
    }

    /** Отличает страницу ограничения с HTTP 200 и неизвестный HTML от пустого профиля. */
    @Test void rejectsAccessWallAndUnknownMarkup() {
        assertThrows(PageSource.AccessException.class, () -> parse("<html><div id='blockedip'>Доступ ограничен</div></html>", 10, 1));
        assertThrows(IOException.class, () -> parse("<html><h1>Главная страница</h1></html>", 10, 1));
        assertThrows(IOException.class, () -> parse(page(11, "Автор", 0, "", ""), 10, 1));
    }

    /** Отличает страницу входа от пустого профиля с формой входа в общей шапке сайта. */
    @Test void recognizesLoginWithoutRejectingEmptyAuthor() throws Exception {
        assertThrows(PageSource.AccessException.class, () -> parse("<html><title>Вход</title><input type='password'></html>", 10, 1));
        String empty = page(10, "Автор", 0, "", "").replace("</body>", "<input type='password'></body>");
        assertEquals(0, parse(empty, 10, 1).total());
    }

    /** Проверяет кодировку, отличную от UTF-8. */
    @Test void parsesWindows1251Html() throws Exception {
        String html = page(10, "Петров Пётр Петрович", 1, row(7, "Публикация", "Место", "4"), "").replace("charset='utf-8'", "charset='windows-1251'");
        var source = new PageSource.Page(html.getBytes(java.nio.charset.Charset.forName("windows-1251")), null, URI.create("https://elibrary.ru/"));
        assertEquals("Петров Пётр Петрович", new HtmlParser().parse(source, 10, 1).name());
    }

    /** Проверяет многократное чтение страниц и удаление одинакового дубликата. */
    @Test void collectsAllPagesAndRemovesDuplicates() throws Exception {
        String first = page(10, "Автор Пример", 3, row(1, "А", "Журнал", "4") + row(2, "Б", "Журнал", "2"), "<a href='?pagenum=2'>2</a>");
        String second = page(10, "Автор Пример", 3, row(2, "Б", "Журнал", "2") + row(3, "В", "Журнал", "0"), "");
        AtomicInteger calls = new AtomicInteger();
        AuthorResult result = analyze(List.of(10L), (id, number) -> { calls.incrementAndGet(); return bytes(number == 1 ? first : second); }).get(0);
        assertEquals(2, calls.get());
        assertEquals(AuthorResult.Status.COMPLETE, result.status());
        assertEquals(3, result.publications().size());
        assertEquals(2, result.hIndex());
        assertEquals(1, result.uncited().size());
    }

    /** Повторенная сервером страница не должна приводить к бесконечному циклу или полному результату. */
    @Test void detectsRepeatedPage() throws Exception {
        String html = page(10, "Автор", 5, row(1, "А", "Журнал", "2"), "<a href='javascript:goto_page(2)'>2</a>");
        AtomicInteger calls = new AtomicInteger();
        AuthorResult result = analyze(List.of(10L), (id, number) -> { calls.incrementAndGet(); return bytes(html); }).get(0);
        assertEquals(2, calls.get());
        assertEquals(AuthorResult.Status.PARTIAL, result.status());
        assertNull(result.hIndex());
    }

    /** Сохраняет неполные данные при потере следующей страницы. */
    @Test void preservesPartialResults() throws Exception {
        String first = page(10, "Автор", 2, row(1, "А", "Место", "0"), "<a href='javascript:goto_page(2)'>2</a>");
        AuthorResult result = analyze(List.of(10L), (id, number) -> {
            if (number == 2) throw new IOException("Нет второй страницы");
            return bytes(first);
        }).get(0);
        assertEquals(1, result.publications().size());
        assertEquals(AuthorResult.Status.PARTIAL, result.status());
        assertNull(result.hIndex());
    }

    /** Прекращает сетевые запросы после общей блокировки, сохраняя все authorId в выходном списке. */
    @Test void stopsBatchAfterAccessRestriction() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<AuthorResult> values = analyze(List.of(1L, 2L, 3L), (id, number) -> {
            calls.incrementAndGet();
            throw new PageSource.AccessException("Требуется вход");
        });
        assertEquals(1, calls.get());
        assertEquals(3, values.size());
        assertTrue(values.stream().allMatch(a -> a.status() == AuthorResult.Status.ERROR && a.hIndex() == null));
        assertEquals("Не обработано: Требуется вход", values.get(2).message());
    }

    /** Проверяет обработку контрольных HTML-страниц и автора без публикаций. */
    @Test void analyzesSavedPagesAndEmptyAuthor() throws Exception {
        List<AuthorResult> values = analyze(new AuthorFile().read(Path.of("src/test/resources/authors.txt")), new FixturePages(Path.of("src/test/resources/pages")));
        assertEquals(List.of(4, 2, 0), values.stream().map(AuthorResult::hIndex).toList());
        assertEquals(List.of(6, 4, 0), values.stream().map(a -> a.publications().size()).toList());
        assertEquals(List.of(2, 1, 0), values.stream().map(a -> a.uncited().size()).toList());
        assertTrue(values.stream().allMatch(a -> a.status() == AuthorResult.Status.COMPLETE));
    }

    /** Проверяет единый отчёт, экранирование HTML и отсутствие нулей вместо ошибок. */
    @Test void exportsOneEscapedReport() throws Exception {
        Path ids = temporary.resolve("authors.txt");
        Files.writeString(ids, "1\n2");
        Publication publication = new Publication(7, "<script>alert(1)</script>", "Журнал & сборник", 0);
        AuthorResult author = new AuthorResult(1, "Автор <А>", List.of(publication), 1, AuthorResult.Status.COMPLETE, "");
        BatchResult batch = new BatchResult(List.of(author, AuthorResult.error(2, "Нет доступа")), ids, LocalDateTime.now());
        Path out = temporary.resolve("report.html");
        new HtmlReport().write(out, batch);
        String html = Files.readString(out);
        assertTrue(html.contains("eLIBRARY.RU"));
        assertTrue(html.contains("Журнал &amp; сборник"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("Нет доступа"));
        assertTrue(html.contains("Публикации без цитирований"));
    }

    /** Не допускает перезапись списка authorId или входной HTML-страницы. */
    @Test void protectsInputFiles() throws Exception {
        Path ids = temporary.resolve("ids.txt");
        Files.writeString(ids, "1001");
        BatchResult batch = new BatchResult(List.of(), ids, LocalDateTime.now());
        assertThrows(IOException.class, () -> new HtmlReport().write(ids, batch));
        assertEquals("1001", Files.readString(ids));
    }

    /** Отмена прерывает обработку до обращения к источнику. */
    @Test void honorsInterruption() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> analyze(List.of(1L), (id, page) -> { fail("Запрос не должен выполняться"); return null; }));
        } finally {
            Thread.interrupted();
        }
    }

    /** Выполняет анализ с пустыми обработчиками уведомлений. */
    private List<AuthorResult> analyze(List<Long> ids, PageSource source) throws InterruptedException {
        return new AnalysisService().analyze(ids, source, message -> { }, result -> { });
    }

    /** Передаёт строку HTML в основной парсер. */
    private HtmlParser.ParsedPage parse(String html, long id, int page) throws IOException {
        return new HtmlParser().parse(bytes(html), id, page);
    }

    /** Преобразует HTML в сетевой формат страницы. */
    private PageSource.Page bytes(String html) {
        return new PageSource.Page(html.getBytes(StandardCharsets.UTF_8), "UTF-8", URI.create("https://elibrary.ru/author_items.asp"));
    }

    /** Создаёт минимальный документ в проверяемой структуре списка публикаций. */
    private String page(long id, String name, int count, String rows, String navigation) {
        return "<html><head><meta charset='utf-8'><title>eLIBRARY.RU - " + name + " - Список публикаций</title></head><body><input name='authorid' value='" + id + "'><p>Всего найдено <b>" + count + "</b> публикаций</p><table>" + rows + "</table>" + navigation + "</body></html>";
    }

    /** Создаёт строку публикации с отдельным счётчиком цитирования. */
    private String row(long id, String title, String venue, String citations) {
        return "<tr id='arw" + id + "'><td>1.</td><td><a href='item.asp?id=" + id + "'><b>" + title + "</b></a><br><font><i>Соавторы</i></font><br><font>" + venue + "</font></td><td class='select-tr-right'>" + citations + "</td></tr>";
    }
}
