package dev.skmods.editor;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayDeque;
import javax.swing.JTable;

/** Finds the table of the Layers section of the editor, whatever the way the game has put it in the section. */
final class LayerTable {
    private LayerTable() {
    }

    /** The table inside the Layers section, or null when it has none (yet). */
    static JTable find(Container layers) {
        if (layers == null) return null;
        ArrayDeque<Component> q = new ArrayDeque<>(java.util.List.of(layers.getComponents()));
        while (!q.isEmpty()) {
            Component c = q.poll();
            if (c instanceof JTable) return (JTable) c;
            if (c instanceof Container) q.addAll(java.util.List.of(((Container) c).getComponents()));
        }
        return null;
    }
}
