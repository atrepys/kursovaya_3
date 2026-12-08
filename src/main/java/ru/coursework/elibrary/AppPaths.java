package ru.coursework.elibrary;

import java.nio.file.Files;
import java.nio.file.Path;

/** Расположение файлов приложения и журнала. */
public final class AppPaths {
    /** Запрещает создание экземпляров служебного класса. */
    private AppPaths() { }

    /** Возвращает папку проекта или готовой сборки. */
    public static Path directory() {
        Path current = Path.of("").toAbsolutePath();
        if (Files.isDirectory(current.resolve("examples"))) return current;
        try {
            Path location = Path.of(AppPaths.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            for (Path dir = Files.isDirectory(location) ? location : location.getParent(); dir != null; dir = dir.getParent()) {
                if (Files.isDirectory(dir.resolve("examples"))) return dir;
            }
        } catch (Exception ignored) {
            return current;
        }
        return current;
    }

    /** Выбирает доступную папку журнала до загрузки Log4j. */
    public static void configureLogging() {
        Path target = directory().resolve("logs");
        try {
            Files.createDirectories(target);
            if (!Files.isWritable(target)) throw new IllegalStateException("Папка недоступна");
        } catch (Exception e) {
            target = Path.of(System.getProperty("java.io.tmpdir"), "elibrary-analyzer-logs");
        }
        System.setProperty("analyzer.logDir", target.toAbsolutePath().toString());
    }
}
