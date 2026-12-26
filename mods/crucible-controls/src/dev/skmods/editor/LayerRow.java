package dev.skmods.editor;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;

/**
 * The row above the Layers list ("Layers", +, -, Merge visible) with the Move up and Move down buttons in it. The arrows are drawn, not written: a letter
 * or an emoji for them needs a font that has it (a box shows where there is none).
 */
final class LayerRow {
    private LayerRow() {
    }

    // ---- the row ----

    /**
     * Puts the two buttons after the "-" of the row, and makes the row wrap: with room for it all, one row (as the editor has it); with less, the title
     * alone and the buttons under it, in as many lines as they need.
     *
     * @return false when the row is not as expected (a game with another one): nothing was changed
     */
    static boolean install(Container layers, JButton up, JButton down) {
        JPanel row = null;
        int minus = -1;
        for (Component c : layers.getComponents()) {
            if (!(c instanceof JPanel) || c instanceof JTable) continue;
            Component[] in = ((JPanel) c).getComponents();
            for (int i = 0; i < in.length; i++) if (in[i] instanceof JButton && "-".equals(((JButton) in[i]).getText())) minus = i;
            if (minus >= 0) {
                row = (JPanel) c;
                break;
            }
        }
        if (row == null) return false;
        final JPanel line = row;
        JButton like = (JButton) row.getComponent(minus);
        if (up instanceof ArrowButton) ((ArrowButton) up).like = like;
        if (down instanceof ArrowButton) ((ArrowButton) down).like = like;
        line.add(up, minus + 1);
        line.add(down, minus + 2);
        line.setLayout(new Wrap());
        line.addComponentListener(new ComponentAdapter() {
            private int lines = -1;

            @Override
            public void componentResized(ComponentEvent e) {
                // the number of lines depends on the width the panel is given: the height it asks for has to be worked out again
                if (!(line.getLayout() instanceof Wrap)) return;
                int now = ((Wrap) line.getLayout()).lines(line, line.getWidth());
                if (now == lines) return;
                lines = now;
                line.invalidate();
                line.revalidate();
            }
        });
        line.revalidate();
        return true;
    }

    /** One line when everything fits in the width; otherwise the first component (the title) alone and the rest wrapping under it. */
    private static final class Wrap implements LayoutManager {
        private static final int GAP = 5;
        private static final int VGAP = 3;

        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        private static List<Component> shown(Container row) {
            List<Component> out = new ArrayList<>();
            for (Component c : row.getComponents()) if (c.isVisible()) out.add(c);
            return out;
        }

        private static int single(List<Component> all) {
            int w = 0;
            for (Component c : all) w += c.getPreferredSize().width;
            return w + GAP * Math.max(0, all.size() - 1);
        }

        /** The components of each line, for this width (0 or less: no width yet, everything in one line). */
        private static List<List<Component>> lines(List<Component> all, int width) {
            List<List<Component>> out = new ArrayList<>();
            if (all.isEmpty()) return out;
            if (width <= 0 || single(all) <= width || all.size() < 3) {
                out.add(all);
                return out;
            }
            out.add(new ArrayList<>(List.of(all.get(0)))); // the title
            List<Component> line = new ArrayList<>();
            int x = 0;
            for (int i = 1; i < all.size(); i++) {
                int w = all.get(i).getPreferredSize().width;
                if (!line.isEmpty() && x + GAP + w > width) {
                    out.add(line);
                    line = new ArrayList<>();
                    x = 0;
                }
                x += (line.isEmpty() ? 0 : GAP) + w;
                line.add(all.get(i));
            }
            if (!line.isEmpty()) out.add(line);
            return out;
        }

        int lines(Container row, int width) {
            Insets in = row.getInsets();
            return lines(shown(row), width - in.left - in.right).size();
        }

        /** The width the row has, or the one of its parent while it has none yet (its first height is then not a single line's by mistake). */
        private static int available(Container row) {
            if (row.getWidth() > 0) return row.getWidth();
            return row.getParent() == null ? 0 : row.getParent().getWidth();
        }

        private static int height(List<Component> line) {
            int h = 0;
            for (Component c : line) h = Math.max(h, c.getPreferredSize().height);
            return h;
        }

        @Override
        public Dimension preferredLayoutSize(Container row) {
            Insets in = row.getInsets();
            List<Component> all = shown(row);
            List<List<Component>> lines = lines(all, available(row) - in.left - in.right);
            int h = 0;
            for (List<Component> line : lines) h += height(line);
            h += VGAP * Math.max(0, lines.size() - 1);
            return new Dimension(single(all) + in.left + in.right, h + in.top + in.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(Container row) {
            Insets in = row.getInsets();
            List<Component> all = shown(row);
            int w = 0;
            for (Component c : all) w = Math.max(w, c.getPreferredSize().width);
            List<List<Component>> lines = lines(all, row.getWidth() - in.left - in.right);
            int h = 0;
            for (List<Component> line : lines) h += height(line);
            h += VGAP * Math.max(0, lines.size() - 1);
            return new Dimension(w + in.left + in.right, h + in.top + in.bottom);
        }

        @Override
        public void layoutContainer(Container row) {
            Insets in = row.getInsets();
            int width = row.getWidth() - in.left - in.right;
            int y = in.top;
            for (List<Component> line : lines(shown(row), width)) {
                int h = height(line);
                int total = GAP * Math.max(0, line.size() - 1);
                for (Component c : line) total += Math.min(c.getPreferredSize().width, Math.max(1, width));
                int x = in.left + Math.max(0, (width - total) / 2); // each line is centred, as the editor's own row is
                for (Component c : line) {
                    Dimension d = c.getPreferredSize();
                    int w = Math.min(d.width, Math.max(1, width));
                    c.setBounds(x, y + (h - d.height) / 2, w, d.height);
                    x += w + GAP;
                }
                y += h + VGAP;
            }
        }
    }

    // ---- the buttons ----

    /** A button with an arrow (up or down) drawn on it: it is as small as a button of one character. */
    static JButton arrow(boolean up, String tip) {
        JButton b = new ArrowButton(new Arrow(up));
        b.setToolTipText(tip);
        b.setFocusable(false);
        b.setMargin(new Insets(2, 6, 2, 6));
        return b;
    }

    /** A button that is as big as the one next to it (the "-"), in any look: the buttons of the row are all alike. */
    private static final class ArrowButton extends JButton {
        JButton like;

        ArrowButton(Icon icon) {
            super(icon);
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            if (like == null) return d;
            Dimension o = like.getPreferredSize();
            return new Dimension(o.width, o.height);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }
    }

    private static final class Arrow implements Icon {
        private final boolean up;

        Arrow(boolean up) {
            this.up = up;
        }

        @Override
        public int getIconWidth() {
            return 11;
        }

        @Override
        public int getIconHeight() {
            return 11;
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(ink(c));
            g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D p = new Path2D.Float();
            // a chevron: two strokes meeting in the middle
            if (up) {
                p.moveTo(x + 1.5, y + 7.5);
                p.lineTo(x + 5.5, y + 3.0);
                p.lineTo(x + 9.5, y + 7.5);
            } else {
                p.moveTo(x + 1.5, y + 3.0);
                p.lineTo(x + 5.5, y + 7.5);
                p.lineTo(x + 9.5, y + 3.0);
            }
            g.draw(p);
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
}
