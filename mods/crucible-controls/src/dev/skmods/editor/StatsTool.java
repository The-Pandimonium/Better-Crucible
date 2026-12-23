package dev.skmods.editor;

import com.threerings.tudey.data.TudeySceneModel;
import java.awt.BorderLayout;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/** The "Stats" tool: what the scene holds (how many of what, the layers, the size and heights of the floor, the tags, the monsters, the most used configurations), to read or copy. */
final class StatsTool extends PanelTool {
    private final JPanel list = Ui.stack(6);
    private final Ui.Status status = new Ui.Status();
    private List<String> lines = new ArrayList<>();

    StatsTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor, host, "Stats", "Stats: What the scene holds, including counts, layers, size, tags, monsters, and the most-used configurations.", Colors.NONE,
            "A summary of the scene: how many things of each kind, the layers, the size and heights of the floor, tags, signals, monsters, and the most-used configurations. "
+ "<b>Refresh</b> counts again after you edit, and <b>Copy</b> puts the report on the clipboard as text.");
        add(Ui.header(Ui.Glyph.CHART, Ui.Tone.ACCENT.color(), "Stats", "What the scene holds.",
            Ui.icon(Ui.Glyph.NOTE_PAD, () -> {
                java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(String.join("\n", lines)), null);
                status.say("Copied to the clipboard.", Ui.Tone.OK);
            }, "Copy the report to the clipboard as text."),
            Ui.primary("Refresh", Ui.Glyph.REFRESH, this::refresh, "Count again.")), BorderLayout.NORTH);
        add(scrolling(list, 340, 230), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    @Override
    public void activate() {
        super.activate();
        SwingUtilities.invokeLater(this::refresh);
    }

    private void refresh() {
        TudeySceneModel scene = scene();
        if (scene == null) return;
        try {
            lines = SceneTools.stats(scene, cfg());
        } catch (RuntimeException ex) {
            lines = new ArrayList<>();
            status.say("Counting failed: " + ex, Ui.Tone.ERROR);
            ex.printStackTrace();
        }
        render();
    }

    /** The report's lines as cards: a line that is not indented starts a card (its title, and its value when it has one); the indented lines under it are its rows. */
    private void render() {
        list.removeAll();
        Ui.Card card = null;
        JPanel rows = null;
        for (String line : lines) {
            if (!line.startsWith(" ")) {
                card = Ui.card(Ui.Tone.ACCENT.color());
                rows = Ui.stack(2);
                int c = line.indexOf(": ");
                String head = c > 0 ? line.substring(0, c) : line.endsWith(":") ? line.substring(0, line.length() - 1) : line;
                rows.add(Ui.text(head, Ui.Role.HEADING));
                if (c > 0) rows.add(Ui.wrap(line.substring(c + 2), Ui.Role.BODY, 280));
                card.add(rows, BorderLayout.CENTER);
                list.add(card);
            } else if (rows != null) {
                rows.add(row(line.trim()));
            }
        }
        if (lines.isEmpty()) list.add(Ui.empty(Ui.Glyph.CHART, Ui.Tone.NEUTRAL, "Nothing to Count", "The scene is empty."));
        list.revalidate();
        list.repaint();
    }

    /** "name: 12" or "12 x name": the name to the left, the number to the right. Anything else as it is. */
    private static JPanel row(String text) {
        String name = text, value = null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+) x (.+)$").matcher(text);
        if (m.matches()) {
            name = m.group(2);
            value = m.group(1);
        } else {
            int c = text.lastIndexOf(": ");
            if (c > 0 && text.substring(c + 2).matches("[\\d.,]+")) {
                name = text.substring(0, c);
                value = text.substring(c + 2);
            }
        }
        JPanel row = Ui.clear(new JPanel(new BorderLayout(8, 0)));
        int slash = name.lastIndexOf('/');
        String shown = slash >= 0 && value != null ? "<font color='" + Ui.css(Ui.muted()) + "'>" + Ui.escape(name.substring(0, slash + 1)) + "</font>" + Ui.escape(name.substring(slash + 1)) : Ui.escape(name);
        row.add(Ui.html(shown, Ui.Role.BODY, value != null ? 230 : 280), BorderLayout.CENTER);
        if (value != null) row.add(Ui.chip(value, Ui.Tone.NEUTRAL), BorderLayout.EAST);
        row.setAlignmentX(LEFT_ALIGNMENT);
        return row;
    }
}
