package dev.skmods.editor;

import com.threerings.tudey.data.TudeySceneModel;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * The "Tags" tool: every tag of the scene. A tag opens to show what is behind it, split by what each thing is: the things that <b>have</b> the tag (one line for
 * each kind of thing, with how many), and the things that <b>send</b> to it (by kind of thing, with the signals). A tag nothing has (something sends to it) and a tag
 * that reacts to signals nobody sends are marked; signals the game sends by itself (capture:0 ...) are not counted as missing. <b>Rename</b> gives the tag a new name
 * everywhere, as one step to undo.
 */
final class TagsTool extends PanelTool {
    private final JPanel list = Ui.stack(6);
    private final Ui.Status status = new Ui.Status();
    private final JTextField filter = new JTextField();
    private final Ui.Toggle all = Ui.toggle("All", Ui.Tone.TAG, true, null), wrongOnly = Ui.toggle("Suspicious", Ui.Tone.WARNING, false, null);
    private final Map<String, Integer> next = new HashMap<>();
    private final Set<String> open = new HashSet<>();
    private List<SceneTools.TagInfo> tags = new ArrayList<>();
    /** How many cards are built (more with "Show more"). */
    private int limit = PAGE;

    TagsTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor, host, "Tags", "Tags: Every tag in the scene, grouped by what has it and what signals it. Find the tags that lead nowhere, and rename a tag everywhere.", Colors.TAGS,
            "Lists every tag in the scene. Click a tag to see what <b>has</b> it and what <b>sends</b> to it. <b>Go</b> moves the camera there and outlines them in <font color='" + Colors.css(Colors.TAGS) + "'><b>violet</b></font>, "
+ "and <b>Select</b> selects them. A red edge means something sends to the tag but nothing has it. An amber edge means the tag waits for a signal that nothing sends. "
+ "Signals the game sends itself (such as capture:0) are not reported. <b>Rename</b> changes a tag everywhere it is used.");
        JPanel north = Ui.stack(5);
        north.add(Ui.header(Ui.Glyph.TAG, Ui.of(Colors.TAGS), "Tags", "Every tag: what has it, and what signals it.",
            Ui.primary("Refresh", Ui.Glyph.REFRESH, this::refresh, "Read the scene again.")));
        filter.setToolTipText("Show only the tags whose names contain this text.");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                limit = PAGE;
                render();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                limit = PAGE;
                render();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                limit = PAGE;
                render();
            }
        });
        JPanel search = Ui.clear(new JPanel(new BorderLayout(6, 0)));
        JLabel glass = new JLabel(Ui.Glyph.SEARCH.icon(14, Ui.Tone.NEUTRAL));
        search.add(glass, BorderLayout.WEST);
        search.add(filter, BorderLayout.CENTER);
        search.setAlignmentX(LEFT_ALIGNMENT);
        search.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, filter.getPreferredSize().height + 2));
        north.add(search);
        all.addActionListener(ev -> {
            all.setSelected(true);
            wrongOnly.setSelected(false);
            render();
        });
        wrongOnly.addActionListener(ev -> {
            wrongOnly.setSelected(true);
            all.setSelected(false);
            render();
        });
        north.add(Ui.flow(all, wrongOnly, Ui.icon(Ui.Glyph.CHEVRON_DOWN, () -> {
            for (SceneTools.TagInfo t : tags) open.add(t.tag);
            render();
        }, "Open every tag."), Ui.icon(Ui.Glyph.CHEVRON_RIGHT, () -> {
            open.clear();
            render();
        }, "Close every tag.")));
        add(north, BorderLayout.NORTH);
        add(scrolling(list, 360, 230), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    @Override
    public void activate() {
        super.activate();
        if (sceneChangedSinceLastLook()) SwingUtilities.invokeLater(this::refresh); // unchanged: what is shown is still right
    }

    private void refresh() {
        sceneChangedSinceLastLook();
        limit = PAGE;
        TudeySceneModel scene = scene();
        if (scene == null) return;
        try {
            tags = SceneTools.tags(scene, cfg());
        } catch (RuntimeException ex) {
            status.say("Reading the tags failed: " + ex, Ui.Tone.ERROR);
            ex.printStackTrace();
            return;
        }
        render();
    }

    private static boolean bad(SceneTools.TagInfo t) {
        return t.dangling() || t.unused();
    }

    private void render() {
        list.removeAll();
        String f = filter.getText().trim().toLowerCase();
        int shown = 0, wrong = 0;
        for (SceneTools.TagInfo t : tags) if (bad(t)) wrong++;
        all.setText("All  " + tags.size());
        wrongOnly.setText("Suspicious  " + wrong);
        for (SceneTools.TagInfo t : tags) {
            if (wrongOnly.isSelected() && !bad(t)) continue;
            if (!f.isEmpty() && !t.tag.toLowerCase().contains(f)) continue;
            shown++;
            if (shown <= limit) list.add(card(t));
        }
        if (shown > limit) list.add(more(shown - limit, () -> {
            limit += PAGE;
            render();
        }));
        if (tags.isEmpty()) list.add(Ui.empty(Ui.Glyph.TAG, Ui.Tone.NEUTRAL, "No Tags in This Scene", "Things get a tag when they are wired together with the Wire tool, or through their properties."));
        else if (shown == 0) list.add(Ui.empty(Ui.Glyph.FILTER, Ui.Tone.NEUTRAL, "No Matching Tags", wrongOnly.isSelected() ? "None of them looks wrong." : "Try a different search."));
        status.say(tags.size() + " tag" + (tags.size() == 1 ? "" : "s") + (wrong > 0 ? ", " + wrong + " of which " + (wrong == 1 ? "looks" : "look") + " wrong." : ", none of which looks wrong."),
            wrong > 0 ? Ui.Tone.WARNING : Ui.Tone.OK);
        list.revalidate();
        list.repaint();
    }

    /** One tag: its name, how many have it and how often it is signalled, what is wrong with it, and (open) what is behind it. */
    private JComponent card(SceneTools.TagInfo t) {
        boolean isOpen = open.contains(t.tag);
        Ui.Tone tone = t.dangling() ? Ui.Tone.ERROR : t.unused() ? Ui.Tone.WARNING : null;
        Ui.Card c = Ui.card(tone == null ? Ui.of(Colors.TAGS) : tone.color());
        c.hoverable(() -> {
            if (!open.remove(t.tag)) open.add(t.tag);
            int at = list.getComponentZOrder(c);
            if (at < 0) {
                render();
                return;
            }
            list.remove(at);
            list.add(card(t), at);
            list.revalidate();
            list.repaint();
        });
        JPanel body = Ui.stack(3);
        JLabel chevron = new JLabel((isOpen ? Ui.Glyph.CHEVRON_DOWN : Ui.Glyph.CHEVRON_RIGHT).icon(12, Ui.Tone.NEUTRAL));
        int sent = t.sent.values().stream().mapToInt(Integer::intValue).sum();
        body.add(Ui.flow(chevron, Ui.chip(t.tag, Ui.Tone.TAG, Ui.Glyph.TAG),
            Ui.chip(t.holders.size() + (t.holders.size() == 1 ? " thing has it" : " things have it"), t.holders.isEmpty() ? Ui.Tone.ERROR : Ui.Tone.NEUTRAL, Ui.Glyph.IN),
            sent > 0 ? Ui.chip("Signalled " + sent + "\u00d7", Ui.Tone.SIGNAL, Ui.Glyph.SIGNAL) : null));
        if (t.dangling()) body.add(problem("Nothing has this tag, but something sends to it.", Ui.Tone.ERROR));
        else if (t.unused()) body.add(problem("It waits for \u201c" + String.join("\u201d, \u201c", t.heard) + "\u201d, but nothing sends it.", Ui.Tone.WARNING));
        if (isOpen) details(body, t);
        c.add(body, BorderLayout.CENTER);
        final List<TudeySceneModel.Entry> targets = t.holders.isEmpty() ? t.senders : t.holders;
        Ui.Flat rename = Ui.icon(Ui.Glyph.EDIT, () -> rename(t), t.renamable ? "Rename the tag everywhere it is used." : "It cannot be renamed, because the tag is fixed in the configuration.");
        rename.setEnabled(t.renamable);
        c.add(Ui.actionsTop(Ui.icon(Ui.Glyph.GO, () -> goNext(t.tag, targets), "Go to them. Click again for the next one."),
            Ui.icon(Ui.Glyph.SELECT, () -> select(targets), "Select them all."), rename), BorderLayout.EAST);
        return c;
    }

    private static JComponent problem(String text, Ui.Tone tone) {
        Ui.Text l = Ui.wrap(text, Ui.Role.SMALL, 230).tone(tone.color());
        l.setIcon((tone == Ui.Tone.ERROR ? Ui.Glyph.ERROR : Ui.Glyph.WARNING).icon(12, tone));
        return l;
    }

    /** What is behind an open tag: each kind of thing that has it, each kind that sends to it (with its signals), what they react to. */
    private void details(JPanel body, SceneTools.TagInfo t) {
        if (!t.holderGroups.isEmpty()) {
            body.add(Ui.section("Has the tag", null));
            for (SceneTools.Group g : t.holderGroups.values()) body.add(groupLine(g, t, null));
        }
        if (!t.senderGroups.isEmpty()) {
            body.add(Ui.section("Sends to it", null));
            for (SceneTools.Group g : t.senderGroups.values()) body.add(groupLine(g, t, g.signals));
        }
        if (!t.heard.isEmpty() || !t.fromGame.isEmpty()) {
            body.add(Ui.section("Reacts to", null));
            List<java.awt.Component> chips = new ArrayList<>();
            for (String h : t.heard) chips.add(Ui.chip(h, t.sent.containsKey(h) ? Ui.Tone.SIGNAL : Ui.Tone.WARNING, Ui.Glyph.SIGNAL));
            for (String h : t.fromGame) chips.add(Ui.chip(h + " (sent by the game)", Ui.Tone.NEUTRAL, Ui.Glyph.SIGNAL));
            body.add(Ui.flow(chips.toArray(new java.awt.Component[0])));
        }
    }

    private JComponent groupLine(SceneTools.Group g, SceneTools.TagInfo t, Set<String> signals) {
        JPanel row = Ui.clear(new JPanel(new BorderLayout(6, 0)));
        String name = g.config.isEmpty() ? "(no configuration)" : g.config;
        int i = name.lastIndexOf('/');
        JPanel left = Ui.stack(1);
        left.add(Ui.html("<b>" + g.entries.size() + "\u00d7</b> " + Ui.escape(i >= 0 ? name.substring(i + 1) : name) + " <font color='" + Ui.css(Ui.muted()) + "'>" + Ui.escape(g.kind) + "</font>", Ui.Role.BODY, 190));
        if (signals != null && !signals.isEmpty()) {
            List<java.awt.Component> chips = new ArrayList<>();
            for (String s : signals) chips.add(Ui.chip(s, Ui.Tone.SIGNAL, Ui.Glyph.SIGNAL));
            left.add(Ui.flow(chips.toArray(new java.awt.Component[0])));
        }
        row.add(left, BorderLayout.CENTER);
        row.add(Ui.actions(Ui.icon(Ui.Glyph.GO, () -> goNext(t.tag + "|" + g.kind + g.config, g.entries), "Go to them. Click again for the next one."),
            Ui.icon(Ui.Glyph.SELECT, () -> select(g.entries), "Select them.")), BorderLayout.EAST);
        row.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));
        row.setAlignmentX(LEFT_ALIGNMENT);
        return row;
    }

    private void goNext(String key, List<TudeySceneModel.Entry> targets) {
        if (targets.isEmpty()) return;
        int i = next.merge(key, 1, Integer::sum) - 1;
        goTo(targets.get(i % targets.size()));
        mark(targets, 8f);
    }

    private void rename(SceneTools.TagInfo t) {
        Object answer = JOptionPane.showInputDialog(this, "New name for the tag " + t.tag + ":\n(It is changed on " + t.holders.size() + " thing" + (t.holders.size() == 1 ? "" : "s") + " and in everything that sends to it.)", "Rename Tag", JOptionPane.QUESTION_MESSAGE, null, null, t.tag);
        if (answer == null) return;
        String nw = answer.toString().trim();
        if (nw.isEmpty() || nw.equals(t.tag)) return;
        try {
            WireModel.Change c = SceneTools.renameTag(scene(), cfg(), t.tag, nw);
            if (!c.isEmpty()) host.apply(c);
            status.say(c.notes.isEmpty() ? "Done." : c.notes.get(c.notes.size() - 1), c.isEmpty() ? Ui.Tone.ERROR : Ui.Tone.OK);
            if (open.remove(t.tag)) open.add(nw);
        } catch (RuntimeException ex) {
            status.say("Could not rename the tag: " + ex, Ui.Tone.ERROR);
            ex.printStackTrace();
        }
        SwingUtilities.invokeLater(this::refresh);
    }
}
