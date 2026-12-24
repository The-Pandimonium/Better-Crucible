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
 * Edit > Preferences, "Theme" (see {@link Theme}): Swing's own look (Metal) in light or dark colours, or FlatLaf's light or dark theme as Knight
 * Launcher's other editors have it (its SpiralView module: FlatLaf, its stylesheet with the Figtree font and its focus colours). FlatLaf is not in
 * the mod: it is loaded from Knight Launcher's own files in the game's folder (the SpiralView module, else the launcher, which has the themes but not
 * the stylesheet). The dark themes also darken the editors' own colours and the view's grid and background. Remembered.
 */
public final class DarkMode {
    private DarkMode() {
    }

    private static final String KEY = "darkMode", THEME = "theme";
    /** The theme in use (the editor starts in Swing's own light look). */
    private static Theme current = Theme.LIGHT_LEGACY;
    private static ClassLoader loader;
    private static boolean styled;
    private static LookAndFeel light;
    /** What the stylesheet changed in the look's settings, and what it was before (put back when dark mode is switched off). */
    private static final Map<Object, Object> before = new HashMap<>();
    private static boolean on;

    /** The theme chosen: Dark (FlatLaf) for a new install; a setting from before the themes (Dark Mode on or off) is that theme. */
    public static Theme wantedTheme() {
        try {
            String t = ModConfig.settings().get(THEME, null);
            if (t != null) {
                for (Theme x : Theme.values()) if (x.name().equals(t)) return x;
            }
            return ModConfig.settings().getBoolean(KEY, true) ? Theme.DARK_FLATLAF : Theme.LIGHT_LEGACY;
        } catch (RuntimeException e) {
            return Theme.LIGHT_LEGACY;
        }
    }

    /** Whether a dark theme was chosen. */
    public static boolean wanted() {
        return wantedTheme().dark;
    }

