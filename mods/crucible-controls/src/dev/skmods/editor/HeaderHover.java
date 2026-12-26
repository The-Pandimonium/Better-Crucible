package dev.skmods.editor;

import java.awt.Color;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;

/**
 * The head of the Layers list lights up under the mouse pointer, as it does in the FlatLaf looks, so it can be seen that it can be clicked (the eye
 * shows or hides all the layers, the other heads can be dragged to change the order). The FlatLaf looks do it themselves; this is for the Legacy ones.
 */
final class HeaderHover {
    private HeaderHover() {
    }

    static void install(JTableHeader header) {
        State s = new State();
        header.setDefaultRenderer(new Hover(header.getDefaultRenderer(), s));
        MouseAdapter m = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                set(header, s, header.columnAtPoint(e.getPoint()));
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                set(header, s, -1); // a column that is being moved or resized: no light
            }

            @Override
            public void mouseExited(MouseEvent e) {
                set(header, s, -1);
            }
        };
        header.addMouseMotionListener(m);
        header.addMouseListener(m);
    }

    private static final class State {
        int column = -1;
    }

    private static void set(JTableHeader header, State s, int column) {
        if (s.column == column) return;
        s.column = column;
        header.repaint();
    }

    private static boolean flat() {
        return UIManager.getLookAndFeel().getClass().getName().startsWith("com.formdev");
    }

    private static final class Hover implements TableCellRenderer {
        private final TableCellRenderer base;
        private final State state;

        Hover(TableCellRenderer base, State state) {
            this.base = base;
            this.state = state;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            Component c = base.getTableCellRendererComponent(table, value, selected, focus, row, column);
            if (column == state.column && !flat() && c.getBackground() != null) {
                Color b = c.getBackground();
                c.setBackground(mix(b, lum(b) > 0.5 ? Color.BLACK : Color.WHITE, lum(b) > 0.5 ? 0.09f : 0.12f));
                if (c instanceof JComponent) ((JComponent) c).setOpaque(true);
            }
            return c;
        }
    }

    private static double lum(Color c) {
        return (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue()) / 255.0;
    }

    private static Color mix(Color from, Color to, float t) {
        return new Color(Math.round(from.getRed() + (to.getRed() - from.getRed()) * t),
            Math.round(from.getGreen() + (to.getGreen() - from.getGreen()) * t),
            Math.round(from.getBlue() + (to.getBlue() - from.getBlue()) * t));
    }
}
