package dev.skmods.editor;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;

/**
 * The eye over the column of the Layers list that shows or hides a layer, and what a click on it does: all the layers shown or all hidden (the base layer
 * stays as it is). The eye is drawn, not written: a letter or an emoji for it needs a font that has it (a box shows where there is none).
 */
final class LayerEye {
    private LayerEye() {
    }


    /** The eye in the head of the column that shows or hides a layer (the editor's own sign for it is a letter that some fonts do not have). */
    static void eye(JTable table) {
        eye(table, null);
    }

    /**
     * The eye, and a click on it (the button pressed and let go in the same place, not dragged) is {@code onClick}: all the layers shown or all hidden.
     */
    static void eye(JTable table, Runnable onClick) {
        JTableHeader header = table.getTableHeader();
        if (header == null || Boolean.TRUE.equals(header.getClientProperty("emu.eye"))) return;
        header.putClientProperty("emu.eye", Boolean.TRUE);
        if (onClick != null) header.addMouseListener(new java.awt.event.MouseAdapter() {
            private java.awt.Point down;

            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                down = null;
                if (!SwingUtilities.isLeftMouseButton(e) || header.getResizingColumn() != null) return; // the edge of a column is for its width
                if (onEye(table, header, e.getPoint())) down = e.getPoint();
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                java.awt.Point from = down;
                down = null;
                if (from == null || from.distance(e.getPoint()) > 3 || !onEye(table, header, e.getPoint())) return; // a column dragged is not a click
                onClick.run();
            }
        });
        // what a click on the eye does, said when the pointer rests on it
        javax.swing.ToolTipManager.sharedInstance().registerComponent(header);
        header.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override
            public void mouseMoved(java.awt.event.MouseEvent e) {
                String tip = onClick != null && onEye(table, header, e.getPoint()) ? "Show all layers, or hide them all if all are shown (the base layer stays as it is)" : null;
                if (!java.util.Objects.equals(tip, header.getToolTipText())) header.setToolTipText(tip);
            }
        });
        EyeRenderer r = new EyeRenderer(header.getDefaultRenderer());
        header.setDefaultRenderer(r);
        room(table);
        // a look that is changed (a theme) updates the renderer the header holds, which is not in the window any more
        header.addPropertyChangeListener("UI", ev -> {
            if (r.base instanceof Component) SwingUtilities.updateComponentTreeUI((Component) r.base);
            r.cell.updateUI();
        });
        HeaderHover.install(header);
        header.repaint();
    }

    /** Whether the point (of the header) is over the column of the eye. */
    private static boolean onEye(JTable table, JTableHeader header, java.awt.Point p) {
        int col = header.columnAtPoint(p);
        return col >= 0 && table.getModel().getColumnClass(table.convertColumnIndexToModel(col)) == Boolean.class;
    }

    /** The room the eye needs in its column: the symbol and a little round it (the editor's column is as wide as a letter). */
    private static final int EYE_ROOM = 16 + 10;

    /** The column of check boxes is made wide enough for the eye (it was cut at the edges). */
    private static void room(JTable table) {
        for (int i = 0; i < table.getColumnCount(); i++) {
            if (table.getModel().getColumnClass(table.convertColumnIndexToModel(i)) != Boolean.class) continue;
            javax.swing.table.TableColumn col = table.getColumnModel().getColumn(i);
            if (col.getMaxWidth() < EYE_ROOM) col.setMaxWidth(EYE_ROOM); // the game fixes the column at the width of a letter; a minimum cannot pass the maximum
            if (col.getMinWidth() < EYE_ROOM) col.setMinWidth(EYE_ROOM);
            if (col.getPreferredWidth() < EYE_ROOM) col.setPreferredWidth(EYE_ROOM);
            if (col.getWidth() < EYE_ROOM) col.setWidth(EYE_ROOM);
        }
    }

    private static final class EyeRenderer implements TableCellRenderer {
        final TableCellRenderer base;
        private final Icon eye = new Eye();
        private final EyeCell cell = new EyeCell(eye);
        private boolean roomed;

        EyeRenderer(TableCellRenderer base) {
            this.base = base;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            // the editor's own head, made with its own sign: it gives the height the head has (a sign of another font can make it taller)
            Component c = base.getTableCellRendererComponent(table, value, selected, focus, row, column);
            if (!roomed) {
                roomed = true;
                SwingUtilities.invokeLater(() -> room(table)); // the columns were not all made when the renderer was put in
            }
            if (!(c instanceof JLabel) || column < 0 || column >= table.getColumnCount()) return c;
            int model = table.convertColumnIndexToModel(column);
            if (table.getModel().getColumnClass(model) != Boolean.class) { // the column of the check boxes: shown or hidden
                return c;
            }
            JLabel l = (JLabel) c;
            cell.like(l);
            return cell;
        }
    }

    /** The head of the column that shows or hides a layer: the eye, in the look and the height of the editor's own head. */
    private static final class EyeCell extends JLabel {
        private int height;

        EyeCell(Icon eye) {
            super(eye);
            setHorizontalAlignment(SwingConstants.CENTER);
        }

        void like(JLabel base) {
            Dimension d = base.getPreferredSize();
            height = d.height;
            setFont(base.getFont());
            setForeground(base.getForeground());
            setBackground(base.getBackground());
            setOpaque(base.isOpaque());
            setBorder(base.getBorder());
            setEnabled(base.isEnabled());
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            return new Dimension(d.width, Math.max(d.height, height));
        }
    }

    private static final class Eye implements Icon {
        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 10;
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(ink(c));
            g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            // the outline of the eye: two curves from corner to corner
            Path2D lid = new Path2D.Float();
            lid.moveTo(x + 0.8, y + 5.0);
            lid.curveTo(x + 4.0, y + 0.2, x + 12.0, y + 0.2, x + 15.2, y + 5.0);
            lid.curveTo(x + 12.0, y + 9.8, x + 4.0, y + 9.8, x + 0.8, y + 5.0);
            g.draw(lid);
            g.fill(new Ellipse2D.Float(x + 5.2f, y + 1.9f, 5.6f, 5.6f)); // the iris
            g.dispose();
        }
    }

    /** The colour a drawn symbol has on a component: its text colour, faded when it is not enabled. */
    private static Color ink(Component c) {
        Color fg = c == null ? null : c.getForeground();
        if (fg == null) fg = UIManager.getColor("Label.foreground");
        if (fg == null) fg = Color.DARK_GRAY;
        if (c != null && !c.isEnabled()) {
            Color off = UIManager.getColor("Button.disabledText");
            return off != null && c instanceof AbstractButton ? off : new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 110);
        }
        return fg;
    }

    /**
     * The layers that are shown after a click on the eye: all of them but the base one hidden when all are shown, otherwise all shown.
     *
     * @param shown the layers shown now (the base layer is 0)
     * @param count the number of layers, the base layer included
     */
    static List<Integer> toggleAll(java.util.Collection<Integer> shown, int count) {
        java.util.Set<Integer> now = new java.util.TreeSet<>(shown);
        boolean all = true;
        for (int k = 1; k < count; k++) if (!now.contains(k)) all = false;
        for (int k = 1; k < count; k++) {
            if (all) now.remove(k);
            else now.add(k);
        }
        return new ArrayList<>(now);
    }
}
