package dev.skmods.editor;

import java.awt.Color;
import java.awt.Component;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableModel;

/**
 * The layers that are hidden show dimmed in the Layers list: the text of their row is faded towards the background (white text goes light grey, black
 * text of a light theme goes grey), still easy to read. The check box column is left as it is, and so is everything about the rows themselves.
 */
final class HiddenDim {
    private HiddenDim() {
    }

    /** How much of the background is mixed into the text of a hidden layer: a row that is selected keeps more of its own colour. */
    private static final String MARK = "emu.dimmed";
    static final float FADE = 0.5f, FADE_SELECTED = 0.4f;
    /** On a light background the text is already faint when it fades: a little less of it is taken away. */
    static final float FADE_LIGHT = 0.4f, FADE_LIGHT_SELECTED = 0.33f;

    static void install(JTable table) {
        if (Boolean.TRUE.equals(table.getClientProperty("emu.hiddendim"))) return;
        table.putClientProperty("emu.hiddendim", Boolean.TRUE);
        wrap(table);
        // the columns can be made again (a new look, a new model): the new ones get it too
        table.addPropertyChangeListener("model", ev -> wrap(table));
        table.addPropertyChangeListener("columnModel", ev -> wrap(table));
        table.getColumnModel().addColumnModelListener(new javax.swing.event.TableColumnModelListener() {
            @Override
            public void columnAdded(javax.swing.event.TableColumnModelEvent e) {
                SwingUtilities.invokeLater(() -> wrap(table));
            }

            @Override
            public void columnRemoved(javax.swing.event.TableColumnModelEvent e) {
            }

            @Override
            public void columnMoved(javax.swing.event.TableColumnModelEvent e) {
            }

            @Override
            public void columnMarginChanged(javax.swing.event.ChangeEvent e) {
            }

            @Override
            public void columnSelectionChanged(javax.swing.event.ListSelectionEvent e) {
            }
        });
        // the whole row has to be painted again when a layer is shown or hidden, not only its check box
        table.getModel().addTableModelListener(e -> table.repaint());
        // a look that is changed updates the renderers of the table that are components; the ones that wrap them are told here
        table.addPropertyChangeListener("UI", ev -> {
            for (int i = 0; i < table.getColumnCount(); i++) {
                TableCellRenderer r = table.getColumnModel().getColumn(i).getCellRenderer();
                if (r instanceof Dim && ((Dim) r).base instanceof Component) SwingUtilities.updateComponentTreeUI((Component) ((Dim) r).base);
            }
            table.repaint();
        });
    }

    private static void wrap(JTable table) {
        TableModel m = table.getModel();
        int shown = -1;
        for (int i = 0; i < m.getColumnCount(); i++) {
            if (m.getColumnClass(i) == Boolean.class) {
                shown = i;
                break;
            }
        }
        if (shown < 0) return;
        for (int v = 0; v < table.getColumnCount(); v++) {
            TableColumn c = table.getColumnModel().getColumn(v);
            if (c.getModelIndex() == shown || c.getCellRenderer() instanceof Dim) continue;
            c.setCellRenderer(new Dim(c.getCellRenderer(), shown));
        }
    }

    /** The renderer the column had (or, with none, the table's own for the column's class), with the text of a hidden layer faded. */
    private static final class Dim implements TableCellRenderer {
        final TableCellRenderer base; // null: the table's default for the class
        final int shown;

        Dim(TableCellRenderer base, int shown) {
            this.base = base;
            this.shown = shown;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int col) {
            TableCellRenderer r = base != null ? base : table.getDefaultRenderer(table.getColumnClass(col));
            if (r instanceof javax.swing.table.DefaultTableCellRenderer) {
                // the table's own renderer keeps the colour it is given as its own, and several columns share one: it starts every row from the table's colour
                ((javax.swing.table.DefaultTableCellRenderer) r).setForeground(null);
            } else if (r instanceof javax.swing.JComponent && Boolean.TRUE.equals(((javax.swing.JComponent) r).getClientProperty(MARK))) {
                // a renderer keeps the colour it is given as its own (and several columns share one): the fade is taken back before the next row
                ((javax.swing.JComponent) r).setForeground(null);
                ((javax.swing.JComponent) r).putClientProperty(MARK, null);
            }
            Component c = r.getTableCellRendererComponent(table, value, selected, focus, row, col);
            try {
                int mr = table.convertRowIndexToModel(row);
                if (Boolean.FALSE.equals(table.getModel().getValueAt(mr, shown))) {
                    Color bg = selected ? table.getSelectionBackground() : table.getBackground();
                    Color back = c.getBackground() != null ? c.getBackground() : bg;
                    boolean light = luminance(back) > 0.6;
                    float t = selected ? (light ? FADE_LIGHT_SELECTED : FADE_SELECTED) : (light ? FADE_LIGHT : FADE);
                    c.setForeground(mix(c.getForeground(), back, t));
                    if (c instanceof javax.swing.JComponent) ((javax.swing.JComponent) c).putClientProperty(MARK, Boolean.TRUE);
                }
            } catch (RuntimeException e) {
                // a row that is gone: drawn as it is
            }
            return c;
        }
    }

    static double luminance(Color c) {
        return (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue()) / 255.0;
    }

    static Color mix(Color from, Color to, float t) {
        if (from == null || to == null) return from;
        return new Color(Math.round(from.getRed() + (to.getRed() - from.getRed()) * t),
            Math.round(from.getGreen() + (to.getGreen() - from.getGreen()) * t),
            Math.round(from.getBlue() + (to.getBlue() - from.getBlue()) * t));
    }
}
