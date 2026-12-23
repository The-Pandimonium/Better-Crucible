package dev.skmods.editor;

import com.threerings.config.ConfigManager;
import com.threerings.config.ConfigReference;
import com.threerings.math.Rect;
import com.threerings.tudey.data.TudeySceneModel;
import com.threerings.tudey.tools.EditorTool;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;

/**
 * The "Errors" tool of the Crucible editor's tool bar, next to the selection, the brushes and the eraser. It lists every validation error of the
 * scene (what the editor's Valid / INVALID button reports, one line each). An error that belongs to a place or a thing (a missing tile, a blocked
 * connector, a camera that is not allowed) has a <b>Move Camera</b> button next to it: it moves the camera there and marks the place in red for
 * about five seconds. General errors (no control points, too few entrances ...) belong nowhere in particular and have no button.
 *
 * <p>The errors are text only, so the place is read out of the text: coordinates ({@code [12, 40]}, {@code near 12.5, 40.0}) or the name or tag of
 * what is meant (the thing's config name, or a tag). The highlight is drawn by the editor ({@link ControlledEditor#compositeView()}) so it shows
 * whatever tool is selected.
 */
public final class ErrorsTool extends EditorTool {
    /** What the tool needs of the editor. */
    interface Host {
        /** Runs the editor's own validation: its errors, one text each (empty when the scene is valid). */
        List<String> validationErrors();

        TudeySceneModel scene();

        /** Moves the camera so it looks at the world point. */
        void moveCameraTo(float x, float y, float z);
    }

    /** Where an error is: the rectangle in the scene (world units) and its elevation step. */
    static final class Place {
        final float minX, minY, maxX, maxY;
        final int elevation;

        Place(float minX, float minY, float maxX, float maxY, int elevation) {
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
            this.elevation = elevation;
        }
    }

    private static final Pattern BRACKET = Pattern.compile("\\[(-?\\d+(?:\\.\\d+)?), (-?\\d+(?:\\.\\d+)?)\\]");
    private static final Pattern NEAR = Pattern.compile("(?:near|at) (-?\\d+(?:\\.\\d+)?), (-?\\d+(?:\\.\\d+)?)");

    private final Host host;
    private final JPanel list = Ui.stack(6);
    private final Ui.Status status = new Ui.Status();
    private final Ui.Card summary = Ui.card(null);
    private Marker marker;
    /** What a part of the scene that the walkable check can show is for (set by the editor when that tool is there). */
    Runnable showWalkable;

    ErrorsTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor);
        this.host = host;
        setLayout(new BorderLayout(0, 6));
        JPanel north = Ui.stack(6);
        north.add(Ui.header(Ui.Glyph.ERROR, Ui.Tone.ERROR.color(), "Errors", "What the game's own check reports. A scene with errors cannot be played or published.",
            Ui.primary("Check Again", Ui.Glyph.REFRESH, this::refresh, "Run the game's validation again.")));
        north.add(summary);
        add(north, BorderLayout.NORTH);
        JScrollPane scroll = Ui.scroll(list);
        scroll.setPreferredSize(new Dimension(320, 160));
        add(scroll, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    @Override
    public void setButton(JToggleButton button) {
        super.setButton(button);
        // a label under the icon, in the size the editor gives its labelled tool buttons (56 x 56)
        button.setText("Errors");
        button.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        button.setVerticalAlignment(javax.swing.SwingConstants.CENTER);
        button.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        button.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        button.setMargin(new java.awt.Insets(2, 2, 2, 2));
        Dimension size = new Dimension(56, 56);
        button.setMinimumSize(size);
        button.setMaximumSize(size);
        button.setPreferredSize(size);
        button.setToolTipText("Errors: List what the editor's validation reports, and go to where each problem is.");
    }

    /** The tool was chosen: look again, since the scene has changed since last time. */
    @Override
    public void activate() {
        super.activate();
        SwingUtilities.invokeLater(this::refresh);
    }

    // ---- what the game's messages mean ----

    /** A kind of message of the game's validation: how to tell it, what to call it, what it means and what to do. */
    private record Kind(Pattern match, String title, String means, String fix, boolean walkable) {
        Kind(String regex, String title, String means, String fix) {
            this(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), title, means, fix, false);
        }

        Kind walk() {
            return new Kind(match, title, means, fix, true);
        }
    }

    private static final List<Kind> KINDS = List.of(
        new Kind("^Flooring is not continuous", "Floor Heights Do Not Meet",
            "A walkable tile touches floor (at its side or only at a corner) that is more than half a step higher or lower. Players cannot cross that edge.",
            "Put a ramp between the two heights, make them the same height, or put a wall or blocked tile between them.").walk(),
        new Kind("^Missing tile", "Hole Next to Walkable Floor", "A walkable tile is next to a cell with no tile at all, so a player could step off the level.",
            "Fill the cell with floor, or put a wall there.").walk(),
        new Kind("^No walkable path between the connectors", "Connectors Are Not Joined", "There is no way to walk from one connector to another.",
            "Join them with floor. (The Walkable tool shows which parts are cut off.)").walk(),
        new Kind("^Connector is blocked", "Connector Is Blocked", "Something stands in the opening of a connector, so it cannot be walked through.", "Clear the cells in front of the connector."),
        new Kind("^Connector at .*: ", "Connector Neck Is Wrong", "Each connector needs a straight neck: 3 rows of 5 walkable floor tiles at its height, between straight edge pieces, with 1 empty tile beside each edge piece.",
            "Fix the named cell, then check again."),
        new Kind("^Each connector needs a straight neck", "How a Connector Neck Is Built", "It is 3 rows of 5 walkable floor tiles at the connector's height, between straight edge pieces (not corners), with 1 empty tile beside each edge piece.", null),
        new Kind("^Width and height of level must be", "Level Is Too Big", "The level must be less than 512 tiles wide and tall.", "Remove whatever lies furthest out."),
        new Kind("^Tile too far from camera", "Out of the Camera's Reach", "The Blast Network camera only sees 30 tiles around it, and this tile is farther away.", "Move the camera to the middle, or bring the tiles closer."),
        new Kind("^Exactly 1 'Camera/Blast Network'", "Camera Needed", "A Blast Network level needs exactly one 'Camera/Blast Network' prop, in the middle of where players are.", "Place one with the Place tool, or remove the extras."),
        new Kind("^You need at least 8 entrances", "Not Enough Entrances", "A room needs at least 8 entrances ('Dynamic/Portal/Level Start').", "Place more Level Start portals."),
        new Kind("^Connector must face east or west", "Connector Faces the Wrong Way", "Connectors in this kind of level must open to the east or the west.", "Rotate the connector."),
        new Kind("^Connector tiles not permitted", "Connectors Are Not Allowed Here", "This kind of level cannot have connector tiles.", "Remove them."),
        new Kind("^(Special cameras aren't allowed|No cameras permitted|Invalid camera found|'.*' is required, and no other cameras)", "Camera Not Allowed", "This kind of level allows only its own camera.", "Remove the other cameras. (The Globals tool lists them.)"),
        new Kind("^At most one ", "Too Many of One Global", "A level can have only one music track, global sound, skybox, and fog, and up to two global particle effects.", "Remove the extra ones in the Globals tool."),
        new Kind("^(Control point missing tag|Reused cp tag|Control point doesn't have valid tag|No control points found)", "Control Points", "Each control point needs its own tag: CP1, CP2, and so on.", "Give each control point a different tag."),
        new Kind("^Base connections invalid", "Base Connections", "Exactly one of each base connection is needed.", null),
        new Kind("^Entry intersects the (left|right)", "Something in a Locker Room", "Nothing may be placed in the teams' locker rooms.", "Move it out of the locker room."),
        new Kind("^Entrance portals may not be used in Lockdown", "Entrance Portal in Lockdown", "Lockdown levels cannot use entrance portals.", "Remove it."),
        new Kind("^Lockdown Control Points not permitted", "Lockdown Control Point", "Only Lockdown levels can have Lockdown control points.", "Remove it."),
        new Kind("^Blank (tile|placeable|scene global) entry found", "Empty Thing in the Scene", "Something in the scene has no configuration.", "Find it and delete it."));

    private static Kind kindOf(String text) {
        for (Kind k : KINDS) if (k.match.matcher(text).find()) return k;
        return null;
    }

    private void refresh() {
        List<String> errors;
        try {
            errors = host.validationErrors();
        } catch (RuntimeException ex) {
            errors = new ArrayList<>();
            errors.add("The validation itself failed: " + ex);
        }
        // the messages by kind, in the order they first come (a message the mod does not know is a kind of its own)
        java.util.Map<Object, List<String>> groups = new java.util.LinkedHashMap<>();
        for (String text : errors) {
            Kind k = kindOf(text);
            groups.computeIfAbsent(k != null ? k : text, x -> new ArrayList<>()).add(text);
        }
        list.removeAll();
        summary.removeAll();
        if (errors.isEmpty()) {
            summary.edge(Ui.Tone.OK.color());
            summary.add(new JLabel(Ui.Glyph.CHECK.icon(18, Ui.Tone.OK)), BorderLayout.WEST);
            summary.add(Ui.text("The scene is valid.", Ui.Role.BODY).tone(Ui.Tone.OK.color()), BorderLayout.CENTER);
            list.add(Ui.empty(Ui.Glyph.CHECK, Ui.Tone.OK, "Nothing to Fix", "The game's check found no errors."));
            status.say(" ", null);
        } else {
            summary.edge(Ui.Tone.ERROR.color());
            summary.add(new JLabel(Ui.Glyph.ERROR.icon(18, Ui.Tone.ERROR)), BorderLayout.WEST);
            summary.add(Ui.text(errors.size() + (errors.size() == 1 ? " error" : " errors") + (groups.size() < errors.size() ? " of " + groups.size() + (groups.size() == 1 ? " kind" : " kinds") : ""), Ui.Role.BODY)
                .tone(Ui.Tone.ERROR.color()), BorderLayout.CENTER);
            for (java.util.Map.Entry<Object, List<String>> g : groups.entrySet()) list.add(card(g.getKey() instanceof Kind ? (Kind) g.getKey() : null, g.getValue()));
            status.say("Click a place to move the camera there. It is outlined in red.", null);
        }
        summary.revalidate();
        list.revalidate();
        list.repaint();
    }

    /** One kind of error: what it is, what it means, what to do, and every place it is at (each a button). */
    private JPanel card(Kind kind, List<String> texts) {
        List<javax.swing.JComponent> lines = new ArrayList<>();
        String title;
        if (kind != null) {
            title = kind.title + (texts.size() > 1 ? "  (" + texts.size() + ")" : "");
            lines.add(Ui.wrap(kind.means, Ui.Role.MUTED, 250));
            if (kind.fix != null) {
                Ui.Text fix = Ui.wrap(kind.fix, Ui.Role.SMALL, 240);
                fix.setIcon(Ui.Glyph.CHEVRON_RIGHT.icon(10, Ui.Tone.ERROR));
                lines.add(fix);
            }
            // what the game said, when it says more than where (the neck's problem, the camera's name)
            for (String t : texts) {
                String detail = detail(kind, t);
                if (detail != null && texts.size() <= 6) lines.add(Ui.wrap(detail, Ui.Role.SMALL, 250));
            }
        } else {
            title = texts.get(0);
        }
        // the places, as buttons
        List<java.awt.Component> places = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int shown = 0;
        for (String t : texts) {
            Place p = locate(t);
            if (p == null) continue;
            String at = "(" + Math.round(p.minX) + ", " + Math.round(p.minY) + ")";
            if (!seen.add(at)) continue;
            if (++shown > 40) continue;
            Ui.Flat b = Ui.button(at, Ui.Glyph.GO, () -> goTo(p), "Move the camera there and outline it in red.");
            b.setFont(Ui.font(java.awt.Font.PLAIN, 11f));
            places.add(b);
        }
        if (shown > 40) places.add(Ui.chip("and " + (shown - 40) + " more", Ui.Tone.NEUTRAL));
        if (!places.isEmpty()) lines.add(Ui.flow(places.toArray(new java.awt.Component[0])));
        javax.swing.JComponent[] actions = {};
        if (kind != null && kind.walkable && showWalkable != null)
            actions = new javax.swing.JComponent[] {Ui.icon(Ui.Glyph.STEPS, showWalkable, "Open the Walkable tool, which shows the floor's heights and where they do not meet.")};
        return Ui.item(Ui.Glyph.ERROR, Ui.Tone.ERROR, title, lines.toArray(new javax.swing.JComponent[0]), actions);
    }

    /** What a message says beyond its kind and its place (null when nothing). */
    private static String detail(Kind kind, String text) {
        Matcher m = kind.match.matcher(text);
        if (!m.find()) return null;
        String rest = text.substring(m.end()).replaceFirst("^[:\\s]+", "").trim();
        if (kind.title.startsWith("Connector Neck")) return text.replaceFirst("^Connector at ", "At ");
        if (rest.isEmpty() || rest.matches("[\\[(]?-?\\d+(\\.\\d+)?, -?\\d+(\\.\\d+)?[\\])]?.*") || rest.matches("near .*")) return null;
        return text;
    }

    // ---- where an error is ----

    /** The place the text of an error is about, or null when it is a general error (or the place cannot be told). */
    Place locate(String text) {
        try {
            TudeySceneModel scene = host.scene();
            ConfigManager cfg = _editor.getConfigManager();
            if (scene == null) return null;
            Matcher m = BRACKET.matcher(text);
            boolean bracket = m.find();
            if (!bracket) {
                m = NEAR.matcher(text);
                if (!m.find()) return byThing(scene, cfg, text);
            }
            float x = Float.parseFloat(m.group(1)), y = Float.parseFloat(m.group(2));
            boolean whole = bracket && !m.group(1).contains(".") && !m.group(2).contains(".");
            int step = _editor.getGrid().getElevation();
            if (whole) {
                TudeySceneModel.TileEntry tile = scene.getTileEntry((int) x, (int) y);
                if (tile != null) step = tile.getElevation();
                return new Place(x, y, x + 1f, y + 1f, step);
            }
            return new Place(x - 0.5f, y - 0.5f, x + 0.5f, y + 0.5f, step);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** "Invalid camera found: Camera/Foo", "Reused cp tag: CP1": what comes after the last colon (or the last sentence) names a thing or a tag of the scene. */
    private Place byThing(TudeySceneModel scene, ConfigManager cfg, String text) {
        String tail = text;
        int i = Math.max(text.lastIndexOf(": "), text.lastIndexOf(". "));
        if (i >= 0) tail = text.substring(i + 2);
        tail = tail.trim();
        if (tail.length() > 1 && tail.startsWith("'") && tail.endsWith("'")) tail = tail.substring(1, tail.length() - 1);
        if (tail.isEmpty()) return null;
        TudeySceneModel.Entry found = null;
        for (TudeySceneModel.Entry en : scene.getEntries()) {
            ConfigReference<?> ref = en.getReference();
            if (ref != null && tail.equals(ref.getName())) {
                found = en;
                if (!(en instanceof TudeySceneModel.TileEntry)) break;
            }
        }
        if (found == null) {
            List<TudeySceneModel.Entry> tagged = scene.getTaggedEntries(tail);
            if (tagged != null && !tagged.isEmpty()) found = tagged.get(0);
        }
        return found == null ? null : of(found, cfg);
    }

    private Place of(TudeySceneModel.Entry en, ConfigManager cfg) {
        Rect r = new Rect();
        en.getBounds(cfg, r);
        float minX = r.getMinimumExtent().x, minY = r.getMinimumExtent().y, maxX = r.getMaximumExtent().x, maxY = r.getMaximumExtent().y;
        if (!(maxX - minX > 0.01f) || !(maxY - minY > 0.01f)) {
            com.threerings.math.Vector2f at = en.getTranslation(cfg);
            if (at == null) return null;
            minX = at.x - 0.5f;
            maxX = at.x + 0.5f;
            minY = at.y - 0.5f;
            maxY = at.y + 0.5f;
        }
        return new Place(minX, minY, maxX, maxY, en.getElevation());
    }

    // ---- moving there, and the red mark ----

    private void goTo(Place p) {
        float z = com.threerings.tudey.util.TudeySceneMetrics.getTileZ(p.elevation);
        host.moveCameraTo((p.minX + p.maxX) / 2f, (p.minY + p.maxY) / 2f, z);
        mark(p);
    }

    /** Marks the place in red for about five seconds. */
    private void mark(Place p) {
        if (marker == null) marker = new Marker(_editor, 1f, 0.05f, 0.05f);
        marker.show(p.minX, p.minY, p.maxX, p.maxY, p.elevation, 5f);
    }

    /** Called by the editor on every frame it draws, whatever tool is chosen. */
    void compositeHighlight() {
        if (marker != null) marker.composite();
    }

    // ---- the tool bar icon ----

    /** The tool's icon (the editor's own icons come from its resources; this one is drawn): a red warning triangle with an exclamation mark. */
    static ImageIcon icon() {
        BufferedImage img = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        java.awt.Polygon tri = new java.awt.Polygon(new int[]{12, 22, 2}, new int[]{2, 21, 21}, 3);
        g.setColor(new Color(214, 40, 40));
        g.fillPolygon(tri);
        g.setColor(new Color(120, 0, 0));
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawPolygon(tri);
        g.setColor(Color.WHITE);
        g.fillRoundRect(11, 8, 3, 7, 2, 2);
        g.fillOval(11, 16, 3, 3);
        g.dispose();
        return new ImageIcon(img);
    }
}
