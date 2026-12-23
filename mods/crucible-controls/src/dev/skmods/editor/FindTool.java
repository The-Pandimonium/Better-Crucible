package dev.skmods.editor;

import com.threerings.tudey.data.TudeySceneModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * The "Find" tool: type what you look for (words of a configuration's name, a tag, a signal, a layer, a place such as "(12, 40)") and it lists every
 * thing of the scene that has all of them. The search runs a little at a time, so the editor stays alive while it looks through a large scene, and the
 * list is a plain list, so thousands of results cost nothing. What is chosen in the list is marked in the scene as it is chosen.
 */
final class FindTool extends PanelTool {
    private static final String[] KINDS = {"Everything", "Tiles", "Props", "Areas", "Paths", "Globals"};
    private static final String[] KEYS = {"", "tile", "prop", "area", "path", "global"};

    private final JTextField query = new JTextField(14);
    private final Ui.Toggle[] kinds = new Ui.Toggle[KINDS.length];
    private final DefaultListModel<SceneTools.Hit> model = new DefaultListModel<>();
    private final JList<SceneTools.Hit> list = new JList<>(model) {
        @Override
        public java.awt.Color getBackground() {
            return Ui.panel(); // follows dark mode
        }
    };
    private final Ui.Status status = new Ui.Status();
    private int kindIndex;
    private SceneTools.Cache cache = new SceneTools.Cache();
    private SceneTools.Search search;
    private final Timer worker = new Timer(1, ev -> work());

    FindTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor, host, "Find", "Find: Search the scene by name, tag, signal, or place, then go to the results or select them.", Colors.FIND,
            "Type one or more words and press Enter. The list shows every thing that matches <b>all</b> of the words in its kind, configuration, tags, signals, layer or place (for example, \"door 12\"). "
+ "Choose a result to outline it in <font color='" + Colors.css(Colors.FIND) + "'><b>aqua</b></font>. <b>Go</b> moves the camera there (or double-click it). <b>Select</b> selects it, and <b>Select All</b> selects every result.");
        list.setCellRenderer(new HitRenderer());
        list.setFixedCellHeight(40);
        list.setOpaque(false);
        list.addListSelectionListener(ev -> {
            if (!ev.getValueIsAdjusting()) showChosen();
        });
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) go();
            }
        });
        JPanel north = Ui.stack(5);
        north.add(Ui.header(Ui.Glyph.SEARCH, Ui.of(Colors.FIND), "Find", "Everything in the scene that matches all the words."));
        JPanel search = Ui.clear(new JPanel(new BorderLayout(6, 0)));
        search.add(new JLabel(Ui.Glyph.SEARCH.icon(14, Ui.Tone.NEUTRAL)), BorderLayout.WEST);
        search.add(query, BorderLayout.CENTER);
        search.add(Ui.primary("Find", Ui.Glyph.SEARCH, this::start, "Look for the words in the scene."), BorderLayout.EAST);
        search.setAlignmentX(LEFT_ALIGNMENT);
        search.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, search.getPreferredSize().height));
        query.setToolTipText("Words from a name, a tag, a signal, a layer, or a place (such as 12, 40).");
        north.add(search);
        for (int i = 0; i < KINDS.length; i++) {
            final int k = i;
            kinds[i] = Ui.toggle(KINDS[i], Ui.Tone.ACCENT, i == 0, null);
            kinds[i].addActionListener(ev -> {
                kindIndex = k;
                for (int j = 0; j < kinds.length; j++) kinds[j].setSelected(j == k);
                start();
            });
        }
        north.add(Ui.flow(kinds));
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setViewport(new javax.swing.JViewport() {
            @Override
            public java.awt.Color getBackground() {
                return Ui.panel();
            }
        });
        scroll.setViewportView(list);
        scroll.setPreferredSize(new java.awt.Dimension(340, 200));
        JPanel south = Ui.stack(4);
        south.add(Ui.flow(Ui.button("Go", Ui.Glyph.GO, this::go, "Move the camera to the chosen result (or double-click it)."),
            Ui.button("Select", Ui.Glyph.SELECT, () -> select(chosen()), "Select the chosen results in the editor."),
            Ui.button("Select All", Ui.Glyph.SELECT, () -> select(all()), "Select every result in the editor.")));
        south.add(status);
        add(north, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);
        query.addActionListener(ev -> start());
        worker.setRepeats(true);
        status.say("Type what to look for and press Enter.", null);
    }

    /** A result as a small card: an icon for its kind, its name, and what else it has (tags, place) under it. */
    private static final class HitRenderer extends JPanel implements javax.swing.ListCellRenderer<SceneTools.Hit> {
        private final JLabel icon = new JLabel();
        private final Ui.Text title = Ui.text("", Ui.Role.BODY), detail = Ui.text("", Ui.Role.SMALL);
        private boolean chosen;

        HitRenderer() {
            super(new BorderLayout(8, 0));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
            JPanel text = Ui.stack(0);
            text.add(title);
            text.add(detail);
            add(icon, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
        }

        @Override
        public java.awt.Component getListCellRendererComponent(JList<? extends SceneTools.Hit> l, SceneTools.Hit h, int index, boolean sel, boolean focus) {
            chosen = sel;
            String kind = h.kind.toLowerCase();
            Ui.Glyph g = kind.startsWith("tile") ? Ui.Glyph.LAYERS : kind.startsWith("area") ? Ui.Glyph.AREA : kind.startsWith("path") ? Ui.Glyph.STEPS
                : kind.startsWith("global") ? Ui.Glyph.BOLT : Ui.Glyph.MARKER;
            icon.setIcon(g.icon(16, Ui.of(Colors.FIND)));
            // the text is "configuration  tags ... (x, y)": the name first, the rest under it
            String t = h.text;
            int cut = t.indexOf("  ");
            String name = cut > 0 ? t.substring(0, cut) : t;
            int slash = name.lastIndexOf('/');
            title.setText((slash >= 0 ? name.substring(slash + 1) : name));
            detail.setText(h.kind + (slash >= 0 ? "  \u00b7  " + name.substring(0, slash) : "") + (cut > 0 ? "  \u00b7  " + t.substring(cut).trim() : ""));
            return this;
        }

        @Override
        protected void paintComponent(java.awt.Graphics g0) {
            java.awt.Graphics2D g = (java.awt.Graphics2D) g0.create();
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(chosen ? Ui.cardHover() : Ui.card());
            g.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 3, 10, 10);
            g.setColor(chosen ? Ui.of(Colors.FIND) : Ui.line());
            g.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 4, 10, 10);
            g.dispose();
        }
    }

    @Override
    public void activate() {
        super.activate();
        cache = new SceneTools.Cache(); // the configurations may have been edited
        SwingUtilities.invokeLater(() -> {
            if (!query.getText().isBlank()) start();
            query.requestFocusInWindow();
        });
    }

    @Override
    public void deactivate() {
        super.deactivate();
        worker.stop();
    }

    @Override
    public void entryAdded(TudeySceneModel.Entry e) {
        cache = new SceneTools.Cache();
    }

    @Override
    public void entryUpdated(TudeySceneModel.Entry a, TudeySceneModel.Entry b) {
        cache = new SceneTools.Cache();
    }

    @Override
    public void entryRemoved(TudeySceneModel.Entry e) {
        cache = new SceneTools.Cache();
    }

    private List<TudeySceneModel.Entry> all() {
        List<TudeySceneModel.Entry> out = new ArrayList<>();
        for (int i = 0; i < model.size(); i++) out.add(model.get(i).entry);
        return out;
    }

    private List<TudeySceneModel.Entry> chosen() {
        List<TudeySceneModel.Entry> out = new ArrayList<>();
        for (SceneTools.Hit h : list.getSelectedValuesList()) out.add(h.entry);
        return out;
    }

    private void go() {
        SceneTools.Hit h = list.getSelectedValue();
        if (h != null) goTo(h.entry);
    }

    private void showChosen() {
        List<TudeySceneModel.Entry> c = chosen();
        if (!c.isEmpty()) mark(c, 60f);
    }

    private void start() {
        TudeySceneModel scene = scene();
        if (scene == null) return;
        worker.stop();
        model.clear();
        search = new SceneTools.Search(scene, cfg(), query.getText(), KEYS[kindIndex], cache);
        status.say("Searching...", null);
        worker.start();
    }

    /** A few milliseconds of the search, then the window gets its turn. */
    private void work() {
        SceneTools.Search s = search;
        if (s == null) {
            worker.stop();
            return;
        }
        boolean done;
        try {
            done = s.step(6_000_000L);
        } catch (RuntimeException ex) {
            worker.stop();
            status.say("The search failed: " + ex, Ui.Tone.ERROR);
            ex.printStackTrace();
            return;
        }
        if (!done) {
            status.say("Searching... " + (100L * s.done() / Math.max(1, s.total())) + "% (" + s.hits.size() + " found so far)", null);
            return;
        }
        worker.stop();
        model.addAll(s.hits); // in one go: a large list is one event, not thousands
        status.say(s.hits.isEmpty() ? "Nothing was found." : s.hits.size() + (s.hits.size() == 1 ? " result." : " results."), s.hits.isEmpty() ? Ui.Tone.WARNING : Ui.Tone.OK);
        if (!s.hits.isEmpty()) list.setSelectedIndex(0);
    }
}
