package ru.coursework.elibrary;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Обрабатывает весь входной список и проверяет полноту статистики. */
public final class AnalysisService {
    private static final Logger LOG = LogManager.getLogger(AnalysisService.class);
    private final HtmlParser parser = new HtmlParser();

    /** Создаёт службу анализа. */
    public AnalysisService() { }

    /**
     * Запускает последовательную обработку с уведомлениями о ходе и готовых авторах.
     * @param ids идентификаторы без повторов
     * @param source источник HTML
     * @param progress подписи текущего действия
     * @param completed обработчик готового результата
     * @return результаты всех запрошенных авторов
     * @throws InterruptedException при отмене
     */
    public List<AuthorResult> analyze(List<Long> ids, PageSource source, Consumer<String> progress,
                                      Consumer<AuthorResult> completed) throws InterruptedException {
        List<AuthorResult> results = new ArrayList<>();
        String blocked = null;
        for (long id : ids) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Обработка отменена");
            Outcome outcome = blocked == null ? author(id, source, progress)
                    : new Outcome(AuthorResult.error(id, "Не обработано: " + blocked), true);
            results.add(outcome.result());
            completed.accept(outcome.result());
            if (blocked == null && outcome.stop()) blocked = outcome.result().message();
        }
        return List.copyOf(results);
    }

    /**
     * Служебный результат обхода страниц.
     * @param result статистика автора
     * @param stop признак общей блокировки сайта
     */
    private record Outcome(AuthorResult result, boolean stop) { }

    /** Собирает страницы одного автора, сохраняя полученные записи при отказе следующей страницы. */
    private Outcome author(long id, PageSource source, Consumer<String> progress) throws InterruptedException {
        Map<String, Publication> publications = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        String name = "";
        int expected = -1;
        boolean stop = false;
        try {
            for (int page = 1; page <= 1000; page++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Обработка отменена");
                progress.accept("Автор " + id + " · страница " + page);
                HtmlParser.ParsedPage parsed = parser.parse(source.load(id, page), id, page);
                if (!parsed.name().isBlank()) name = parsed.name();
                if (parsed.skippedRows() > 0) problems.add("Не распознано строк на странице " + page + ": " + parsed.skippedRows());
                if (page == 1) expected = parsed.total();
                else if (expected != parsed.total()) problems.add("Число публикаций изменилось во время загрузки");
                int added = merge(publications, parsed.publications(), problems);
                if (page > 1 && added == 0) throw new IOException("Сайт повторил уже полученную страницу.");
                if (parsed.nextPage() == null) break;
                if (page == 1000) throw new IOException("Превышен предел 1000 страниц одного автора.");
            }
        } catch (PageSource.AccessException | PageSource.ConnectionException e) {
            problems.add(e.getMessage());
            stop = true;
        } catch (IOException | RuntimeException e) {
            problems.add(e instanceof IOException ? e.getMessage() : "Не удалось разобрать сведения автора.");
            LOG.warn("Author processing failed: id=" + id, e);
        }
        return finish(id, name, publications, expected, problems, stop);
    }

    /** Добавляет уникальные записи и замечает противоречивые дубликаты. */
    private int merge(Map<String, Publication> target, List<Publication> page, List<String> problems) {
        int before = target.size();
        for (Publication publication : page) {
            Publication previous = target.putIfAbsent(publication.key(), publication);
            if (previous != null && !previous.equals(publication)) problems.add("Различаются данные публикации " + publication.id());
        }
        return target.size() - before;
    }

    /** Определяет полноту результата перед расчётом точного h-индекса. */
    private Outcome finish(long id, String name, Map<String, Publication> publications, int expected,
                           List<String> problems, boolean stop) {
        if (name.isBlank() && publications.isEmpty() && !problems.isEmpty()) {
            return new Outcome(AuthorResult.error(id, problems.get(0)), stop);
        }
        if (name.isBlank()) problems.add("ФИО автора не распознано");
        if (expected < 0) problems.add("Не указано общее число публикаций");
        else if (publications.size() != expected) problems.add("Загружено " + publications.size() + " из " + expected + " публикаций");
        if (publications.values().stream().anyMatch(p -> p.citations() < 0)) problems.add("Для части работ нет счётчиков цитирования");
        AuthorResult.Status status = problems.isEmpty() ? AuthorResult.Status.COMPLETE
                : name.isBlank() && publications.isEmpty() ? AuthorResult.Status.ERROR : AuthorResult.Status.PARTIAL;
        String message = String.join("; ", problems.stream().distinct().toList());
        AuthorResult result = new AuthorResult(id, name, List.copyOf(publications.values()), expected, status, message);
        LOG.info("Author {}: {}, publications={}, h={}", id, status, publications.size(), result.hIndex());
        return new Outcome(result, stop);
    }
}
