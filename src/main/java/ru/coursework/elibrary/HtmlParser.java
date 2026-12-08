package ru.coursework.elibrary;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Извлекает библиографические записи из HTML списка публикаций. */
public final class HtmlParser {
    private static final Pattern NAME = Pattern.compile("(?iuU)^(?:eLIBRARY\\.RU\\s*[-–—:]\\s*)?(.+?)\\s*[-–—]\\s*Список\\s+публикаций(?:\\s*[-–—].*)?$");
    private static final Pattern TOTAL = Pattern.compile("(?iu)(?:всего\\s+найдено|всего\\s+публикаций|найдено\\s+публикаций)\\s*[:—-]?\\s*(\\d[\\d\\s\\u00a0]*)");
    private static final Pattern ITEM = Pattern.compile("(?i)[?&](?:refid|id)=(\\d+)");
    private static final Pattern PAGE = Pattern.compile("(?i)(?:goto_page\\s*\\(\\s*|[?&]pagenum=)(\\d+)");

    /** Создаёт обработчик HTML. */
    public HtmlParser() { }

    /**
     * Разобранная страница списка публикаций.
     * @param name ФИО автора
     * @param total заявленное число публикаций, -1 при отсутствии
     * @param publications записи текущей страницы
     * @param nextPage следующая страница либо null
     * @param skippedRows число строк, которые не удалось распознать
     */
    public record ParsedPage(String name, int total, List<Publication> publications, Integer nextPage, int skippedRows) {
        /** Сохраняет независимую коллекцию записей. */
        public ParsedPage {
            publications = List.copyOf(publications);
        }
    }

    /** Разбирает HTML и проверяет, что ответ относится к запрошенному автору. */
    public ParsedPage parse(PageSource.Page source, long authorId, int pageNumber) throws IOException {
        Document doc;
        try (ByteArrayInputStream stream = new ByteArrayInputStream(source.bytes())) {
            doc = Jsoup.parse(stream, source.charset(), source.location().toString());
        } catch (IllegalArgumentException e) {
            throw new IOException("Не удалось определить кодировку HTML-страницы.", e);
        }
        Elements rows = doc.select("tr[id^=arw], tr[id^=brw], tr[data-publication-id]");
        int total = totalCount(doc.text());
        checkAccess(doc, rows.isEmpty() && total != 0);
        checkAuthor(doc, authorId);
        String name = authorName(doc);
        List<Publication> publications = parseRows(rows);
        if (publications.isEmpty() && total != 0) {
            throw new IOException("Список публикаций не распознан. Возможно, изменена страница или требуется вход на сайт.");
        }
        return new ParsedPage(name, total, publications, nextPage(doc, pageNumber), rows.size() - publications.size());
    }

    /** Отделяет страницы ограничения доступа и капчи от научных данных. */
    private void checkAccess(Document doc, boolean noRows) throws PageSource.AccessException {
        String text = doc.text().toLowerCase(java.util.Locale.ROOT);
        boolean blocked = doc.selectFirst("#blockedip") != null;
        boolean challenge = noRows && (doc.selectFirst("input[name*=captcha], input[name*=capcha]") != null
                || text.contains("введите код с картинки") || text.contains("проверку безопасности")
                || text.matches("(?s).*доступ.{0,160}ограничен.*") || text.contains("access denied"));
        if (blocked) throw new PageSource.AccessException(
                "eLIBRARY ограничил доступ. Нажмите «Подключиться» и откройте список публикаций в окне сайта.");
        if (challenge) throw new PageSource.AccessException(
                "Сайт запросил проверку. Выполните её в окне «Подключиться», затем повторите анализ.");
        if (noRows && doc.selectFirst("input[type=password]") != null) throw new PageSource.AccessException(
                "Вместо публикаций получена страница входа. Откройте eLIBRARY через «Подключиться» и выполните вход, если его требует сайт.");
    }

    /** Не допускает смешивания публикаций разных авторов. */
    private void checkAuthor(Document doc, long id) throws IOException {
        Element input = doc.selectFirst("input[name=authorid]");
        if (input != null && !input.val().isBlank() && !input.val().equals(Long.toString(id))) {
            throw new IOException("HTML относится к другому authorId.");
        }
    }

