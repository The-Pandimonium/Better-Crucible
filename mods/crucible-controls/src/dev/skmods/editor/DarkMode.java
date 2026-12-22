package dev.skmods.editor;

import java.awt.Window;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.HashMap;
import java.util.Map;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Edit > Preferences, "Dark Mode": the editor in the dark look of Knight Launcher's other editors (its SpiralView module: FlatLaf's dark theme, its
 * stylesheet with the Figtree font and its focus colours, and a darker grid and background in the view). Nothing of it is in the mod: it is loaded
 * from Knight Launcher's own files in the game's folder (the SpiralView module, else the launcher, which has the theme but not the stylesheet).
 * Switched off, the editor's own look comes back; remembered.
 */
public final class DarkMode {
    private DarkMode() {
    }

    private static final String KEY = "darkMode";
    private static ClassLoader loader;
    private static boolean styled;
    private static LookAndFeel light;
    /** What the stylesheet changed in the look's settings, and what it was before (put back when dark mode is switched off). */
    private static final Map<Object, Object> before = new HashMap<>();
    private static boolean on;

    /** Whether dark mode was chosen. */
    public static boolean wanted() {
        try {
            return ModConfig.settings().getBoolean(KEY, false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Whether it is on now. */
    public static boolean on() {
        return on;
    }

    /** The jar dark mode is loaded from, or null when Knight Launcher's files are not in the game's folder. */
    static File source() {
        File game;
        try {
            java.nio.file.Path g = ModConfig.game();
            game = g == null ? null : g.toFile();
        } catch (RuntimeException e) {
            game = null;
        }
        if (game == null) game = new File(System.getProperty("appdir", "."));
        for (String p : new String[] {"KnightLauncher/modules/spiralview/spiralview.jar", "KnightLauncher.jar"}) {
            File f = new File(game, p);
            if (f.isFile()) return f;
        }
        return null;
    }

    /** Chosen in the preferences: remembered and applied. The editor is the one whose view gets the colours (may be null). */
    public static void set(Object editor, boolean dark) {
        try {
            ModConfig.settings().putBoolean(KEY, dark);
        } catch (RuntimeException e) {
            System.err.println("[editor] could not save the Dark Mode setting: " + e);
        }
        if (SwingUtilities.isEventDispatchThread()) apply(editor, dark);
        else SwingUtilities.invokeLater(() -> apply(editor, dark));
    }

    /** On the Swing thread: the dark look, or the editor's own, for every window; false when it could not be loaded. */
    public static boolean apply(Object editor, boolean dark) {
        if (dark == on) {
            view(editor, dark);
            return true;
        }
        try {
            if (dark) {
                File jar = source();
                if (jar == null) {
                    System.err.println("[editor] Dark Mode: Knight Launcher's files are not in the game's folder");
                    return false;
                }
                if (loader == null) loader = new URLClassLoader(new URL[] {jar.toURI().toURL()}, DarkMode.class.getClassLoader());
                if (light == null) light = UIManager.getLookAndFeel();
                LookAndFeel laf = (LookAndFeel) loader.loadClass("com.formdev.flatlaf.FlatDarkLaf").getConstructor().newInstance();
                UIManager.setLookAndFeel(laf);
                UIManager.getLookAndFeelDefaults().put("ClassLoader", loader); // the look's own pieces come from the same jar
                style();
            } else {
                for (Object k : before.keySet()) UIManager.put(k, null); // the stylesheet's settings go: the look's own come back
                before.clear();
                styled = false;
                UIManager.setLookAndFeel(light != null ? light : new javax.swing.plaf.metal.MetalLookAndFeel());
            }
        } catch (Exception | LinkageError e) {
            System.err.println("[editor] could not switch Dark Mode " + (dark ? "on" : "off") + ": " + e);
            return false;
        }
        on = dark;
        for (Window w : Window.getWindows()) {
            SwingUtilities.updateComponentTreeUI(w);
            w.repaint();
        }
        view(editor, dark);
        return true;
    }

    /** The SpiralView stylesheet (fonts, focus colours), when the module is there; what it changes is noted so that it can be put back. */
    private static void style() {
        if (styled) return;
        styled = true;
        Map<Object, Object> was = new HashMap<>();
        for (Map.Entry<Object, Object> en : UIManager.getDefaults().entrySet()) was.put(en.getKey(), en.getValue());
        try {
            loader.loadClass("com.lucasluqui.spiralview.Stylesheet").getMethod("load").invoke(null);
        } catch (Exception | LinkageError e) {
            // the launcher's jar has the theme but not SpiralView's stylesheet: the theme alone
        }
        for (Map.Entry<Object, Object> en : UIManager.getDefaults().entrySet()) {
            Object old = was.get(en.getKey());
            if (!java.util.Objects.equals(old, en.getValue())) before.put(en.getKey(), old);
        }
    }

    private static void view(Object editor, boolean dark) {
        if (editor instanceof ControlledEditor) ((ControlledEditor) editor).darkView(dark);
    }
}
