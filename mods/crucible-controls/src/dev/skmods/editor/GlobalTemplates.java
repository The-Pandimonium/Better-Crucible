package dev.skmods.editor;

import com.threerings.export.XMLExporter;
import com.threerings.export.XMLImporter;
import com.threerings.tudey.data.TudeySceneModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;

/**
 * Templates for the Globals tool: whole sets of globals (light, fog, ambient and background colours, music ...) that make a scene look like one of the
 * game's. A template is the file the Globals tool's own Export writes (an XML array of global entries), so any exported set can be one.
 *
 * <p>The built-in templates come with the mod ({@code rsrc/editor-templates/globals/}, listed in its {@code index.txt}) and cannot be changed or deleted.
 * The user's own are the {@code .xml} files in the mod's settings folder, {@code templates/globals/}: Save as Template writes one from the scene's
 * globals, and Delete removes one. Applying a template, after the user agrees, takes away every global of the scene and puts the template's in their
 * place, as one step that Undo takes back.
 */
final class GlobalTemplates {
    private GlobalTemplates() {
    }

    /** Where the built-in templates are in the mod (on the class path), with an {@code index.txt} of their file names. */
    static final String BUILT_IN = "rsrc/editor-templates/globals/";

    /** One template: a name to show, and where it is read from (a file of the user's, or a built-in resource). */
    record Template(String name, boolean builtIn, Path file, String resource) {
        @Override
        public String toString() {
            return name;
        }
    }

    /** The folder of the user's own templates (made when it is not there). */
    static Path userDir() throws IOException {
        Path d = ModConfig.dir().resolve("templates").resolve("globals");
        Files.createDirectories(d);
        return d;
    }

    /** "Global_Sky_Islands_Day.xml" shown as "Sky Islands Day". */
    static String display(String file) {
        String n = file.endsWith(".xml") ? file.substring(0, file.length() - 4) : file;
        if (n.startsWith("Global_")) n = n.substring("Global_".length());
        return n.replace('_', ' ').trim();
    }

