package dev.skmods.editor;

import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionListener;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JRootPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Moving a layer by dragging it in the Layers list: hold the left button on a layer, move to the place, let go. While the button is down a line
 * shows where the layer would be put and nothing in the scene changes; the move is made once, when the button is released, as one step of the Undo
 * list. The base layer (the first row) cannot be taken, and nothing can be put before it.
 *
 * <p>The table's own handling of a drag (the selection follows the pointer) is held back while a layer is being dragged, so the selected layer stays
 * the one that is dragged until it is put down.
 */
final class LayerDrag extends MouseAdapter implements MouseMotionListener {
    /** What the drag needs of the editor. */
    interface Host {
        /** The number of layers of the scene shown, the base layer included (0 without a scene). */
        int layerCount();

        /** Puts the layer {@code from} in the place {@code to}, as one step of Undo. */
        void move(int from, int to);
    }

    private static final int SLACK = 5; // a click that moves a little is not a drag

    private final JTable table;
    private final Host host;
    /** The table's own listeners of the pointer's moves, called when no layer is being dragged. */
    private final List<MouseMotionListener> held = new ArrayList<>();

    private int source = -1;
    private int target = -1;
    private boolean dragging;
    private Point start;
    private Cursor cursorBefore;
    private JRootPane root;
    private Component glassBefore;
    private boolean glassWasVisible;
    private Line line;

    private LayerDrag(JTable table, Host host) {
        this.table = table;
        this.host = host;
    }

    static void install(JTable table, Host host) {
        if (Boolean.TRUE.equals(table.getClientProperty("emu.layerdrag"))) return; // once for a table
        table.putClientProperty("emu.layerdrag", Boolean.TRUE);
        LayerDrag d = new LayerDrag(table, host);
        d.hold();
        table.addMouseListener(d);
        // a look that is changed makes the table's handling again: it is taken over again
        table.addPropertyChangeListener("UI", ev -> SwingUtilities.invokeLater(() -> {
            d.held.clear();
            d.hold();
        }));
    }

    /** Takes over the table's listeners of the pointer's moves (it needs the first word on a drag) and listens in their place. */
    private void hold() {
        boolean mine = false;
        for (MouseMotionListener l : table.getMouseMotionListeners()) {
            if (l == this) {
                mine = true;
                continue;
            }
            table.removeMouseMotionListener(l);
            held.add(l);
        }
        if (!mine) table.addMouseMotionListener(this);
    }

    // ---- the pointer ----

    @Override
    public void mousePressed(MouseEvent e) {
        end(); // one that was left unfinished
        if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger()) return;
        int row = table.rowAtPoint(e.getPoint());
        int col = table.columnAtPoint(e.getPoint());
        if (row < 1 || col < 0 || row >= host.layerCount()) return; // the base layer cannot be taken
        if (table.getModel().getColumnClass(table.convertColumnIndexToModel(col)) == Boolean.class) return; // the check box shows or hides the layer
        source = row;
        target = row;
        start = e.getPoint();
    }

    @Override
    public void mouseDragged(MouseEvent e) {
        if (source < 0) {
            for (MouseMotionListener l : new ArrayList<>(held)) l.mouseDragged(e);
            return;
        }
        if (!dragging) {
            if (start.distance(e.getPoint()) < SLACK) return;
            begin();
        }
        int n = host.layerCount();
        int row = table.rowAtPoint(new Point(0, e.getY()));
        if (row < 0) row = e.getY() < 0 ? 0 : table.getRowCount() - 1;
        int now = Math.max(1, Math.min(n - 1, row)); // never before the base layer
        table.scrollRectToVisible(table.getCellRect(now, 0, true));
        if (now != target) {
            target = now;
        }
        show();
    }

    @Override
    public void mouseMoved(MouseEvent e) {
        for (MouseMotionListener l : new ArrayList<>(held)) l.mouseMoved(e);
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        if (source < 0) return;
        boolean moved = dragging;
        int from = source;
        int to = target;
        end();
        if (moved && SwingUtilities.isLeftMouseButton(e) && to != from && to >= 1 && to < host.layerCount()) host.move(from, to);
    }

    // ---- the line that shows the place ----

    private void begin() {
        dragging = true;
        cursorBefore = table.getCursor();
        table.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        root = SwingUtilities.getRootPane(table);
        if (root != null) {
            glassBefore = root.getGlassPane();
            glassWasVisible = glassBefore.isVisible();
            line = new Line();
            root.setGlassPane(line);
            line.setVisible(true);
        }
    }

    private void show() {
        if (line == null) return;
        Rectangle cell = table.getCellRect(target, 0, true);
        int y = target > source ? cell.y + cell.height : cell.y; // below the row when the layer goes down, above it when it goes up
        Rectangle view = table.getVisibleRect();
        Point a = SwingUtilities.convertPoint(table, view.x, y, line);
        line.set(a.x, a.y, view.width);
    }

    /** Ends a drag (or a press that was not one): nothing is left on the screen or in the table's state. */
    private void end() {
        if (dragging) {
            table.setCursor(cursorBefore);
            if (root != null && glassBefore != null) {
                root.setGlassPane(glassBefore);
                glassBefore.setVisible(glassWasVisible);
            }
        }
        dragging = false;
        source = -1;
        target = -1;
        line = null;
        root = null;
        glassBefore = null;
    }

    /** The glass over the window with the line on it; the pointer goes through it. */
    private final class Line extends JComponent {
        private int x;
        private int y = -1;
        private int width;

        void set(int x, int y, int width) {
            this.x = x;
            this.y = y;
            this.width = width;
            repaint();
        }

        @Override
        public boolean contains(int px, int py) {
            return false;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (y < 0) return;
            Color c = UIManager.getColor("Table.dropLineColor");
            if (c == null) c = table.getSelectionBackground().darker();
            g.setColor(c);
            g.fillRect(x, y - 1, width, 3);
        }
    }
}
