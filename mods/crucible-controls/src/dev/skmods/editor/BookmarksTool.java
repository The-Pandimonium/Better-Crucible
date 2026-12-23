package dev.skmods.editor;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;

/**
 * The "Marks" tool: camera bookmarks. The top line shows where the camera is now (the point it looks at, its angles and its distance). <b>Add</b> keeps that under a
 * name; <b>Go</b> (or a double click) brings the camera back; <b>Update</b> puts the camera's present place in the chosen mark. The marks are kept in the notes of
 * the scene ({@link MarksNotes}), so they are saved in the scene file with everything else, and the scene is as good as any other to upload.
 */
final class BookmarksTool extends PanelTool {
    private final DefaultListModel<MarksNotes.Mark> model = new DefaultListModel<>();
    private final JList<MarksNotes.Mark> list = new JList<>(model) {
        @Override
        public java.awt.Color getBackground() {
            return Ui.panel(); // follows dark mode
        }
    };
    private final JLabel camera = Ui.text("Camera: ...", Ui.Role.SMALL);
    private final Ui.Status status = new Ui.Status();
    private String lastShown = "";

    BookmarksTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor, host, "Marks", "Marks: Camera bookmarks, saved in the scene's notes.", Colors.NONE,
            "Saves camera positions. The card at the top shows where the camera is now. <b>Add</b> saves it under a name, <b>Go</b> (or a double-click) returns to it, "
+ "and <b>Update</b> replaces the chosen mark with the current position. Marks are stored in the scene's notes (hidden in the Notes tool), so save the scene to keep them.");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new MarkRenderer());
        list.setFixedCellHeight(40);
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) go();
            }
        });
        JPanel north = Ui.stack(6);
        north.add(Ui.header(Ui.Glyph.PIN, Ui.Tone.PINK.color(), "Marks", "Camera bookmarks, kept in the scene's notes.",
            Ui.primary("Add", Ui.Glyph.PLUS, this::add, "Save the camera's current view under a name.")));
        Ui.Card now = Ui.card(Ui.Tone.NEUTRAL.color());
        JPanel nowText = Ui.stack(1);
        nowText.add(Ui.text("Camera Now", Ui.Role.HEADING));
        nowText.add(camera);
        now.add(new JLabel(Ui.Glyph.EYE.icon(16, Ui.Tone.NEUTRAL)), BorderLayout.WEST);
        now.add(nowText, BorderLayout.CENTER);
        north.add(now);
        north.add(Ui.flow(Ui.button("Go", Ui.Glyph.GO, this::go, "Return the camera to the chosen mark (or double-click it)."),
            Ui.button("Update", Ui.Glyph.REFRESH, this::update, "Save the camera's current position in the chosen mark."),
            Ui.icon(Ui.Glyph.EDIT, this::rename, "Rename the chosen mark."),
            Ui.icon(Ui.Glyph.TRASH, this::delete, "Delete the chosen mark.")));
        JScrollPane scroll = new JScrollPane();
        scroll.setViewport(new javax.swing.JViewport() {
            @Override
            public java.awt.Color getBackground() {
                return Ui.panel();
            }
        });
        JPanel inside = new Ui.Tracking();
        JComponent none = Ui.empty(Ui.Glyph.PIN, Ui.Tone.NEUTRAL, "No Marks Yet", "Move the camera where you want it, then press Add.");
        inside.add(none, BorderLayout.NORTH);
        inside.add(list, BorderLayout.CENTER);
        model.addListDataListener(new javax.swing.event.ListDataListener() {
            @Override
            public void intervalAdded(javax.swing.event.ListDataEvent e) {
                none.setVisible(model.isEmpty());
            }

            @Override
            public void intervalRemoved(javax.swing.event.ListDataEvent e) {
                none.setVisible(model.isEmpty());
            }

            @Override
            public void contentsChanged(javax.swing.event.ListDataEvent e) {
                none.setVisible(model.isEmpty());
            }
        });
        scroll.setViewportView(inside);
        scroll.setBorder(javax.swing.BorderFactory.createEmptyBorder());
        scroll.setPreferredSize(new java.awt.Dimension(340, 170));
        add(north, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    /** A mark as a small card: a pin, its name, and where it looks. */
    private static final class MarkRenderer extends JPanel implements javax.swing.ListCellRenderer<MarksNotes.Mark> {
        private final JLabel icon = new JLabel(Ui.Glyph.PIN.icon(16, Ui.Tone.PINK));
        private final Ui.Text title = Ui.text("", Ui.Role.BODY), detail = Ui.text("", Ui.Role.SMALL);
        private boolean chosen;

        MarkRenderer() {
            super(new BorderLayout(8, 0));
            setOpaque(false);
            setBorder(javax.swing.BorderFactory.createEmptyBorder(3, 8, 3, 8));
            JPanel text = Ui.stack(0);
            text.add(title);
            text.add(detail);
            add(icon, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
        }

        @Override
        public java.awt.Component getListCellRendererComponent(JList<? extends MarksNotes.Mark> l, MarksNotes.Mark m, int index, boolean sel, boolean focus) {
            chosen = sel;
            title.setText(m.name);
            float[] s = m.state;
            detail.setText(s == null || s.length < 6 ? "" : String.format(Locale.ROOT, "Looks at (%.1f, %.1f)  \u00b7  height %.1f  \u00b7  distance %.1f", s[0], s[1], s[2], s[5]));
            return this;
        }

        @Override
        protected void paintComponent(java.awt.Graphics g0) {
            java.awt.Graphics2D g = (java.awt.Graphics2D) g0.create();
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(chosen ? Ui.cardHover() : Ui.card());
            g.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 3, 10, 10);
            g.setColor(chosen ? Ui.Tone.PINK.color() : Ui.line());
            g.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 4, 10, 10);
            g.dispose();
        }
    }

    @Override
    public void activate() {
        super.activate();
        SwingUtilities.invokeLater(this::load);
    }

    @Override
    public void sceneChanged(com.threerings.tudey.data.TudeySceneModel scene) {
        super.sceneChanged(scene);
        SwingUtilities.invokeLater(this::load);
    }

    /** Every frame while the tool is chosen: where the camera is. */
    @Override
    public void tick(float elapsed) {
        float[] s = host.cameraState();
        String text = s == null ? "The camera position is not available." : format(s);
        if (!text.equals(lastShown)) {
            lastShown = text;
            SwingUtilities.invokeLater(() -> camera.setText(text));
        }
    }

    private static String format(float[] s) {
        return String.format(Locale.ROOT, "Looks at (%.1f, %.1f, %.1f)  \u00b7  angle %.0f° / %.0f°  \u00b7  distance %.1f", s[0], s[1], s[2], Math.toDegrees(s[3]), Math.toDegrees(s[4]), s[5]);
    }

    /** Reads the marks out of the scene's notes (and the file an earlier version kept them in, once). */
    private void load() {
        String notes = host.notes() == null ? "" : host.notes();
        List<MarksNotes.Mark> marks = MarksNotes.parse(notes);
        boolean fromFile = false;
        if (marks.isEmpty() && !notes.contains(MarksNotes.BEGIN)) {
            marks = legacy();
            fromFile = !marks.isEmpty();
        }
        model.clear();
        for (MarksNotes.Mark m : marks) model.addElement(m);
        if (fromFile) save();
    }

    /** The file next to the scene that held the marks before they were kept in the scene (read, not removed). */
    private List<MarksNotes.Mark> legacy() {
        List<MarksNotes.Mark> out = new ArrayList<>();
        File scene = host.sceneFile();
        if (scene == null) return out;
        String n = scene.getName();
        int dot = n.lastIndexOf('.');
        File f = new File(scene.getParentFile(), (dot > 0 ? n.substring(0, dot) : n) + ".bookmarks");
        if (!f.exists()) return out;
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                String[] p = line.split("\t");
                if (p.length < 7) continue;
                MarksNotes.Mark m = new MarksNotes.Mark();
                m.name = p[0];
                m.state = new float[6];
                for (int i = 0; i < 6; i++) m.state[i] = Float.parseFloat(p[i + 1]);
                out.add(m);
            }
        } catch (IOException | RuntimeException ex) {
            status.say("Could not read the old file " + f.getName() + ": " + ex, Ui.Tone.ERROR);
        }
        return out;
    }

    private void save() {
        List<MarksNotes.Mark> marks = new ArrayList<>();
        for (int i = 0; i < model.size(); i++) marks.add(model.get(i));
        host.setNotes(MarksNotes.write(host.notes(), marks));
        status.say("Saved in the scene's notes. Save the scene to keep it.", Ui.Tone.OK);
    }

    private void add() {
        float[] s = host.cameraState();
        if (s == null) {
            status.say("The camera cannot be read.", Ui.Tone.ERROR);
            return;
        }
        Object name = JOptionPane.showInputDialog(this, "Name of the mark:", "Add Mark", JOptionPane.QUESTION_MESSAGE, null, null, "Mark " + (model.size() + 1));
        if (name == null || name.toString().isBlank()) return;
        MarksNotes.Mark m = new MarksNotes.Mark();
        m.name = name.toString().trim();
        m.state = s;
        model.addElement(m);
        list.setSelectedIndex(model.size() - 1);
        save();
    }

    private void go() {
        MarksNotes.Mark m = list.getSelectedValue();
        if (m != null) host.setCameraState(m.state);
    }

    private void update() {
        MarksNotes.Mark m = list.getSelectedValue();
        float[] s = host.cameraState();
        if (m == null || s == null) return;
        m.state = s;
        list.repaint();
        save();
    }

    private void rename() {
        MarksNotes.Mark m = list.getSelectedValue();
        if (m == null) return;
        Object name = JOptionPane.showInputDialog(this, "New name:", "Rename Mark", JOptionPane.QUESTION_MESSAGE, null, null, m.name);
        if (name == null || name.toString().isBlank()) return;
        m.name = name.toString().trim();
        list.repaint();
        save();
    }

    private void delete() {
        int i = list.getSelectedIndex();
        if (i < 0) return;
        model.remove(i);
        save();
    }
}
