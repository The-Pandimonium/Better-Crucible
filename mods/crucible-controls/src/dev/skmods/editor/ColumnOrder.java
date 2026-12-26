package dev.skmods.editor;

import java.util.ArrayList;
import java.util.List;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.TableColumnModelEvent;
import javax.swing.event.TableColumnModelListener;
import javax.swing.event.TableModelEvent;
import javax.swing.table.TableColumnModel;

/**
 * Keeps the order of a table's columns: a column the user drags to another place stays there the next time the editor is started. The order is the model
 * index of each column, left to right ("2,0,1"), kept in the mod's settings under the name given. A saved order that does not fit the table (another
 * number of columns, a damaged setting) is ignored.
 */
final class ColumnOrder {
    private final JTable table;
    private final String key;
    private boolean restoring;
    private TableColumnModel watched;

    private ColumnOrder(JTable table, String key) {
        this.table = table;
        this.key = key;
    }

    /** Puts the saved order on the table now and keeps the order from then on (also when the table's columns are made again). */
    static void keep(JTable table, String key) {
        if (Boolean.TRUE.equals(table.getClientProperty("emu.columnorder." + key))) return; // once for a table
        table.putClientProperty("emu.columnorder." + key, Boolean.TRUE);
        ColumnOrder c = new ColumnOrder(table, key);
        c.restore();
        c.watch();
        // a table whose columns are made again (its model's structure changes) or whose column model is replaced goes back to the first order: put the saved one back
        table.getModel().addTableModelListener(e -> {
            if (e.getFirstRow() == TableModelEvent.HEADER_ROW) SwingUtilities.invokeLater(() -> {
                c.restore();
                c.watch();
            });
        });
        table.addPropertyChangeListener("columnModel", e -> {
            c.restore();
            c.watch();
        });
    }

    private void watch() {
        TableColumnModel m = table.getColumnModel();
        if (m == watched) return;
        watched = m;
        m.addColumnModelListener(new TableColumnModelListener() {
            @Override
            public void columnMoved(TableColumnModelEvent e) {
                if (!restoring && e.getFromIndex() != e.getToIndex()) save();
            }

            @Override
            public void columnAdded(TableColumnModelEvent e) {
            }

            @Override
            public void columnRemoved(TableColumnModelEvent e) {
            }

            @Override
            public void columnMarginChanged(ChangeEvent e) {
            }

            @Override
            public void columnSelectionChanged(ListSelectionEvent e) {
            }
        });
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < table.getColumnCount(); i++) {
            if (i > 0) sb.append(',');
            sb.append(table.getColumnModel().getColumn(i).getModelIndex());
        }
        try {
            ModConfig.settings().put(key, sb.toString());
        } catch (RuntimeException e) {
            System.err.println("[editor] could not save the order of the columns: " + e);
        }
    }

    private void restore() {
        String saved;
        try {
            saved = ModConfig.settings().get(key, null);
        } catch (RuntimeException e) {
            return;
        }
        List<Integer> order = parse(saved, table.getColumnCount());
        if (order == null) return;
        restoring = true;
        try {
            for (int to = 0; to < order.size(); to++) {
                for (int from = to; from < table.getColumnCount(); from++) {
                    if (table.getColumnModel().getColumn(from).getModelIndex() == order.get(to)) {
                        if (from != to) table.getColumnModel().moveColumn(from, to);
                        break;
                    }
                }
            }
        } finally {
            restoring = false;
        }
    }

    /** The saved order, when it is a list of every column once; else null. */
    static List<Integer> parse(String saved, int columns) {
        if (saved == null || columns < 2) return null;
        List<Integer> order = new ArrayList<>();
        try {
            for (String part : saved.split(",")) order.add(Integer.parseInt(part.trim()));
        } catch (NumberFormatException e) {
            return null;
        }
        if (order.size() != columns) return null;
        for (int i = 0; i < columns; i++) if (!order.contains(i)) return null;
        return order;
    }
}
