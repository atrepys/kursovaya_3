package ru.coursework.elibrary;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Формирует единый автономный HTML-отчёт по всем авторам. */
public final class HtmlReport {
    private static final Logger LOG = LogManager.getLogger(HtmlReport.class);

    /** Создаёт обработчик сохранения отчёта. */
    public HtmlReport() { }

    /** Проверяет назначение и заменяет файл после успешного формирования отчёта. */
    public void write(Path destination, BatchResult batch) throws IOException {
        Path target = destination.toAbsolutePath().normalize();
        checkDestination(target, batch);
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".publication-report-", ".html");
        try {
            Files.writeString(temporary, render(batch), StandardCharsets.UTF_8);
            replace(temporary, target);
            LOG.info("Report saved; authors={}", batch.authors().size());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Запрещает перезапись входного списка авторов. */
    private void checkDestination(Path target, BatchResult batch) throws IOException {
        Path input = batch.input().toAbsolutePath().normalize();
        if (target.equals(input) || Files.exists(target) && Files.exists(input) && Files.isSameFile(target, input)) {
            throw new IOException("Отчёт не должен заменять исходный список authorId.");
        }
    }

    /** Выполняет атомарную замену там, где она поддерживается файловой системой. */
    private void replace(Path temporary, Path target) throws IOException {
        try {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Собирает HTML, содержащий стили, диаграмму, сводку и записи всех авторов. */
    String render(BatchResult batch) throws IOException {
        String css;
        try (var stream = getClass().getResourceAsStream("/report.css")) {
            if (stream == null) throw new IOException("Не найдены стили отчёта.");
            css = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        StringBuilder html = new StringBuilder("<!doctype html><html lang=\"ru\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Публикационная активность авторов</title><style>");
        html.append(css).append("</style></head><body><main><h1>Публикационная активность авторов</h1>");
        html.append("<p class=\"muted\">").append(escape(batch.sourceText())).append(" · ")
                .append(batch.created().format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))).append("</p>");
        html.append("<p>Входной файл: ").append(escape(batch.input().getFileName().toString())).append("</p>");
        summary(html, batch);
        chart(html, batch.authors());
        batch.authors().forEach(author -> authorSection(html, author));
        html.append("<footer>Индекс Хирша рассчитан по загруженному списку публикаций. Для неполных данных точное значение не выводится.</footer></main></body></html>");
        return html.toString();
    }

    /** Добавляет таблицу всех запрошенных authorId, включая ошибки. */
    private void summary(StringBuilder html, BatchResult batch) {
        html.append("<h2>Сводная статистика</h2><p>Полностью обработано: ").append(batch.completeCount()).append(" из ")
                .append(batch.authors().size()).append(" авторов.</p><div class=\"scroll\"><table><thead><tr><th>Автор</th><th>AuthorID</th><th>Публикаций</th><th>Без цитирований</th><th>Цитирований учтено</th><th>h-индекс</th><th>Состояние</th></tr></thead><tbody>");
        for (AuthorResult author : batch.authors()) {
            boolean error = author.status() == AuthorResult.Status.ERROR;
            html.append("<tr><td>").append(escape(author.name())).append("</td><td>").append(author.authorId()).append("</td>");
            cell(html, error ? "—" : Integer.toString(author.publications().size()));
            cell(html, error ? "—" : Integer.toString(author.uncited().size()));
            cell(html, error ? "—" : Long.toString(author.totalCitations()));
            cell(html, author.hIndex() == null ? "—" : author.hIndex().toString());
            cell(html, author.statusText());
            html.append("</tr>");
        }
        html.append("</tbody></table></div>");
    }

    /** Добавляет сравнение числа загруженных и нецитируемых работ. */
    private void chart(StringBuilder html, List<AuthorResult> authors) {
        List<AuthorResult> data = authors.stream().filter(a -> a.status() != AuthorResult.Status.ERROR).toList();
        if (data.isEmpty()) return;
        int maximum = data.stream().mapToInt(a -> a.publications().size()).max().orElse(1);
        html.append("<h2>Публикации по авторам</h2><p class=\"muted\">Зелёный — загруженные публикации; песочный — работы без цитирований.</p><div class=\"chart\">");
        for (AuthorResult author : data) {
            html.append("<div class=\"chart-name\">").append(escape(author.name())).append("</div>");
            bar(html, author.publications().size(), maximum, "all");
            bar(html, author.uncited().size(), maximum, "zero");
        }
        html.append("</div>");
    }

    /** Рисует одну полосу диаграммы с подписанным числом. */
    private void bar(StringBuilder html, int value, int maximum, String style) {
        String width = String.format(Locale.ROOT, "%.2f", 100.0 * value / Math.max(1, maximum));
        html.append("<div class=\"bar-line\"><div class=\"bar-track\"><span class=\"bar ").append(style)
                .append("\" style=\"width:").append(width).append("%\"></span></div><b>").append(value).append("</b></div>");
    }

    /** Добавляет подробности автора и обязательный список нецитируемых публикаций. */
    private void authorSection(StringBuilder html, AuthorResult author) {
        html.append("<section><h2>").append(escape(author.name())).append("</h2><p class=\"muted\">AuthorID: ")
                .append(author.authorId()).append(" · ").append(escape(author.statusText())).append("</p>");
        if (!author.message().isBlank()) html.append("<p class=\"notice\">").append(escape(author.message())).append("</p>");
        if (author.status() != AuthorResult.Status.ERROR) {
            html.append("<h3>Публикации без цитирований</h3>");
            publicationTable(html, author.uncited());
            if (author.unknownCitations() > 0) html.append("<p>Нет сведений о цитировании для ").append(author.unknownCitations()).append(" публикаций.</p>");
            html.append("<details><summary>Все загруженные публикации (").append(author.publications().size()).append(")</summary>");
            publicationTable(html, author.publications());
            html.append("</details>");
        }
        html.append("</section>");
    }

    /** Выводит наименование, место публикации и известный счётчик каждой работы. */
    private void publicationTable(StringBuilder html, List<Publication> publications) {
        if (publications.isEmpty()) {
            html.append("<p>Таких публикаций в полученном списке нет.</p>");
            return;
        }
        html.append("<table><thead><tr><th>Наименование</th><th>Место публикации</th><th>Цитирований</th></tr></thead><tbody>");
        for (Publication publication : publications) {
            html.append("<tr><td>");
            if (publication.link() != null) html.append("<a href=\"").append(escape(publication.link().toASCIIString())).append("\">");
            html.append(escape(publication.title()));
            if (publication.link() != null) html.append("</a>");
            html.append("</td>");
            cell(html, publication.venue());
            cell(html, publication.citationText());
            html.append("</tr>");
        }
        html.append("</tbody></table>");
    }

    /** Добавляет текстовую ячейку с экранированием HTML. */
    private void cell(StringBuilder html, String value) {
        html.append("<td>").append(escape(value)).append("</td>");
    }

    /** Экранирует данные сайта, не позволяя им стать HTML-кодом отчёта. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;").replace("\u0000", "");
    }
}
