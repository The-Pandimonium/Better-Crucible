package dev.skmods.editor;

import com.threerings.tudey.data.TudeySceneModel;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * The "Lint" tool: the checks the editor's own validation (the Errors tool) does not make. A signal sent to a tag nothing has; a thing that reacts to a
 * signal nobody sends; identical props at one place; areas and paths with no points; configurations that are missing; props over no floor. Each is an
 * error, a warning or a note: a card with what it is, the thing it is about, what to do, and <b>Go</b>, <b>Select</b> (everything the line is about,
 * such as all the stacked props) and <b>Show</b>.
 */
final class LintTool extends PanelTool {
    private final JPanel list = Ui.stack(6);
    private final Ui.Status status = new Ui.Status();
    private final Ui.Toggle errors = Ui.toggle("Errors", Ui.Tone.ERROR, true, this::render), warnings = Ui.toggle("Warnings", Ui.Tone.WARNING, true, this::render),
        notes = Ui.toggle("Notes", Ui.Tone.NOTE, true, this::render);
    private List<SceneTools.Issue> issues = new ArrayList<>();
    private boolean checked;
    /** How many cards are built (more with "Show more"). */
    private int limit = PAGE;

    LintTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor, host, "Lint", "Lint: More checks than the editor's validation, such as signals that lead nowhere, stacked props, and empty shapes.", Colors.LINT,
            "It finds problems that the Errors tool misses: signals sent to a tag that nothing has, things waiting for a signal that nothing sends, identical props in one place, empty areas or paths, "
+ "missing configurations, and props with no floor tile beneath them. Signals the game sends itself (such as capture:0) and props the game does not draw (such as markers and triggers) are ignored. "
+ "<b>Go</b> moves the camera to the item, <b>Select</b> selects it, and <b>Show</b> outlines it in <font color='" + Colors.css(Colors.LINT) + "'><b>amber</b></font>.");
        JPanel north = Ui.stack(4);
        north.add(Ui.header(Ui.Glyph.FLAG, Ui.of(Colors.LINT), "Lint", "Problems the game's own check does not look for.",
            Ui.primary("Check Again", Ui.Glyph.REFRESH, this::check, "Read the whole scene again and list what looks wrong.")));
        north.add(Ui.flow(errors, warnings, notes));
        add(north, BorderLayout.NORTH);
        add(scrolling(list, 340, 210), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    @Override
    public void activate() {
        super.activate();
        if (sceneChangedSinceLastLook()) SwingUtilities.invokeLater(this::check); // unchanged: what is shown is still right
    }

    private void check() {
        sceneChangedSinceLastLook();
        limit = PAGE;
        TudeySceneModel scene = scene();
        if (scene == null) return;
        try {
            issues = SceneTools.lint(scene, cfg());
            checked = true;
        } catch (RuntimeException ex) {
            issues = new ArrayList<>();
            status.say("The check failed: " + ex, Ui.Tone.ERROR);
            ex.printStackTrace();
            return;
        }
        render();
    }

    private static Ui.Tone tone(SceneTools.Severity s) {
        return s == SceneTools.Severity.ERROR ? Ui.Tone.ERROR : s == SceneTools.Severity.WARNING ? Ui.Tone.WARNING : Ui.Tone.NOTE;
    }

    private static Ui.Glyph glyph(SceneTools.Severity s) {
        return s == SceneTools.Severity.ERROR ? Ui.Glyph.ERROR : s == SceneTools.Severity.WARNING ? Ui.Glyph.WARNING : Ui.Glyph.NOTE;
    }

    private void render() {
        list.removeAll();
        int e = 0, w = 0, n = 0, shown = 0;
        for (SceneTools.Issue i : issues) {
            if (i.severity == SceneTools.Severity.ERROR) e++;
            else if (i.severity == SceneTools.Severity.WARNING) w++;
            else n++;
        }
        errors.setText("Errors  " + e);
        warnings.setText("Warnings  " + w);
        notes.setText("Notes  " + n);
        for (SceneTools.Issue i : issues) {
            boolean on = i.severity == SceneTools.Severity.ERROR ? errors.isSelected() : i.severity == SceneTools.Severity.WARNING ? warnings.isSelected() : notes.isSelected();
            if (!on) continue;
            shown++;
            if (shown <= limit) list.add(card(i));
        }
        if (shown > limit) list.add(more(shown - limit, () -> {
            limit += PAGE;
            render();
        }));
        if (!checked) list.add(Ui.empty(Ui.Glyph.FLAG, Ui.Tone.NEUTRAL, "Not Checked Yet", "Press Check Again."));
        else if (issues.isEmpty()) list.add(Ui.empty(Ui.Glyph.CHECK, Ui.Tone.OK, "Nothing to Fix", "Lint found no problems in this scene."));
        else if (shown == 0) list.add(Ui.empty(Ui.Glyph.FILTER, Ui.Tone.NEUTRAL, "All Hidden", "Turn a filter above back on to see its problems."));
        if (!checked) status.say(" ", null);
        else if (issues.isEmpty()) status.say("No problems found.", Ui.Tone.OK);
        else status.say(e + " error" + (e == 1 ? "" : "s") + ", " + w + " warning" + (w == 1 ? "" : "s") + ", " + n + " note" + (n == 1 ? "" : "s") + ".",
            e > 0 ? Ui.Tone.ERROR : w > 0 ? Ui.Tone.WARNING : Ui.Tone.NOTE);
        list.revalidate();
        list.repaint();
    }

    /** One problem: what it is, what it is about, what to do, and the buttons to get to it. */
    private JComponent card(SceneTools.Issue i) {
        List<JComponent> lines = new ArrayList<>();
        if (i.title != null) lines.add(Ui.wrap(i.text.substring(0, 1).toUpperCase() + i.text.substring(1) + ".", Ui.Role.MUTED, 230));
        if (i.hint != null) {
            Ui.Text hint = Ui.wrap(i.hint, Ui.Role.SMALL, 220);
            hint.setIcon(Ui.Glyph.CHEVRON_RIGHT.icon(10, tone(i.severity)));
            lines.add(hint);
        }
        if (i.related != null && i.related.size() > 1) lines.add(Ui.flow(Ui.chip(i.related.size() + " things", Ui.Tone.NEUTRAL)));
        List<JComponent> buttons = new ArrayList<>();
        if (i.entry != null) buttons.add(Ui.icon(Ui.Glyph.GO, () -> goTo(i.entry), "Move the camera there and outline it."));
        if (i.related != null && !i.related.isEmpty()) {
            buttons.add(Ui.icon(Ui.Glyph.SELECT, () -> select(i.related), i.related.size() > 1 ? "Select all " + i.related.size() + " of them." : "Select it."));
            if (i.related.size() > 1) buttons.add(Ui.icon(Ui.Glyph.EYE, () -> mark(i.related, 8f), "Outline them all in the scene."));
        }
        String title = i.title != null ? i.title : i.text.substring(0, 1).toUpperCase() + i.text.substring(1);
        return Ui.item(glyph(i.severity), tone(i.severity), title, lines.toArray(new JComponent[0]), buttons.toArray(new JComponent[0]));
    }
}
