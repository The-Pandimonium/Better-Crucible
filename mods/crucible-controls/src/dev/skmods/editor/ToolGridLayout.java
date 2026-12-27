package dev.skmods.editor;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JComponent;

/**
 * The layout of the tool bar when it is on the left of the editor (the vertical tool bar). The editor puts every tool in one column, so the tools that do
 * not fit in the height of the window cannot be reached. This fills a column from the top, and starts another column beside it only when the tools do not
 * fit: with room for all of them it is the same single column as before, and the bar is as wide as the columns it needs, no wider. It follows the
 * height of the window, so making the window taller or shorter changes the number of columns.
 */
final class ToolGridLayout implements LayoutManager {
    private static final String LISTENER = "dev.skmods.toolGridLayout";

    /** Gives the tool bar this layout (the vertical tool bar only; the horizontal one keeps the editor's grid). */
    static void install(JComponent bar) {
        bar.setLayout(new ToolGridLayout());
        if (bar.getClientProperty(LISTENER) != null) return;
        bar.putClientProperty(LISTENER, Boolean.TRUE);
        bar.addComponentListener(new ComponentAdapter() {
            private int height = -1;

            @Override
            public void componentResized(ComponentEvent e) {
                Component c = e.getComponent();
                if (c.getHeight() == height) return;
                height = c.getHeight();
                // the number of columns depends on the height the window gives the bar: the width it asks for has to be worked out again
                if (c instanceof JComponent j && j.getLayout() instanceof ToolGridLayout) {
                    j.invalidate();
                    j.revalidate();
                }
            }
        });
    }

    @Override
    public void addLayoutComponent(String name, Component comp) {
    }

    @Override
    public void removeLayoutComponent(Component comp) {
    }

    private static List<Component> shown(Container bar) {
        List<Component> out = new ArrayList<>();
        for (Component c : bar.getComponents()) if (c.isVisible() && !isArrow(c)) out.add(c);
        return out;
    }

    /** The width of the bar while its tools are hidden: the width of the divider of the panel on the right, in the look in use (5 in FlatLaf, 10 in Swing's own). */
    private static int hiddenWidth() {
        int w = javax.swing.UIManager.getInt("SplitPane.dividerSize");
        return w > 0 ? w : 10;
    }

    private static boolean isArrow(Component c) {
        return c instanceof JComponent j && j.getClientProperty(ToolBarHider.ARROW) != null;
    }

    /** The arrow for hiding the bar (see {@link ToolBarHider}), when it is there and shown. */
    private static Component arrow(Container bar) {
        for (Component c : bar.getComponents()) if (isArrow(c) && c.isVisible()) return c;
        return null;
    }

    /** The room at the top: the strip the bar is dragged by, which is at least as high as the arrow in it. */
    private static int top(Container bar, Insets in) {
        Component a = arrow(bar);
        return a == null || ToolBarHider.hidden(bar) ? in.top : Math.max(in.top, a.getPreferredSize().height + 2);
    }

    /** How many tools one column holds: as many as the height of the bar allows, all of them while the bar has no height yet. */
    static int rows(int height, int insets, int cell, int count) {
        int room = height - insets;
        if (room <= 0 || cell <= 0) return Math.max(1, count);
        return Math.max(1, Math.min(count, room / cell));
    }

    @Override
    public Dimension preferredLayoutSize(Container bar) {
        synchronized (bar.getTreeLock()) {
            Insets in = bar.getInsets();
            Component arrow = arrow(bar);
            if (arrow != null && ToolBarHider.hidden(bar)) {
                Dimension a = arrow.getPreferredSize();
                return new Dimension(hiddenWidth(), in.top + in.bottom + a.height + 4);
            }
            List<Component> cs = shown(bar);
            int top = top(bar, in);
            if (cs.isEmpty()) return new Dimension(in.left + in.right, top + in.bottom);
            int cw = 0, ch = 0;
            for (Component c : cs) {
                Dimension d = c.getPreferredSize();
                cw = Math.max(cw, d.width);
                ch = Math.max(ch, d.height);
            }
            int rows = rows(bar.getHeight(), top + in.bottom, ch, cs.size());
            int cols = (cs.size() + rows - 1) / rows;
            return new Dimension(in.left + in.right + cols * cw, top + in.bottom + rows * ch);
        }
    }

    @Override
    public Dimension minimumLayoutSize(Container bar) {
        return preferredLayoutSize(bar);
    }

    @Override
    public void layoutContainer(Container bar) {
        synchronized (bar.getTreeLock()) {
            Insets in = bar.getInsets();
            Component arrow = arrow(bar);
            if (arrow != null && ToolBarHider.hidden(bar)) {
                // only the arrow is left, at the top of a narrow bar
                for (Component c : bar.getComponents()) if (c != arrow) c.setBounds(0, 0, 0, 0);
                Dimension a = arrow.getPreferredSize();
                int w = Math.min(a.width, hiddenWidth()); // the bar is as thin as the divider of the panel on the right, whatever the borders of the look
                arrow.setBounds(Math.max(0, (bar.getWidth() - w) / 2), in.top + 2, w, a.height);
                return;
            }
            int top = top(bar, in);
            if (arrow != null) {
                // in the strip above the tools (the one with the dots), at its right end
                Dimension a = arrow.getPreferredSize();
                arrow.setBounds(Math.max(0, bar.getWidth() - in.right - a.width - 1), Math.max(0, (top - a.height) / 2), a.width, a.height);
            }
            List<Component> cs = shown(bar);
            if (cs.isEmpty()) return;
            int cw = 0, ch = 0;
            for (Component c : cs) {
                Dimension d = c.getPreferredSize();
                cw = Math.max(cw, d.width);
                ch = Math.max(ch, d.height);
            }
            int rows = rows(bar.getHeight(), top + in.bottom, ch, cs.size());
            for (int i = 0; i < cs.size(); i++) {
                Component c = cs.get(i);
                Dimension d = c.getPreferredSize();
                c.setBounds(in.left + (i / rows) * cw, top + (i % rows) * ch, d.width, d.height);
            }
        }
    }
}
