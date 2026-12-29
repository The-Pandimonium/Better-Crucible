package dev.skmods.editor;

import com.threerings.editor.swing.EditorPanel;
import javax.swing.SwingUtilities;

/**
 * The settings panel of the Select tool, filled quicker. It shows what is selected; each time something else is selected the game empties it and
 * builds it again. Taking a component out of a window that has the 3D view in it makes Java look at all the others beside it to see which ones the
 * view covers, so emptying a panel with a thousand components (a handling marker with many actions) takes seconds in the worst case, and a long
 * time in the ordinary one. A panel that is not showing has none of that to do, so the panel is hidden while it is emptied and filled, and shown
 * again (the game's own method of filling it is called as before; see the mod's patches).
 */
public final class QuickPanel {
    private QuickPanel() {
    }

    /** What the game's Select tool calls in place of {@code EditorPanel.setObject}. */
    public static void setObject(EditorPanel panel, Object value) {
        boolean hide = false;
        try {
            hide = SwingUtilities.isEventDispatchThread() && panel.isShowing();
            if (hide) panel.setVisible(false);
        } catch (RuntimeException e) {
            hide = false;
        }
        try {
            panel.setObject(value);
        } finally {
            if (hide) panel.setVisible(true);
        }
    }
}
