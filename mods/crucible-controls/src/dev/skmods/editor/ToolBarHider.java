package dev.skmods.editor;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import javax.swing.JComponent;
import javax.swing.JToolBar;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Hides and shows the vertical tool bar (the one on the left of the editor), as the little arrows on the divider of the panel on the right do for that panel.
 * <p>
 * An arrow in the strip above the tools (the dotted one that is used to drag the bar out of the editor) hides the tools: what is left is a narrow bar with
 * no dots, because it cannot be dragged, and an arrow to show the tools again. While the bar is out of the editor (a window of its own) there is no arrow,
 * and it comes back when the bar is put back. Changing the editor's setting of the vertical tool bar shows the tools again. The bar stays where it is in
 * the editor (only its contents are left out), so dragging it out and back, and the editor's own settings, work as they did. The arrow is placed by
 * {@link ToolGridLayout}.
 */
final class ToolBarHider {
    /** Marks the arrow among the components of the tool bar (it is not a tool). */
    static final String ARROW = "dev.skmods.toolBarArrow";
    /** Set on the tool bar while its tools are hidden. */
    static final String HIDDEN = "dev.skmods.toolBarHidden";

    private final JToolBar bar;
    private final Container home; // what the bar is in when it is in the editor (not a window of its own)
    private final Arrow arrow = new Arrow();
    private boolean listening;

    ToolBarHider(JToolBar bar, Container home) {
        this.bar = bar;
        this.home = home;
        arrow.putClientProperty(ARROW, Boolean.TRUE);
        arrow.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && arrow.contains(e.getPoint())) set(!hidden());
            }
        });
    }

    static boolean hidden(Component bar) {
        return bar instanceof JComponent j && j.getClientProperty(HIDDEN) != null;
    }

    private boolean hidden() {
        return hidden(bar);
    }

    /** The bar is vertical: it gets the arrow (again, when the editor has rebuilt its buttons); not vertical: no arrow, and nothing hidden. */
    void update() {
        if (bar.getOrientation() != javax.swing.SwingConstants.VERTICAL) {
            set(false);
            if (arrow.getParent() == bar) bar.remove(arrow);
            return;
        }
        if (arrow.getParent() != bar) bar.add(arrow);
        if (!listening) {
            listening = true;
            bar.addHierarchyListener(e -> {
                if ((e.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0) SwingUtilities.invokeLater(this::sync);
            });
        }
        sync();
    }

    /** The arrow is there while the bar is in the editor. */
    private void sync() {
        boolean inEditor = bar.getParent() == home;
        if (!inEditor && hidden()) set(false);
        arrow.setVisible(inEditor);
        bar.revalidate();
        bar.repaint();
    }

    /** Hides or shows the tools. */
    void set(boolean hide) {
        if (hide == hidden()) return;
        bar.putClientProperty(HIDDEN, hide ? Boolean.TRUE : null);
        bar.setFloatable(!hide); // a bar with no tools has no strip to drag it by either
        arrow.setPointsRight(hide);
        bar.revalidate();
        bar.repaint();
        if (home != null) {
            home.revalidate();
            home.repaint();
        }
    }

    /** The arrow: a small blue triangle, like the ones on the divider of the panel on the right. */
    static final class Arrow extends JComponent {
        static final int W = 11, H = 14;
        private boolean right;

        private boolean hover, pressed;

        Arrow() {
            setOpaque(false);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    pressed = true;
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    pressed = false;
                    repaint();
                }
            });
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText("Hide the tool bar");
        }

        void setPointsRight(boolean right) {
            this.right = right;
            setToolTipText(right ? "Show the tool bar" : "Hide the tool bar");
            repaint();
        }

        /** FlatLaf is the look in use (its classes are loaded from Knight Launcher's files, so only the name tells). */
        private static boolean flat() {
            return UIManager.getLookAndFeel().getClass().getName().startsWith("com.formdev.flatlaf");
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(W, H);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth(), h = getHeight();
                if (flat()) {
                    // FlatLaf: a thin < or >, in the colours it gives the arrows of its own dividers (light or dark, and when the pointer is over it or presses it)
                    Color c = UIManager.getColor(pressed ? "SplitPaneDivider.oneTouchPressedArrowColor" : hover ? "SplitPaneDivider.oneTouchHoverArrowColor" : "SplitPaneDivider.oneTouchArrowColor");
                    if (c == null) c = UIManager.getColor("SplitPaneDivider.oneTouchArrowColor");
                    if (c == null) c = UIManager.getColor("Label.foreground");
                    g2.setColor(c != null ? c : Color.GRAY);
                    g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
                    g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                    float x0 = (w - 4f) / 2f, y0 = (h - 9f) / 2f;
                    Path2D.Float chevron = new Path2D.Float();
                    if (right) {
                        chevron.moveTo(x0, y0);
                        chevron.lineTo(x0 + 4f, y0 + 4.5f);
                        chevron.lineTo(x0, y0 + 9f);
                    } else {
                        chevron.moveTo(x0 + 4f, y0);
                        chevron.lineTo(x0, y0 + 4.5f);
                        chevron.lineTo(x0 + 4f, y0 + 9f);
                    }
                    g2.draw(chevron);
                    return;
                }
                int x0 = (w - 6) / 2, y0 = (h - 12) / 2;
                int[] xs = right ? new int[] {x0, x0, x0 + 6} : new int[] {x0 + 6, x0 + 6, x0};
                int[] ys = {y0, y0 + 12, y0 + 6};
                g2.setColor(new Color(122, 167, 222));
                g2.fillPolygon(xs, ys, 3);
                g2.setColor(new Color(60, 100, 160));
                g2.drawPolygon(xs, ys, 3);
            } finally {
                g2.dispose();
            }
        }
    }
}
