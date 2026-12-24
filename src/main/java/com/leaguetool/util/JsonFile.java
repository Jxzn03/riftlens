package com.leaguetool.util;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Lokale JSON-Datei mit einem Objekt als Wurzel (z. B. Draft-Archiv, Fearless-Serien). Eine beschädigte Datei geht nie
 * verloren: Sie gilt beim Lesen als leer und wird beim nächsten Schreiben als {@code <name>.bad} beiseitegelegt. Nicht
 * threadsicher; die Aufrufer synchronisieren selbst.
 */
public final class JsonFile {

    private static final System.Logger LOG = System.getLogger(JsonFile.class.getName());

    private final Path path;
    private boolean unreadable;

    public JsonFile(Path path) {
        this.path = path;
    }

    public Path path() {
        return path;
    }

    /** Wurzelobjekt; leer, wenn die Datei fehlt, unlesbar ist oder kein Objekt enthält. */
    public Optional<JsonNode> read() {
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        try {
            JsonNode root = Json.MAPPER.readTree(Files.readAllBytes(path));
            if (root != null && root.isObject()) {
                return Optional.of(root);
            }
            LOG.log(System.Logger.Level.WARNING,
                    path.getFileName() + " enthält kein JSON-Objekt und gilt als leer");
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, path.getFileName() + " ist unlesbar und gilt als leer", e);
        }
        unreadable = true;
        return Optional.empty();
    }

    /** Schreibt atomar und lesbar formatiert; eine zuvor unlesbare Datei wird vorher beiseitegelegt. */
    public void write(JsonNode root) throws IOException {
        if (unreadable && Files.isRegularFile(path)) {
            AtomicFiles.setAside(path);
        }
        unreadable = false;
        AtomicFiles.write(path, Json.prettyBytes(root));
    }
}
