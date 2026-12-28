package dev.skmods.editor;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.HierarchyEvent;
import javax.swing.JColorChooser;
import javax.swing.JFormattedTextField;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.colorchooser.AbstractColorChooserPanel;

/**
 * The Color Code box (the HTML code of the colour, which can be typed, copied and pasted) in the colour windows' other tabs: Swing's colour chooser has
 * one in its RGB tab, and every tab is made with the box and its label, but only RGB's is shown. The others are shown when a tab is.
 */
final class ColorCodes {
    private static boolean installed;

    private ColorCodes() {}

    static void install() {
        if (installed) return;
        installed = true;
        java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (!(e instanceof HierarchyEvent)) return;
            HierarchyEvent h = (HierarchyEvent) e;
            if ((h.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            Component c = h.getComponent();
            if (c instanceof AbstractColorChooserPanel && c.isShowing()) {
                final AbstractColorChooserPanel panel = (AbstractColorChooserPanel) c;
                SwingUtilities.invokeLater(() -> show(panel));
            }
        }, java.awt.AWTEvent.HIERARCHY_EVENT_MASK);
    }

    /** The box of a tab, and its label, shown (what the tab shows already is left as it is). */
    static void show(AbstractColorChooserPanel panel) {
        if (!"javax.swing.colorchooser.ColorChooserPanel".equals(panel.getClass().getName())) return;
        JLabel label = null;
        JFormattedTextField text = null;
        for (Component k : panel.getComponents()) {
            if (k instanceof JLabel) label = (JLabel) k;
            else if (k instanceof JFormattedTextField) text = (JFormattedTextField) k;
        }
        if (label == null || text == null || text.isVisible()) return;
        label.setText(labelOf(panel));
        label.setVisible(true);
        text.setVisible(true);
        panel.revalidate();
        panel.repaint();
    }

    /** What the RGB tab calls the box ("Color Code:"), in the language of the chooser. */
    private static String labelOf(AbstractColorChooserPanel panel) {
        JColorChooser chooser = (JColorChooser) SwingUtilities.getAncestorOfClass(JColorChooser.class, panel);
        if (chooser != null) {
            for (AbstractColorChooserPanel p : chooser.getChooserPanels()) {
                if (p == panel) continue;
                for (Component k : ((Container) p).getComponents()) {
                    if (k instanceof JLabel && k.isVisible() && ((JLabel) k).getText() != null && !((JLabel) k).getText().isEmpty()) return ((JLabel) k).getText();
                }
            }
        }
        return "Color Code:";
    }
}
