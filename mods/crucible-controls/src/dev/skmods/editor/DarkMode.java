package dev.skmods.editor;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.Window;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.JComponent;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.UIResource;
import javax.swing.plaf.metal.MetalLookAndFeel;
import javax.swing.plaf.metal.MetalTheme;

/**
 * Edit > Preferences, "Theme" (see {@link Theme}):
 * <ul>
 * <li>Light (Legacy): the editor's own look, Swing's Metal;</li>
 * <li>Dark (Legacy): the editor as it is, with its colours made dark. Nothing is moved or replaced: the editor keeps its own components, borders, icons
 * and layout. Metal gets a dark theme ({@link DarkMetalTheme}); the colours the editors set themselves are made dark or light one by one; dark icons are
 * made light and disabled ones faded; HTML help pages get light text; the windows' title bars are made dark ({@link TitleBars}); the 3D view is left as
 * the user set it;</li>
 * <li>Light (FlatLaf) and Dark (FlatLaf): FlatLaf's light or dark theme as Knight Launcher's other editors have it (its SpiralView module: FlatLaf, its
 * stylesheet with the Figtree font and its focus colours). FlatLaf is not in the mod: it is loaded from Knight Launcher's own files in the game's folder
 * (the SpiralView module, else the launcher, which has the themes but not the stylesheet). The dark one also lightens the editors' dark tool icons, and darkens the editors' own colours and the
 * view's grid and background.</li>
 * </ul>
 * Remembered. Switching to another theme puts back what the one before changed.
 */
public final class DarkMode {
    private DarkMode() {
    }

    private static final String KEY = "darkMode", THEME = "theme";
    /** The theme in use (the editor starts in Swing's own light look). */
    private static Theme current = Theme.LIGHT_LEGACY;
    private static ClassLoader loader;
    private static boolean styled;
    /** The editor's own look and Metal theme, kept to be put back. */
    private static LookAndFeel light;
    private static MetalTheme lightTheme;
    /** What the stylesheet changed in the look's settings, and what it was before (put back when dark mode is switched off). */
    private static final Map<Object, Object> before = new HashMap<>();
    private static boolean on;
    /** Dark (Legacy) is in use: the colours-only dark, with its own darker and lighter colours, icons, pages and title bars. */
    private static boolean legacy;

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

    /** Whether a dark theme is on now. */
    public static boolean on() {
        return on;
    }

