package com.leaguetool.web;

import com.leaguetool.log.AppLog;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code POST logs/open}: öffnet den Protokollordner im Dateimanager. Der Pfad kommt nur aus {@link AppLog#folder},
 * nie aus der Anfrage.
 */
final class LogFolderEndpoint {

    private static final System.Logger LOG = System.getLogger(LogFolderEndpoint.class.getName());

    /** Öffnet einen Ordner im Dateimanager; für Tests austauschbar. */
    @FunctionalInterface
    interface FolderOpener {
        void open(Path folder) throws IOException;
    }

    private final WebContext ctx;

    LogFolderEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    Object open(List<String> path) {
        if (path.size() != 2 || !"open".equals(path.get(1))) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        Path folder = AppLog.folder().orElseThrow(() -> new ApiException(500,
                "Es ist kein Protokoll eingerichtet. Es läge sonst im Ordner " + ctx.settings().home().resolve("logs")));
        try {
            Files.createDirectories(folder);
            ctx.folderOpener().open(folder);
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Protokollordner konnte nicht geöffnet werden", e);
            throw new ApiException(500, "Der Protokollordner konnte nicht geöffnet werden. Bitte von Hand öffnen: "
                    + folder);
        }
        return Map.of("ok", true);
    }

    /** Windows: Explorer über seinen festen Pfad; sonst der Dateimanager des Desktops. */
    static void openInFileManager(Path folder) throws IOException {
        String target = folder.toAbsolutePath().toString();
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            String root = System.getenv("SystemRoot");
            Path explorer = Path.of(root == null || root.isBlank() ? "C:\\Windows" : root, "explorer.exe");
            // In Anführungszeichen, sonst trennt der Explorer am Komma.
            start(explorer.getParent(), explorer.toString(), "\"" + target + "\"");
        } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(folder.toFile());
        } else {
            start(folder, Path.of("/usr/bin", "xdg-open").toString(), target);
        }
    }

    /** {@code directory}: nie der geerbte App-Ordner, sonst sperrt ihn der Dateimanager für das Update. */
    private static void start(Path directory, String... command) throws IOException {
        new ProcessBuilder(command)
                .directory(directory.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }
}
