package dev.skmods.editor;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Toolkit;
import java.awt.event.MouseEvent;
import javax.swing.JButton;
import javax.swing.JSpinner;
import javax.swing.SwingUtilities;

/**
 * One undo step for a whole drag (or hold) on the arrows of a number box.
 * <p>
 * The editor joins the undo steps that share an "edit id" into one, and the panels of the settings take a new id for every value they get. A drag over
 * the arrows of a number gives a value for every pixel, so each was its own step. While the button is held on such an arrow, the id stays the one taken
 * when it was pressed, so everything the drag does is a single step.
 */
final class SpinnerDrag {
    private static boolean installed;
    private static volatile boolean held;
    private static Runnable newStep = () -> { };

    private SpinnerDrag() {
    }

    /** True while the left button is down on the arrows of a number box: the edit id is not to be changed. */
    static boolean held() {
        return held;
    }

    /** {@code step} takes a new edit id (the editor's own, whatever is held). */
    static synchronized void install(Runnable step) {
        newStep = step;
        if (installed) return;
        installed = true;
        Toolkit.getDefaultToolkit().addAWTEventListener(SpinnerDrag::event, AWTEvent.MOUSE_EVENT_MASK);
    }

    private static void event(AWTEvent a) {
        try {
            if (!(a instanceof MouseEvent)) return;
            MouseEvent e = (MouseEvent) a;
            if (e.getID() == MouseEvent.MOUSE_RELEASED) {
                // after what is already waiting in the queue (a last step of the arrow's repeat is still to come), so that it too is in the step
                if (e.getButton() == MouseEvent.BUTTON1) SwingUtilities.invokeLater(() -> held = false);
            } else if (e.getID() == MouseEvent.MOUSE_PRESSED) {
                held = false; // a press anywhere else ends what was held
                if (e.getButton() == MouseEvent.BUTTON1 && e.getSource() instanceof JButton
                    && SwingUtilities.getAncestorOfClass(JSpinner.class, (Component) e.getSource()) != null) {
                    newStep.run(); // the step of this drag
                    held = true;
                }
            }
        } catch (RuntimeException ex) {
            held = false;
        }
    }
}
