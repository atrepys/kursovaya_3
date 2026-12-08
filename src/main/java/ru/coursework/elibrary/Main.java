package ru.coursework.elibrary;

import org.apache.logging.log4j.LogManager;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Точка входа для графического и консольного режимов. */
public final class Main {
    /** Запрещает создание экземпляров стартового класса. */
    private Main() { }

    /** Настраивает журнал и выбирает режим запуска. */
    public static void main(String[] args) {
        AppPaths.configureLogging();
        LogManager.getLogger(Main.class).info("Starting analyzer; Java {}", System.getProperty("java.version"));
        if (args.length > 0) {
            int code = runCommand(args);
            if (code != 0) System.exit(code);
            return;
        }
        try {
            PublicationApp.open(args);
        } catch (RuntimeException | LinkageError e) {
            LogManager.getLogger(Main.class).error("Cannot open application window", e);
            System.err.println("Cannot open the application. Use start.bat or start.sh from the complete package.");
            System.exit(1);
        }
    }

    /** Выполняет консольную обработку с основным сетевым клиентом. */
    static int runCommand(String[] args) {
        return runCommand(args, null);
    }

    /** Позволяет проверить консольный режим с изолированным источником страниц. */
    static int runCommand(String[] args, PageSource source) {
        if (args.length == 1 && args[0].equals("--help")) {
            System.out.println("java -jar ElibraryAnalyzer.jar --ids authors.txt --out result.html");
            return 0;
        }
        try {
            Map<String, String> options = options(args);
            Path input = Path.of(options.get("--ids"));
            List<Long> ids = new AuthorFile().read(input);
            PageSource pages = source == null ? new SiteClient("") : source;
            List<AuthorResult> authors = new AnalysisService().analyze(ids, pages, message -> { }, author -> { });
            BatchResult batch = new BatchResult(authors, input, LocalDateTime.now());
            new HtmlReport().write(Path.of(options.get("--out")), batch);
            System.out.println("Report saved. Complete authors: " + batch.completeCount() + " of " + authors.size());
            return batch.completeCount() == authors.size() ? 0 : 2;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            LogManager.getLogger(Main.class).error("Console run failed", e);
            System.err.println(e instanceof IllegalArgumentException ? "Invalid arguments or settings. Help: --help"
                    : "Analysis failed. Check the input file and connection. Details: logs/analyzer.log");
            return 1;
        }
    }

    /** Проверяет пары параметров, не разрешая неизвестные и повторяющиеся ключи. */
    private static Map<String, String> options(String[] args) {
        if (args.length % 2 != 0) throw new IllegalArgumentException("Expected option-value pairs. Help: --help");
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i += 2) {
            if (!List.of("--ids", "--out").contains(args[i]) || values.putIfAbsent(args[i], args[i + 1]) != null) {
                throw new IllegalArgumentException("Unknown or repeated option. Help: --help");
            }
        }
        if (!values.containsKey("--ids") || !values.containsKey("--out")) throw new IllegalArgumentException("Specify --ids and --out. Help: --help");
        return values;
    }
}