    /** The jar FlatLaf is loaded from, or null when Knight Launcher's files are not in the game's folder. */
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
        if (SwingUtilities.isEventDispatchThread()) switchTo(editor, theme);
        else SwingUtilities.invokeLater(() -> switchTo(editor, theme));
    }

    /**
     * Applies the theme chosen in the preferences. When the kind of look changes (FlatLaf to Swing's own, or back), the Preferences window that is
     * open is made again afterwards, as the editor makes it at its start: a window made in one look and changed to the other kept the sizes of the
     * first (its texts were cut, "Sync to 60 F...") and only a new start put it right.
     */
    private static void switchTo(Object editor, Theme theme) {
        boolean flatBefore = current != null && current.flat;
        boolean done = apply(editor, theme);
        if (done && editor instanceof ControlledEditor && flatBefore != theme.flat) {
            SwingUtilities.invokeLater(() -> ((ControlledEditor) editor).renewPreferences());
        }
    }

    /**
     * Before the editor makes its window (called in its constructor, after the game set its own look): the theme when it is not the editor's own, so
     * that nothing of the window is made in the light look first (it was white at the start, before Dark Mode was applied). Returns its argument.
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

    // ---- the look ----

    /** Counts the switches of the look: a component that was made or last updated in an earlier one may have to be updated. */
    private static int generation;
    /**
     * Whether the look was switched yet. Switching it changes the windows' components, but a tool's panel is in the window only while its tool is
     * chosen (and other panels come and go too): one that comes back after a switch still had the other look (white lists and trees in the dark),
     * so a component put in a window that still has the other look gets the one in use, at once, before it is painted (changed a moment later,
     * it showed white first).
     */
    private static boolean switched;
    private static boolean busy;
    /** The classes of the close icons of the looks left behind (the filter boxes' "x" buttons were made with one of them). */
    private static final java.util.Set<Class<?>> oldClose = new java.util.HashSet<>();

    /** On the Swing thread: a theme for every window; false when it could not be loaded (FlatLaf without Knight Launcher's files). */
    public static boolean apply(Object editor, Theme theme) {
        if (theme == current) {
            if (theme.dark) for (Window w : Window.getWindows()) recolor(w, true); // the window made after the look was set early (its own colours)
            view(editor, theme.dark && theme.flat);
            return true;
        }
        final Map<javax.swing.JTable, Integer> rows = tableRows();
        javax.swing.Icon closeBefore = UIManager.getIcon("InternalFrame.closeIcon");
        if (closeBefore != null) oldClose.add(closeBefore.getClass());
        final int rowBefore = freshRowHeight();
        try {
            if (light == null) { // the editor's own (Swing's Metal, Ocean)
                light = UIManager.getLookAndFeel();
                lightTheme = light instanceof MetalLookAndFeel ? MetalLookAndFeel.getCurrentTheme() : null;
            }
            if (theme.flat) {
                File jar = source();
                if (jar == null) {
                    System.err.println("[editor] Theme: Knight Launcher's files are not in the game's folder, so FlatLaf cannot be loaded");
                    return false;
                }
                if (loader == null) loader = new URLClassLoader(new URL[] {jar.toURI().toURL()}, DarkMode.class.getClassLoader());
                LookAndFeel laf = (LookAndFeel) loader.loadClass(theme.dark ? "com.formdev.flatlaf.FlatDarkLaf" : "com.formdev.flatlaf.FlatLightLaf").getConstructor().newInstance();
                uncolor(); // what the theme before changed in the windows' colours, back to the editors' own
                unstyle();
                UIManager.setLookAndFeel(laf);
                UIManager.getLookAndFeelDefaults().put("ClassLoader", loader); // the look's own pieces come from the same jar
                style(theme.dark);
            } else {
                uncolor();
                unstyle();
                if (theme.dark) {
                    MetalLookAndFeel.setCurrentTheme(new DarkMetalTheme());
                    UIManager.setLookAndFeel(new MetalLookAndFeel());
                } else if (lightTheme != null) {
                    MetalLookAndFeel.setCurrentTheme(lightTheme);
                    UIManager.setLookAndFeel(new MetalLookAndFeel());
                } else if (light != null && !(light instanceof MetalLookAndFeel)) {
                    UIManager.setLookAndFeel(light);
                } else {
                    MetalLookAndFeel.setCurrentTheme(new javax.swing.plaf.metal.OceanTheme());
                    UIManager.setLookAndFeel(new MetalLookAndFeel());
                }
            }
        } catch (Exception | LinkageError e) {
            System.err.println("[editor] could not switch to the theme " + theme + ": " + e);
            return false;
        }
        boolean dark = theme.dark;
        current = theme;
        on = dark;
        legacy = dark && !theme.flat;
        generation++;
        switched = true;
        watch();
        busy = true; // what the windows' change puts in them is changed with them
        try {
            for (Window w : Window.getWindows()) {
                SwingUtilities.updateComponentTreeUI(w);
                relook(w);
                fit(w);
                final Window later = w;
                SwingUtilities.invokeLater(() -> fit(later)); // once the window has laid itself out in the new look
                TitleBars.set(w, legacy);
                mark(w);
                recolor(w, dark);
                w.repaint();
            }
        } finally {
            busy = false;
        }
        rowsOfTheLook(rows, rowBefore);
        view(editor, dark && theme.flat);
        return true;
    }

    // ---- the height of the rows of a table ----
    //
    // FlatLaf gives every table a row height of its own (taller than Swing's own), and a table that goes back to the editor's look keeps it: the lists
    // were taller after the switch than they are at the editor's start. A table whose rows have the height the look before gave a new table is a table
    // that took it from the look: it takes the one the new look gives. A table with a height of its own (set by the editor or the mod) keeps it.

    /** The row height of every table in the windows, now. */
    private static Map<javax.swing.JTable, Integer> tableRows() {
        Map<javax.swing.JTable, Integer> out = new java.util.IdentityHashMap<>();
        for (Window w : Window.getWindows()) collectTables(w, out);
        return out;
    }

    private static void collectTables(Component c, Map<javax.swing.JTable, Integer> out) {
        if (c instanceof javax.swing.JTable) out.put((javax.swing.JTable) c, ((javax.swing.JTable) c).getRowHeight());
        if (c instanceof Container) for (Component k : ((Container) c).getComponents()) collectTables(k, out);
    }

    /** The row height the look in use gives a table of its own. */
    private static int freshRowHeight() {
        try {
            return new javax.swing.JTable().getRowHeight();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static void rowsOfTheLook(Map<javax.swing.JTable, Integer> before, int rowBefore) {
        int now = freshRowHeight();
        if (now <= 0 || rowBefore <= 0 || now == rowBefore) return;
        for (Map.Entry<javax.swing.JTable, Integer> en : before.entrySet()) {
            if (en.getValue() == rowBefore) en.getKey().setRowHeight(now);
        }
    }

    /**
     * A dialog that was made in one look is no wider than that look needed: in another look (a font, a check box, a margin of another size) its texts
     * no longer fit and were cut ("Sync to 60 F..."). It is made as big as the new look asks, never smaller, and never bigger than the screen.
     */
    static void fit(Window w) {
        if (!(w instanceof java.awt.Dialog) || !w.isDisplayable()) return;
        try {
            Dimension want = w.getPreferredSize();
            Rectangle screen = w.getGraphicsConfiguration() == null ? null : w.getGraphicsConfiguration().getBounds();
            int width = Math.max(w.getWidth(), want.width), height = Math.max(w.getHeight(), want.height);
            if (screen != null) {
                width = Math.min(width, screen.width);
                height = Math.min(height, screen.height);
            }
            if (width != w.getWidth() || height != w.getHeight()) {
                w.setSize(width, height);
                w.validate();
            }
        } catch (RuntimeException e) {
            // a window that cannot be measured is left as it is
        }
    }

    // ---- what the editors fixed in the look they were made in ----
    //
    // The editors set some sizes and icons when they make a component, in the look of that moment: a check box's width (the Filter sections: "Tiles" was
    // cut to "Til..." after a switch), the "x" button of a filter box (the close icon of the look, kept after a switch, in a size and a style that are not
    // the new look's), the width of a tool's name in the tool bar. After a switch these are made again in the look in use.

    private static void relook(Component c) {
        if (c instanceof JComponent) relookOne((JComponent) c);
        if (c instanceof Container) for (Component k : ((Container) c).getComponents()) relook(k);
        if (c instanceof javax.swing.JMenu) relook(((javax.swing.JMenu) c).getPopupMenu());
    }

    private static void relookOne(JComponent j) {
        if (j instanceof javax.swing.JCheckBox && j.isPreferredSizeSet()) {
            // the editor fixed the width the box had (and a height of 16): the width of the new look, the same height
            int height = j.getPreferredSize().height;
            j.setPreferredSize(null);
            j.setPreferredSize(new Dimension(j.getPreferredSize().width, height));
        } else if (j instanceof javax.swing.JToggleButton) {
            fitToolButton((javax.swing.JToggleButton) j);
        } else if (j instanceof javax.swing.JButton) {
            javax.swing.JButton b = (javax.swing.JButton) j;
            javax.swing.Icon now = UIManager.getIcon("InternalFrame.closeIcon"), has = b.getIcon();
            if (now != null && has != null && has != now && has.getClass() != now.getClass() && oldClose.contains(has.getClass())) {
                javax.swing.Action a = b.getAction();
                if (a != null && a.getValue(javax.swing.Action.SMALL_ICON) == has) a.putValue(javax.swing.Action.SMALL_ICON, now);
                else b.setIcon(now);
                b.revalidate();
            }
        }
    }

    /**
     * A tool's button of the tool bar (a square with the icon, and the name under it): the look's margin of a button takes room from the name (the
     * Measure tool's was cut to "Meas..."), so there is none, and a name still too wide for the square is set a little smaller, until it fits.
     */
    /** The icons of the tool bar are of different heights, and icon and name are centred together, so the names sat at different heights: every icon gets the same room. */
    private static void evenIcon(javax.swing.AbstractButton b) {
        javax.swing.Icon icon = b.getIcon(), sel = b.getSelectedIcon();
        javax.swing.Icon a = padded(icon), s = padded(sel);
        if (a != icon) b.setIcon(a);
        if (s != sel) b.setSelectedIcon(s);
    }

    /** A picture on a transparent canvas of at least 32 x 32 (still a picture of its own, so the dark theme can brighten it like the others). */
    private static javax.swing.Icon padded(javax.swing.Icon icon) {
        if (!(icon instanceof javax.swing.ImageIcon)) return icon;
        javax.swing.ImageIcon ii = (javax.swing.ImageIcon) icon;
        int w = ii.getIconWidth(), h = ii.getIconHeight();
        if (w <= 0 || h <= 0 || (w >= 32 && h >= 32)) return icon;
        int cw = Math.max(32, w), ch = Math.max(32, h);
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(cw, ch, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.drawImage(ii.getImage(), (cw - w) / 2, (ch - h) / 2, null);
        g.dispose();
        return new javax.swing.ImageIcon(img, ii.getDescription());
    }

    static void fitToolButton(javax.swing.AbstractButton b) {
        if (!(b instanceof javax.swing.JToggleButton)) return;
        String text = b.getText();
        if (text == null || text.isEmpty() || !b.isPreferredSizeSet()) return;
        Object base0 = b.getClientProperty("sk.fitBase");
        Dimension base = base0 instanceof Dimension ? (Dimension) base0 : b.getPreferredSize();
        if (base.width != base.height || base.width < 40) return;
        b.putClientProperty("sk.fitBase", base);
        evenIcon(b);
        // the name is the same size as in every other tool (the look's own font); the icon sits above it and the name on the bottom line of the button, so
        // the names are all on one line, whatever the icons' heights
        b.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 0, 3, 0));
        b.setVerticalAlignment(javax.swing.SwingConstants.BOTTOM);
        b.setIconTextGap(2);
        // a name that is wider than the button gets a button as wide as it needs (the tool bar makes all the columns that wide)
        int need = b.getFontMetrics(b.getFont()).stringWidth(text) + 6;
        Dimension d = new Dimension(Math.max(base.width, need), base.height);
        if (!d.equals(b.getPreferredSize())) {
            b.setMinimumSize(d);
            b.setMaximumSize(d);
            b.setPreferredSize(d);
            b.revalidate();
        }
    }

    /** Before a switch from a dark theme: the windows' colours back to the editors' own (the next dark theme makes its own from them). */
    private static void uncolor() {
        if (!on) return;
        for (Window w : Window.getWindows()) recolor(w, false);
    }

    // ---- the colours the editors set themselves ----
    //
    // The game's property editors paint their panels in light greys of their own (238, a little darker for each level of nesting, or a colour of the
    // config's), title some borders in blue, and the mod's explanations carry colours in their HTML: none of it comes from the look. In dark mode every
    // such light background becomes a dark one (keeping the shades of the nesting) and every dark text colour a light one; colours bright enough to read
    // on a dark panel (the green and the red of a help text) are left as they are. Panels made later (an entry selected, a config opened) are changed as
    // they appear, and switching dark mode off puts the editor's own colours back.

    private static final String BG = "skmods.dark.bg", FG = "skmods.dark.fg", TEXT = "skmods.dark.text", SHOWN = "skmods.dark.shown",
        HOOKED = "skmods.dark.hooked", PENDING = "skmods.dark.pending", GEN = "skmods.dark.gen";
    private static final Map<javax.swing.border.TitledBorder, Color> titles = new java.util.WeakHashMap<>();
    private static final Map<javax.swing.border.TitledBorder, javax.swing.border.Border> lines = new java.util.WeakHashMap<>();
    private static boolean watching;

    /** Marks the components of a window as made in the look in use. */
    private static void mark(Component c) {
        if (c instanceof JComponent) ((JComponent) c).putClientProperty(GEN, generation);
        if (c instanceof Container) for (Component k : ((Container) c).getComponents()) mark(k);
        if (c instanceof javax.swing.JMenu) mark(((javax.swing.JMenu) c).getPopupMenu());
    }

    /**
     * Whether a component's look is not the one in use (it was made, or last changed, in another theme). Two themes of one look (FlatLaf's light
     * and dark, Metal's two) have the same pieces: there the colours the look gave it tell, a background of the other brightness than the theme's.
     */
    /** The getUI of each kind of component, looked for once. */
    private static final ClassValue<java.lang.reflect.Method> GET_UI = new ClassValue<java.lang.reflect.Method>() {
        @Override
        protected java.lang.reflect.Method computeValue(Class<?> type) {
            try {
                return type.getMethod("getUI");
            } catch (NoSuchMethodException | RuntimeException e) {
                return null;
            }
        }
    };

    private static final Map<String, Class<?>> UI_CLASSES = new java.util.HashMap<>();
    private static int uiClassesFor = -1;

    /** The class the look in use gives a kind of component, looked for once for each look (it was looked for with every component). */
    private static Class<?> uiClass(String id) {
        if (uiClassesFor != generation) {
            UI_CLASSES.clear();
            uiClassesFor = generation;
        }
        if (UI_CLASSES.containsKey(id)) return UI_CLASSES.get(id);
        Class<?> c = UIManager.getDefaults().getUIClass(id, (ClassLoader) UIManager.get("ClassLoader"));
        UI_CLASSES.put(id, c);
        return c;
    }

    private static boolean stale(JComponent j) {
        try {
            java.lang.reflect.Method getUI = GET_UI.get(j.getClass());
            Object ui = getUI == null ? null : getUI.invoke(j);
            if (ui == null) return false;
            String id = j.getUIClassID();
            Class<?> now = uiClass(id);
            if (now != null && now != ui.getClass()) return true;
            if (!id.endsWith("UI")) return false;
            String key = id.substring(0, id.length() - 2);
            Color bg = j.isBackgroundSet() ? j.getBackground() : null, want = UIManager.getColor(key + ".background");
            if (bg instanceof UIResource && want != null && (lum(bg) > 128) != (lum(want) > 128)) return true;
            Color fg = j.isForegroundSet() ? j.getForeground() : null, wantFg = UIManager.getColor(key + ".foreground");
            return fg instanceof UIResource && wantFg != null && (lum(fg) > 128) != (lum(wantFg) > 128);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /**
     * The look in use for whatever in a component has another one. Each component is looked at once after a switch (updating every component of a
     * panel the editor has just built is what made the editor pause), and changed without being laid out at once (asked for, as Swing does).
     */
    private static boolean freshen(Component c) {
        boolean changed = false;
        if (c instanceof JComponent) {
            JComponent j = (JComponent) c;
            if (!Integer.valueOf(generation).equals(j.getClientProperty(GEN))) {
                j.putClientProperty(GEN, generation);
                if (stale(j)) {
                    j.updateUI();
                    changed = true;
                }
                relookOne(j);
            }
        }
        if (c instanceof Container) for (Component k : ((Container) c).getComponents()) changed |= freshen(k);
        return changed;
    }

    /** Components put in a window, and windows opened later (a dialog), get the look in use and the theme's colours (and title bar). */
    private static void watch() {
        if (watching) return;
        watching = true;
        java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (switched && e instanceof java.awt.event.WindowEvent && e.getID() == java.awt.event.WindowEvent.WINDOW_OPENED) {
                Window w = ((java.awt.event.WindowEvent) e).getWindow();
                SwingUtilities.invokeLater(() -> {
                    if (legacy) TitleBars.set(w, true);
                    if (!on) return;
                    if (freshen(w)) w.validate();
                    recolor(w, true);
                });
                return;
            }
            if (!switched || !(e instanceof java.awt.event.HierarchyEvent)) return;
            java.awt.event.HierarchyEvent h = (java.awt.event.HierarchyEvent) e;
            // the event reaches every component inside the one put in as well: the one put in is walked with all that is in it, once
            if ((h.getChangeFlags() & java.awt.event.HierarchyEvent.PARENT_CHANGED) != 0 && h.getComponent() == h.getChanged() && h.getComponent().getParent() != null) {
                // a component put in a window off the Swing thread is one of the window being built: the look was set before it (early), and the
                // editor's start colours the window
                if (busy || !SwingUtilities.isEventDispatchThread()) return;
                Component c = h.getComponent();
                busy = true;
                try {
                    if (freshen(c) && c instanceof JComponent) ((JComponent) c).revalidate();
                    recolor(c, on); // dark colours, or the editor's own back (a panel darkened before a switch to a light theme)
                } finally {
                    busy = false;
                }
            }
        }, java.awt.AWTEvent.HIERARCHY_EVENT_MASK | java.awt.AWTEvent.WINDOW_EVENT_MASK);
    }

    /** The dark colours for a component and everything in it, or its own colours back. */
    public static void recolor(Component c, boolean dark) {
        if (c instanceof java.awt.Canvas) return; // the scene view
        if (c instanceof JComponent) fix((JComponent) c, dark);
        if (c instanceof Container) for (Component k : ((Container) c).getComponents()) recolor(k, dark);
        if (c instanceof javax.swing.JMenu) recolor(((javax.swing.JMenu) c).getPopupMenu(), dark);
    }

    private static void fix(JComponent j, boolean dark) {
        if (dark && j.getClientProperty(HOOKED) == null) {
            // the editors set their colours again (an editor updated, a label's text changed): those get the dark colours too
            j.putClientProperty(HOOKED, Boolean.TRUE);
            j.addPropertyChangeListener(ev -> {
                String p = ev.getPropertyName();
                if (on && ("background".equals(p) || "foreground".equals(p) || "border".equals(p) || "text".equals(p) || p.endsWith("con") || legacy && "document".equals(p)))
                    if (j.getClientProperty(PENDING) == null) { // many changes in a row (an editor filling in) are one change of colours
                        j.putClientProperty(PENDING, Boolean.TRUE);
                        SwingUtilities.invokeLater(() -> {
                            j.putClientProperty(PENDING, null);
                            if (on) fix(j, true);
                        });
                    }
            });
        }
        // the background (not a button's: a button may show the colour it edits)
        if (!(j instanceof javax.swing.AbstractButton)) {
            Color bg = j.isBackgroundSet() ? j.getBackground() : null;
            if (dark) {
                if (bg != null && !(bg instanceof UIResource) && lum(bg) > 150) {
                    j.putClientProperty(BG, bg);
                    j.setBackground(darken(bg));
                }
            } else if (j.getClientProperty(BG) instanceof Color) {
                j.setBackground((Color) j.getClientProperty(BG));
                j.putClientProperty(BG, null);
            }
        }
        // the text's colour
        Color fg = j.isForegroundSet() ? j.getForeground() : null;
        if (dark) {
            if (fg != null && !(fg instanceof UIResource) && weak(fg)) {
                j.putClientProperty(FG, fg);
                j.setForeground(lighten(fg));
            }
        } else if (j.getClientProperty(FG) instanceof Color) {
            j.setForeground((Color) j.getClientProperty(FG));
            j.putClientProperty(FG, null);
        }
        // titled borders (the editors title some in blue)
        borders(j.getBorder(), dark);
        // the icons that are dark grey or black (the editor's tool icons were drawn for a light panel; both dark looks), and, in Dark (Legacy), line borders of a dark colour
        icons(j, dark);
        if (dark && legacy && j.getBorder() instanceof javax.swing.border.LineBorder) lineBorder(j);
        else if (!(dark && legacy) && j.getClientProperty(LINE) instanceof javax.swing.border.Border) {
            j.setBorder((javax.swing.border.Border) j.getClientProperty(LINE));
            j.putClientProperty(LINE, null);
        }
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
        // Dark (Legacy): the default colours of an HTML page in an editor pane (its text and links): the page's own are black and blue
        if (j instanceof javax.swing.JEditorPane) page((javax.swing.JEditorPane) j, dark && legacy);
    }

    // ---- icons (both dark looks) ----
    //
    // The editor's tool icons are pictures drawn for a light panel: some are black (the small buttons of the property editors) or a dark grey, partly
    // transparent (Region, Re-Layer, Markers, Sound, Camera), and they vanish on a dark one. In the dark looks (Legacy and FlatLaf) the dark grey and black pixels of such a
    // picture are made light (its coloured pixels, and the light ones, stay as they are); the picture's own icon comes back with another theme.

    private static final String[] ICON_PROPS = {"icon", "selectedIcon", "rolloverIcon", "rolloverSelectedIcon", "pressedIcon", "disabledIcon", "disabledSelectedIcon"};
    private static final Map<java.awt.Image, java.awt.Image> lifted = new java.util.WeakHashMap<>();

    /** An icon already made light: it is not changed again. */
    private static final class LightIcon extends javax.swing.ImageIcon {
        final javax.swing.Icon source;

        LightIcon(java.awt.Image image, javax.swing.Icon source) {
            super(image, source instanceof javax.swing.ImageIcon ? ((javax.swing.ImageIcon) source).getDescription() : null);
            this.source = source;
        }
    }

    /** The picture a component has for one of {@link #ICON_PROPS} (asked directly: it was asked by name, through reflection, for each of them). */
    private static javax.swing.Icon iconOf(JComponent j, int which) {
        if (j instanceof javax.swing.AbstractButton) {
            javax.swing.AbstractButton b = (javax.swing.AbstractButton) j;
            switch (which) {
                case 0: return b.getIcon();
                case 1: return b.getSelectedIcon();
                case 2: return b.getRolloverIcon();
                case 3: return b.getRolloverSelectedIcon();
                case 4: return b.getPressedIcon();
                case 5: return b.getDisabledIcon();
                default: return b.getDisabledSelectedIcon();
            }
        }
        javax.swing.JLabel l = (javax.swing.JLabel) j; // a label has the picture and the disabled one
        return which == 0 ? l.getIcon() : which == 5 ? l.getDisabledIcon() : null;
    }

    private static void icons(JComponent j, boolean dark) {
        if (j instanceof javax.swing.AbstractButton) {
            javax.swing.AbstractButton b = (javax.swing.AbstractButton) j;
            if (b.getIcon() == null && b.getSelectedIcon() == null) return; // no picture (the most): nothing to do
        } else if (j instanceof javax.swing.JLabel) {
            if (((javax.swing.JLabel) j).getIcon() == null) return;
        } else {
            return;
        }
        for (int i = 0; i < ICON_PROPS.length; i++) {
            if (i >= 5) continue; // the disabled ones: asking for one a button has not set makes it (a grey copy of the picture) and tells its listeners
            String p = ICON_PROPS[i];
            javax.swing.Icon now = iconOf(j, i);
            if (now == null || now instanceof UIResource) continue;
            if (dark && !(now instanceof LightIcon) && now instanceof javax.swing.ImageIcon) {
                javax.swing.ImageIcon ii = (javax.swing.ImageIcon) now;
                java.awt.Image img = "skmods.wire".equals(ii.getDescription()) ? WireTool.image(true) : lift(ii.getImage()); // the Wire tool has a picture of its own for a dark panel
                if (img != null) setIcon(j, p, new LightIcon(img, now));
            } else if (!dark && now instanceof LightIcon) {
                setIcon(j, p, ((LightIcon) now).source);
            }
        }
        if (j instanceof javax.swing.AbstractButton) disabled((javax.swing.AbstractButton) j, dark);
    }

    /** The picture of a disabled button in the dark looks: the icon, faded and half grey, so that a tool that cannot be used is clearly not like one that can. */
    private static final class DimIcon extends javax.swing.ImageIcon {
        DimIcon(java.awt.Image image) {
            super(image);
        }
    }

    private static final String DIMMED = "skmods.dark.dimmed";
    private static final Map<java.awt.Image, java.awt.Image> dimmed = new java.util.WeakHashMap<>();

    private static void disabled(javax.swing.AbstractButton b, boolean dark) {
        Object seen = b.getClientProperty(DIMMED);
        if (!dark) {
            if (seen == null) return; // none was made: not asked (asking a button for its disabled picture makes it one, which is slow)
            if (b.getDisabledIcon() instanceof DimIcon) b.setDisabledIcon(null);
            b.putClientProperty(DIMMED, null);
            return;
        }
        javax.swing.Icon cur = b.getIcon();
        if (!(cur instanceof javax.swing.ImageIcon)) return;
        if (seen instanceof java.lang.ref.WeakReference && ((java.lang.ref.WeakReference<?>) seen).get() == cur) return; // done for this picture
        javax.swing.Icon dis = b.getDisabledIcon();
        if (dis != null && !(dis instanceof UIResource) && !(dis instanceof DimIcon)) return; // one the editor chose
        java.awt.Image src = ((javax.swing.ImageIcon) cur).getImage();
        int w = src.getWidth(null), h = src.getHeight(null);
        if (w <= 0 || h <= 0 || w > 512 || h > 512) return;
        synchronized (dimmed) {
            java.awt.Image known = dimmed.get(src);
            if (known != null) {
                b.setDisabledIcon(new DimIcon(known));
                b.putClientProperty(DIMMED, new java.lang.ref.WeakReference<>(b.getIcon()));
                return;
            }
        }
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = img.getRGB(x, y);
                int a = (int) ((p >>> 24) * 0.34f);
                int r = (p >> 16) & 255, gr = (p >> 8) & 255, bl = p & 255;
                int m = (r + gr + bl) / 3;
                r = (r + m) / 2;
                gr = (gr + m) / 2;
                bl = (bl + m) / 2;
                img.setRGB(x, y, (a << 24) | (r << 16) | (gr << 8) | bl);
            }
        }
        synchronized (dimmed) {
            dimmed.put(src, img);
        }
        b.setDisabledIcon(new DimIcon(img));
        b.putClientProperty(DIMMED, new java.lang.ref.WeakReference<>(b.getIcon()));
    }

    private static void setIcon(JComponent j, String prop, javax.swing.Icon icon) {
        try {
            j.getClass().getMethod("set" + Character.toUpperCase(prop.charAt(0)) + prop.substring(1), javax.swing.Icon.class).invoke(j, icon);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // the icon stays
        }
    }

    /** The picture with its dark grey and black pixels light (alpha kept); null when it has none (nothing to change) or cannot be read. */
    private static java.awt.Image lift(java.awt.Image src) {
        if (src == null) return null;
        synchronized (lifted) {
            if (lifted.containsKey(src)) return lifted.get(src);
        }
        if (isKept(src)) { // the Ground and Area tools' icons keep their own look
            synchronized (lifted) {
                lifted.put(src, null);
            }
            return null;
        }
        java.awt.Image out = null;
        int w = src.getWidth(null), h = src.getHeight(null);
        if (w > 0 && h > 0 && w <= 512 && h <= 512) {
            java.awt.image.BufferedImage b = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = b.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.dispose();
            // a picture that is mostly light grey already (the Tiles tool) is left as it is; one with colours as well as dark greys (an arrow over a grid)
            // gets a softer light for its greys, so that they do not outshine the light details it has
            int opaque = 0, lightPx = 0, coloured = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int p = b.getRGB(x, y);
                    if ((p >>> 24) < 32) continue;
                    int r = (p >> 16) & 255, gr = (p >> 8) & 255, bl = p & 255;
                    opaque++;
                    if (Math.max(r, Math.max(gr, bl)) - Math.min(r, Math.min(gr, bl)) > 40) coloured++;
                    else if (lum(new Color(r, gr, bl)) >= 135) lightPx++;
                }
            }
            boolean any = false;
            if (lightPx * 4 < opaque) {
                float k = coloured * 5 > opaque ? 0.68f : 1f;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int p = b.getRGB(x, y);
                        int a = p >>> 24;
                        if (a == 0) continue;
                        int r = (p >> 16) & 255, gr = (p >> 8) & 255, bl = p & 255;
                        int max = Math.max(r, Math.max(gr, bl)), min = Math.min(r, Math.min(gr, bl));
                        int l = (int) (0.299 * r + 0.587 * gr + 0.114 * bl);
                        if (max - min <= 40 && l < 135) {
                            int n = Math.round((255 - l) * k); // dark grey -> light grey, black -> white
                            b.setRGB(x, y, (a << 24) | (n << 16) | (n << 8) | n);
                            any = true;
                        }
                    }
                }
            }
            if (any) out = b;
        }
        synchronized (lifted) {
            lifted.put(src, out);
        }
        return out;
    }

    /** The pictures of the game's Ground and Area tools: their icons are not changed in the dark looks (as the light ones, pixel for pixel). */
    private static int[] kept;

    private static boolean isKept(java.awt.Image src) {
        if (kept == null) {
            java.util.List<Integer> l = new java.util.ArrayList<>();
            for (String n : new String[] {"ground_brush", "area_definer"}) {
                try (java.io.InputStream in = DarkMode.class.getClassLoader().getResourceAsStream("rsrc/media/tudey/" + n + ".png")) {
                    if (in == null) continue;
                    java.awt.image.BufferedImage im = javax.imageio.ImageIO.read(in);
                    if (im != null) l.add(signature(argb(im)));
                } catch (java.io.IOException | RuntimeException e) {
                    // not known: that icon is treated like the others
                }
            }
            int[] k = new int[l.size()];
            for (int i = 0; i < k.length; i++) k[i] = l.get(i);
            kept = k;
        }
        int w = src.getWidth(null), h = src.getHeight(null);
        if (kept.length == 0 || w <= 0 || h <= 0 || w > 512 || h > 512) return false;
        int s = signature(argb(src));
        for (int k : kept) if (k == s) return true;
        return false;
    }

    /** The picture drawn onto a plain ARGB one (the same steps for the game's file and for an icon's picture, so that equal pictures give equal pixels). */
    private static java.awt.image.BufferedImage argb(java.awt.Image src) {
        java.awt.image.BufferedImage b = new java.awt.image.BufferedImage(src.getWidth(null), src.getHeight(null), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = b.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return b;
    }

    /** Size and pixels of a picture as one number (the pixels of the transparent parts do not count). */
    private static int signature(java.awt.image.BufferedImage im) {
        int h = im.getWidth() * 31 + im.getHeight();
        for (int y = 0; y < im.getHeight(); y++) {
            for (int x = 0; x < im.getWidth(); x++) {
                int p = im.getRGB(x, y);
                h = h * 31 + ((p >>> 24) == 0 ? 0 : p);
            }
        }
        return h;
    }

    private static final String PAGE = "skmods.dark.page", LINE = "skmods.dark.line";

    /** The text and link colours of an HTML page in an editor pane: the component's own (white), and a light blue for links. */
    private static void page(javax.swing.JEditorPane ep, boolean dark) {
        if (!(ep.getDocument() instanceof javax.swing.text.html.HTMLDocument)) return;
        javax.swing.text.html.HTMLDocument doc = (javax.swing.text.html.HTMLDocument) ep.getDocument();
        Object was = ep.getClientProperty(PAGE);
        boolean done = was instanceof java.lang.ref.WeakReference && ((java.lang.ref.WeakReference<?>) was).get() == doc;
        if (dark ? done : was == null) return; // done for this page already
        javax.swing.text.html.StyleSheet ss = doc.getStyleSheet();
        Color fg = ep.getForeground();
        if (dark) {
            ss.addRule("body { color: " + css(fg) + "; }");
            ss.addRule("a { color: #8ab4f8; }");
            ep.putClientProperty(PAGE, new java.lang.ref.WeakReference<>(doc)); // not the document: a text UI that is given one as a property takes it for the pane's own
        } else {
            ss.addRule("body { color: " + css(fg) + "; }");
            ss.addRule("a { color: #0000ff; }");
            ep.putClientProperty(PAGE, null);
        }
    }

    private static String css(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    /** A line border in a dark colour of its own gets the lightened colour (the border is replaced by one like it); put back with another theme. */
    private static void lineBorder(JComponent j) {
        javax.swing.border.LineBorder b = (javax.swing.border.LineBorder) j.getBorder();
        Color c = b.getLineColor();
        if (c != null && !(c instanceof UIResource) && lum(c) < 90) {
            j.putClientProperty(LINE, b);
            j.setBorder(new javax.swing.border.LineBorder(lighten(c), b.getThickness(), b.getRoundedCorners()));
        }
    }

    private static void setText(JComponent j, String text) {
        if (j instanceof javax.swing.JLabel) ((javax.swing.JLabel) j).setText(text);
        else ((javax.swing.JEditorPane) j).setText(text);
    }

    private static void borders(javax.swing.border.Border b, boolean dark) {
        if (b instanceof javax.swing.border.CompoundBorder) {
            borders(((javax.swing.border.CompoundBorder) b).getOutsideBorder(), dark);
            borders(((javax.swing.border.CompoundBorder) b).getInsideBorder(), dark);
        } else if (b instanceof javax.swing.border.TitledBorder) {
            javax.swing.border.TitledBorder t = (javax.swing.border.TitledBorder) b;
            Color c = t.getTitleColor();
            if (dark) {
                // Dark (Legacy): also the look's own title colour (a border made before the switch keeps the one it was given)
                if (c != null && (legacy || !(c instanceof UIResource)) && weak(c) && !titles.containsKey(t)) {
                    titles.put(t, c);
                    t.setTitleColor(lighten(c));
                }
            } else if (titles.containsKey(t)) {
                t.setTitleColor(titles.remove(t));
            }
            javax.swing.border.Border in = t.getBorder();
            if (in instanceof javax.swing.border.LineBorder) {
                javax.swing.border.LineBorder lb = (javax.swing.border.LineBorder) in;
                Color lc = lb.getLineColor();
                if (dark && legacy) {
                    if (lc != null && !(lc instanceof UIResource) && lum(lc) < 90) {
                        lines.put(t, in);
                        t.setBorder(new javax.swing.border.LineBorder(lighten(lc), lb.getThickness(), lb.getRoundedCorners()));
                    }
                } else if (lines.containsKey(t)) {
                    t.setBorder(lines.remove(t));
                }
            } else {
                borders(in, dark);
            }
        }
    }

    /** The colours the HTML names: a few of the usual names, as the HTML of the editors may use them. */
    private static final Map<String, Integer> NAMES = new HashMap<>();

    static {
        NAMES.put("black", 0x000000);
        NAMES.put("navy", 0x000080);
        NAMES.put("blue", 0x0000ff);
        NAMES.put("darkblue", 0x00008b);
        NAMES.put("maroon", 0x800000);
        NAMES.put("darkred", 0x8b0000);
        NAMES.put("red", 0xff0000);
        NAMES.put("green", 0x008000);
        NAMES.put("darkgreen", 0x006400);
        NAMES.put("purple", 0x800080);
        NAMES.put("teal", 0x008080);
        NAMES.put("olive", 0x808000);
        NAMES.put("brown", 0xa52a2a);
        NAMES.put("gray", 0x808080);
        NAMES.put("grey", 0x808080);
        NAMES.put("darkgray", 0xa9a9a9);
        NAMES.put("dimgray", 0x696969);
    }

    private static final Pattern HTML_COLOR = Pattern.compile("(?<![-\\w])(color\\s*[=:]\\s*[\"']?)(#[0-9a-fA-F]{6}|#[0-9a-fA-F]{3}\\b|[a-zA-Z]+)");
    private static final Pattern HEX = Pattern.compile("#([0-9a-fA-F]{6})\\b");

    /**
     * The colours of an HTML text that are too dark to read on a dark panel, lightened: the others (the green and the red of a help text) stay what
     * they are. A text without a colour of its own takes the component's.
     */
    static String lightHtml(String html) {
        StringBuilder out = new StringBuilder();
        if (!legacy) { // Dark (FlatLaf): every dark colour written as #rrggbb
            Matcher m = HEX.matcher(html);
            while (m.find()) {
                Color c = new Color(Integer.parseInt(m.group(1), 16));
                Color n = lum(c) < 110 ? lighten(c) : c;
                m.appendReplacement(out, String.format("#%02x%02x%02x", n.getRed(), n.getGreen(), n.getBlue()));
            }
            m.appendTail(out);
            return out.toString();
        }
        Matcher m = HTML_COLOR.matcher(html);
        while (m.find()) {
            String v = m.group(2);
            Integer rgb;
            if (v.startsWith("#")) {
                String h = v.substring(1);
                if (h.length() == 3) h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
                rgb = Integer.parseInt(h, 16);
            } else {
                rgb = NAMES.get(v.toLowerCase(java.util.Locale.ROOT));
            }
            String rep = m.group(0);
            if (rgb != null) {
                Color c = new Color(rgb);
                if (weak(c)) {
                    Color n = lighten(c);
                    rep = m.group(1) + String.format("#%02x%02x%02x", n.getRed(), n.getGreen(), n.getBlue());
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(rep));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * A text colour too dark to read on a dark panel. Dark (Legacy): a dark colour, or a grey (the editors use mid greys for some titles and notes) up
     * to a fairly light one; Dark (FlatLaf): a dark colour.
     */
    static boolean weak(Color c) {
        int l = lum(c);
        if (!legacy) return l < 110;
        if (l < 90) return true;
        float[] hsb = Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
        return hsb[1] < 0.2f && l < 150;
    }

    static int lum(Color c) {
        return (int) (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue());
    }

    /**
     * A light panel colour as a dark one. Dark (Legacy): of the same hue, white becoming 43 and the editors' panel grey (238) about 56, the shades
     * between keeping their order; Dark (FlatLaf): 238 becomes 60, the look's own, darker shades a little lighter.
     */
    static Color darken(Color c) {
        int l = Math.max(1, lum(c));
        float k = legacy ? Math.max(34f, 224f - 0.71f * l) / l : Math.max(35, Math.min(110, 298 - l)) / (float) l;
        return new Color(Math.min(255, Math.round(c.getRed() * k)), Math.min(255, Math.round(c.getGreen() * k)), Math.min(255, Math.round(c.getBlue() * k)),
            c.getAlpha());
    }

    /**
     * A dark text colour as a light one of the same hue. Dark (Legacy): red stays red, green stays green, brighter, and paler where a pure colour
     * would still be dark; a mid grey becomes a softer light grey. Dark (FlatLaf): halfway to white (blue becomes a light blue).
     */
    static Color lighten(Color c) {
        if (!legacy) {
            return new Color(c.getRed() + (255 - c.getRed()) * 55 / 100, c.getGreen() + (255 - c.getGreen()) * 55 / 100,
                c.getBlue() + (255 - c.getBlue()) * 55 / 100, c.getAlpha());
        }
        float[] hsb = Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
        float s = hsb[1] > 0.12f ? Math.min(0.9f, hsb[1]) : hsb[1];
        float b = hsb[1] <= 0.12f && lum(c) >= 60 ? 0.82f : 0.96f; // a mid grey stays a softer grey, black and dark colours become fully light
        Color n = Color.getHSBColor(hsb[0], s, b);
        while (lum(n) < 150 && s > 0.12f) {
            s -= 0.05f;
            n = Color.getHSBColor(hsb[0], s, b);
        }
        return new Color(n.getRed(), n.getGreen(), n.getBlue(), c.getAlpha());
    }

    // ---- FlatLaf's stylesheet ----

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
        UIManager.put("ToolBar.hoverButtonGroupBackground", new javax.swing.plaf.ColorUIResource(new Color(0, 0, 0, 0)));
        for (Map.Entry<Object, Object> en : UIManager.getDefaults().entrySet()) {
            Object old = was.get(en.getKey());
            if (!java.util.Objects.equals(old, en.getValue())) before.put(en.getKey(), old);
        }
        // the stylesheet is made for the dark theme: with the light one, its fonts and sizes are kept and its colours go
        if (!dark) for (Object k : new java.util.ArrayList<>(before.keySet())) if (UIManager.get(k) instanceof Color && !"ToolBar.hoverButtonGroupBackground".equals(k)) UIManager.put(k, null);
    }

    /** The view's grid and background: dark for Dark (FlatLaf) (Knight Launcher's editors have them so); the user's own for the other themes. */
    private static void view(Object editor, boolean dark) {
        if (editor instanceof ControlledEditor) ((ControlledEditor) editor).darkView(dark);
    }
}