    /** The built-in templates, then the user's own (each sorted by name). */
    static List<Template> all() {
        List<Template> out = new ArrayList<>(builtIn());
        try (Stream<Path> files = Files.list(userDir())) {
            files.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".xml")).sorted()
                .forEach(p -> out.add(new Template(display(p.getFileName().toString()), false, p, null)));
        } catch (IOException e) {
            System.err.println("[editor] could not list the global templates: " + e);
        }
        return out;
    }

    static List<Template> builtIn() {
        List<Template> out = new ArrayList<>();
        String index = null;
        try (InputStream in = GlobalTemplates.class.getClassLoader().getResourceAsStream(BUILT_IN + "index.txt")) {
            if (in != null) index = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // none
        }
        Path folder = null;
        if (index == null) { // not on the class path: the mod's rsrc folder as the launcher laid it out in the game's
            Path g = ModConfig.game();
            if (g != null && Files.isRegularFile(g.resolve(BUILT_IN + "index.txt"))) {
                folder = g.resolve(BUILT_IN);
                try {
                    index = Files.readString(folder.resolve("index.txt"));
                } catch (IOException e) {
                    index = null;
                }
            }
        }
        if (index == null) return out;
        for (String line : index.split("\\R")) {
            String f = line.trim();
            if (f.isEmpty() || f.startsWith("#")) continue;
            out.add(new Template(display(f), true, folder == null ? null : folder.resolve(f), folder == null ? BUILT_IN + f : null));
        }
        out.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return out;
    }

    /** The template's globals (new copies each time). */
    static TudeySceneModel.GlobalEntry[] read(Template t) throws IOException {
        try (InputStream in = t.resource != null ? GlobalTemplates.class.getClassLoader().getResourceAsStream(t.resource) : Files.newInputStream(t.file)) {
            if (in == null) throw new IOException("the template " + t.name + " is not in the mod");
            XMLImporter imp = new XMLImporter(in);
            Object o = imp.readObject();
            if (!(o instanceof TudeySceneModel.GlobalEntry[] g)) throw new IOException("the file of " + t.name + " is not a set of globals (one the Globals tool exported)");
            return g;
        }
    }

    /** Writes the globals as the user's template of this name (the Globals tool's Export format); returns its file. */
    static Path save(String name, TudeySceneModel.GlobalEntry[] globals) throws IOException {
        Path f = userDir().resolve(fileName(name));
        try (OutputStream out = Files.newOutputStream(f)) {
            XMLExporter exp = new XMLExporter(out);
            exp.writeObject(globals);
            exp.close();
        }
        return f;
    }

    /** A file name for a template's name: "Sky Islands Day" is "Sky_Islands_Day.xml" (characters a file name cannot have are left out). */
    static String fileName(String name) {
        return name.trim().replaceAll("[\\\\/:*?\"<>|]", "").replaceAll("\\s+", "_") + ".xml";
    }

    /** Every global of the scene. */
    static List<TudeySceneModel.GlobalEntry> globals(TudeySceneModel scene) {
        List<TudeySceneModel.GlobalEntry> out = new ArrayList<>();
        for (TudeySceneModel.Entry e : scene.getEntries()) if (e instanceof TudeySceneModel.GlobalEntry g) out.add(g);
        return out;
    }

    /** The change that takes every global of the scene away and adds the template's in their place. */
    static WireModel.Change replacing(TudeySceneModel scene, TudeySceneModel.GlobalEntry[] template) {
        WireModel.Change c = new WireModel.Change();
        for (TudeySceneModel.GlobalEntry g : globals(scene)) c.removed.add(g.getKey());
        for (TudeySceneModel.GlobalEntry g : template) {
            TudeySceneModel.GlobalEntry copy = (TudeySceneModel.GlobalEntry) g.clone();
            copy.setId(0); // the scene gives it a new id
            c.added.add(copy);
        }
        return c;
    }

    /** A global's name for the user: its configuration ("Environment/Fog"). */
    static String nameOf(TudeySceneModel.GlobalEntry g) {
        try {
            return g.sceneGlobal == null ? "(no configuration)" : g.sceneGlobal.getName();
        } catch (RuntimeException e) {
            return "(unreadable)";
        }
    }

    // ---- the bar in the Globals tool ----

    /** The row of the Globals tool: the template list, Apply, Save as Template and Delete. */
    static JPanel bar(Supplier<TudeySceneModel> scene, Consumer<WireModel.Change> apply) {
        JPanel bar = new JPanel(new BorderLayout(4, 0));
        Component owner = bar; // the dialogs open over the editor's window
        DefaultComboBoxModel<Template> model = new DefaultComboBoxModel<>();
        JComboBox<Template> list = new JComboBox<>(model);
        list.setToolTipText("The templates: the built-in ones look like scenes of the game; yours are the ones you saved.");
        list.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(l, value, index, selected, focus);
                if (value instanceof Template t) setText(t.builtIn ? t.name : t.name + "  (yours)");
                return this;
            }
        });
        Runnable reload = () -> {
            Object was = list.getSelectedItem();
            model.removeAllElements();
            for (Template t : all()) model.addElement(t);
            if (was instanceof Template w) {
                for (int i = 0; i < model.getSize(); i++) if (model.getElementAt(i).name.equals(w.name) && model.getElementAt(i).builtIn == w.builtIn) list.setSelectedIndex(i);
            }
        };
        reload.run();
        Ui.Flat delete = Ui.icon(Ui.Glyph.TRASH, () -> {
            if (!(list.getSelectedItem() instanceof Template t) || t.builtIn) return;
            int ok = JOptionPane.showConfirmDialog(owner, "Delete your template \u201c" + t.name + "\u201d?\n\nIts file is deleted: this cannot be undone.", "Delete Template", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) return;
            try {
                Files.deleteIfExists(t.file);
            } catch (IOException e) {
                JOptionPane.showMessageDialog(owner, "The template could not be deleted: " + e.getMessage(), "Delete Template", JOptionPane.ERROR_MESSAGE);
            }
            reload.run();
        }, "Delete the chosen template (only your own: the built-in ones stay).");
        Runnable enable = () -> delete.setEnabled(list.getSelectedItem() instanceof Template t && !t.builtIn);
        list.addActionListener(e -> enable.run());
        enable.run();
        Ui.Flat applyButton = Ui.primary("Apply", Ui.Glyph.CHECK, () -> {
            if (!(list.getSelectedItem() instanceof Template t)) return;
            TudeySceneModel s = scene.get();
            if (s == null) return;
            TudeySceneModel.GlobalEntry[] g;
            try {
                g = read(t);
            } catch (IOException | RuntimeException e) {
                JOptionPane.showMessageDialog(owner, "The template \u201c" + t.name + "\u201d could not be read: " + e.getMessage(), "Apply Template", JOptionPane.ERROR_MESSAGE);
                return;
            }
            List<TudeySceneModel.GlobalEntry> now = globals(s);
            StringBuilder msg = new StringBuilder("Apply the template \u201c" + t.name + "\u201d?\n\n");
            if (now.isEmpty()) {
                msg.append("The scene has no globals yet: the template's ").append(g.length).append(" are added.");
            } else {
                msg.append("This clears the scene's current globals and puts the template's ").append(g.length).append(" in their place. The ")
                    .append(now.size()).append(" that go:\n");
                int shown = 0;
                for (TudeySceneModel.GlobalEntry e : now) {
                    if (shown++ == 12) {
                        msg.append("  ... and ").append(now.size() - 12).append(" more\n");
                        break;
                    }
                    msg.append("  \u2022 ").append(nameOf(e)).append('\n');
                }
                msg.append("\nEdit > Undo puts them back.");
            }
            int ok = JOptionPane.showConfirmDialog(owner, msg.toString(), "Apply Template", JOptionPane.OK_CANCEL_OPTION, now.isEmpty() ? JOptionPane.QUESTION_MESSAGE : JOptionPane.WARNING_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) return;
            apply.accept(replacing(s, g));
        }, "Clear the scene's globals and put the chosen template's in their place (it asks first).");
        Ui.Flat saveButton = Ui.button("Save as Template", Ui.Glyph.PLUS, () -> {
            TudeySceneModel s = scene.get();
            if (s == null) return;
            List<TudeySceneModel.GlobalEntry> now = globals(s);
            if (now.isEmpty()) {
                JOptionPane.showMessageDialog(owner, "The scene has no globals to save.", "Save as Template", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            String name = JOptionPane.showInputDialog(owner, "A name for the template of the scene's " + now.size() + " globals:", "Save as Template", JOptionPane.PLAIN_MESSAGE);
            if (name == null || name.isBlank()) return;
            name = name.trim();
            for (Template b : builtIn()) {
                if (b.name.equalsIgnoreCase(display(fileName(name)))) {
                    JOptionPane.showMessageDialog(owner, "\u201c" + b.name + "\u201d is a built-in template: choose another name.", "Save as Template", JOptionPane.WARNING_MESSAGE);
                    return;
                }
            }
            try {
                Path f = userDir().resolve(fileName(name));
                if (Files.exists(f) && JOptionPane.showConfirmDialog(owner, "You have a template \u201c" + display(f.getFileName().toString()) + "\u201d already. Replace it?", "Save as Template", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
                save(name, now.toArray(new TudeySceneModel.GlobalEntry[0]));
            } catch (IOException | RuntimeException e) {
                JOptionPane.showMessageDialog(owner, "The template could not be saved: " + e.getMessage(), "Save as Template", JOptionPane.ERROR_MESSAGE);
                return;
            }
            reload.run();
            String saved = display(fileName(name));
            for (int i = 0; i < model.getSize(); i++) if (!model.getElementAt(i).builtIn && model.getElementAt(i).name.equals(saved)) list.setSelectedIndex(i);
        }, "Save the scene's globals as a template of your own.");
        JPanel top = new JPanel(new BorderLayout(4, 0));
        top.setOpaque(false);
        top.add(new JLabel("Template"), BorderLayout.WEST);
        top.add(list, BorderLayout.CENTER);
        top.add(delete, BorderLayout.EAST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        buttons.setOpaque(false);
        buttons.add(applyButton);
        buttons.add(saveButton);
        bar.setOpaque(false);
        bar.add(top, BorderLayout.NORTH);
        bar.add(buttons, BorderLayout.SOUTH);
        bar.setBorder(javax.swing.BorderFactory.createEmptyBorder(4, 4, 4, 4));
        bar.addHierarchyListener(e -> { // the list is read again each time the tool is shown (templates saved in another tab, files added by hand)
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && bar.isShowing()) reload.run();
        });
        return bar;
    }
}
