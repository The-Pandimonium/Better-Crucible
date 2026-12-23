package dev.skmods.editor;

import com.threerings.tudey.data.TudeySceneModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * The "Replace" tool, in three steps that read top to bottom. <b>1 Replace this</b>: choose what to replace from what the scene uses (type to narrow the list),
 * or click a thing in the scene, or use what is selected. <b>2 With this</b>: choose what to put there from the configurations of the same kind (type to narrow
 * the list), or click a thing in the scene to use its configuration. <b>3 Where</b>: everywhere, or only in the selection. The things that would change are
 * outlined in coral as soon as both are chosen, and a line says how many; <b>Replace</b> makes the change (one step to undo).
 * <b>Delete all</b> needs only step 1: it deletes every thing that uses what was chosen (everywhere, or only in the selection) instead of replacing it,
 * and is one step to undo as well.
 */
final class ReplaceTool extends PanelTool {
    private static final class Item {
        final SceneTools.Used used;
        final TudeySceneModel.Entry sample;

        Item(SceneTools.Used used, TudeySceneModel.Entry sample) {
            this.used = used;
            this.sample = sample;
        }

        @Override
        public String toString() {
            return used.kind + ":  " + used.name + "   (" + used.count + ")";
        }
    }

    /** A list that says why it is empty. */
    private static final class HintList<T> extends JList<T> {
        private final java.util.function.Supplier<String> hint;

        HintList(javax.swing.ListModel<T> model, java.util.function.Supplier<String> hint) {
            super(model);
            this.hint = hint;
        }

        @Override
        protected void paintComponent(java.awt.Graphics g) {
            super.paintComponent(g);
            if (getModel().getSize() > 0) return;
            g.setColor(java.awt.Color.GRAY);
            int y = 18;
            for (String line : hint.get().split("\n")) {
                g.drawString(line, 8, y);
                y += 16;
            }
        }
    }

    private final JTextField fromFilter = new JTextField(14);
    private final DefaultListModel<Item> fromModel = new DefaultListModel<>();
    private final JList<Item> fromList = new HintList<>(fromModel, () -> "The scene has nothing that can be replaced.");
    /** The picker of step 2: the editor's own configuration tree (as in the Place and Tiles tools) for the kind of thing chosen in step 1. */
    private final JPanel toHost = new JPanel(new BorderLayout());
    private com.threerings.config.swing.ConfigTree toTree;
    private String toChosen;
    private final JRadioButton everywhere = new JRadioButton("Everywhere in the scene", true), inSelection = new JRadioButton("Only in the selection");
    private final JCheckBox keep = new JCheckBox("Keep the tag and the settings of each thing", true);
    private final JLabel preview = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final JButton replaceButton, deleteButton;
    private final JButton pickFrom, pickTo;
    private List<Item> allFrom = new ArrayList<>();
    private Consumer<TudeySceneModel.Entry> picking;
    private boolean loading;

    ReplaceTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor, host, "Replace", "Replace: give everything that uses one configuration another one", Colors.REPLACE,
            "<b>1.</b> Choose what to replace: pick it from the list (Shift chooses a run of them, Ctrl one more or one less), click it in the scene, or use the selection (all it uses). "
+ "<b>2.</b> Choose the replacement in the same configuration tree that the Place and Tiles tools use (it always shows the kind of thing chosen in step 1: props, tiles, actors, areas and so on), or click a thing in the scene. "
+ "<b>3.</b> Choose where: everywhere, or only in the selection. The things that would change are outlined in <font color='" + Colors.css(Colors.REPLACE) + "'><b>coral</b></font>, with a count. "
+ "<b>Replace</b> applies the change and Undo reverses it. Positions and rotations stay the same. "
+ "To <b>delete</b> instead, choose only what to replace (step 1) and press <b>Delete all</b>: every thing that uses it is removed (everywhere, or only in the selection), and Undo brings them back.");
        fromList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION); // Shift chooses a run of them, Ctrl one more (or one less)
        fromList.addListSelectionListener(ev -> {
            if (!ev.getValueIsAdjusting() && !loading) fromChosen();
        });
        listen(fromFilter, this::filterFrom);
        showHint("First choose what to replace in step 1,<br>or click a thing in the scene.");
        ButtonGroup scope = new ButtonGroup();
        scope.add(everywhere);
        scope.add(inSelection);
        everywhere.addActionListener(ev -> refreshPreview());
        inSelection.addActionListener(ev -> refreshPreview());
        keep.addActionListener(ev -> refreshPreview());
        pickFrom = button("Click a thing", () -> pick(this::pickedFrom, pickFromButton()), "Click a thing in the scene: what it uses is what is replaced");
        pickTo = button("Click a thing", () -> pick(this::pickedTo, pickToButton()), "Click a thing in the scene: what it uses is what it is replaced with");
        replaceButton = button("Replace", this::replace, "Make the replacement (it can be undone)");
        replaceButton.setEnabled(false);
        deleteButton = button("Delete all", this::deleteThem, "Delete everything chosen in step 1 from the scene (or from the selection) instead of replacing it. Undo brings it back");
        deleteButton.setForeground(new java.awt.Color(150, 0, 20));
        deleteButton.setEnabled(false);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.add(step("1  Replace this", fromFilter, fromList, 110, pickFrom, button("Use the selection", this::useSelection, "Replace what the selected thing uses: every thing in the scene that uses it, unless step 3 says only in the selection")));
        body.add(toStep());
        JPanel where = new JPanel();
        where.setLayout(new BoxLayout(where, BoxLayout.Y_AXIS));
        where.setBorder(BorderFactory.createTitledBorder("3  Where"));
        where.add(everywhere);
        where.add(inSelection);
        where.add(keep);
        body.add(where);
        JPanel acts = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        acts.add(replaceButton);
        acts.add(deleteButton);
        JPanel more = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        more.add(button("Show what changes", () -> refreshPreview(), "Outline the things that would change"));
        more.add(button("Refresh", this::load, "Read what the scene uses again"));
        acts.setAlignmentX(LEFT_ALIGNMENT);
        more.setAlignmentX(LEFT_ALIGNMENT);
        JPanel bottom = new JPanel();
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        bottom.add(acts);
        bottom.add(more);
        JPanel south = new JPanel(new BorderLayout());
        south.add(preview, BorderLayout.NORTH);
        south.add(bottom, BorderLayout.CENTER);
        south.add(status, BorderLayout.SOUTH);
        JScrollPane scroll = new JScrollPane(body);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setPreferredSize(new java.awt.Dimension(350, 330));
        add(scroll, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);
        for (JLabel l : new JLabel[] {preview, status}) l.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
    }

    private JButton pickFromButton() {
        return pickFrom;
    }

    private JButton pickToButton() {
        return pickTo;
    }

    private JPanel toStep() {
        JPanel p = new JPanel(new BorderLayout(0, 2));
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("2  With this"), BorderFactory.createEmptyBorder(0, 2, 2, 2)));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        top.add(pickTo);
        p.add(top, BorderLayout.NORTH);
        toHost.setPreferredSize(new java.awt.Dimension(320, 240));
        p.add(toHost, BorderLayout.CENTER);
        p.setAlignmentX(LEFT_ALIGNMENT);
        return p;
    }

    private void showHint(String html) {
        toHost.removeAll();
        JLabel l = new JLabel("<html>" + html + "</html>");
        l.setForeground(java.awt.Color.GRAY);
        l.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        l.setVerticalAlignment(JLabel.TOP);
        toHost.add(l, BorderLayout.CENTER);
        toHost.revalidate();
        toHost.repaint();
    }

    /** The picker for the kind of thing that is replaced: every configuration of that kind, in the tree the editor uses, with its filter. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void rebuildTo(Item from) {
        if (toTree != null) {
            toTree.dispose();
            toTree = null;
        }
        toChosen = null;
        if (from == null) {
            showHint("First choose what to replace in step 1,<br>or click a thing in the scene.");
            return;
        }
        try {
            Class type = WireModel.cls(from.sample);
            com.threerings.config.ConfigGroup[] groups = cfg().getGroups(type);
            toTree = new com.threerings.config.swing.ConfigTree(groups);
            com.threerings.config.swing.ConfigTreeFilterPanel filter = new com.threerings.config.swing.ConfigTreeFilterPanel(_editor.getMessageManager());
            com.google.common.base.Predicate hidden = _editor.getChoosingFilter(type);
            if (hidden != null) filter.addHiddenConstraint(hidden);
            filter.setTree(toTree);
            final com.threerings.config.swing.ConfigTree tree = toTree;
            tree.addTreeSelectionListener(ev -> {
                com.threerings.config.swing.ConfigTreeNode node = tree.getSelectedNode();
                toChosen = node == null || node.getConfig() == null ? null : node.getName();
                if (!loading) refreshPreview();
            });
            JScrollPane pane = new JScrollPane(tree);
            toHost.removeAll();
            toHost.add(filter, BorderLayout.NORTH);
            toHost.add(pane, BorderLayout.CENTER);
            toHost.revalidate();
            toHost.repaint();
        } catch (RuntimeException | LinkageError ex) {
            System.err.println("[editor] could not build the configuration picker: " + ex);
            showHint("There are no configurations of this kind to choose from.");
        }
    }

    private JPanel step(String title, JTextField filter, JList<?> list, int height, JButton pick, JButton extra) {
            JPanel p = new JPanel(new BorderLayout(0, 2));
            p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder(title), BorderFactory.createEmptyBorder(0, 2, 2, 2)));
            JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            top.add(new JLabel("Filter:"));
            top.add(filter);
            top.add(pick);
            if (extra != null) top.add(extra);
            JScrollPane s = new JScrollPane(list);
            s.setPreferredSize(new java.awt.Dimension(320, height));
            p.add(top, BorderLayout.NORTH);
            p.add(s, BorderLayout.CENTER);
            p.setAlignmentX(LEFT_ALIGNMENT);
            return p;
        }

        private static void listen(JTextField f, Runnable r) {
            f.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    r.run();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    r.run();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    r.run();
                }
            });
        }

        @Override
        public void activate() {
            super.activate();
            SwingUtilities.invokeLater(this::load);
        }

        @Override
        public void deactivate() {
            super.deactivate();
            picking = null;
            pickFrom.setText("Click a thing");
            pickTo.setText("Click a thing");
        }

        // ---- choosing in the scene ----

        private void pick(Consumer<TudeySceneModel.Entry> then, JButton button) {
            if (picking != null) { // pressed again: cancelled
                picking = null;
                pickFrom.setText("Click a thing");
                pickTo.setText("Click a thing");
                say(status, " ", false);
                return;
            }
            picking = then;
            button.setText("Cancel");
            say(status, "Click a thing in the scene ...", false);
        }

        @Override
        public void mousePressed(MouseEvent e) {
            if (picking == null || !_editor.isMainAction(e)) return;
            TudeySceneModel.Entry thing = _editor.getMouseEntry();
            if (thing == null || !WireModel.hasConfig(thing)) return;
            Consumer<TudeySceneModel.Entry> c = picking;
            picking = null;
            pickFrom.setText("Click a thing");
            pickTo.setText("Click a thing");
            c.accept(thing);
        }

        private void pickedFrom(TudeySceneModel.Entry thing) {
            selectFrom(SceneTools.kindOf(thing), SceneTools.configName(thing));
        }

        private void pickedTo(TudeySceneModel.Entry thing) {
            List<Item> from = chosen();
            if (from.isEmpty()) {
                say(status, "Choose what to replace first (step 1).", true);
                return;
            }
            if (oneType(from) == null) {
                say(status, "What is chosen in step 1 is of different kinds: choose things of one kind to replace them.", true);
                return;
            }
            if (!sameType(from.get(0).sample, thing)) {
                say(status, "That is not the same kind of thing as what is replaced.", true);
                return;
            }
            selectTo(SceneTools.configName(thing));
        }

        private static boolean sameType(TudeySceneModel.Entry a, TudeySceneModel.Entry b) {
            try {
                return WireModel.cls(a) == WireModel.cls(b);
            } catch (RuntimeException ex) {
                return false;
            }
        }

        /** What step 1 has chosen (one, or more with Shift and Ctrl). */
        private List<Item> chosen() {
            return fromList.getSelectedValuesList();
        }

        /** The configuration type all the chosen share, or null when they are of different types (only Delete all works on those). */
        private static Class<?> oneType(List<Item> items) {
            Class<?> type = null;
            for (Item it : items) {
                Class<?> t;
                try {
                    t = WireModel.cls(it.sample);
                } catch (RuntimeException ex) {
                    return null;
                }
                if (type == null) type = t;
                else if (type != t) return null;
            }
            return type;
        }

        private static String key(Item it) {
            return it.used.kind + "|" + it.used.name;
        }

        private void useSelection() {
            // every configuration the selected things use: one thing selected chooses what it uses, more choose all of theirs
            java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
            for (TudeySceneModel.Entry e : host.selection()) if (WireModel.hasConfig(e)) keys.add(SceneTools.kindOf(e) + "|" + SceneTools.configName(e));
            if (keys.isEmpty()) {
                say(status, "Nothing that can be replaced is selected.", true);
                return;
            }
            // only what to replace: where stays as chosen (Everywhere by default), so every thing that uses it is replaced, not only the one selected
            fromFilter.setText("");
            choose(keys);
            refreshPreview();
        }

        private void selectFrom(String kind, String name) {
            fromFilter.setText("");
            choose(java.util.Set.of(kind + "|" + name));
        }

        /** Chooses in step 1 the items with these keys (kind|name), and shows the first. */
        private void choose(java.util.Set<String> keys) {
            List<Integer> at = new ArrayList<>();
            for (int i = 0; i < fromModel.size(); i++) if (keys.contains(key(fromModel.get(i)))) at.add(i);
            int[] idx = new int[at.size()];
            for (int i = 0; i < idx.length; i++) idx[i] = at.get(i);
            fromList.setSelectedIndices(idx);
            if (idx.length > 0) fromList.ensureIndexIsVisible(idx[0]);
        }

        private void selectTo(String name) {
            toChosen = name;
            if (toTree != null) toTree.setSelectedNode(name);
            refreshPreview();
        }

        // ---- the lists ----

        @Override
        public void sceneChanged(TudeySceneModel scene) {
            super.sceneChanged(scene);
            // another scene (a tab switched to, a level opened or made): what it uses, at once (what was chosen stays chosen where this one uses it too);
            // only while the tool is shown (choosing it reads the lists anyway): reading them takes a moment in a large scene
            if (isShowing()) SwingUtilities.invokeLater(this::load);
        }

        /** The scene the lists are of, and what was chosen in each other scene (each tab keeps its own). */
        private TudeySceneModel shown;
        private final List<Object[]> perScene = new ArrayList<>(); // {a weak reference to the scene, what was chosen, the replacement}: by the scene itself (a scene's equals is its content)

        private Object[] savedFor(TudeySceneModel scene) {
            perScene.removeIf(s -> ((java.lang.ref.WeakReference<?>) s[0]).get() == null); // (closed tabs)
            for (Object[] s : perScene) if (((java.lang.ref.WeakReference<?>) s[0]).get() == scene) return s;
            return null;
        }

        /** The type of what the tree in step 2 shows. */
        private Class<?> treeType;

        @SuppressWarnings("unchecked")
        private void load() {
            TudeySceneModel scene = scene();
            if (scene == null) return;
            java.util.Set<String> was = new java.util.HashSet<>();
            for (Item it : chosen()) was.add(key(it));
            String toWas = toChosen;
            if (scene != shown) { // another scene (tab): what was chosen is kept for the one left, and what was chosen in this one comes back
                if (shown != null) {
                    Object[] old = savedFor(shown);
                    if (old != null) perScene.remove(old);
                    perScene.add(new Object[] {new java.lang.ref.WeakReference<>(shown), was, toWas});
                }
                Object[] saved = savedFor(scene);
                was = saved == null ? new java.util.HashSet<>() : (java.util.Set<String>) saved[1];
                toWas = saved == null ? null : (String) saved[2];
                shown = scene;
            }
            loading = true;
            try {
                allFrom = new ArrayList<>();
                for (SceneTools.Used u : SceneTools.usedConfigs(scene)) {
                    TudeySceneModel.Entry sample = null;
                    for (TudeySceneModel.Entry e : scene.getEntries()) {
                        if (u.kind.equals(SceneTools.kindOf(e)) && u.name.equals(SceneTools.configName(e))) {
                            sample = e;
                            break;
                        }
                    }
                    if (sample != null) allFrom.add(new Item(u, sample));
                }
                fromModel.clear();
                for (Item it : allFrom) if (matches(it.used.kind + " " + it.used.name, fromFilter.getText())) fromModel.addElement(it);
                choose(was);
            } finally {
                loading = false;
            }
            fromChosen();
            if (toWas != null && toTree != null && !chosen().isEmpty()) { // the replacement chosen stays, where the tree (of what is still chosen) has it
                toTree.setSelectedNode(toWas);
                com.threerings.config.swing.ConfigTreeNode n = toTree.getSelectedNode();
                toChosen = n != null && toWas.equals(n.getName()) ? toWas : null;
                refreshPreview();
            }
        }

        private void filterFrom() {
            java.util.Set<String> keep = new java.util.HashSet<>();
            for (Item it : chosen()) keep.add(key(it));
            boolean was = loading;
            loading = true;
            try {
                fromModel.clear();
                for (Item it : allFrom) if (matches(it.used.kind + " " + it.used.name, fromFilter.getText())) fromModel.addElement(it);
                choose(keep);
            } finally {
                loading = was;
            }
        }

        private static boolean matches(String text, String filter) {
            String t = text.toLowerCase(Locale.ROOT);
            for (String w : filter.toLowerCase(Locale.ROOT).trim().split("\\s+")) if (!w.isEmpty() && !t.contains(w)) return false;
            return true;
        }

        /** What is to be replaced was chosen: the list of what it could be replaced with is that of its kind (when all chosen are of one). */
        private void fromChosen() {
            List<Item> from = chosen();
            Class<?> type = from.isEmpty() ? null : oneType(from);
            if (from.size() > 1 && type == null) {
                rebuildTo(null);
                showHint("What is chosen is of different kinds (" + kinds(from) + "):<br>choose things of one kind to replace them,<br>or press Delete all to remove them all.");
            } else if (type == null || type != treeType || toTree == null) rebuildTo(from.isEmpty() ? null : from.get(0)); // one more of the same kind: the tree and what it has chosen stay
            treeType = toTree == null ? null : type;
            refreshPreview();
        }

        private static String kinds(List<Item> items) {
            java.util.TreeSet<String> k = new java.util.TreeSet<>();
            for (Item it : items) k.add(it.used.kind);
            return String.join(", ", k);
        }

        // ---- what would change ----

        private Set<Object> scopeKeys() {
            return inSelection.isSelected() ? SceneTools.keysOf(host.selection()) : null;
        }

        /** The things that use what is chosen (in the scene, or in the selection), but not those that already use {@code to}. */
        private List<TudeySceneModel.Entry> users(List<Item> from, String to) {
            List<TudeySceneModel.Entry> out = new ArrayList<>();
            Set<Object> only = scopeKeys();
            for (Item it : from) if (!it.used.name.equals(to)) out.addAll(SceneTools.usersOf(scene(), it.used.kind, it.used.name, only));
            return out;
        }

        /** "tile", "tiles", or "things" when they are of different kinds. */
        private static String noun(List<Item> from, int n) {
            String k = kinds(from);
            return (k.contains(",") ? "thing" : k) + (n == 1 ? "" : "s");
        }

        private static String names(List<Item> from) {
            return from.size() == 1 ? from.get(0).used.name : from.size() + " chosen configurations";
        }

        private void refreshPreview() {
            if (loading) return;
            List<Item> from = chosen();
            boolean one = oneType(from) != null;
            String to = toChosen;
            if (to != null && from.size() == 1 && to.equals(from.get(0).used.name)) to = null;
            replaceButton.setEnabled(false);
            deleteButton.setEnabled(false);
            if (from.isEmpty()) {
                say(preview, "Choose what to replace (step 1); Shift or Ctrl chooses more.", false);
                mark(new ArrayList<>(), 1f);
                return;
            }
            List<TudeySceneModel.Entry> all = users(from, null);
            deleteButton.setEnabled(!all.isEmpty());
            if (!one) {
                say(preview, all.size() + " " + noun(from, all.size()) + " use " + names(from) + ". They are of different kinds: press Delete all to remove "
                    + (all.size() == 1 ? "it" : "them") + ", or choose things of one kind to replace them.", false);
                mark(all, 120f);
                return;
            }
            List<TudeySceneModel.Entry> users = to == null ? all : users(from, to);
            if (to == null) {
                say(preview, all.size() + " " + noun(from, all.size()) + " use " + names(from) + ". Choose what to put there (step 2)"
                    + (all.isEmpty() ? "." : ", or press Delete all to remove " + (all.size() == 1 ? "it" : "them") + "."), false);
            } else if (users.isEmpty()) {
                say(preview, inSelection.isSelected() ? "Nothing in the selection uses " + names(from) + "." : "Nothing uses it.", true);
            } else {
                say(preview, users.size() + " " + noun(from, users.size()) + " will change from  " + names(from) + "  to  " + to + ".", false);
                replaceButton.setEnabled(true);
            }
            mark(users, 120f);
        }

        /** Deletes what step 1 chose (in the scene or in the selection) instead of replacing it: one step to undo. */
        private void deleteThem() {
            List<Item> from = chosen();
            if (from.isEmpty()) return;
            Set<Object> only = scopeKeys();
            int count = users(from, null).size();
            if (count == 0) return;
            String what = noun(from, count);
            if (count > 25 && JOptionPane.showConfirmDialog(this, "Delete " + count + " " + what + " that use\n" + names(from) + "\n"
                    + (inSelection.isSelected() ? "in the selection" : "from the whole scene") + "?\n(Undo brings them back.)", "Delete all", JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
            try {
                WireModel.Change c = new WireModel.Change();
                for (Item it : from) WireModel.merge(c, SceneTools.remove(scene(), it.used.kind, it.used.name, only));
                if (!c.isEmpty()) host.apply(c);
                int n = c.removed.size();
                say(status, n == 0 ? "Nothing to delete." : "deleted " + n + " " + what + " that used " + names(from) + " (Undo takes it back)", c.isEmpty());
            } catch (RuntimeException ex) {
                say(status, "Could not delete: " + ex, true);
                ex.printStackTrace();
            }
            SwingUtilities.invokeLater(this::load);
        }

        private void replace() {
            List<Item> from = chosen();
            String to = toChosen;
            if (from.isEmpty() || to == null || oneType(from) == null) return;
            Set<Object> only = scopeKeys();
            int count = users(from, to).size();
            if (count == 0) return;
            if (count > 500 && JOptionPane.showConfirmDialog(this, "Replace " + names(from) + "\nby " + to + "\nin " + count + " things?", "Replace", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            try {
                WireModel.Change c = new WireModel.Change();
                int n = 0;
                for (Item it : from) {
                    if (it.used.name.equals(to)) continue;
                    WireModel.Change one = SceneTools.replace(scene(), cfg(), it.used.name, to, keep.isSelected(), only);
                    String no = one.notes.stream().filter(s -> s.startsWith("there is no")).findFirst().orElse(null);
                    if (no != null) {
                        say(status, "Could not replace: " + no, true);
                        return;
                    }
                    n += one.updated.size();
                    WireModel.merge(c, one);
                }
                if (!c.isEmpty()) host.apply(c);
                say(status, c.isEmpty() ? "Nothing to replace." : "replaced " + names(from) + " by " + to + " in " + n + " thing" + (n == 1 ? "" : "s") + " (Undo takes it back)", c.isEmpty());
            } catch (RuntimeException ex) {
                say(status, "Could not replace: " + ex, true);
                ex.printStackTrace();
            }
            SwingUtilities.invokeLater(this::load);
        }
    }
