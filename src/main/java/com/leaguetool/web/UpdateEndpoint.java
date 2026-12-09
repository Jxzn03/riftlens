package com.leaguetool.web;

import com.leaguetool.config.AppSettings;
import com.leaguetool.update.ReleaseNotes;
import com.leaguetool.util.AppVersion;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Programm-Update ({@code update}) und Versionshinweise ({@code release-notes}). */
final class UpdateEndpoint {

    private final WebContext ctx;

    UpdateEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    /** {@code POST update/check} sucht nach einer neuen Version, {@code POST update/install} installiert sie. */
    Object update(List<String> path) {
        String action = path.size() == 2 ? path.get(1) : "";
        try {
            return switch (action) {
                case "check" -> ctx.updates().check();
                case "install" -> ctx.updates().install();
                default -> throw new ApiException(404, "Unbekannter Endpunkt");
            };
        } catch (IllegalStateException e) {
            throw new ApiException(409, e.getMessage());
        }
    }

    /**
     * {@code GET release-notes}: alle Versionshinweise und die nach einem Update noch nicht gezeigten Versionen
     * ({@code unseen}). Beim ersten Start einer Neuinstallation gilt die aktuelle Version gleich als gezeigt.
     */
    Object releaseNotes() throws IOException {
        AppSettings s = ctx.settings();
        String current = AppVersion.get();
        List<ReleaseNotes.Release> all = ReleaseNotes.all();
        List<String> unseen = ReleaseNotes.unseen(all, s.releaseNotesSeen(), current, s.existedOnLoad());
        if (unseen.isEmpty() && s.releaseNotesSeen().isEmpty() && !current.isEmpty()) {
            s.setReleaseNotesSeen(current);
            s.save();
        }
        return Map.of("current", current, "releases", all, "unseen", unseen);
    }

    /** {@code POST release-notes/seen}: Hinweise der aktuellen Version wurden gezeigt. */
    Object releaseNotesSeen(List<String> path) throws IOException {
        if (path.size() != 2 || !"seen".equals(path.get(1))) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        String current = AppVersion.get();
        if (!current.isEmpty()) {
            ctx.settings().setReleaseNotesSeen(current);
            ctx.settings().save();
        }
        return Map.of("ok", true);
    }
}
