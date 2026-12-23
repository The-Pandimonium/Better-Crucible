package dev.skmods.editor;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JPanel;

/**
 * The explanation at the top of each extra tool: a line that opens and closes it ("How it works"). It is one setting for all the tools: opening or
 * closing the explanation in one opens or closes it in every one, and the editor remembers which it was.
 */
final class Explainer extends JPanel {
    private static final List<WeakReference<Explainer>> ALL = new ArrayList<>();
    private static boolean open = load();

    private final Ui.Text header = Ui.text("How it works", Ui.Role.SMALL);
    private final Ui.Card body = Ui.card(null);

    Explainer(String html) {
        super(new BorderLayout(0, 3));
        setOpaque(false);
        body.add(Ui.html(html, Ui.Role.MUTED, 320), BorderLayout.CENTER);
        header.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        header.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 2));
        header.setIconTextGap(4);
        header.setToolTipText("Show or hide the explanation (in all the tools)");
        header.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                toggle();
            }
        });
        add(header, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        synchronized (ALL) {
            ALL.add(new WeakReference<>(this));
        }
        refresh();
    }

    private void refresh() {
        header.setIcon((open ? Ui.Glyph.CHEVRON_DOWN : Ui.Glyph.CHEVRON_RIGHT).icon(11, Ui.Tone.NEUTRAL));
        body.setVisible(open);
        revalidate();
        repaint();
    }

    /** Opens the explanation of every tool, or closes it. */
    static void toggle() {
        open = !open;
        try {
            ModConfig.settings().putBoolean("explainersOpen", open);
        } catch (RuntimeException e) {
            // kept for this session
        }
        synchronized (ALL) {
            ALL.removeIf(w -> w.get() == null);
            for (WeakReference<Explainer> w : ALL) {
                Explainer x = w.get();
                if (x != null) x.refresh();
            }
        }
    }

    private static boolean load() {
        try {
            return ModConfig.settings().getBoolean("explainersOpen", true);
        } catch (RuntimeException e) {
            return true;
        }
    }
}
