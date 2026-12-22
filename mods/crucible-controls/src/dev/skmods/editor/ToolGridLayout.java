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
        for (Component c : bar.getComponents()) if (c.isVisible()) out.add(c);
        return out;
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
            List<Component> cs = shown(bar);
            if (cs.isEmpty()) return new Dimension(in.left + in.right, in.top + in.bottom);
            int cw = 0, ch = 0;
            for (Component c : cs) {
                Dimension d = c.getPreferredSize();
                cw = Math.max(cw, d.width);
                ch = Math.max(ch, d.height);
            }
            int rows = rows(bar.getHeight(), in.top + in.bottom, ch, cs.size());
            int cols = (cs.size() + rows - 1) / rows;
            return new Dimension(in.left + in.right + cols * cw, in.top + in.bottom + rows * ch);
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
            List<Component> cs = shown(bar);
            if (cs.isEmpty()) return;
            int cw = 0, ch = 0;
            for (Component c : cs) {
                Dimension d = c.getPreferredSize();
                cw = Math.max(cw, d.width);
                ch = Math.max(ch, d.height);
            }
            int rows = rows(bar.getHeight(), in.top + in.bottom, ch, cs.size());
            for (int i = 0; i < cs.size(); i++) {
                Component c = cs.get(i);
                Dimension d = c.getPreferredSize();
                c.setBounds(in.left + (i / rows) * cw, in.top + (i % rows) * ch, d.width, d.height);
            }
        }
    }
}
