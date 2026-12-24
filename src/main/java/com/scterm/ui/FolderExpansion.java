package com.scterm.ui;

import java.util.HashSet;
import java.util.Set;

/**
 * Per-window connection folder expansion state. Folders are collapsed until
 * the user explicitly expands them; searching temporarily reveals matches.
 */
final class FolderExpansion {

    private final Set<String> expanded = new HashSet<>();

    boolean isExpanded(String path, boolean searching) {
        return searching || expanded.contains(path);
    }

    void toggle(String path) {
        if (!expanded.remove(path)) {
            expanded.add(path);
        }
    }

    /** Reveal the folder itself and every ancestor after create/edit actions. */
    void reveal(String path) {
        if (path == null || path.isBlank() || "默认".equals(path)) {
            return;
        }
        String current = path;
        while (current != null && !current.isEmpty()) {
            expanded.add(current);
            int slash = current.lastIndexOf('/');
            current = slash >= 0 ? current.substring(0, slash) : "";
        }
    }
}
