package dev.skmods.editor;

import com.threerings.config.ConfigManager;
import com.threerings.tudey.config.HandlerConfig;
import com.threerings.tudey.data.TudeySceneModel;
import com.threerings.tudey.tools.EditorTool;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.geom.CubicCurve2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListModel;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * The "Wire" tool of the Crucible editor's tool bar: joins a thing that sends a signal (a switch, a pressure plate, a handling marker, a trigger, an
 * area ...) to the things that react to it (doors, gates, traps ...), the way Hammer's I/O tab joins an entity's outputs to other entities' inputs.
 *
 * <p>With the tool chosen, click anything that has a tag or a signal (a prop, a tile, an area ...). Everything it sends is listed in <b>slots</b>,
 * and each slot has its <b>connections</b>: one line per thing it signals, each with its own signal. <b>New connection</b> adds some (several can be
 * picked at once); <b>Pick in the scene</b> next to it chooses the target by clicking it, with everything that can be wired to lit up. A connection
 * can be changed or removed one by one. The tool writes them the way that takes the fewest parts: a single connection is set straight on the sender;
 * several go through a handling marker the tool makes (and takes away again when it is no longer needed). A path through a marker can be shared:
 * pick the marker as the target and any number of senders use the same one. Striped rays in the scene join the thing to everything it is wired to.
 */
public final class WireTool extends EditorTool {
    /** What the tool needs of the editor. */
    interface Host {
        TudeySceneModel scene();

        /** Moves the camera so it looks at the world point. */
        void moveCameraTo(float x, float y, float z);

        /** Puts a change in the scene as one undoable step. */
        void apply(WireModel.Change change);

        /** The point the camera looks at {x, y, z}, or null. */
        default float[] lookAt() {
            return null;
        }
    }

    private final Host host;
    private final JPanel rows = Ui.stack(8);
    private final Ui.Status status = new Ui.Status();
    private Object sourceKey;
    private Marker preview;
    /** The orange mark on the thing selected as the sender. */
    private Marker selected;
    private Rays rays, lit;
    /** When set, the next click on a thing is the answer (the target to connect to) instead of choosing a source. */
    private Consumer<TudeySceneModel.Entry> picking;

    WireTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor);
        this.host = host;
        setLayout(new BorderLayout(0, 4));
        JScrollPane scroll = Ui.scroll(rows);
        scroll.setPreferredSize(new Dimension(400, 190));
        add(scroll, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        rebuild();
    }

    @Override
    public void setButton(JToggleButton button) {
        super.setButton(button);
        button.setToolTipText("Wire: Join a switch (or anything else that sends a signal) to the doors and other things it controls.");
        button.setText("Wire");
        button.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        button.setVerticalAlignment(javax.swing.SwingConstants.CENTER);
        button.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        button.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        button.setMargin(new Insets(2, 2, 2, 2));
        Dimension size = new Dimension(56, 56);
        button.setMinimumSize(size);
        button.setMaximumSize(size);
        button.setPreferredSize(size);
    }

    @Override
    public void activate() {
        super.activate();
        stopPicking();
        SwingUtilities.invokeLater(this::rebuild);
    }

    @Override
    public void deactivate() {
        super.deactivate();
        stopPicking();
        if (preview != null) preview.hide();
        if (selected != null) selected.hide();
        if (rays != null) rays.clear();
    }

    private void stopPicking() {
        picking = null;
        if (lit != null) lit.clear();
    }

    /** Clicking a thing makes it the one to wire from (or, after "Pick in the scene", the one to wire to). */
    @Override
    public void mousePressed(MouseEvent e) {
        if (!_editor.isMainAction(e)) return;
        TudeySceneModel.Entry p = _editor.getMouseEntry();
        ConfigManager cfg = _editor.getConfigManager();
        if (picking != null) {
            Consumer<TudeySceneModel.Entry> c = picking;
            stopPicking();
            if (p == null || !WireModel.valid(p, cfg)) {
                say(p == null ? "Cancelled: nothing was clicked." : "Cancelled: that has no tag or signal to wire to.");
            } else {
                final TudeySceneModel.Entry chosen = p;
                SwingUtilities.invokeLater(() -> c.accept(chosen));
            }
            return;
        }
        if (p == null) return;
        if (!WireModel.valid(p, cfg)) {
            say(WireModel.describe(p, cfg) + " has no tag or signal, so there is nothing to wire.");
            return;
        }
        sourceKey = p.getKey();
        _editor.setSelection(p);
        say(" ");
        rebuild();
    }

    /** Puts a change in the scene as the tool does (one step to undo); for the checks. */
    void apply(WireModel.Change c) {
        host.apply(c);
    }

    /** How many rule cards the panel shows now; for the checks. */
    int ruleCards() {
        return rulesShown;
    }

    private int rulesShown;

    /** How many connection rows the rules show (for the checks). */
    int linkRowsShown;

    int ruleLinkRows() {
        return linkRowsShown;
    }

    /** How many Add Rule buttons the panel shows (for the checks). */
    int addRuleButtons() {
        int n = 0;
        java.util.ArrayDeque<Component> q = new java.util.ArrayDeque<>();
        q.add(rows);
        while (!q.isEmpty()) {
            Component c = q.poll();
            if (c instanceof javax.swing.AbstractButton && "Add Rule".equals(((javax.swing.AbstractButton) c).getText())) n++;
            if (c instanceof java.awt.Container) for (Component k : ((java.awt.Container) c).getComponents()) q.add(k);
        }
        return n;
    }

    /** How many kinds of rule Add Rule offers for a handling marker (for the checks). */
    int kindsOffered() {
        return kindNames(null, null).size();
    }

    /** Shows the wiring of a thing, as a click on it does. */
    void wireFrom(TudeySceneModel.Entry p) {
        if (p == null || !WireModel.valid(p, _editor.getConfigManager())) return;
        sourceKey = p.getKey();
        rebuild();
    }

    /** The scene changed under us (an edit, an undo): the lists show what is there now. */
    @Override
    public void entryUpdated(TudeySceneModel.Entry oldEntry, TudeySceneModel.Entry newEntry) {
        if (sourceKey != null) rebuildSoon();
    }

    @Override
    public void entryAdded(TudeySceneModel.Entry entry) {
        if (sourceKey != null) rebuildSoon();
    }

    @Override
    public void entryRemoved(TudeySceneModel.Entry entry) {
        if (sourceKey != null && sourceKey.equals(entry.getKey())) sourceKey = null;
        rebuildSoon();
    }

    /** a rebuild is waiting to run */
    private boolean rebuildQueued;

    /** One rebuild after the changes that come together (a paste, a build preview laid or cleared: thousands of entries), not one for each. */
    private void rebuildSoon() {
        if (rebuildQueued) return;
        rebuildQueued = true;
        SwingUtilities.invokeLater(() -> {
            rebuildQueued = false;
            rebuild();
        });
    }

    void compositeHighlight() {
        if (preview != null) preview.composite();
        if (selected != null) selected.composite();
        if (rays != null) rays.composite();
        if (lit != null) lit.composite();
    }

    private void say(String text) {
        status.say(text, null);
    }

    private TudeySceneModel.Entry current() {
        TudeySceneModel scene = host.scene();
        if (scene == null || sourceKey == null) return null;
        // bK looks an entry up by its key (bJ removes it)
        return scene.getEntry(sourceKey);
    }

    private static String escape(String s) {
        return Ui.escape(s);
    }

    // ---- the panel ----

    private void rebuild() {
        rows.removeAll();
        rulesShown = 0;
        sendRulesShown = 0;
        ownRulesShown = 0;
        rulesSections = 0;
        linkRowsShown = 0;
        sendLinesShown = 0;
        TudeySceneModel.Entry src = current();
        ConfigManager cfg = _editor.getConfigManager();
        TudeySceneModel scene = host.scene();
        List<Rays.Ray> drawn = new ArrayList<>();
        if (src == null || cfg == null || scene == null) {
            rows.add(Ui.header(Ui.Glyph.WIRE, Ui.Tone.SIGNAL.color(), "Wire", "Join things that send signals to the things they control.", (JComponent[]) new JComponent[0]));
            rows.add(Ui.empty(Ui.Glyph.SELECT, Ui.Tone.NEUTRAL, "Select Something to Wire",
                "Select a switch, pressure plate, gate, trigger, area, handling marker, or anything else with a tag or a signal."));
            if (scene != null && cfg != null) rows.add(newLogicCard(scene, cfg));
        } else {
            try {
                boolean logic = WireModel.logicOf(src, cfg) != null;
                rows.add(Ui.header(logic ? Ui.Glyph.BOLT : Ui.Glyph.WIRE, Ui.Tone.SIGNAL.color(), WireModel.describe(src, cfg), kindOf(src),
                    Ui.icon(Ui.Glyph.GO, () -> showTarget(src, cfg, 5f), "Move the camera to it.")));
                rows.add(inputs(src, scene, cfg));
                List<WireModel.Slot> slots = WireModel.slots(src, cfg);
                // a handler's signals are shown in its rule (Logic); the other slots are what it sends
                List<WireModel.Slot> sends = new ArrayList<>();
                for (WireModel.Slot s : slots) if (!(logic && s instanceof WireModel.HandlerSlot)) sends.add(s);
                int mark = rows.getComponentCount();
                if (!logic) rows.add(sendsHead(src, scene, cfg, sends));
                else if (!sends.isEmpty()) rows.add(Ui.section("Sends", String.valueOf(sends.size())));
                if (sends.isEmpty() && !logic) rows.add(Ui.wrap("It does not send any signals yet.", Ui.Role.MUTED, 300));
                for (WireModel.Slot s : sends) rows.add(section(src, s, scene, cfg));
                foldRows(mark, keyOf(src, "sends"), sends.size() + " send" + (sends.size() == 1 ? "" : "s") + " hidden");
                if (!logic) {
                    mark = rows.getComponentCount();
                    ownRules(src, scene, cfg, false);
                    foldRows(mark, keyOf(src, "rules"), "rules hidden");
                }
                for (WireModel.Slot s : slots) addRays(drawn, src, s, scene, cfg);
                if (logic) {
                    mark = rows.getComponentCount();
                    logic(src, scene, cfg, slots);
                    foldRows(mark, keyOf(src, "logic"), "rules hidden");
                }
                if (logic && !WireModel.isMarker(src)) {
                    mark = rows.getComponentCount();
                    ownRules(src, scene, cfg, true);
                    foldRows(mark, keyOf(src, "marker rules"), "rules hidden");
                }
                addIncoming(drawn, src, scene, cfg);
                addRuleRays(drawn, src, scene, cfg);
            } catch (RuntimeException ex) {
                System.err.println("[editor] the wire list failed: " + ex);
                ex.printStackTrace();
                rows.add(Ui.item(Ui.Glyph.ERROR, Ui.Tone.ERROR, "Could Not Read This", new JComponent[] {Ui.wrap(String.valueOf(ex), Ui.Role.SMALL, 280)}));
            }
        }
        showRays(src, drawn, scene, cfg);
        markSelected(src, cfg);
        rows.revalidate();
        rows.repaint();
    }

    /** What sort of thing it is: the folder of its configuration ("Dynamic/Door"), or its kind. */
    private static String kindOf(TudeySceneModel.Entry e) {
        com.threerings.config.ConfigReference<?> r = WireModel.ref(e);
        String n = r == null ? null : r.getName();
        if (n == null) return null;
        int i = n.lastIndexOf('/');
        return i > 0 ? n.substring(0, i) : null;
    }

    /** An orange mark on the selected thing, for as long as it is selected. */
    private void markSelected(TudeySceneModel.Entry src, ConfigManager cfg) {
        if (selected == null) selected = new Marker(_editor, 1f, 0.55f, 0.05f);
        if (src == null || cfg == null) {
            selected.hide();
            return;
        }
        try {
            float[] b = WireModel.bounds(src, cfg);
            selected.show(b[0], b[1], b[2], b[3], WireModel.elevationOf(host.scene(), src, cfg, _editor.getGrid().getElevation()), 100000f);
        } catch (RuntimeException ex) {
            selected.hide();
        }
    }

    /** One place a thing sends from: its connections, each a line, and what can be done with them. */
    private JPanel section(final TudeySceneModel.Entry src, final WireModel.Slot slot, final TudeySceneModel scene, final ConfigManager cfg) {
        // a rule of the thing that runs on something other than a signal (starting up, a timer, something entering) is purple; sends are orange
        boolean event = slot instanceof WireModel.HandlerSlot h && h.signalName(src, cfg).isEmpty();
        Ui.Tone tone = event ? Ui.Tone.TAG : Ui.Tone.SIGNAL;
        Ui.Card card = Ui.card(slot.editable() ? tone.color() : Ui.Tone.NEUTRAL.color());
        JPanel body = Ui.stack(4);
        Ui.Text title = Ui.text(slot.title(), Ui.Role.HEADING);
        title.setIcon((event ? Ui.Glyph.BOLT : Ui.Glyph.OUT).icon(13, tone));
        JComponent titleRow = slot.editable() ? title : Ui.flow(title, Ui.chip("Fixed in its configuration", Ui.Tone.NEUTRAL));
        List<WireModel.Link> links = slot.links(scene, cfg);
        String other = slot.other(scene, cfg);
        if (other != null) body.add(Ui.wrap("It " + other + ".", Ui.Role.SMALL, 280));
        if (links.isEmpty() && slot.editable()) body.add(Ui.text("It is not connected to anything yet.", Ui.Role.MUTED));
        boolean relayed = false;
        for (WireModel.Link l : links) if (l.via != null) relayed = true;
        linkLines(body, src, slot, links, scene, cfg);
        linkRowsShown += links.size();
        sendRules(body, slot, relayed, scene, cfg);
        if (slot.editable()) {
            List<java.awt.Component> acts = new ArrayList<>();
            acts.add(Ui.button("Manual Connect", Ui.Glyph.PLUS, () -> connect(slot, null, null), "Choose one or more things to wire this to from a list."));
            acts.add(Ui.button("Pick in Scene", Ui.Glyph.SELECT, () -> pick(slot, null), "Click the thing to wire this to. Everything that can be wired is highlighted."));
            if (relayed) acts.add(Ui.button("Simplify", Ui.Glyph.SWAP, () -> done(WireModel.simplify(scene, cfg, slot)), "Rewrite the connections the shortest way: a path through a marker that relays a single signal becomes a direct connection, and the marker is removed."));
            if (WireModel.logicOf(src, cfg) == null) acts.add(addRuleFor(src, slot, scene, cfg));
            if (slot.removable()) acts.add(Ui.button("Remove", Ui.Glyph.TRASH, () -> {
                WireModel.Change c = new WireModel.Change();
                WireModel.removeHandler(scene, cfg, c, src, (WireModel.HandlerSlot) slot);
                done(c);
            }, "Remove this handler from the marker.").danger());
            body.add(Ui.flow(acts.toArray(new java.awt.Component[0])));
        }
        card.add(foldable(keyOf(src, "send " + slot.title()), titleRow, body, links.size() + " connection" + (links.size() == 1 ? "" : "s")), BorderLayout.CENTER);
        return card;
    }

    /** How many rules the sends show (for the checks). */
    private int sendRulesShown;

    int sendRules() {
        return sendRulesShown;
    }

    /**
     * The rules that run when a send fires: those of the handling marker it sends to that hear its signal (Add Rule on the send puts them there),
     * each in words with Go, Change and Remove. A path through a marker that only relays signals is shown as its connections above, not again here.
     */
    private void sendRules(JPanel body, WireModel.Slot slot, boolean relayed, TudeySceneModel scene, ConfigManager cfg) {
        for (WireModel.Hop d : slot.sends(scene, cfg)) {
            final TudeySceneModel.Entry m = WireModel.markerOf(scene, cfg, d.tag);
            final HandlerConfig[] all = m == null ? null : WireModel.logicOf(m, cfg);
            if (all == null) continue;
            boolean skipped = !relayed;
            for (int i = 0; i < all.length; i++) {
                if (!(all[i] instanceof HandlerConfig.Signal) || !d.signal.equals(((HandlerConfig.Signal) all[i]).name)) continue;
                if (!skipped) {
                    skipped = true; // the relay's own rule: its connections are the rows above
                    continue;
                }
                body.add(ruleRow(m, all, i, "Rule in " + WireModel.describe(m, cfg), false, scene, cfg));
                sendRulesShown++;
            }
        }
    }

    /** How many rules the thing's own Rules list shows (for the checks). */
    private int ownRulesShown;

    int ownRules() {
        return ownRulesShown;
    }

    /** How many Rules sections the panel shows (for the checks). */
    private int rulesSections;

    int rulesSections() {
        return rulesSections;
    }

    /** The Rules list of a thing that holds no rules itself: every rule kept for it in a handling marker, each in a card of its own. */
    private void ownRules(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, boolean holdsLogic) {
        List<WireModel.OwnRule> own = WireModel.rulesFor(scene, cfg, src);
        // a thing with rules of its own (its Logic, above) lists here only those kept for it in markers, and only when there are some
        if (own.isEmpty() && holdsLogic) return;
        JPanel head = Ui.clear(new JPanel(new BorderLayout()));
        head.add(Ui.section(holdsLogic ? "Rules in Markers" : "Rules", own.isEmpty() ? null : String.valueOf(own.size())), BorderLayout.CENTER);
        // Add Rule for the thing: the rules that fit what it is (a lever is hit, a button pressed, a gate told to open ...)
        final List<RuleChoice> choices = holdsLogic ? new ArrayList<>() : thingRules(src, null, scene, cfg);
        if (!choices.isEmpty()) {
            Ui.Flat add = Ui.primary("Add Rule", Ui.Glyph.PLUS, null, "Make a rule for it, from the ones that fit what it is. It is kept in a handling marker for it.");
            add.addActionListener(ev -> choiceMenu(choices, scene, cfg).show(add, 0, add.getHeight()));
            head.add(add, BorderLayout.EAST);
        }
        head.setAlignmentX(LEFT_ALIGNMENT);
        rows.add(head);
        rulesSections++;
        if (own.isEmpty()) {
            rows.add(Ui.wrap(!choices.isEmpty() ? "No rules are kept for it yet. Use Add Rule to make one."
                : "No rules are kept for it. It sends no signals and none can be sent to it, so there is nothing for a rule to hook onto.", Ui.Role.MUTED, 300));
        }
        for (WireModel.OwnRule r : own) {
            HandlerConfig[] all = WireModel.logicOf(r.marker, cfg);
            Ui.Card card = Ui.card(Ui.Tone.ACCENT.color());
            card.add(ruleRow(r.marker, all, r.index, r.why, true, scene, cfg), BorderLayout.CENTER);
            rows.add(card);
            ownRulesShown++;
        }
    }

    /** One choice of Add Rule for a thing that holds no rules itself: what it says, the kind of rule, the signal it hears, and where it is put. */
    private static final class RuleChoice {
        final String label;
        final Ui.Glyph glyph;
        final Class<? extends HandlerConfig> type;
        final String signal;
        final java.util.function.Function<HandlerConfig, WireModel.Change> place;

        RuleChoice(String label, Ui.Glyph glyph, Class<? extends HandlerConfig> type, String signal, java.util.function.Function<HandlerConfig, WireModel.Change> place) {
            this.label = label;
            this.glyph = glyph;
            this.type = type;
            this.signal = signal;
            this.place = place;
        }
    }

    /** What one send of a thing means, in the words of its kind ("When it is pressed" for a button's). */
    static String sendWords(WireModel.ThingKind kind, String configName, String title, int sends) {
        switch (kind) {
            case LEVER:
                return "When it is hit and switches to " + title;
            case BUTTON:
                String pressed = String.valueOf(configName).toLowerCase(java.util.Locale.ROOT).contains("one-time") ? "When it is pressed (it works once)" : "When it is pressed";
                return sends > 1 ? pressed + " (" + title + ")" : pressed;
            case PLAYER_AREA:
                return "When a player enters it";
            case STARTUP:
                return "When the level starts (its own trigger)";
            case REMOVED:
                return "When its actor is removed";
            case INTERVAL:
                return "Each time its interval passes";
            case TRIGGER:
                return sends > 1 ? "When it fires (" + title + ")" : "When it fires";
            default:
                return "When it sends \u201c" + title + "\u201d";
        }
    }

    /** The signals a thing answers, in the order that reads naturally (open, close, toggle; up, down, reset), then the rest by name. */
    static List<String> toldOrder(Set<String> signals) {
        List<String> first = java.util.Arrays.asList("open", "close", "toggle", "UP", "DOWN", "RESET", "activate", "reset", "next");
        List<String> out = new ArrayList<>();
        for (String s : first) if (signals.contains(s)) out.add(s);
        for (String s : new TreeSet<>(signals)) if (!out.contains(s)) out.add(s);
        return out;
    }

    /** What a signal a thing answers means for it ("When it is told to open" for a gate). */
    static String toldWords(String signal) {
        return signal.matches("[a-z][a-z ]*") ? "When it is told to " + signal : "When it is told \u201c" + signal + "\u201d";
    }

    /**
     * The rules that fit a thing that holds no rules itself, in order: what it does (from its sends, in the words of its kind: a lever hit either way
     * or into one state, a button pressed, a player entering an area, a trigger firing), what it can be told (a gate told to open; the rule hears what
     * the thing hears), something entering, leaving or touching an area, and the rules any thing can have. For one send ({@code only}), what that
     * send does, an area's shape rules and the rules any thing can have. Only kinds the level's type allows.
     */
    List<RuleChoice> thingRules(final TudeySceneModel.Entry src, WireModel.Slot only, final TudeySceneModel scene, final ConfigManager cfg) {
        List<RuleChoice> out = new ArrayList<>();
        WireModel.ThingKind kind = WireModel.kindOf(src, cfg);
        String name = WireModel.hasConfig(src) ? WireModel.ref(src).getName() : "";
        final List<WireModel.Slot> sends = new ArrayList<>();
        for (WireModel.Slot s : WireModel.slots(src, cfg)) if (s.editable()) sends.add(s);
        if (kind == WireModel.ThingKind.LEVER && only == null && sends.size() > 1)
            out.add(new RuleChoice("When it is hit (either way)", Ui.Glyph.SWORD, HandlerConfig.Signal.class, "hit", h -> WireModel.ruleOnSends(scene, cfg, src, (HandlerConfig.Signal) h, sends)));
        for (final WireModel.Slot s : sends) {
            if (only != null && !s.is(only)) continue;
            String signal = WireModel.ruleSignal(scene, cfg, s, sendSignal(s.title()));
            Ui.Glyph g = kind == WireModel.ThingKind.LEVER ? Ui.Glyph.SWORD : kind == WireModel.ThingKind.BUTTON ? Ui.Glyph.CHECK : kind == WireModel.ThingKind.PLAYER_AREA ? Ui.Glyph.IN
                : kind == WireModel.ThingKind.STARTUP ? Ui.Glyph.PLAY : kind == WireModel.ThingKind.REMOVED ? Ui.Glyph.TRASH : kind == WireModel.ThingKind.INTERVAL ? Ui.Glyph.TIMER : Ui.Glyph.OUT;
            out.add(new RuleChoice(sendWords(kind, name, s.title(), sends.size()), g, HandlerConfig.Signal.class, signal,
                h -> WireModel.ruleMarker(scene, cfg, src, h, s, ((HandlerConfig.Signal) h).name)));
        }
        if (only == null && (WireModel.tagOf(src, cfg) != null || WireModel.tagControl(src, cfg) != null))
            for (String sig : toldOrder(WireModel.signalsOf(src, cfg)))
                out.add(new RuleChoice(toldWords(sig), Ui.Glyph.SIGNAL, HandlerConfig.Signal.class, sig, h -> WireModel.ruleOnHeard(scene, cfg, src, h)));
        List<RuleChoice> shape = new ArrayList<>(), any = new ArrayList<>();
        for (Object[] k : KINDS) {
            @SuppressWarnings("unchecked") Class<? extends HandlerConfig> type = (Class<? extends HandlerConfig>) k[1];
            if (type == HandlerConfig.Signal.class) continue; // a thing's signals are the ones above
            RuleFor what = (RuleFor) k[3];
            RuleChoice c = new RuleChoice((String) k[0], (Ui.Glyph) k[2], type, null, h -> WireModel.ruleBeside(scene, cfg, src, h));
            if (what == RuleFor.SHAPE && src instanceof TudeySceneModel.AreaEntry) shape.add(c);
            else if (what == RuleFor.ANY) any.add(c);
        }
        if (src instanceof TudeySceneModel.AreaEntry) out.addAll(0, shape);
        out.addAll(any);
        com.google.common.base.Predicate<Class<?>> allowed = _editor.getTypeFilter();
        if (allowed != null) out.removeIf(c -> !allowed.apply(c.type));
        return out;
    }

    /** A menu of rule choices: picking one makes the rule (empty, hearing its signal), shows it in the rule window, and puts it in the scene. */
    private javax.swing.JPopupMenu choiceMenu(List<RuleChoice> choices, TudeySceneModel scene, ConfigManager cfg) {
        javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
        for (final RuleChoice c : choices) {
            javax.swing.JMenuItem item = new javax.swing.JMenuItem(c.label, c.glyph.icon(14, Ui.Tone.ACCENT));
            item.addActionListener(ev -> {
                HandlerConfig h;
                try {
                    h = c.type.getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException ex) {
                    say("Could not make that rule: " + ex);
                    return;
                }
                if (h instanceof HandlerConfig.Signal) ((HandlerConfig.Signal) h).name = c.signal;
                if (h instanceof HandlerConfig.Timer) ((HandlerConfig.Timer) h).interval = 5f;
                if (h instanceof HandlerConfig.ActionHandlerConfig) ((HandlerConfig.ActionHandlerConfig) h).action = WireModel.emptyAction();
                if (!ruleWindow(h, true)) return;
                done(c.place.apply(h));
            });
            m.add(item);
        }
        return m;
    }

    /** One rule kept in a handling marker, shown where it belongs: a note of where it is, (its trigger,) its steps in words, and Go, Change and Remove. */
    private JPanel ruleRow(final TudeySceneModel.Entry m, final HandlerConfig[] all, final int at, String where, boolean withWhen, TudeySceneModel scene, ConfigManager cfg) {
        JPanel row = Ui.clear(new JPanel(new BorderLayout(6, 0)));
        JPanel left = Ui.stack(2);
        JPanel steps = Ui.stack(2);
        Ui.Text head = Ui.wrap(where, Ui.Role.SMALL, 220);
        head.setIcon(Ui.Glyph.MARKER.icon(11, Ui.Tone.NEUTRAL));
        steps.add(head);
        List<Logic.Line> lines = Logic.does(Logic.action(all[at]));
        int shown = 0;
        for (Logic.Line l : lines) {
            if (++shown > 6) {
                steps.add(Ui.text("...and " + (lines.size() - 6) + " more steps.", Ui.Role.MUTED));
                break;
            }
            steps.add(line(l.depth, l.kind, l.text));
        }
        if (withWhen) { // the rule folds to its "when" line
            Ui.Text when = Ui.wrap(Logic.when(all[at]), Ui.Role.HEADING, 200);
            when.setIcon(Ui.Glyph.BOLT.icon(13, Ui.Tone.ACCENT));
            left.add(foldable(keyOf(m, "rule " + at + " " + Logic.when(all[at])), when, steps, lines.size() + " step" + (lines.size() == 1 ? "" : "s")));
        } else {
            left.add(steps);
        }
        row.add(left, BorderLayout.CENTER);
        row.add((withWhen ? (java.util.function.Function<JComponent[], JComponent>) Ui::actionsTop : (java.util.function.Function<JComponent[], JComponent>) Ui::actions).apply(new JComponent[] {
            Ui.icon(Ui.Glyph.GO, () -> showTarget(m, cfg, 5f), "Move the camera to the marker that holds this rule."),
            Ui.icon(Ui.Glyph.EDIT, () -> editRule(m, scene, cfg, all, at, false), "Change this rule."),
            Ui.icon(Ui.Glyph.TRASH, () -> {
                List<HandlerConfig> next = new ArrayList<>(java.util.Arrays.asList(all));
                next.remove(at);
                done(WireModel.setHandlers(scene, cfg, m, next.toArray(new HandlerConfig[0]), "removed a rule"));
            }, "Remove this rule.").danger()}), BorderLayout.EAST);
        row.setAlignmentX(LEFT_ALIGNMENT);
        return row;
    }

    // ---- folding, and connections in a line ----

    /** What is folded away, by a key of the part (kept while the editor runs, for every thing shown). */
    private static final Set<String> folded = new java.util.HashSet<>();

    /** The filter of the Answers To list: the signals whose senders are shown (all when none), for the thing shown. */
    private final Set<String> heardFilter = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private Object heardFilterOf;

    /**
     * A part with a head that folds the rest away and back: a click on the head (anywhere but its buttons) does it, and the chevron at its left shows
     * which way it is. {@code summary} is shown beside the head only while folded (what is hidden, in a few words).
     */
    static JPanel foldable(String key, JComponent head, JComponent body, String summary) {
        JPanel out = Ui.stack(3);
        JPanel top = Ui.clear(new Packed(new BorderLayout(4, 0)));
        // the body in a holder no taller than it needs: a column with more room than its parts need (its height worked out before a fold or an
        // unfold) would spread the rest between them, as gaps
        JPanel holder = Ui.clear(new Packed(new BorderLayout()));
        holder.add(body, BorderLayout.CENTER);
        JLabel chevron = new JLabel();
        JLabel hidden = Ui.text(summary == null ? "" : summary, Ui.Role.MUTED);
        top.add(chevron, BorderLayout.WEST);
        top.add(head, BorderLayout.CENTER);
        if (summary != null) top.add(hidden, BorderLayout.SOUTH);
        top.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        top.setToolTipText("Click to fold or unfold.");
        Runnable show = () -> {
            boolean shut = folded.contains(key);
            chevron.setIcon((shut ? Ui.Glyph.CHEVRON_RIGHT : Ui.Glyph.CHEVRON_DOWN).icon(12, Ui.Tone.NEUTRAL));
            holder.setVisible(!shut);
            hidden.setVisible(shut && summary != null);
            // the sizes Swing keeps of what is inside are of before (a line of chips has its height only at the width it is laid out at; one
            // inside a fold that was shut has none): all of them are worked out again, now and once more when that layout is done
            relayout(out);
            SwingUtilities.invokeLater(() -> relayout(out));
        };
        java.awt.event.MouseAdapter click = new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                if (!folded.remove(key)) folded.add(key);
                show.run();
            }
        };
        top.addMouseListener(click);
        chevron.addMouseListener(click);
        top.setAlignmentX(LEFT_ALIGNMENT);
        out.add(top);
        out.add(holder);
        show.run();
        return out;
    }

    /** Lays out a part again from scratch: every size kept of what is in it is forgotten, and the panel it is in makes room for what it needs now. */
    static void relayout(java.awt.Container part) {
        forget(part);
        java.awt.Container c = part;
        while (c.getParent() != null && !(c.getParent() instanceof javax.swing.JViewport)) c = c.getParent();
        c.revalidate();
        c.repaint();
    }

    private static void forget(java.awt.Component c) {
        c.invalidate();
        if (c instanceof JComponent j) j.putClientProperty("skmods.wrap.asked", null); // the lines of chips may ask for room again
        if (c instanceof java.awt.Container k) for (java.awt.Component child : k.getComponents()) forget(child);
    }

    /** A panel never taller than it needs (in a column it is not stretched). */
    static final class Packed extends JPanel {
        Packed(java.awt.LayoutManager layout) {
            super(layout);
            setAlignmentX(LEFT_ALIGNMENT);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /** A thing's chip with a comma after it (the two wrap to the next line together). */
    static JComponent comma(JComponent chip) {
        JPanel p = Ui.clear(new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0)));
        p.add(chip);
        JLabel c = new JLabel(",");
        c.setFont(Ui.font(java.awt.Font.BOLD, 16f));
        c.setForeground(Ui.text());
        c.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 1));
        p.add(c);
        return p;
    }

    /** Commas after all the things of a line but the last ({@code from} is where they start in it). */
    static void commas(List<java.awt.Component> parts, int from, int to) {
        for (int i = from; i < to - 1; i++) if (parts.get(i) instanceof Ui.Chip c) parts.set(i, comma(c));
    }

    /** The parts added to the panel's list since {@code mark} folded under the first of them (a section's head). */
    private void foldRows(int mark, String key, String summary) {
        if (rows.getComponentCount() <= mark) return;
        List<Component> parts = new ArrayList<>();
        for (int i = mark; i < rows.getComponentCount(); i++) parts.add(rows.getComponent(i));
        for (Component c : parts) rows.remove(c);
        Component head = null;
        JPanel body = Ui.stack(8);
        for (Component c : parts) {
            if (c instanceof Box.Filler) continue; // the gaps of the list: the body has its own
            if (head == null) head = c;
            else body.add(c);
        }
        if (head == null) return;
        if (body.getComponentCount() == 0) {
            rows.add(head);
            return;
        }
        rows.add(foldable(key, (JComponent) head, body, summary));
    }

    /** The line between the signals of a list (each signal's line, or lines, between two of them). */
    static JComponent divider() {
        JComponent d = new JComponent() {
            @Override
            protected void paintComponent(java.awt.Graphics g) {
                g.setColor(Ui.line());
                g.fillRect(0, getHeight() / 2, getWidth(), 1);
            }
        };
        d.setPreferredSize(new Dimension(10, 9));
        d.setMinimumSize(new Dimension(0, 9));
        d.setMaximumSize(new Dimension(Integer.MAX_VALUE, 9));
        d.setAlignmentX(LEFT_ALIGNMENT);
        return d;
    }

    /** A key for a part of the thing shown. */
    private String keyOf(TudeySceneModel.Entry src, String part) {
        return String.valueOf(src.getKey()) + "|" + part;
    }

    /** A thing as a small chip that opens a menu when clicked: the thing's name, its tag in the tip. */
    private Ui.Chip thingChip(String text, Ui.Tone tone, String tip, java.util.function.Consumer<javax.swing.JPopupMenu> menu) {
        Ui.Chip c = Ui.chip(text, tone);
        c.setToolTipText(tip);
        c.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        c.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
                menu.accept(m);
                if (m.getComponentCount() > 0) m.show(c, 0, c.getHeight());
            }
        });
        return c;
    }

    private static javax.swing.JMenuItem item(String text, Runnable run) {
        javax.swing.JMenuItem i = new javax.swing.JMenuItem(text);
        i.addActionListener(e -> run.run());
        return i;
    }

    /** Go to a thing, and show its wiring instead of this one's (the first part of every thing chip's menu). */
    private void thingItems(javax.swing.JPopupMenu m, TudeySceneModel.Entry t, ConfigManager cfg) {
        m.add(item("Go to " + WireModel.describe(t, cfg), () -> showTarget(t, cfg, 5f)));
        m.add(item("Show Its Wiring", () -> {
            sourceKey = t.getKey();
            _editor.setSelection(t);
            rebuild();
        }));
    }

    /** How many things a line names at most (the rest are counted). */
    private static final int LINE_MAX = 12;

    /**
     * A send's connections, a line for each signal: "signal → B, C, D". Each thing is a chip whose menu goes to it, shows its wiring, and changes,
     * times or removes the connection that reaches it. Connections with a timer, or through a marker, get lines of their own.
     */
    private void linkLines(JPanel body, final TudeySceneModel.Entry src, final WireModel.Slot slot, List<WireModel.Link> links, final TudeySceneModel scene, final ConfigManager cfg) {
        java.util.Map<String, List<WireModel.Link>> bySignal = new java.util.LinkedHashMap<>();
        for (WireModel.Link l : links) bySignal.computeIfAbsent(l.hop.signal + "\u0000" + (l.hop.timed() ? l.hop.timerText() : "") + "\u0000" + (l.via == null ? "" : l.via) + "\u0000" + (l.branch == null ? "" : l.branch), k -> new ArrayList<>()).add(l);
        boolean firstGroup = true;
        for (List<WireModel.Link> group : bySignal.values()) {
            if (!firstGroup) body.add(divider());
            firstGroup = false;
            WireModel.Link first = group.get(0);
            List<java.awt.Component> parts = new ArrayList<>();
            if (first.branch != null) {
                // sent inside a choice of the action: where, first (it is changed in the rule, not here)
                Ui.Chip b = Ui.chip(first.branch, Ui.Tone.PINK, first.branch.startsWith("random") ? Ui.Glyph.DICE : first.branch.startsWith("otherwise") ? Ui.Glyph.SWAP : Ui.Glyph.FILTER);
                b.setToolTipText("Sent only " + first.branch + ". It is part of a choice in the action: change it in the rule (Edit).");
                parts.add(b);
            }
            parts.add(Ui.chip(first.hop.signal, Ui.Tone.SIGNAL, Ui.Glyph.SIGNAL));
            if (first.hop.timed()) parts.add(Ui.chip(first.hop.timerText(), Ui.Tone.TIMER, Ui.Glyph.TIMER));
            parts.add(new JLabel(Ui.Glyph.ARROW.icon(12, Ui.Tone.NEUTRAL)));
            int named = 0, more = 0;
            int thingsFrom = parts.size();
            java.util.Map<Object, TudeySceneModel.Entry> things = new java.util.LinkedHashMap<>();
            java.util.Map<Object, List<WireModel.Link>> through = new java.util.HashMap<>();
            for (final WireModel.Link link : group) {
                final List<TudeySceneModel.Entry> hit = targets(scene, cfg, link.hop.tag, src);
                if (hit.isEmpty()) {
                    parts.add(thingChip("nothing has \u201c" + link.hop.tag + "\u201d", Ui.Tone.ERROR, "Nothing has the tag \u201c" + link.hop.tag + "\u201d. Click to change or remove the connection.", m -> linkItems(m, slot, link, scene, cfg)));
                    continue;
                }
                for (TudeySceneModel.Entry t : hit) {
                    things.putIfAbsent(t.getKey(), t);
                    through.computeIfAbsent(t.getKey(), k -> new ArrayList<>()).add(link);
                }
            }
            // things of one name (copies at one place) are one chip, counted
            java.util.Map<String, List<TudeySceneModel.Entry>> byName = new java.util.LinkedHashMap<>();
            for (TudeySceneModel.Entry t : things.values()) byName.computeIfAbsent(WireModel.describe(t, cfg), k -> new ArrayList<>()).add(t);
            for (var en : byName.entrySet()) {
                if (named >= LINE_MAX) {
                    more += en.getValue().size();
                    continue;
                }
                named++;
                final List<TudeySceneModel.Entry> same = en.getValue();
                final TudeySceneModel.Entry t = same.get(0);
                final List<WireModel.Link> via = new ArrayList<>();
                for (TudeySceneModel.Entry s : same) for (WireModel.Link l : through.get(s.getKey())) if (!via.contains(l)) via.add(l);
                Set<String> tags = new TreeSet<>();
                for (WireModel.Link l : via) tags.add(l.hop.tag);
                parts.add(thingChip(en.getKey() + (same.size() > 1 ? " \u00d7" + same.size() : ""), Ui.Tone.TAG,
                    (same.size() > 1 ? same.size() + " things of this name. " : "") + (tags.size() == 1 ? "Tag \u201c" + tags.iterator().next() + "\u201d" : "Tags " + String.join(", ", tags))
                        + ". Click for Go, its wiring, and the connection" + (via.size() > 1 ? "s" : "") + ".", m -> {
                        thingItems(m, t, cfg);
                        if (same.size() > 1) m.add(item("Select All " + same.size(), () -> _editor.setSelection(same.toArray(new TudeySceneModel.Entry[0]))));
                        for (WireModel.Link l : via) linkItems(m, slot, l, scene, cfg);
                    }));
            }
            commas(parts, thingsFrom, parts.size());
            if (more > 0) parts.add(Ui.text("+" + more + " more", Ui.Role.MUTED));
            body.add(Ui.flow(parts.toArray(new java.awt.Component[0])));
            if (first.via != null) {
                Ui.Text via = Ui.wrap("Through " + first.via + (first.sharedWith > 0 ? ", shared with " + first.sharedWith + " other connection" + (first.sharedWith == 1 ? "" : "s") + " (changing it changes " + (first.sharedWith == 1 ? "that one" : "them") + " too)." : "."), Ui.Role.SMALL, 240);
                via.setIcon(Ui.Glyph.MARKER.icon(11, Ui.Tone.NEUTRAL));
                body.add(via);
            }
        }
    }

    /** How many steps were shown as a send with what it reaches on its line (for the checks). */
    private int sendLinesShown;

    int sendLines() {
        return sendLinesShown;
    }

    /**
     * A step that sends a signal to tagged things, with its connections on the same line: "Send", the signal, "to", and a chip for each thing it
     * reaches (or, when nothing has the tag, one that offers to choose a thing or pick one in the scene to give it that tag).
     */
    private JComponent sendLine(Logic.Line l, final TudeySceneModel.Entry src, final WireModel.Slot slot, List<WireModel.Link> links, List<WireModel.Link> used,
            final TudeySceneModel scene, final ConfigManager cfg) {
        List<WireModel.Link> mine = new ArrayList<>();
        for (WireModel.Link k : links) if (!used.contains(k) && k.via == null && l.signal.equals(k.hop.signal) && l.tag.equals(k.hop.tag)) mine.add(k);
        used.addAll(mine);
        List<java.awt.Component> parts = new ArrayList<>();
        JLabel icon = new JLabel(Ui.Glyph.SIGNAL.icon(12, Ui.Tone.SIGNAL));
        parts.add(icon);
        parts.add(Ui.text("Send", Ui.Role.BODY));
        parts.add(Ui.chip(l.signal, Ui.Tone.SIGNAL, Ui.Glyph.SIGNAL));
        parts.add(Ui.text("to", Ui.Role.BODY));
        int from = parts.size();
        final WireModel.Link link = mine.isEmpty() ? null : mine.get(0);
        List<TudeySceneModel.Entry> hit = targets(scene, cfg, l.tag, src);
        if (hit.isEmpty()) {
            parts.add(thingChip("nothing has \u201c" + l.tag + "\u201d", Ui.Tone.ERROR, "Nothing has the tag \u201c" + l.tag
                + "\u201d. Click to choose a thing or pick one in the scene: it is given that tag.", m -> {
                    if (link != null) {
                        m.add(item("Choose a Thing...", () -> chooseToReach(slot, link)));
                        m.add(item("Pick a Thing in the Scene", () -> pickToReach(slot, link)));
                        linkItems(m, slot, link, scene, cfg);
                    } else {
                        javax.swing.JMenuItem i = new javax.swing.JMenuItem("Change it in the rule (Edit)");
                        i.setEnabled(false);
                        m.add(i);
                    }
                }));
        } else {
            java.util.Map<String, List<TudeySceneModel.Entry>> byName = new java.util.LinkedHashMap<>();
            for (TudeySceneModel.Entry t : hit) byName.computeIfAbsent(WireModel.describe(t, cfg), k -> new ArrayList<>()).add(t);
            int named = 0, more = 0;
            for (var en : byName.entrySet()) {
                if (named >= LINE_MAX) {
                    more += en.getValue().size();
                    continue;
                }
                named++;
                final List<TudeySceneModel.Entry> same = en.getValue();
                final TudeySceneModel.Entry t = same.get(0);
                parts.add(thingChip(en.getKey() + (same.size() > 1 ? " \u00d7" + same.size() : ""), Ui.Tone.TAG, (same.size() > 1 ? same.size() + " things of this name. " : "")
                    + "Tag \u201c" + l.tag + "\u201d. Click for Go, its wiring, and the connection.", m -> {
                        thingItems(m, t, cfg);
                        if (same.size() > 1) m.add(item("Select All " + same.size(), () -> _editor.setSelection(same.toArray(new TudeySceneModel.Entry[0]))));
                        for (WireModel.Link k : mine) linkItems(m, slot, k, scene, cfg);
                    }));
            }
            commas(parts, from, parts.size());
            if (more > 0) parts.add(Ui.text("+" + more + " more", Ui.Role.MUTED));
        }
        JComponent row = Ui.flow(parts.toArray(new java.awt.Component[0]));
        row.setBorder(BorderFactory.createEmptyBorder(0, 4 + l.depth * 14, 0, 0));
        sendLinesShown++;
        return row;
    }

    /** What the chance window gives: the signal, the things and their weights, and the weight of sending nothing. */
    static final class Chances {
        String signal;
        final List<TudeySceneModel.Entry> things = new ArrayList<>();
        float[] weights;
        float nothing;
    }

    /**
     * The window of a chance in a rule: the signal, then every thing that can be sent to, each with a box to choose it and its weight (how likely it is
     * to be the one picked, beside the others), and the weight of sending nothing. The chance of each, in percent, is kept up to date below.
     */
    private Chances askChances(TudeySceneModel.Entry near, TudeySceneModel scene, ConfigManager cfg) {
        Set<String> known = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try {
            known.addAll(WireModel.signalsInScene(scene, cfg));
        } catch (RuntimeException ignored) {
            // a list to choose from is a help, not a need
        }
        known.add("activate");
        JComboBox<String> signal = new JComboBox<>(known.toArray(new String[0]));
        signal.setEditable(true);
        signal.setSelectedItem("activate");
        List<TudeySceneModel.Entry> all = new ArrayList<>(WireModel.receivers(scene, cfg));
        float[] at = near == null ? new float[] {0, 0, 0, 0} : WireModel.bounds(near, cfg);
        all.sort(java.util.Comparator.comparingDouble(r -> {
            float[] b = WireModel.bounds(r, cfg);
            return Math.hypot((b[0] + b[2]) / 2 - (at[0] + at[2]) / 2, (b[1] + b[3]) / 2 - (at[1] + at[3]) / 2);
        }));
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(new Object[] {"", "Thing", "Tag", "Weight", "Chance"}, 0) {
            @Override
            public Class<?> getColumnClass(int c) {
                return c == 0 ? Boolean.class : c == 3 ? Float.class : String.class;
            }

            @Override
            public boolean isCellEditable(int r, int c) {
                return c == 0 || c == 3;
            }
        };
        for (TudeySceneModel.Entry r : all) {
            String tag = WireModel.tagOf(r, cfg);
            model.addRow(new Object[] {false, WireModel.describe(r, cfg), tag == null ? "(gets one)" : tag, 1f, ""});
        }
        javax.swing.JTable table = new javax.swing.JTable(model);
        table.getColumnModel().getColumn(0).setMaxWidth(28);
        table.getColumnModel().getColumn(3).setMaxWidth(70);
        table.getColumnModel().getColumn(4).setMaxWidth(70);
        javax.swing.table.TableRowSorter<javax.swing.table.DefaultTableModel> sorter = new javax.swing.table.TableRowSorter<>(model);
        table.setRowSorter(sorter);
        JTextField filter = new JTextField();
        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            void again() {
                String f = filter.getText().trim();
                sorter.setRowFilter(f.isEmpty() ? null : javax.swing.RowFilter.regexFilter("(?i)" + java.util.regex.Pattern.quote(f), 1, 2));
            }

            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                again();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                again();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                again();
            }
        });
        javax.swing.JSpinner nothing = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(0.0, 0.0, 1000.0, 1.0));
        JLabel sum = new JLabel(" ");
        boolean[] busy = {false};
        Runnable chances = () -> {
            if (busy[0]) return;
            busy[0] = true;
            try {
                double total = ((Number) nothing.getValue()).doubleValue();
                int chosen = 0;
                for (int r = 0; r < model.getRowCount(); r++) if (Boolean.TRUE.equals(model.getValueAt(r, 0))) {
                    total += ((Number) model.getValueAt(r, 3)).doubleValue();
                    chosen++;
                }
                for (int r = 0; r < model.getRowCount(); r++) {
                    boolean on = Boolean.TRUE.equals(model.getValueAt(r, 0));
                    double w = ((Number) model.getValueAt(r, 3)).doubleValue();
                    model.setValueAt(on && total > 0 ? String.format(java.util.Locale.ROOT, "%.0f%%", 100 * w / total) : "", r, 4);
                }
                double n = ((Number) nothing.getValue()).doubleValue();
                sum.setText(chosen == 0 ? "Tick the things it may send to." : chosen + " chosen. Each time the rule runs, one is picked" + (n > 0 && total > 0
                    ? String.format(java.util.Locale.ROOT, ", or nothing is sent (%.0f%%).", 100 * n / total) : "."));
            } finally {
                busy[0] = false;
            }
        };
        model.addTableModelListener(e -> {
            if (e.getColumn() != 4) chances.run();
        });
        nothing.addChangeListener(e -> chances.run());
        chances.run();
        JPanel top = new JPanel(new BorderLayout(6, 4));
        JPanel sig = new JPanel(new BorderLayout(6, 0));
        sig.add(new JLabel("Send the signal"), BorderLayout.WEST);
        sig.add(signal, BorderLayout.CENTER);
        top.add(sig, BorderLayout.NORTH);
        JPanel find = new JPanel(new BorderLayout(6, 0));
        find.add(new JLabel("to one of these, picked at random by weight. Find:"), BorderLayout.WEST);
        find.add(filter, BorderLayout.CENTER);
        top.add(find, BorderLayout.SOUTH);
        JPanel bottom = new JPanel(new BorderLayout(6, 4));
        JPanel none = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        none.add(new JLabel("Weight of sending nothing:"));
        none.add(nothing);
        bottom.add(none, BorderLayout.NORTH);
        bottom.add(sum, BorderLayout.SOUTH);
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.add(top, BorderLayout.NORTH);
        javax.swing.JScrollPane sp = new javax.swing.JScrollPane(table);
        sp.setPreferredSize(new Dimension(520, 300));
        p.add(sp, BorderLayout.CENTER);
        p.add(bottom, BorderLayout.SOUTH);
        while (true) {
            int answer = JOptionPane.showConfirmDialog(SwingUtilities.getWindowAncestor(this), p, "Send at Random (Chances)", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (answer != JOptionPane.OK_OPTION) return null;
            if (table.isEditing()) table.getCellEditor().stopCellEditing();
            Chances c = new Chances();
            Object v = signal.getEditor().getItem();
            c.signal = v == null ? "" : v.toString().trim();
            List<Float> ws = new ArrayList<>();
            for (int r = 0; r < model.getRowCount(); r++) if (Boolean.TRUE.equals(model.getValueAt(r, 0))) {
                float w = ((Number) model.getValueAt(r, 3)).floatValue();
                if (w <= 0) continue;
                c.things.add(all.get(r));
                ws.add(w);
            }
            c.weights = new float[ws.size()];
            for (int i = 0; i < ws.size(); i++) c.weights[i] = ws.get(i);
            c.nothing = ((Number) nothing.getValue()).floatValue();
            if (!c.signal.isEmpty() && !c.things.isEmpty()) return c;
            JOptionPane.showMessageDialog(SwingUtilities.getWindowAncestor(this), c.signal.isEmpty() ? "Name the signal to send." : "Tick at least one thing, with a weight above 0.");
        }
    }

    /** Adds a chance to a rule: it also sends a signal to one thing picked at random (asked in the chance window). */
    private void addChances(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, HandlerConfig[] all, int at) {
        Chances c = askChances(src, scene, cfg);
        if (c == null) return;
        done(WireModel.addRandomPick(scene, cfg, src, all, at, c.signal, c.things, c.weights, c.nothing));
    }

    /** A connection that reaches nothing: a thing chosen from the list is made to reach it (given its tag). */
    private void chooseToReach(final WireModel.Slot slot, final WireModel.Link link) {
        ConfigManager cfg = _editor.getConfigManager();
        TudeySceneModel scene = host.scene();
        Choice c = new ConnectDialog(SwingUtilities.getWindowAncestor(this), slot, link, scene, cfg, null).ask();
        if (c == null) return;
        if (c.pick) {
            pickToReach(slot, link);
            return;
        }
        if (!c.targets.isEmpty() && c.targets.get(0).entry != null) done(WireModel.reachWith(scene, cfg, slot, link, c.targets.get(0).entry));
    }

    /** A connection that reaches nothing: the thing clicked in the scene is made to reach it (given its tag). */
    private void pickToReach(final WireModel.Slot slot, final WireModel.Link link) {
        picking = chosen -> done(WireModel.reachWith(host.scene(), _editor.getConfigManager(), slot, link, chosen));
        lightUp();
        say("Click the thing that should get the tag \u201c" + link.hop.tag + "\u201d (everything outlined in green can be). Click anywhere else to cancel.");
    }

    /** The menu items for one connection: change it, its timer, remove it (when the send can be changed). */
    private void linkItems(javax.swing.JPopupMenu m, final WireModel.Slot slot, final WireModel.Link link, final TudeySceneModel scene, final ConfigManager cfg) {
        if (!slot.editable()) return;
        if (link.branch != null) {
            if (m.getComponentCount() > 0) m.addSeparator();
            javax.swing.JMenuItem i = new javax.swing.JMenuItem("Sent " + link.branch + ": change it in the rule");
            i.setEnabled(false);
            m.add(i);
            return;
        }
        if (m.getComponentCount() > 0) m.addSeparator();
        m.add(item("Change This Connection...", () -> connect(slot, link, null)));
        if (link.hop.timed()) {
            m.add(item("Change the Timer (" + link.hop.timerText() + ")...", () -> {
                int[] t = askTimer(link.hop.delay, link.hop.variance);
                if (t != null) done(WireModel.timer(scene, cfg, slot, link, t[0], t[1]));
            }));
            m.add(item("Send at Once (No Timer)", () -> done(WireModel.timer(scene, cfg, slot, link, 0, 0))));
        } else {
            m.add(item("Add a Timer...", () -> {
                int[] t = askTimer(1000, 0);
                if (t != null) done(WireModel.timer(scene, cfg, slot, link, t[0], t[1]));
            }));
        }
        m.add(item("Remove the Connection to \u201c" + link.hop.tag + "\u201d", () -> done(WireModel.remove(scene, cfg, slot, link))));
    }

    private JPanel linkRow(final TudeySceneModel.Entry src, final WireModel.Slot slot, final WireModel.Link link, final TudeySceneModel scene, final ConfigManager cfg) {
        JPanel row = Ui.clear(new JPanel(new BorderLayout(6, 0)));
        final List<TudeySceneModel.Entry> hit = targets(scene, cfg, link.hop.tag, src);
        JPanel left = Ui.stack(2);
        JLabel arrow = new JLabel(Ui.Glyph.ARROW.icon(12, Ui.Tone.NEUTRAL));
        Ui.Text to = hit.isEmpty() ? Ui.text("Nothing has this tag", Ui.Role.BODY).tone(Ui.Tone.ERROR.color())
            : Ui.text(WireModel.describe(hit.get(0), cfg) + (hit.size() > 1 ? " and " + (hit.size() - 1) + " more" : ""), Ui.Role.BODY);
        left.add(Ui.flow(Ui.chip(link.hop.signal, Ui.Tone.SIGNAL, Ui.Glyph.SIGNAL), arrow, to));
        left.add(Ui.flow(Ui.chip(link.hop.tag, hit.isEmpty() ? Ui.Tone.ERROR : Ui.Tone.TAG, Ui.Glyph.TAG),
            link.hop.timed() ? Ui.chip(link.hop.timerText(), Ui.Tone.TIMER, Ui.Glyph.TIMER) : null));
        if (link.via != null) {
            Ui.Text via = Ui.wrap("Through " + link.via + (link.sharedWith > 0 ? ", which is shared with " + link.sharedWith + " other connection" + (link.sharedWith == 1 ? "" : "s") + "; changing it changes " + (link.sharedWith == 1 ? "that one" : "them") + " too." : "."), Ui.Role.SMALL, 220);
            via.setIcon(Ui.Glyph.MARKER.icon(11, Ui.Tone.NEUTRAL));
            left.add(via);
        }
        row.add(left, BorderLayout.CENTER);
        List<JComponent> acts = new ArrayList<>();
        Ui.Flat show = Ui.icon(Ui.Glyph.GO, () -> showTarget(hit.get(0), cfg, 5f), "Move the camera to the thing this goes to.");
        show.setEnabled(!hit.isEmpty());
        acts.add(show);
        if (slot.editable()) {
            acts.add(Ui.icon(Ui.Glyph.EDIT, () -> connect(slot, link, null), "Change this connection."));
            final Ui.Flat timer = Ui.icon(Ui.Glyph.TIMER, null, link.hop.timed() ? "Timer: sent " + link.hop.timerText() + ". Click to change or remove it." : "Add a timer, so this signal is sent after a delay instead of at once.");
            timer.addActionListener(ev -> {
                if (!link.hop.timed()) {
                    int[] t = askTimer(1000, 0);
                    if (t != null) done(WireModel.timer(scene, cfg, slot, link, t[0], t[1]));
                    return;
                }
                javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
                javax.swing.JMenuItem change = new javax.swing.JMenuItem("Change the Timer...");
                change.addActionListener(e2 -> {
                    int[] t = askTimer(link.hop.delay, link.hop.variance);
                    if (t != null) done(WireModel.timer(scene, cfg, slot, link, t[0], t[1]));
                });
                javax.swing.JMenuItem off = new javax.swing.JMenuItem("Send at Once (No Timer)");
                off.addActionListener(e2 -> done(WireModel.timer(scene, cfg, slot, link, 0, 0)));
                m.add(change);
                m.add(off);
                m.show(timer, 0, timer.getHeight());
            });
            acts.add(timer);
            acts.add(Ui.icon(Ui.Glyph.TRASH, () -> done(WireModel.remove(scene, cfg, slot, link)), "Remove this connection. Anything that is no longer needed is removed with it.").danger());
        }
        row.add(Ui.actions(acts.toArray(new JComponent[0])), BorderLayout.EAST);
        row.setAlignmentX(LEFT_ALIGNMENT);
        return row;
    }

    /** Asks for a timer (seconds on the screen, milliseconds in the answer): {delay, variance}, or null when cancelled. */
    private int[] askTimer(int delay, int variance) {
        JSpinner d = new JSpinner(new SpinnerNumberModel(delay / 1000.0, 0.0, 3600.0, 0.1));
        JSpinner v = new JSpinner(new SpinnerNumberModel(variance / 1000.0, 0.0, 3600.0, 0.1));
        JPanel p = new JPanel(new java.awt.GridLayout(0, 2, 6, 4));
        p.add(new JLabel("Send it after (seconds):"));
        p.add(d);
        p.add(new JLabel("And up to this much later (seconds):"));
        p.add(v);
        int answer = JOptionPane.showConfirmDialog(SwingUtilities.getWindowAncestor(this), p, "Timer", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return null;
        return new int[]{(int) Math.round(((Number) d.getValue()).doubleValue() * 1000), (int) Math.round(((Number) v.getValue()).doubleValue() * 1000)};
    }

    /** How high a thing is in the world (the height of the elevation step it stands at; areas take the one of the tile under them). */
    private float zOf(TudeySceneModel.Entry e, TudeySceneModel scene, ConfigManager cfg) {
        return com.threerings.tudey.util.TudeySceneMetrics.getTileZ(WireModel.elevationOf(scene, e, cfg, _editor.getGrid().getElevation()));
    }

    /** What answers to a tag: props, tiles, areas ..., not the sender itself. */
    private static List<TudeySceneModel.Entry> targets(TudeySceneModel scene, ConfigManager cfg, String tag, TudeySceneModel.Entry except) {
        List<TudeySceneModel.Entry> out = new ArrayList<>();
        for (TudeySceneModel.Entry r : WireModel.tagged(scene, cfg, tag)) {
            if (except != null && r.getKey().equals(except.getKey())) continue;
            out.add(r);
        }
        return out;
    }

    /** What the clicked thing itself answers to, and who sends to it: the other half of the wiring. */
    private JPanel inputs(TudeySceneModel.Entry p, TudeySceneModel scene, ConfigManager cfg) {
        Ui.Card card = Ui.card(Ui.Tone.TAG.color());
        JPanel body = Ui.stack(4);
        Ui.Text head = Ui.text("Answers To", Ui.Role.HEADING);
        head.setIcon(Ui.Glyph.IN.icon(13, Ui.Tone.TAG));
        String tag = WireModel.tagOf(p, cfg);
        Set<String> signals = WireModel.signalsOf(p, cfg);
        if (tag == null) {
            body.add(Ui.wrap(WireModel.tagControl(p, cfg) != null ? "It has no tag yet. Wiring something to it will give it one." : "It has no tag, so nothing can be wired to it.", Ui.Role.MUTED, 280));
        }
        if (!p.getKey().equals(heardFilterOf)) { // another thing: its list starts unfiltered
            heardFilter.clear();
            heardFilterOf = p.getKey();
        }
        // who sends to the tag, and with which signals
        List<Object[]> senders = new ArrayList<>();
        java.util.Map<String, Integer> heard = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (tag != null) {
            for (TudeySceneModel.Entry s : scene.getEntries()) {
                if (!WireModel.hasConfig(s) || s.getKey().equals(p.getKey())) continue;
                for (WireModel.Slot slot : WireModel.slots(s, cfg)) {
                    for (WireModel.Hop h : slot.allSends(scene, cfg)) {
                        if (tag.equals(h.tag)) {
                            senders.add(new Object[] {s, slot, h});
                            heard.merge(h.signal, 1, Integer::sum);
                        }
                    }
                }
            }
        }
        JComponent headRow = head;
        if (tag != null) {
            headRow = Ui.flow(head, Ui.chip(tag, Ui.Tone.TAG, Ui.Glyph.TAG));
            // the signals it reacts to (and any others sent to it), each a filter of the list of senders below
            Set<String> all = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            all.addAll(signals);
            all.addAll(heard.keySet());
            JPanel list = Ui.stack(3);
            List<java.awt.Component> chips = new ArrayList<>();
            List<Ui.Toggle> toggles = new ArrayList<>();
            Runnable[] fill = new Runnable[1];
            for (String s : all) {
                int n = heard.getOrDefault(s, 0);
                boolean sent = n > 0 || ServerSignals.sent(s);
                boolean listens = signals.contains(s);
                Ui.Toggle t = Ui.toggle(s + (n > 0 ? "  " + n : ""), !listens ? Ui.Tone.NEUTRAL : sent ? Ui.Tone.SIGNAL : Ui.Tone.WARNING, heardFilter.contains(s), null);
                t.setToolTipText((listens ? (sent ? "It reacts to \u201c" + s + "\u201d, and " + (n > 0 ? n + " thing" + (n == 1 ? " sends" : "s send") + " it" : "the game sends it") : "It reacts to \u201c" + s + "\u201d, but nothing sends it yet")
                    : "\u201c" + s + "\u201d is sent to it, but it has no rule for it") + ". Click to show only the senders of this signal (click more to add them; none chosen shows all).");
                t.addActionListener(ev -> {
                    if (t.isSelected()) heardFilter.add(s);
                    else heardFilter.remove(s);
                    fill[0].run();
                });
                toggles.add(t);
                chips.add(t);
            }
            if (!chips.isEmpty()) body.add(Ui.flow(chips.toArray(new java.awt.Component[0])));
            boolean fromGame = false;
            for (String s : signals) if (ServerSignals.sent(s)) fromGame = true;
            if (senders.isEmpty()) body.add(Ui.wrap(fromGame ? "Nothing in the level sends to it. The game itself sends the signals it reacts to (for example, a control point's capture)." : "Nothing sends to it yet.", Ui.Role.MUTED, 280));
            body.add(list);
            // the senders, a line for each signal: "A, B, C → open"
            fill[0] = () -> {
                list.removeAll();
                java.util.Map<String, List<Object[]>> bySignal = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                for (Object[] o : senders) {
                    WireModel.Hop h = (WireModel.Hop) o[2];
                    if (!heardFilter.isEmpty() && !heardFilter.contains(h.signal)) continue;
                    bySignal.computeIfAbsent(h.signal + "\u0000" + (h.timed() ? h.timerText() : ""), k -> new ArrayList<>()).add(o);
                }
                for (var en : bySignal.entrySet()) {
                    if (list.getComponentCount() > 0) list.add(divider());
                    List<java.awt.Component> parts = new ArrayList<>();
                    int named = 0, more = 0;
                    Set<Object> seen = new java.util.HashSet<>();
                    java.util.Map<String, List<Object[]>> byName = new java.util.LinkedHashMap<>();
                    for (Object[] o : en.getValue()) {
                        TudeySceneModel.Entry s = (TudeySceneModel.Entry) o[0];
                        if (seen.add(s.getKey())) byName.computeIfAbsent(WireModel.describe(s, cfg), k -> new ArrayList<>()).add(o);
                    }
                    for (var bn : byName.entrySet()) {
                        if (++named > LINE_MAX) {
                            more += bn.getValue().size();
                            continue;
                        }
                        final List<Object[]> same = bn.getValue();
                        final TudeySceneModel.Entry s = (TudeySceneModel.Entry) same.get(0)[0];
                        WireModel.Slot slot = (WireModel.Slot) same.get(0)[1];
                        parts.add(thingChip(bn.getKey() + (same.size() > 1 ? " \u00d7" + same.size() : ""), Ui.Tone.NEUTRAL,
                            (same.size() > 1 ? same.size() + " things of this name. " : "") + "Sent from its \u201c" + slot.title() + "\u201d. Click for Go and its wiring.", m -> {
                                thingItems(m, s, cfg);
                                if (same.size() > 1) {
                                    List<TudeySceneModel.Entry> all2 = new ArrayList<>();
                                    for (Object[] o : same) all2.add((TudeySceneModel.Entry) o[0]);
                                    m.add(item("Select All " + same.size(), () -> _editor.setSelection(all2.toArray(new TudeySceneModel.Entry[0]))));
                                }
                            }));
                    }
                    commas(parts, 0, parts.size());
                    if (more > 0) parts.add(Ui.text("+" + more + " more", Ui.Role.MUTED));
                    String[] sigTimer = en.getKey().split("\u0000", -1);
                    parts.add(new JLabel(Ui.Glyph.ARROW.icon(12, Ui.Tone.NEUTRAL)));
                    if (!sigTimer[1].isEmpty()) parts.add(Ui.chip(sigTimer[1], Ui.Tone.TIMER, Ui.Glyph.TIMER));
                    parts.add(Ui.chip(sigTimer[0], Ui.Tone.SIGNAL, Ui.Glyph.SIGNAL));
                    list.add(Ui.flow(parts.toArray(new java.awt.Component[0])));
                }
                if (!senders.isEmpty() && bySignal.isEmpty()) list.add(Ui.text("Nothing sends the chosen signals.", Ui.Role.MUTED));
                list.revalidate();
                list.repaint();
            };
            fill[0].run();
        }
        card.add(foldable(keyOf(p, "answers"), headRow, body, senders.isEmpty() ? null : senders.size() + " connection" + (senders.size() == 1 ? "" : "s") + " in"), BorderLayout.CENTER);
        return card;
    }

    // ---- logic: what a handling marker does, as rules ----
    /** The rules of a thing that has handlers: "When ... [if ...] do ...", each to change, copy, move or take away; and a way to add one. */
    private void logic(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, List<WireModel.Slot> slots) {
        final HandlerConfig[] all = WireModel.logicOf(src, cfg);
        Ui.Flat add = Ui.primary("Add Rule", Ui.Glyph.PLUS, null, "Make it do something when something happens.");
        add.addActionListener(ev -> addRuleMenu(src, scene, cfg, add));
        JPanel head = Ui.clear(new JPanel(new BorderLayout()));
        head.add(Ui.section("Logic", all.length == 0 ? null : String.valueOf(all.length)), BorderLayout.CENTER);
        head.add(add, BorderLayout.EAST);
        head.setAlignmentX(LEFT_ALIGNMENT);
        rows.add(head);
        if (all.length == 0) {
            rows.add(Ui.empty(Ui.Glyph.BOLT, Ui.Tone.NEUTRAL, "No Rules Yet", "A rule says what to do when something happens: when it receives a signal, when the level starts, every few seconds, when a player steps in, and so on."));
            return;
        }
        for (int i = 0; i < all.length; i++) rows.add(rule(src, scene, cfg, all, i, slots));
        rulesShown = all.length;
    }

    private JPanel rule(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, HandlerConfig[] all, int i, List<WireModel.Slot> slots) {
        HandlerConfig h = all[i];
        Ui.Card card = Ui.card(Ui.Tone.ACCENT.color());
        JPanel body = Ui.stack(3);
        Ui.Text when = Ui.wrap(Logic.when(h), Ui.Role.HEADING, 180);
        when.setIcon(Ui.Glyph.BOLT.icon(13, Ui.Tone.ACCENT));
        // the rule's buttons sit beside its title, so what is under it has the whole width of the card
        JPanel head = Ui.clear(new JPanel(new BorderLayout(6, 0)));
        head.add(when, BorderLayout.CENTER);
        head.setAlignmentX(LEFT_ALIGNMENT);
        body.add(head);
        String only = Logic.only(h);
        if (only != null) body.add(line(0, Logic.Kind.IF, "Only for " + only));
        // the rule's connections, as a switch's are shown: what each signal reaches, with Go, change, timer and remove; a rule that only sends
        // signals is shown by them alone, one that does more by its steps in words and then its connections
        WireModel.Slot wired = null;
        for (WireModel.Slot s : slots) if (s instanceof WireModel.HandlerSlot && ((WireModel.HandlerSlot) s).index == i) wired = s;
        List<WireModel.Link> links = wired == null ? new ArrayList<>() : wired.links(scene, cfg);
        boolean onlySignals = wired != null && !links.isEmpty() && wired.other(scene, cfg) == null && only == null;
        List<WireModel.Link> rest = links;
        if (!onlySignals) {
            // a send to tagged things is one line with what it reaches: "Send [signal] to [thing], [thing]"; its connections are not listed again
            List<WireModel.Link> used = new ArrayList<>();
            List<Logic.Line> lines = Logic.does(Logic.action(h));
            int shown = 0;
            for (Logic.Line l : lines) {
                if (++shown > 14) {
                    body.add(Ui.text("...and " + (lines.size() - 14) + " more steps.", Ui.Role.MUTED));
                    break;
                }
                if (l.kind == Logic.Kind.SIGNAL && l.tag != null && wired != null) body.add(sendLine(l, src, wired, links, used, scene, cfg));
                else body.add(line(l.depth, l.kind, l.text));
            }
            rest = new ArrayList<>(links);
            rest.removeAll(used);
            if (!rest.isEmpty()) body.add(Ui.text("Connections", Ui.Role.SMALL));
        }
        if (wired != null && !rest.isEmpty()) linkLines(body, src, wired, rest, scene, cfg);
        linkRowsShown += links.size();
        // the rule folds to its "when" line (its buttons stay)
        body.remove(head);
        if (body.getComponentCount() > 0 && body.getComponent(0) instanceof Box.Filler) body.remove(0);
        card.add(foldable(keyOf(src, "rule " + i + " " + Logic.when(h)), head, body, links.isEmpty() ? null : links.size() + " connection" + (links.size() == 1 ? "" : "s")), BorderLayout.CENTER);
        final int at = i;
        List<JComponent> acts = new ArrayList<>();
        acts.add(Ui.icon(Ui.Glyph.EDIT, () -> editRule(src, scene, cfg, all, at, false), "Change this rule."));
        for (WireModel.Slot s : slots) if (s instanceof WireModel.HandlerSlot && ((WireModel.HandlerSlot) s).index == at) {
            final WireModel.Slot slot = s;
            acts.add(0, Ui.icon(Ui.Glyph.LINK, () -> pick(slot, null), "Make this rule send a signal to something by clicking it in the scene."));
        }
        if (h instanceof HandlerConfig.ActionHandlerConfig) acts.add(acts.size() - 1, Ui.icon(Ui.Glyph.DICE, () -> addChances(src, scene, cfg, all, at),
            "Send at random: the rule also sends a signal to one of the things you choose, picked by chance (each with a weight, and a chance of nothing)."));
        acts.add(Ui.icon(Ui.Glyph.NOTE_PAD, () -> {
            List<HandlerConfig> next = new ArrayList<>(java.util.Arrays.asList(all));
            next.add(at + 1, (HandlerConfig) all[at].clone());
            done(WireModel.setHandlers(scene, cfg, src, next.toArray(new HandlerConfig[0]), "copied a rule"));
        }, "Make a copy of this rule."));
        if (i > 0) acts.add(Ui.icon(Ui.Glyph.CHEVRON_DOWN, () -> move(src, scene, cfg, all, at, -1), "Move it up. Rules run in this order."));
        acts.add(Ui.icon(Ui.Glyph.TRASH, () -> {
            List<HandlerConfig> next = new ArrayList<>(java.util.Arrays.asList(all));
            next.remove(at);
            done(WireModel.setHandlers(scene, cfg, src, next.toArray(new HandlerConfig[0]), "removed a rule"));
        }, "Remove this rule.").danger());
        // the up button points up
        for (JComponent c : acts) if (c.getToolTipText() != null && c.getToolTipText().startsWith("Move it up")) ((Ui.Flat) c).setIcon(new Flipped(Ui.Glyph.CHEVRON_DOWN.icon(13, Ui.Tone.ACCENT)));
        head.add(Ui.actionsTop(acts.toArray(new JComponent[0])), BorderLayout.EAST);
        return card;
    }

    private void move(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, HandlerConfig[] all, int at, int by) {
        int to = at + by;
        if (to < 0 || to >= all.length) return;
        HandlerConfig[] next = all.clone();
        next[at] = all[to];
        next[to] = all[at];
        done(WireModel.setHandlers(scene, cfg, src, next, "moved a rule"));
    }

    /** An icon turned upside down. */
    private static final class Flipped implements javax.swing.Icon {
        private final javax.swing.Icon icon;

        Flipped(javax.swing.Icon icon) {
            this.icon = icon;
        }

        @Override
        public int getIconWidth() {
            return icon.getIconWidth();
        }

        @Override
        public int getIconHeight() {
            return icon.getIconHeight();
        }

        @Override
        public void paintIcon(Component c, java.awt.Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.translate(x, y + icon.getIconHeight());
            g.scale(1, -1);
            icon.paintIcon(c, g, 0, 0);
            g.dispose();
        }
    }

    /** One step of a rule: indented by how deep it is, with an icon for what it is. */
    private static JComponent line(int depth, Logic.Kind kind, String text) {
        Ui.Glyph g;
        Ui.Tone t;
        switch (kind) {
            case IF:
                g = Ui.Glyph.FILTER;
                t = Ui.Tone.PINK;
                break;
            case ELSE:
                g = Ui.Glyph.SWAP;
                t = Ui.Tone.PINK;
                break;
            case WAIT:
                g = Ui.Glyph.TIMER;
                t = Ui.Tone.TIMER;
                break;
            case SIGNAL:
                g = Ui.Glyph.SIGNAL;
                t = Ui.Tone.SIGNAL;
                break;
            case SPAWN:
                g = Ui.Glyph.SPAWN;
                t = Ui.Tone.OK;
                break;
            case VARIABLE:
                g = Ui.Glyph.VARIABLE;
                t = Ui.Tone.NOTE;
                break;
            case HARM:
                g = Ui.Glyph.SWORD;
                t = Ui.Tone.ERROR;
                break;
            case RANDOM:
                g = Ui.Glyph.DICE;
                t = Ui.Tone.TAG;
                break;
            default:
                g = Ui.Glyph.PLAY;
                t = Ui.Tone.NEUTRAL;
        }
        Ui.Text l = Ui.wrap(text, Ui.Role.BODY, Math.max(120, 230 - depth * 14));
        l.setIcon(g.icon(12, t));
        l.setBorder(BorderFactory.createEmptyBorder(0, 4 + depth * 14, 0, 0));
        return l;
    }

    /** The kinds of rule there are to start from, by what they wait for; only those the level's type allows are offered. */
    private void addRuleMenu(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, Component under) {
        javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
        ruleKinds(m::add, scene, cfg, h -> {
            HandlerConfig[] all = WireModel.logicOf(src, cfg);
            HandlerConfig[] next = java.util.Arrays.copyOf(all, all.length + 1);
            next[all.length] = h;
            editRule(src, scene, cfg, next, all.length, true);
        }, null, src);
        // the same kinds of rule, made to send a signal to one of several things picked by chance
        javax.swing.JMenu chance = new javax.swing.JMenu("Send at Random (Chances)...");
        chance.setIcon(Ui.Glyph.DICE.icon(14, Ui.Tone.ACCENT));
        ruleKinds(chance::add, scene, cfg, h -> {
            Chances c = askChances(src, scene, cfg);
            if (c == null) return;
            HandlerConfig[] all = WireModel.logicOf(src, cfg);
            HandlerConfig[] next = java.util.Arrays.copyOf(all, all.length + 1);
            next[all.length] = h;
            done(WireModel.addRandomPick(scene, cfg, src, next, all.length, c.signal, c.things, c.weights, c.nothing));
        }, null, src);
        m.addSeparator();
        m.add(chance);
        m.show(under, 0, under.getHeight());
    }

    /** What a kind of rule waits for: something any thing can wait for, something entering or leaving its shape, its being hit, a trap's state. */
    enum RuleFor { ANY, SHAPE, ACTOR, TRAP }

    private static final Object[][] KINDS = {
        {"When it receives a signal...", HandlerConfig.Signal.class, Ui.Glyph.SIGNAL, RuleFor.ANY},
        {"When the level starts", HandlerConfig.Startup.class, Ui.Glyph.PLAY, RuleFor.ANY},
        {"Every few seconds", HandlerConfig.Timer.class, Ui.Glyph.TIMER, RuleFor.ANY},
        {"When something enters it", HandlerConfig.IntersectionStart.class, Ui.Glyph.IN, RuleFor.SHAPE},
        {"When something leaves it", HandlerConfig.IntersectionStop.class, Ui.Glyph.OUT, RuleFor.SHAPE},
        {"While something touches it", HandlerConfig.Intersection.class, Ui.Glyph.AREA, RuleFor.SHAPE},
        {"The first time something enters it", com.threerings.projectx.dungeon.config.DungeonHandlerConfig.OneTimeIntersection.class, Ui.Glyph.FLAG, RuleFor.SHAPE},
        {"When something stays in it", com.threerings.projectx.dungeon.config.DungeonHandlerConfig.IdleIntersection.class, Ui.Glyph.STOP, RuleFor.SHAPE},
        {"When a variable changes", HandlerConfig.VariableChanged.class, Ui.Glyph.VARIABLE, RuleFor.ANY},
        {"When it is hit", com.threerings.projectx.dungeon.config.DungeonHandlerConfig.Damage.class, Ui.Glyph.SWORD, RuleFor.ACTOR},
        {"When its health changes", com.threerings.projectx.dungeon.config.DungeonHandlerConfig.HealthChanged.class, Ui.Glyph.HEART, RuleFor.ACTOR},
        {"When a trap changes", com.threerings.projectx.dungeon.config.DungeonHandlerConfig.TrapState.class, Ui.Glyph.WARNING, RuleFor.TRAP},
        {"When a signal starts", HandlerConfig.SignalStart.class, Ui.Glyph.SIGNAL, RuleFor.ANY},
        {"When a signal stops", HandlerConfig.SignalStop.class, Ui.Glyph.SIGNAL, RuleFor.ANY},
    };

    /**
     * Whether a kind of rule makes sense for a thing. Anything can wait for a signal, the start, a timer or a variable. Something entering, leaving or
     * touching it needs a shape: an area's own outline, a thing's footprint, a marker's spot (a rule kept in a marker for a thing watches the thing's
     * outline, not the marker's). Being hit and health need an actor that holds the rule itself (a marker cannot be hit, nor an area), and a trap's
     * state a trap that holds it.
     */
    static boolean makesSense(RuleFor what, TudeySceneModel.Entry thing, ConfigManager cfg) {
        if (what == RuleFor.ANY || what == RuleFor.SHAPE) return true;
        if (thing == null) return false;
        boolean holds = WireModel.logicOf(thing, cfg) != null && !WireModel.isMarker(thing) && !(thing instanceof TudeySceneModel.AreaEntry);
        if (!holds) return false;
        return what == RuleFor.ACTOR || WireModel.isTrap(thing, cfg);
    }

    /** The names of the kinds of rule Add Rule offers for a thing (for one of its sends, named), in the order shown (for the checks). */
    List<String> kindNames(TudeySceneModel.Entry thing, String send) {
        ConfigManager cfg = _editor.getConfigManager();
        if (thing != null && WireModel.logicOf(thing, cfg) == null) {
            WireModel.Slot only = null;
            if (send != null) for (WireModel.Slot s : WireModel.slots(thing, cfg)) if (s.title().equals(send)) only = s;
            List<String> out = new ArrayList<>();
            for (RuleChoice c : thingRules(thing, only, host.scene(), cfg)) out.add(c.label);
            return out;
        }
        javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
        ruleKinds(m::add, host.scene(), _editor.getConfigManager(), h -> { }, send, thing);
        List<String> out = new ArrayList<>();
        for (Component c : m.getComponents()) if (c instanceof javax.swing.JMenuItem) out.add(((javax.swing.JMenuItem) c).getText());
        return out;
    }

    /**
     * Adds an item for each kind of rule the level's type allows that makes sense for the thing (see {@link #makesSense}); for an area, those about its
     * shape come first. Picking one makes the rule (with an empty action) and hands it on. For one send of a thing ({@code send} its title), the signal
     * kind is "When it sends ..." instead: the rule hears that send, with nothing to ask.
     */
    private void ruleKinds(java.util.function.Consumer<javax.swing.JMenuItem> menu, TudeySceneModel scene, ConfigManager cfg, java.util.function.Consumer<HandlerConfig> chosen, String send, TudeySceneModel.Entry thing) {
        List<Object[]> kinds = new ArrayList<>(java.util.Arrays.asList(KINDS));
        if (thing instanceof TudeySceneModel.AreaEntry) kinds.sort(java.util.Comparator.comparingInt(k -> k[3] == RuleFor.SHAPE ? 0 : 1));
        com.google.common.base.Predicate<Class<?>> allowed = _editor.getTypeFilter();
        for (Object[] k : kinds) {
            Class<?> type = (Class<?>) k[1];
            if (allowed != null && !allowed.apply(type)) continue;
            if (!makesSense((RuleFor) k[3], thing, cfg)) continue;
            String label = send != null && type == HandlerConfig.Signal.class ? "When it sends \u201c" + send + "\u201d" : (String) k[0];
            javax.swing.JMenuItem item = new javax.swing.JMenuItem(label, ((Ui.Glyph) k[2]).icon(14, Ui.Tone.ACCENT));
            item.addActionListener(ev -> {
                HandlerConfig h;
                try {
                    h = (HandlerConfig) type.getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException ex) {
                    say("Could not make that rule: " + ex);
                    return;
                }
                if (h instanceof HandlerConfig.Signal) {
                    String name = send != null ? sendSignal(send) : askSignal(scene, cfg);
                    if (name == null) return;
                    ((HandlerConfig.Signal) h).name = name;
                }
                if (h instanceof HandlerConfig.Timer) ((HandlerConfig.Timer) h).interval = 5f;
                if (h instanceof HandlerConfig.ActionHandlerConfig) ((HandlerConfig.ActionHandlerConfig) h).action = WireModel.emptyAction();
                chosen.accept(h);
            });
            menu.accept(item);
        }
    }

    /** The name of a signal for a new rule: one of those in the scene, or a new one. */
    private String askSignal(TudeySceneModel scene, ConfigManager cfg) {
        Set<String> known = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try {
            known.addAll(WireModel.signalsInScene(scene, cfg));
        } catch (RuntimeException ignored) {
            // a list to choose from is a help, not a need
        }
        JComboBox<String> box = new JComboBox<>(known.toArray(new String[0]));
        box.setEditable(true);
        box.setSelectedItem(known.isEmpty() ? "go" : known.iterator().next());
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.add(new JLabel("The signal it waits for (choose one the scene uses, or type a new one):"), BorderLayout.NORTH);
        p.add(box, BorderLayout.CENTER);
        int answer = JOptionPane.showConfirmDialog(SwingUtilities.getWindowAncestor(this), p, "When It Receives a Signal", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return null;
        Object v = box.getEditor().getItem();
        String s = v == null ? "" : v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * Opens a rule in the game's own property editor (the one the editor's tools use, so it offers what this kind of level allows, and nothing else),
     * with the rule in words above it, kept up to date as it is changed. Save puts it in the scene as one step to undo.
     */
    private void editRule(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, HandlerConfig[] all, int at, boolean isNew) {
        final HandlerConfig rule = (HandlerConfig) all[at].clone();
        if (!ruleWindow(rule, isNew)) return;
        HandlerConfig[] next = all.clone();
        next[at] = rule;
        done(WireModel.setHandlers(scene, cfg, src, next, (isNew ? "added the rule: " : "changed the rule: ") + Logic.when(rule).toLowerCase(java.util.Locale.ROOT)));
    }

    /** Shows the rule window on a rule (changed in place); true when it was saved. */
    private boolean ruleWindow(HandlerConfig rule, boolean isNew) {
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(this), isNew ? "New Rule" : "Change Rule", java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        final boolean[] ok = {false};
        d.setContentPane(ruleEditor(rule, isNew, () -> {
            ok[0] = true;
            d.dispose();
        }, d::dispose));
        d.setSize(560, 640);
        d.setLocationRelativeTo(SwingUtilities.getWindowAncestor(this));
        d.setVisible(true);
        return ok[0];
    }

    /**
     * The head of the Sends section of a thing that holds no rules itself, with Add Rule: a rule for it is threaded through a new logic marker beside it,
     * the way the wiring goes through markers elsewhere. It can start from one of its outputs (when it sends that, the rule runs), or control it (the
     * rule sends it a signal it reacts to).
     */
    private JComponent sendsHead(TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg, List<WireModel.Slot> sends) {
        JPanel head = Ui.clear(new JPanel(new BorderLayout()));
        head.add(Ui.section("Sends", sends.isEmpty() ? null : String.valueOf(sends.size())), BorderLayout.CENTER);
        // each send has an Add Rule of its own (in its card); the thing's whole list is in its Rules section
        head.setAlignmentX(LEFT_ALIGNMENT);
        return head;
    }

    /**
     * Add Rule for one send of a thing that holds no rules itself: the same kinds of rule a handling marker offers, each one making it do this send
     * (its signals to its targets) when the rule's trigger happens. The rule joins the handling marker the thing already uses, or a new one beside it.
     */
    private Ui.Flat addRuleFor(TudeySceneModel.Entry src, WireModel.Slot slot, TudeySceneModel scene, ConfigManager cfg) {
        Ui.Flat add = Ui.button("Add Rule", Ui.Glyph.BOLT, null, "Make a new rule for \u201c" + slot.title() + "\u201d. It joins the rules of the handling marker it already uses, or goes in a new logic marker beside it.");
        // what this send does, in the words of what the thing is (a button pressed, a lever hit ...), then the rules any thing can have
        add.addActionListener(ev -> choiceMenu(thingRules(src, slot, scene, cfg), scene, cfg).show(add, 0, add.getHeight()));
        return add;
    }

    /** The signal a send is heard by in a rule made for it: its title as a word ("On" is "on"). */
    static String sendSignal(String title) {
        String s = title.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return s.isEmpty() ? "go" : s;
    }

    /** What the rule window holds: the rule in words (kept up to date), the game's property editor on it, and Cancel and Save. */
    JPanel ruleEditor(final HandlerConfig rule, boolean isNew, Runnable save, Runnable cancel) {
        JPanel words = Ui.stack(3);
        Runnable show = () -> {
            words.removeAll();
            Ui.Text w = Ui.wrap(Logic.when(rule), Ui.Role.HEADING, 420);
            w.setIcon(Ui.Glyph.BOLT.icon(13, Ui.Tone.ACCENT));
            words.add(w);
            String only = Logic.only(rule);
            if (only != null) words.add(line(0, Logic.Kind.IF, "Only for " + only));
            for (Logic.Line l : Logic.does(Logic.action(rule))) words.add(line(l.depth, l.kind, l.text));
            words.revalidate();
            words.repaint();
        };
        show.run();
        com.threerings.editor.swing.EditorPanel panel = new com.threerings.editor.swing.EditorPanel(_editor);
        panel.setObject(rule);
        panel.addChangeListener(ev -> SwingUtilities.invokeLater(show));
        Ui.Card preview = Ui.card(Ui.Tone.ACCENT.color());
        preview.add(words, BorderLayout.CENTER);
        JPanel north = Ui.stack(6);
        north.add(Ui.header(Ui.Glyph.BOLT, Ui.Tone.ACCENT.color(), isNew ? "New Rule" : "Change Rule",
            "Choose what it does below: Conditional for \u201cif \u2026 then\u201d, Compound for several steps, and Delayed to wait. Only what this kind of level allows is offered.", (JComponent[]) new JComponent[0]));
        // the rule in words has a height of its own (a long rule scrolls there): it never takes the room the editor below needs
        final JScrollPane words2 = Ui.scroll(preview);
        JPanel capped = new JPanel(new BorderLayout()) {
            @Override
            public java.awt.Dimension getPreferredSize() {
                java.awt.Dimension d = super.getPreferredSize();
                return new java.awt.Dimension(d.width, Math.min(d.height, 170));
            }

            @Override
            public java.awt.Dimension getMaximumSize() {
                return new java.awt.Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        capped.setOpaque(false);
        capped.add(words2, BorderLayout.CENTER);
        north.add(capped);
        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        root.add(north, BorderLayout.NORTH);
        // the game's editor has a scroll pane of its own: given the room left, it scrolls (inside another one it never learned it had grown)
        root.add(panel, BorderLayout.CENTER);
        JPanel south = Ui.clear(new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0)));
        south.add(Ui.button("Cancel", null, cancel, "Close without changing anything."));
        south.add(Ui.primary(isNew ? "Add Rule" : "Save", Ui.Glyph.CHECK, save, "Put the rule in the scene. Undo takes it back."));
        root.add(south, BorderLayout.SOUTH);
        return root;
    }

    /** Where to start when nothing is chosen: a new handling marker (a place for logic) where the camera looks. */
    private JPanel newLogicCard(TudeySceneModel scene, ConfigManager cfg) {
        Ui.Card card = Ui.card(Ui.Tone.ACCENT.color());
        JPanel body = Ui.stack(4);
        Ui.Text t = Ui.text("Logic for PvE Levels", Ui.Role.HEADING);
        t.setIcon(Ui.Glyph.BOLT.icon(13, Ui.Tone.ACCENT));
        body.add(t);
        body.add(Ui.wrap("A logic marker holds rules. When something happens (a signal, the level starting, a player stepping in, or a timer), it checks its conditions and then acts: it sends signals, spawns things, sets variables, or waits.", Ui.Role.MUTED, 280));
        body.add(Ui.flow(Ui.button("New Logic Marker", Ui.Glyph.PLUS, () -> {
            float[] at = host.lookAt();
            if (at == null) {
                say("The camera position cannot be read. Select a handling marker instead.");
                return;
            }
            WireModel.Change c = WireModel.newLogicMarker(scene, cfg, at[0], at[1], at[2]);
            host.apply(c);
            say(String.join("; ", c.notes) + ".");
            List<TudeySceneModel.Entry> made = WireModel.tagged(scene, cfg, c.tag);
            if (!made.isEmpty()) {
                sourceKey = made.get(0).getKey();
                _editor.setSelection(made.get(0));
            }
            rebuild();
        }, "Place a handling marker where the camera is looking, and show its rules.")));
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private void showTarget(TudeySceneModel.Entry target, ConfigManager cfg, float seconds) {
        float[] b = WireModel.bounds(target, cfg);
        int step = WireModel.elevationOf(host.scene(), target, cfg, _editor.getGrid().getElevation());
        host.moveCameraTo((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, com.threerings.tudey.util.TudeySceneMetrics.getTileZ(step));
        if (preview == null) preview = new Marker(_editor, 0.1f, 0.9f, 0.2f);
        preview.show(b[0], b[1], b[2], b[3], step, seconds);
    }

    private void done(WireModel.Change c) {
        if (c.isEmpty()) {
            say(c.notes.isEmpty() ? "Nothing to change." : String.join("; ", c.notes) + ".");
            return;
        }
        host.apply(c);
        say(String.join("; ", c.notes) + ".");
        rebuild();
    }

    // ---- the striped rays ----

    private static final float[] ORANGE = {1f, 0.55f, 0.1f}, CYAN = {0.2f, 0.8f, 1f}, GREEN = {0.2f, 1f, 0.3f}, PINK = {1f, 0.45f, 0.8f};

    private static float[] centre(TudeySceneModel.Entry e, ConfigManager cfg) {
        float[] b = WireModel.bounds(e, cfg);
        return new float[]{(b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f};
    }

    /** The rays of one slot: from the thing to each thing it signals; through a marker, to the marker and from there on. */
    private void addRays(List<Rays.Ray> into, TudeySceneModel.Entry src, WireModel.Slot slot, TudeySceneModel scene, ConfigManager cfg) {
        float[] from = centre(src, cfg);
        final float base = zOf(src, scene, cfg); // the rays are drawn from the height of the thing selected, each end at its own height
        TudeySceneModel.Entry via = slot.relay(scene, cfg);
        boolean toMarker = false;
        for (WireModel.Link l : slot.links(scene, cfg)) {
            float[] start = from;
            if (l.via != null && via != null) {
                float[] m = centre(via, cfg);
                if (!toMarker) into.add(new Rays.Ray(from[0], from[1], m[0], m[1], CYAN[0], CYAN[1], CYAN[2], true).between(0f, zOf(via, scene, cfg) - base));
                toMarker = true;
                start = m;
            }
            int drawnTargets = 0;
            for (TudeySceneModel.Entry t : targets(scene, cfg, l.hop.tag, src)) {
                if (++drawnTargets > 40) break; // a floor of trap tiles shares one tag: the first forty are enough to see where it is
                float[] to = centre(t, cfg);
                float startZ = l.via != null && via != null ? zOf(via, scene, cfg) - base : 0f;
                float[] c = l.branch != null ? PINK : ORANGE; // a send inside a choice (a random roll, an if) is pink: it may not happen
                into.add(new Rays.Ray(start[0], start[1], to[0], to[1], c[0], c[1], c[2], true).between(startZ, zOf(t, scene, cfg) - base));
            }
        }
    }

    /** The rays that come in: from every thing that sends to the tag of the selected one (a marker sees the switches that feed it). */
    private void addIncoming(List<Rays.Ray> into, TudeySceneModel.Entry dst, TudeySceneModel scene, ConfigManager cfg) {
        String tag = WireModel.tagOf(dst, cfg);
        if (tag == null) return;
        float[] to = centre(dst, cfg);
        for (TudeySceneModel.Entry s : scene.getEntries()) {
            if (!WireModel.hasConfig(s) || s.getKey().equals(dst.getKey())) continue;
            boolean sends = false;
            for (WireModel.Slot slot : WireModel.slots(s, cfg)) for (WireModel.Hop h : slot.allSends(scene, cfg)) if (tag.equals(h.tag)) sends = true;
            if (!sends) continue;
            float[] from = centre(s, cfg);
            into.add(new Rays.Ray(from[0], from[1], to[0], to[1], CYAN[0], CYAN[1], CYAN[2], true).between(zOf(s, scene, cfg) - zOf(dst, scene, cfg), 0f));
        }
    }

    /**
     * The rays of the rules kept for a thing in handling markers (an area's rules, say, live in a marker beside it): from the thing to the marker,
     * and from the marker to everything the rule sends to, as for the thing's own sends.
     */
    private void addRuleRays(List<Rays.Ray> into, TudeySceneModel.Entry src, TudeySceneModel scene, ConfigManager cfg) {
        final float base = zOf(src, scene, cfg);
        float[] from = centre(src, cfg);
        Set<Object> joined = new java.util.HashSet<>();
        for (WireModel.OwnRule r : WireModel.rulesFor(scene, cfg, src)) {
            float[] m = centre(r.marker, cfg);
            float mz = zOf(r.marker, scene, cfg) - base;
            if (joined.add(r.marker.getKey())) into.add(new Rays.Ray(from[0], from[1], m[0], m[1], CYAN[0], CYAN[1], CYAN[2], true).between(0f, mz));
            for (WireModel.Slot s : WireModel.slots(r.marker, cfg)) {
                if (!(s instanceof WireModel.HandlerSlot h) || h.index != r.index) continue;
                for (WireModel.Link l : s.links(scene, cfg)) {
                    int n = 0;
                    for (TudeySceneModel.Entry t : targets(scene, cfg, l.hop.tag, r.marker)) {
                        if (t.getKey().equals(src.getKey()) || ++n > 40) continue; // to the thing itself: the ray that comes in shows it
                        float[] to = centre(t, cfg);
                        float[] c = l.branch != null ? PINK : ORANGE;
                        into.add(new Rays.Ray(m[0], m[1], to[0], to[1], c[0], c[1], c[2], true).between(mz, zOf(t, scene, cfg) - base));
                    }
                }
                break;
            }
        }
    }

    private void showRays(TudeySceneModel.Entry src, List<Rays.Ray> drawn, TudeySceneModel scene, ConfigManager cfg) {
        if (rays == null) rays = new Rays(_editor);
        if (src == null || drawn.isEmpty()) {
            rays.clear();
            return;
        }
        rays.show(drawn, com.threerings.tudey.util.TudeySceneMetrics.getTileZ(WireModel.elevationOf(scene, src, cfg, _editor.getGrid().getElevation())) + 1.2f);
    }

    /** Lights up every thing in the scene that can be wired to (it has a tag or a signal): a green outline round each. */
    private void lightUp() {
        TudeySceneModel scene = host.scene();
        ConfigManager cfg = _editor.getConfigManager();
        if (lit == null) lit = new Rays(_editor);
        List<Rays.Ray> outlines = new ArrayList<>();
        if (scene != null) {
            for (TudeySceneModel.Entry e : scene.getEntries()) {
                if (!WireModel.valid(e, cfg)) continue;
                float[] b = WireModel.bounds(e, cfg);
                float z = zOf(e, scene, cfg); // at its own height, not the grid's
                outlines.add(new Rays.Ray(b[0], b[1], b[2], b[1], GREEN[0], GREEN[1], GREEN[2], false, true).at(z));
                outlines.add(new Rays.Ray(b[2], b[1], b[2], b[3], GREEN[0], GREEN[1], GREEN[2], false, true).at(z));
                outlines.add(new Rays.Ray(b[2], b[3], b[0], b[3], GREEN[0], GREEN[1], GREEN[2], false, true).at(z));
                outlines.add(new Rays.Ray(b[0], b[3], b[0], b[1], GREEN[0], GREEN[1], GREEN[2], false, true).at(z));
            }
        }
        lit.show(outlines, 0.15f);
    }

    // ---- connecting ----

    /** What the connection dialog answered. */
    private static final class Choice {
        final List<WireModel.Target> targets = new ArrayList<>();
        boolean pick;
    }

    /** Waits for a click on a thing to connect to, with everything that can be wired to lit up. */
    private void pick(final WireModel.Slot slot, final WireModel.Link edit) {
        picking = chosen -> connect(slot, edit, Collections.singletonList(chosen));
        lightUp();
        say("Click the thing to connect to (everything outlined in green can be connected). Click anywhere else to cancel.");
    }

    /** Opens the window for a new connection of a slot, or (with {@code edit}) to change one. */
    private void connect(final WireModel.Slot slot, final WireModel.Link edit, final List<TudeySceneModel.Entry> preselect) {
        ConfigManager cfg = _editor.getConfigManager();
        TudeySceneModel scene = host.scene();
        Choice c = new ConnectDialog(SwingUtilities.getWindowAncestor(this), slot, edit, scene, cfg, preselect).ask();
        if (c == null) return;
        if (c.pick) {
            pick(slot, edit);
            return;
        }
        if (edit == null) done(WireModel.add(scene, cfg, slot, c.targets));
        else done(WireModel.replace(scene, cfg, slot, edit, c.targets.get(0)));
    }

    /** The window that asks which things, and which signal. */
    private final class ConnectDialog extends JDialog {
        private final TudeySceneModel scene;
        private final ConfigManager cfg;
        private final DefaultListModel<Item> model = new DefaultListModel<>();
        private final JList<Item> list = new JList<>(model);
        private final JTextField filter = new JTextField();
        private final JTextField tag = new JTextField(14);
        private final JComboBox<String> signal = new JComboBox<>();
        private final JLabel info = new JLabel(" ");
        private final JButton ok;
        private final List<Item> all = new ArrayList<>();
        private final String keepSignal;
        private final TudeySceneModel.Entry slotOwner;
        private Choice result;

        ConnectDialog(java.awt.Window owner, WireModel.Slot slot, WireModel.Link edit, TudeySceneModel scene, ConfigManager cfg, List<TudeySceneModel.Entry> preselect) {
            super(owner, (edit == null ? "New connection from " : "Change the connection from ") + slot.title() + " of " + WireModel.describe(slot.owner(scene), cfg), ModalityType.APPLICATION_MODAL);
            this.scene = scene;
            this.cfg = cfg;
            this.keepSignal = edit == null ? null : edit.hop.signal;
            this.slotOwner = slot.owner(scene);
            ok = new JButton(edit == null ? "Add" : "Change");
            setDefaultCloseOperation(DISPOSE_ON_CLOSE);
            TudeySceneModel.Entry srcEntry = slot.owner(scene);
            float[] sb = WireModel.bounds(srcEntry, cfg);
            for (TudeySceneModel.Entry r : WireModel.receivers(scene, cfg)) {
                if (r.getKey().equals(srcEntry.getKey())) continue;
                float[] b = WireModel.bounds(r, cfg);
                float dx = (b[0] + b[2]) / 2f - (sb[0] + sb[2]) / 2f, dy = (b[1] + b[3]) / 2f - (sb[1] + sb[3]) / 2f;
                all.add(new Item(r, r, WireModel.describe(r, cfg), WireModel.tagOf(r, cfg), dx * dx + dy * dy, WireModel.isMarker(r), null));
            }
            for (java.util.Map.Entry<String, List<TudeySceneModel.Entry>> g : WireModel.tileGroups(scene, cfg).entrySet()) {
                TudeySceneModel.Entry first = g.getValue().get(0);
                float[] b = WireModel.bounds(first, cfg);
                float dx = (b[0] + b[2]) / 2f - (sb[0] + sb[2]) / 2f, dy = (b[1] + b[3]) / 2f - (sb[1] + sb[3]) / 2f;
                all.add(new Item(null, first, g.getValue().size() + " x " + WireModel.describe(first, cfg).replaceAll(" at \\(.*", ""), g.getKey(), dx * dx + dy * dy, false, g.getValue()));
            }
            all.sort(Comparator.comparingDouble(i -> i.distance));
            fill();
            list.setSelectionMode(edit == null ? ListSelectionModel.MULTIPLE_INTERVAL_SELECTION : ListSelectionModel.SINGLE_SELECTION);
            list.addListSelectionListener(ev -> {
                if (!ev.getValueIsAdjusting()) chosen();
            });
            filter.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    fill();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    fill();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    fill();
                }
            });
            signal.setEditable(true);

            JPanel left = new JPanel(new BorderLayout(0, 4));
            left.add(new JLabel(edit == null ? "Things to signal, nearest first (select several with Ctrl or Shift):" : "The thing to signal, nearest first:"), BorderLayout.NORTH);
            left.add(new JScrollPane(list), BorderLayout.CENTER);
            left.add(filter, BorderLayout.SOUTH);
            JPanel form = new JPanel();
            form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
            form.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
            form.add(new JLabel("Tag it answers to:"));
            form.add(tag);
            form.add(Box.createVerticalStrut(8));
            form.add(new JLabel("Signal to send:"));
            form.add(signal);
            form.add(Box.createVerticalStrut(8));
            form.add(info);
            form.add(Box.createVerticalStrut(8));
            JButton go = new JButton("Move Camera to It");
            go.addActionListener(ev -> {
                Item i = list.getSelectedValue();
                if (i != null) showTarget(i.rep, cfg, 60f);
            });
            form.add(go);
            for (Component k : form.getComponents()) if (k instanceof JComponent) ((JComponent) k).setAlignmentX(LEFT_ALIGNMENT);
            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, form);
            split.setResizeWeight(0.55);

            JButton pickButton = new JButton("Pick in Scene");
            pickButton.addActionListener(ev -> {
                result = new Choice();
                result.pick = true;
                dispose();
            });
            ok.addActionListener(ev -> accept());
            JButton cancel = new JButton("Cancel");
            cancel.addActionListener(ev -> dispose());
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            buttons.add(pickButton);
            buttons.add(ok);
            buttons.add(cancel);
            setLayout(new BorderLayout(6, 6));
            ((JPanel) getContentPane()).setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            add(split, BorderLayout.CENTER);
            add(buttons, BorderLayout.SOUTH);
            setPreferredSize(new Dimension(700, 400));
            pack();
            setLocationRelativeTo(owner);
            List<TudeySceneModel.Entry> want = new ArrayList<>();
            if (preselect != null) want.addAll(preselect);
            else if (edit != null) want.addAll(targets(scene, cfg, edit.hop.tag, srcEntry));
            for (TudeySceneModel.Entry w : want) {
                for (int i = 0; i < model.size(); i++) {
                    Item it = model.get(i);
                    boolean inGroup = it.group != null && it.group.stream().anyMatch(g -> g.getKey().equals(w.getKey()));
                    if (it.rep.getKey().equals(w.getKey()) || inGroup) list.addSelectionInterval(i, i);
                }
                if (edit != null) break;
            }
            if (list.getSelectedIndex() < 0 && !model.isEmpty()) list.setSelectedIndex(0);
            chosen();
        }

        Choice ask() {
            setVisible(true);
            if (preview != null) preview.hide();
            return result;
        }

        private void accept() {
            List<Item> picked = list.getSelectedValuesList();
            if (picked.isEmpty()) return;
            Object s = signal.getEditor().getItem();
            String sig = s == null ? "" : s.toString().trim();
            if (sig.isEmpty()) {
                info.setText("<html><body style='width:200px'><font color='#b00000'>Choose or type a signal first.</font></body></html>");
                return;
            }
            result = new Choice();
            for (Item i : picked) {
                // the tag typed for a single thing that has none; otherwise the model settles it (a tag made for the connection, or the thing's own)
                String t = picked.size() == 1 && i.tag == null ? tag.getText().trim() : (i.tag != null ? i.tag : "");
                result.targets.add(new WireModel.Target(i.entry, i.group != null ? i.tag : t, sig));
            }
            dispose();
        }

        private void fill() {
            String f = filter.getText().trim().toLowerCase();
            List<Item> keep = list.getSelectedValuesList();
            model.clear();
            for (Item i : all) if (f.isEmpty() || i.toString().toLowerCase().contains(f)) model.addElement(i);
            for (int k = 0; k < model.size(); k++) if (keep.contains(model.get(k))) list.addSelectionInterval(k, k);
        }

        /** A selection was made: its tag (or a fresh one), what they react to, and a marker on the first. */
        private void chosen() {
            List<Item> picked = list.getSelectedValuesList();
            ok.setEnabled(!picked.isEmpty());
            if (picked.isEmpty()) return;
            Item i = picked.get(0);
            boolean one = picked.size() == 1;
            String existing = i.tag;
            tag.setEnabled(one);
            tag.setText(one ? (existing != null ? existing : i.entry == null ? "" : WireModel.connectionTag(slotOwner, i.entry, cfg, scene, null)) : "(one is made for each connection)");
            tag.setEditable(one && existing == null && i.entry != null && WireModel.tagControl(i.entry, cfg) != null);
            String about;
            if (!one) about = picked.size() + " targets: each one gets its own tag if it has none.";
            else if (i.group != null) about = "Everything with this tag receives the signal (all " + i.group.size() + " of them).";
            else if (i.marker) about = "This is a handling marker. Sending to its tag shares the path it relays.";
            else about = existing != null ? "It already answers to this tag. (A tag shared with other things is replaced by one of its own, unless something else sends to it.)" : "It has no tag, so it will be given this one, made for the connection.";
            info.setText("<html><body style='width:200px'>" + escape(about) + "</body></html>");
            Set<String> signals = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (Item p : picked) signals.addAll(p.group != null ? WireModel.groupSignals(p.group, cfg) : WireModel.signalsOf(p.entry, cfg));
            // what it reacts to first, then every other signal of the scene and the common ones (a trigger answers to any: activate, next ...)
            DefaultComboBoxModel<String> m = new DefaultComboBoxModel<>();
            Set<String> listed = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (String s : signals) if (listed.add(s)) m.addElement(s);
            for (String s : WireModel.signalsInScene(scene, cfg)) if (listed.add(s)) m.addElement(s);
            if (keepSignal != null && listed.add(keepSignal)) m.addElement(keepSignal);
            signal.setModel(m);
            String pick = keepSignal != null ? keepSignal : signals.stream().filter(s -> s.equalsIgnoreCase("open")).findFirst().orElse(!signals.isEmpty() ? signals.iterator().next() : "activate");
            m.setSelectedItem(pick);
            float[] b = WireModel.bounds(i.rep, cfg);
            if (preview == null) preview = new Marker(_editor, 0.1f, 0.9f, 0.2f);
            preview.show(b[0], b[1], b[2], b[3], WireModel.elevationOf(scene, i.rep, cfg, _editor.getGrid().getElevation()), 120f);
        }
    }

    private static final class Item {
        /** The thing, or null for a group of tiles that share a tag. */
        final TudeySceneModel.Entry entry;
        /** What stands for it in the scene (the first tile of a group), for its place. */
        final TudeySceneModel.Entry rep;
        final String text, tag;
        final double distance;
        final boolean marker;
        final List<TudeySceneModel.Entry> group;

        Item(TudeySceneModel.Entry entry, TudeySceneModel.Entry rep, String text, String tag, double distance, boolean marker, List<TudeySceneModel.Entry> group) {
            this.entry = entry;
            this.rep = rep;
            this.group = group;
            this.text = text;
            this.tag = tag;
            this.distance = distance;
            this.marker = marker;
        }

        @Override
        public String toString() {
            return (marker ? "Path: " : group != null ? "Tiles: " : "") + text + (tag == null ? "   (no tag)" : "   [" + tag + "]");
        }
    }

    // ---- the tool bar icon ----

    /** A drawn icon: two connectors joined by a wire. */
    static ImageIcon icon() {
        ImageIcon icon = new ImageIcon(image(false));
        icon.setDescription("skmods.wire"); // the dark looks know it by this: they swap in the picture made for a dark panel
        return icon;
    }

    /** The icon's picture; for a dark panel its dark boxes are a bit brighter (the dots and the wire are as they are). */
    static BufferedImage image(boolean dark) {
        BufferedImage img = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(230, 150, 30));
        g.draw(new CubicCurve2D.Float(6, 17, 6, 6, 18, 18, 18, 7));
        g.setColor(dark ? new Color(88, 88, 100) : new Color(60, 60, 70));
        g.fillRoundRect(2, 15, 8, 6, 3, 3);
        g.fillRoundRect(14, 3, 8, 6, 3, 3);
        g.setColor(new Color(220, 220, 230));
        g.fillOval(4, 17, 2, 2);
        g.fillOval(7, 17, 2, 2);
        g.fillOval(16, 5, 2, 2);
        g.fillOval(19, 5, 2, 2);
        g.dispose();
        return img;
    }
}