    /** The theme in use now. */
    public static Theme current() {
        return current;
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
    public static void set(Object editor, Theme theme) {
        if (theme == null) return;
        try {
            ModConfig.settings().put(THEME, theme.name());
            ModConfig.settings().putBoolean(KEY, theme.dark);
        } catch (RuntimeException e) {
            System.err.println("[editor] could not save the Theme setting: " + e);
        }
        if (SwingUtilities.isEventDispatchThread()) apply(editor, theme);
        else SwingUtilities.invokeLater(() -> apply(editor, theme));
    }

    /**
     * Before the editor makes its window (called in its constructor, after the game set its own look): the dark look when it is wanted, so that
     * nothing of the window is made in the light look first (it was white at the start, before Dark Mode was applied). Returns its argument.
     */
    public static <T> T early(T arg) {
        Theme t = wantedTheme();
        if (t != Theme.LIGHT_LEGACY) apply(null, t);
        return arg;
    }

    /** Dark Mode on or off, as before the themes: Dark (FlatLaf), or Light (Legacy). */
    public static boolean apply(Object editor, boolean dark) {
        return apply(editor, dark ? Theme.DARK_FLATLAF : Theme.LIGHT_LEGACY);
    }

    /** On the Swing thread: a theme for every window; false when it could not be loaded (FlatLaf without Knight Launcher's files). */
    public static boolean apply(Object editor, Theme theme) {
        if (theme == current) {
            if (theme.dark) for (Window w : Window.getWindows()) recolor(w, true); // the window made after the look was set early (its own colours)
            view(editor, theme.dark);
            return true;
        }
        try {
            if (light == null) light = UIManager.getLookAndFeel(); // the editor's own (Swing's Metal)
            if (theme.flat) {
                File jar = source();
                if (jar == null) {
                    System.err.println("[editor] Theme: Knight Launcher's files are not in the game's folder, so FlatLaf cannot be loaded");
                    return false;
                }
                if (loader == null) loader = new URLClassLoader(new URL[] {jar.toURI().toURL()}, DarkMode.class.getClassLoader());
                unstyle();
                LookAndFeel laf = (LookAndFeel) loader.loadClass(theme.dark ? "com.formdev.flatlaf.FlatDarkLaf" : "com.formdev.flatlaf.FlatLightLaf").getConstructor().newInstance();
                UIManager.setLookAndFeel(laf);
                UIManager.getLookAndFeelDefaults().put("ClassLoader", loader); // the look's own pieces come from the same jar
                style(theme.dark);
            } else {
                unstyle();
                if (!theme.dark && light != null && !(light instanceof javax.swing.plaf.metal.MetalLookAndFeel)) {
                    UIManager.setLookAndFeel(light);
                } else {
                    // Swing's Metal: its own Ocean colours, or the same look in dark ones
                    javax.swing.plaf.metal.MetalLookAndFeel.setCurrentTheme(theme.dark ? new DarkMetalTheme() : new javax.swing.plaf.metal.OceanTheme());
                    UIManager.setLookAndFeel(new javax.swing.plaf.metal.MetalLookAndFeel());
                }
            }
        } catch (Exception | LinkageError e) {
            System.err.println("[editor] could not switch to the theme " + theme + ": " + e);
            return false;
        }
        boolean dark = theme.dark;
        current = theme;
        on = dark;
        switched = true;
        watch();
        busy = true; // what the windows' change puts in them is changed with them
        try {
            for (Window w : Window.getWindows()) {
                SwingUtilities.updateComponentTreeUI(w);
                recolor(w, dark);
                w.repaint();
            }
        } finally {
            busy = false;
        }
        view(editor, dark);
        return true;
    }

    // ---- the colours the editors set themselves ----
    //
    // The game's property editors paint their panels in light greys of their own (238, a little darker for each level of nesting, or a colour of the
    // config's), title some borders in blue, and the mod's explanations carry colours in their HTML: none of it comes from the look, so the dark look
    // alone left light panels with light text on them. In dark mode every such light background becomes a dark one (keeping the shades of the
    // nesting) and every dark text colour a light one; panels made later (an entry selected, a config opened) are changed as they appear, and switching
    // dark mode off puts the editor's own colours back.

    private static final String BG = "skmods.dark.bg", FG = "skmods.dark.fg", TEXT = "skmods.dark.text", SHOWN = "skmods.dark.shown",
        HOOKED = "skmods.dark.hooked";
    private static final Map<javax.swing.border.TitledBorder, java.awt.Color> titles = new java.util.WeakHashMap<>();
    private static boolean watching;

    /**
     * Whether the look was switched yet. Switching it changes the windows' components, but a tool's panel is in the window only while its tool is
     * chosen (and other panels come and go too): one that comes back after a switch still had the other look (white lists and trees in the dark),
     * so a component put in a window that still has the other look gets the one in use, at once, before it is painted (changed a moment later,
     * it showed white first).
     */
    private static boolean switched;
    private static boolean busy;

    /**
     * Whether a component's look is not the one in use (it was made, or last changed, in another theme). Two themes of one look (FlatLaf's light
     * and dark, Metal's two) have the same pieces: there the colours the look gave it tell, a background of the other brightness than the theme's.
     */
    private static boolean stale(javax.swing.JComponent j) {
        try {
            Object ui = j.getClass().getMethod("getUI").invoke(j);
            if (ui == null) return false;
            String id = j.getUIClassID();
            Class<?> now = UIManager.getDefaults().getUIClass(id, (ClassLoader) UIManager.get("ClassLoader"));
            if (now != null && now != ui.getClass()) return true;
            java.awt.Color bg = j.isBackgroundSet() ? j.getBackground() : null;
            if (!(bg instanceof javax.swing.plaf.UIResource) || !id.endsWith("UI")) return false;
            java.awt.Color want = UIManager.getColor(id.substring(0, id.length() - 2) + ".background");
            return want != null && (lum(bg) > 128) != (lum(want) > 128);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /**
     * The look in use for whatever in a component has the other one. Only those are changed (a component just made, maybe still being put
     * together by its parent's look, is left alone), and without laying them out at once (asked for, as Swing does).
     */
    private static boolean freshen(java.awt.Component c) {
        boolean changed = false;
        if (c instanceof javax.swing.JComponent && stale((javax.swing.JComponent) c)) {
            ((javax.swing.JComponent) c).updateUI();
            changed = true;
        }
        if (c instanceof java.awt.Container) for (java.awt.Component k : ((java.awt.Container) c).getComponents()) changed |= freshen(k);
        return changed;
    }

    /** Components put in a window get the look in use (when they have the other one) and, in dark mode, the dark colours. */
    private static void watch() {
        if (watching) return;
        watching = true;
        java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (!switched || !(e instanceof java.awt.event.HierarchyEvent)) return;
            java.awt.event.HierarchyEvent h = (java.awt.event.HierarchyEvent) e;
            if ((h.getChangeFlags() & java.awt.event.HierarchyEvent.PARENT_CHANGED) != 0 && h.getComponent().getParent() != null) {
                // a component put in a window off the Swing thread is one of the window being built: the look was set before it (early), and the
                // editor's start colours the window
                if (busy || !SwingUtilities.isEventDispatchThread()) return;
                java.awt.Component c = h.getComponent();
                busy = true;
                try {
                    if (freshen(c) && c instanceof javax.swing.JComponent) ((javax.swing.JComponent) c).revalidate();
                    recolor(c, on); // dark colours, or the editor's own back (a panel darkened before a switch to a light theme)
                } finally {
                    busy = false;
                }
            }
        }, java.awt.AWTEvent.HIERARCHY_EVENT_MASK);
    }

    /** The dark colours for a component and everything in it, or its own colours back. */
    public static void recolor(java.awt.Component c, boolean dark) {
        if (c instanceof java.awt.Canvas) return; // the scene view
        if (c instanceof javax.swing.JComponent) fix((javax.swing.JComponent) c, dark);
        if (c instanceof java.awt.Container) for (java.awt.Component k : ((java.awt.Container) c).getComponents()) recolor(k, dark);
        if (c instanceof javax.swing.JMenu) recolor(((javax.swing.JMenu) c).getPopupMenu(), dark);
    }

    private static void fix(javax.swing.JComponent j, boolean dark) {
        if (dark && j.getClientProperty(HOOKED) == null) {
            // the editors set their colours again (an editor updated, a label's text changed): those get the dark colours too
            j.putClientProperty(HOOKED, Boolean.TRUE);
            j.addPropertyChangeListener(ev -> {
                String p = ev.getPropertyName();
                if (on && ("background".equals(p) || "foreground".equals(p) || "border".equals(p) || "text".equals(p)))
                    SwingUtilities.invokeLater(() -> {
                        if (on) fix(j, true);
                    });
            });
        }
        // the background (not a button's: a button may show the colour it edits)
        if (!(j instanceof javax.swing.AbstractButton)) {
            java.awt.Color bg = j.isBackgroundSet() ? j.getBackground() : null;
            if (dark) {
                if (bg != null && !(bg instanceof javax.swing.plaf.UIResource) && lum(bg) > 150) {
                    j.putClientProperty(BG, bg);
                    j.setBackground(darken(bg));
                }
            } else if (j.getClientProperty(BG) instanceof java.awt.Color) {
                j.setBackground((java.awt.Color) j.getClientProperty(BG));
                j.putClientProperty(BG, null);
            }
        }
        // the text's colour
        java.awt.Color fg = j.isForegroundSet() ? j.getForeground() : null;
        if (dark) {
            if (fg != null && !(fg instanceof javax.swing.plaf.UIResource) && lum(fg) < 110) {
                j.putClientProperty(FG, fg);
                j.setForeground(lighten(fg));
            }
        } else if (j.getClientProperty(FG) instanceof java.awt.Color) {
            j.setForeground((java.awt.Color) j.getClientProperty(FG));
            j.putClientProperty(FG, null);
        }
        // titled borders (the editors title some in blue)
        borders(j.getBorder(), dark);
        // colours in HTML text (the mod's explanations, the selection's name)
        String text = j instanceof javax.swing.JLabel ? ((javax.swing.JLabel) j).getText()
            : j instanceof javax.swing.JEditorPane && "text/html".equals(((javax.swing.JEditorPane) j).getContentType()) ? ((javax.swing.JEditorPane) j).getText() : null;
        if (text != null && text.regionMatches(true, 0, "<html", 0, 5)) {
            if (dark) {
                if (!text.equals(j.getClientProperty(SHOWN))) {
                    String light = lightHtml(text);
                    if (!light.equals(text)) {
                        j.putClientProperty(TEXT, text);
                        j.putClientProperty(SHOWN, light);
                        setText(j, light);
                    }
                }
            } else if (j.getClientProperty(TEXT) instanceof String) {
                if (text.equals(j.getClientProperty(SHOWN))) setText(j, (String) j.getClientProperty(TEXT));
                j.putClientProperty(TEXT, null);
                j.putClientProperty(SHOWN, null);
            }
        }
    }

    private static void setText(javax.swing.JComponent j, String text) {
        if (j instanceof javax.swing.JLabel) ((javax.swing.JLabel) j).setText(text);
        else ((javax.swing.JEditorPane) j).setText(text);
    }

    private static void borders(javax.swing.border.Border b, boolean dark) {
        if (b instanceof javax.swing.border.CompoundBorder) {
            borders(((javax.swing.border.CompoundBorder) b).getOutsideBorder(), dark);
            borders(((javax.swing.border.CompoundBorder) b).getInsideBorder(), dark);
        } else if (b instanceof javax.swing.border.TitledBorder) {
            javax.swing.border.TitledBorder t = (javax.swing.border.TitledBorder) b;
            java.awt.Color c = t.getTitleColor();
            if (dark) {
                if (c != null && !(c instanceof javax.swing.plaf.UIResource) && lum(c) < 110) {
                    titles.put(t, c);
                    t.setTitleColor(lighten(c));
                }
            } else if (titles.containsKey(t)) {
                t.setTitleColor(titles.remove(t));
            }
            borders(t.getBorder(), dark);
        }
    }

    /** The colours of an HTML text that are too dark to read on a dark panel, lightened. */
    static String lightHtml(String html) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("#([0-9a-fA-F]{6})\\b").matcher(html);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            java.awt.Color c = new java.awt.Color(Integer.parseInt(m.group(1), 16));
            java.awt.Color n = lum(c) < 110 ? lighten(c) : c;
            m.appendReplacement(out, String.format("#%02x%02x%02x", n.getRed(), n.getGreen(), n.getBlue()));
        }
        m.appendTail(out);
        return out.toString();
    }

    static int lum(java.awt.Color c) {
        return (int) (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue());
    }

    /** A light panel colour as a dark one: 238 (the editors' panel grey) becomes 60, the look's own; darker shades become a little lighter. */
    static java.awt.Color darken(java.awt.Color c) {
        int l = Math.max(1, lum(c));
        float k = Math.max(35, Math.min(110, 298 - l)) / (float) l;
        return new java.awt.Color(Math.min(255, Math.round(c.getRed() * k)), Math.min(255, Math.round(c.getGreen() * k)),
            Math.min(255, Math.round(c.getBlue() * k)), c.getAlpha());
    }

    /** A dark text colour as a light one of the same hue (blue becomes a light blue). */
    static java.awt.Color lighten(java.awt.Color c) {
        return new java.awt.Color(c.getRed() + (255 - c.getRed()) * 55 / 100, c.getGreen() + (255 - c.getGreen()) * 55 / 100,
            c.getBlue() + (255 - c.getBlue()) * 55 / 100, c.getAlpha());
    }

    /** The stylesheet's settings go: the look's own come back. */
    private static void unstyle() {
        for (Object k : before.keySet()) UIManager.put(k, null);
        before.clear();
        styled = false;
    }

    /** The SpiralView stylesheet (fonts, focus colours), when the module is there; what it changes is noted so that it can be put back. */
    private static void style(boolean dark) {
        if (styled) return;
        styled = true;
        Map<Object, Object> was = new HashMap<>();
        for (Map.Entry<Object, Object> en : UIManager.getDefaults().entrySet()) was.put(en.getKey(), en.getValue());
        try {
            loader.loadClass("com.lucasluqui.spiralview.Stylesheet").getMethod("load").invoke(null);
        } catch (Exception | LinkageError e) {
            // the launcher's jar has the theme but not SpiralView's stylesheet: the theme alone
        }
        // the look lights the whole group of buttons a hovered one is in: in the editor's tool bar that is every tool, so the bar lit up at
        // each hover. Only the hovered button lights up now (its own hover colour)
        UIManager.put("ToolBar.hoverButtonGroupBackground", new javax.swing.plaf.ColorUIResource(new java.awt.Color(0, 0, 0, 0)));
        for (Map.Entry<Object, Object> en : UIManager.getDefaults().entrySet()) {
            Object old = was.get(en.getKey());
            if (!java.util.Objects.equals(old, en.getValue())) before.put(en.getKey(), old);
        }
        // the stylesheet is made for the dark theme: with the light one, its fonts and sizes are kept and its colours go
        if (!dark) for (Object k : new java.util.ArrayList<>(before.keySet())) if (UIManager.get(k) instanceof java.awt.Color && !"ToolBar.hoverButtonGroupBackground".equals(k)) UIManager.put(k, null);
    }

    private static void view(Object editor, boolean dark) {
        if (editor instanceof ControlledEditor) ((ControlledEditor) editor).darkView(dark);
    }
}