    /** Извлекает полное имя из заголовка страницы или подписанного поля. */
    private String authorName(Document doc) {
        Matcher match = NAME.matcher(doc.title().replace('\u00a0', ' ').strip());
        if (match.find()) return match.group(1).replaceAll("(?U)\\s+", " ").strip();
        Element node = doc.selectFirst("#author_name, [data-author-name]");
        if (node != null) return node.hasAttr("data-author-name") ? node.attr("data-author-name").strip() : node.text();
        return "";
    }

    /** Читает число после подписи «Всего найдено». */
    private int totalCount(String text) throws IOException {
        Matcher match = TOTAL.matcher(text);
        if (!match.find()) return -1;
        try {
            return Integer.parseInt(match.group(1).replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            throw new IOException("Некорректное общее число публикаций.");
        }
    }

    /** Преобразует строки таблицы в публикации. */
    private List<Publication> parseRows(Elements rows) {
        List<Publication> publications = new ArrayList<>();
        for (Element row : rows) {
            try {
                Publication publication = publication(row);
                if (publication != null) publications.add(publication);
            } catch (IllegalArgumentException ignored) { }
        }
        return publications;
    }

    /** Читает обычную карточку либо библиографическую запись без ссылки на карточку. */
    private Publication publication(Element row) {
        Elements cells = new Elements(row.children().stream().filter(e -> e.tagName().equals("td")).toList());
        if (cells.size() < 3) return null;
        Element cell = cells.get(1);
        Element title = cell.selectFirst("a[href*=item.asp]");
        boolean reference = row.id().startsWith("brw");
        long id;
        URI link = null;
        if (title != null) {
            Matcher match = ITEM.matcher(title.attr("href"));
            if (!match.find()) return null;
            id = Long.parseLong(match.group(1));
            link = publicationLink(title.absUrl("href"));
            reference = title.attr("href").toLowerCase(java.util.Locale.ROOT).contains("refitem.asp");
        } else {
            title = cell.selectFirst("[data-title], .title, b, strong");
            String value = row.hasAttr("data-publication-id") ? row.attr("data-publication-id") : row.id().replaceFirst("^(?:arw|brw)", "");
            if (!value.matches("\\d+") || title == null) return null;
            id = Long.parseLong(value);
        }
        String text = title.hasAttr("data-title") ? title.attr("data-title") : title.text();
        return new Publication(id, text, venue(cell, title), citations(cells.last()), reference, link);
    }

    /** Сохраняет только реально указанный адрес карточки на официальном сайте. */
    private URI publicationLink(String address) {
        URI link = URI.create(address);
        if ("http".equalsIgnoreCase(link.getScheme())) link = URI.create("https" + address.substring(4));
        return SiteClient.sameService(URI.create("https://elibrary.ru/"), link) ? link : null;
    }

    /** Убирает название и список соавторов, сохраняя библиографическое описание места. */
    private String venue(Element cell, Element title) {
        Element explicit = cell.selectFirst(".venue, [data-venue]");
        if (explicit != null) return explicit.text();
        Element copy = cell.clone();
        Element copiedTitle = copy.selectFirst(title.tagName().equals("a") ? "a[href*=item.asp]" : "[data-title], .title, b, strong");
        if (copiedTitle != null) copiedTitle.remove();
        copy.select("a[href*=item.asp], input, script, style").remove();
        copy.select("font").stream().filter(e -> e.selectFirst("i") != null).toList().forEach(Element::remove);
        copy.select(".authors, i").remove();
        return copy.text();
    }

    /** Возвращает -1, если счётчик отсутствует или записан в неизвестном формате. */
    private int citations(Element cell) {
        String text = cell.text().replace('\u00a0', ' ').strip();
        if (!text.matches("[0-9][0-9\\s]*")) return -1;
        try {
            return Integer.parseInt(text.replaceAll("\\s", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Находит следующую страницу в обычных ссылках и вызовах goto_page. */
    private Integer nextPage(Document doc, int current) {
        OptionalInt next = doc.select("a[href], a[onclick]").stream()
                .map(e -> PAGE.matcher(e.attr("href") + " " + e.attr("onclick")))
                .filter(Matcher::find).mapToInt(m -> safePage(m.group(1)))
                .filter(n -> n > current).min();
        return next.isPresent() ? current + 1 : null;
    }

    /** Ограничивает номера страниц разумным диапазоном. */
    private int safePage(String value) {
        try {
            int page = Integer.parseInt(value);
            return page > 0 && page <= 1000 ? page : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
