package dev.skmods.editor;

import com.threerings.config.ConfigManager;
import com.threerings.math.Rect;
import com.threerings.tudey.data.TudeySceneModel;
import com.threerings.tudey.util.Coord;
import com.threerings.tudey.util.CoordIntMap;
import java.awt.BorderLayout;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * The "Walkable" tool: where players can walk, worked out the way the game's own check does it (its walkable map, from the level's entrances and
 * connectors over every cell nothing blocks), and what is wrong with it: floor heights that do not meet (a walkable cell next to floor more than half
 * a step higher or lower, sideways or only at a corner, with nothing blocking the step), holes beside walkable floor, and floor no player can reach.
 * The walkable area is outlined in green over the level, the seams in red, the floor no one reaches in amber; each problem is a card that goes there.
 */
final class WalkTool extends PanelTool {
    private final JPanel list = Ui.stack(6);
    private final Ui.Status status = new Ui.Status();
    private final Ui.Toggle showWalk = Ui.toggle("Walkable", Ui.Tone.OK, true, null), showSeams = Ui.toggle("Problems", Ui.Tone.ERROR, true, null),
        showLost = Ui.toggle("Unreachable", Ui.Tone.WARNING, true, null);
    private Rays overlay;
    private Marker spot;
    private Result last;

    /** What one look at the level found. */
    static final class Result {
        final Set<Coord> walk = new HashSet<>(), missing = new HashSet<>(), lost = new HashSet<>();
        /** Each seam: {the walkable cell x, y, the other x, y}, once for each pair. */
        final List<int[]> seams = new ArrayList<>();
        final Map<Coord, Float> z = new HashMap<>();
        /** What else the game's check said about the walkable area (blocked connectors, connectors not joined). */
        final List<String> notes = new ArrayList<>();
        String failed;
    }

    WalkTool(com.threerings.tudey.tools.SceneEditor editor, Host host) {
        super(editor, host, "Walkable", "Walkable: Where players can walk, and where floor heights do not meet.", Colors.NONE,
            "It works out where players can walk the same way the game's own check does: from the level's entrances and connectors, across every cell that nothing blocks. "
+ "It outlines that area in <font color='#3fb950'><b>green</b></font>. It marks in <font color='#f85149'><b>red</b></font> where a walkable cell meets floor more than half a step higher or lower "
+ "(at its side or only at a corner) with nothing blocking the step, as well as holes beside walkable floor. Floor that no player can reach is outlined in <font color='#d29922'><b>amber</b></font>. "
+ "These are what the Errors tool reports as \u201cFlooring is not continuous\u201d and \u201cMissing tile\u201d. To fix a seam, add a ramp, make both sides the same height, or put a wall or blocking tile between them.");
        JPanel north = Ui.stack(6);
        north.add(Ui.header(Ui.Glyph.STEPS, Ui.Tone.OK.color(), "Walkable", "Where players can walk, and where floor heights do not meet.",
            Ui.primary("Check", Ui.Glyph.REFRESH, this::refresh, "Work out the walkable area again.")));
        for (Ui.Toggle t : new Ui.Toggle[] {showWalk, showSeams, showLost}) t.addActionListener(ev -> draw());
        north.add(Ui.flow(showWalk, showSeams, showLost));
        add(north, BorderLayout.NORTH);
        add(scrolling(list, 340, 230), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    @Override
    public void activate() {
        super.activate();
        SwingUtilities.invokeLater(this::refresh);
    }

    @Override
    public void deactivate() {
        super.deactivate();
        if (overlay != null) overlay.clear();
    }

    /** Called by the editor on every frame it draws: the overlay (while the tool is chosen) and the outline of a place gone to. */
    @Override
    void compositeHighlight() {
        super.compositeHighlight();
        if (overlay != null) overlay.composite();
        if (spot != null) spot.composite();
    }

    // ---- working it out ----

    /** The walkable area of the scene and its problems, by the game's own walkable map (null type: the level's type is not known). */
    static Result look(TudeySceneModel scene, ConfigManager cfg, Object loveType) {
        Result r = new Result();
        if (loveType == null) {
            r.failed = "The level's type is not known yet. Save it, or open it as a Crucible level.";
            return r;
        }
        Set<Coord> walk, missing;
        CoordIntMap blocked;
        List<String> said = new ArrayList<>();
        try {
            Class<?> type = Game.cls("com.threerings.projectx.love.data.MapImpl");
            java.lang.reflect.Constructor<?> make = type.getDeclaredConstructors()[0];
            make.setAccessible(true);
            Object map = make.newInstance(loveType, null, null, cfg, new Rect(), new Rect(), scene, said, new boolean[] {true});
            Game.method("com.threerings.tudey.a.c.Map#handleTudeySceneModel", TudeySceneModel.class).invoke(map, scene);
            walk = cast(Game.field("com.threerings.tudey.a.c.Map#hashSet3").get(map));
            missing = cast(Game.field("com.threerings.tudey.a.c.Map#hashSet").get(map));
            blocked = (CoordIntMap) Game.field("com.threerings.tudey.a.c.Map#coordIntMap").get(map);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            Throwable c = ex instanceof java.lang.reflect.InvocationTargetException && ex.getCause() != null ? ex.getCause() : ex;
            r.failed = "The game's walkable map could not be made: " + c;
            c.printStackTrace();
            return r;
        }
        r.walk.addAll(walk);
        r.missing.addAll(missing);
        for (String s : said) if (!s.startsWith("Flooring is not continuous")) r.notes.add(s);
        // the seams, as the game finds them: a walkable cell, and floor around it (all eight sides) more than half a step away, not blocked
        CoordIntMap flags = scene.getCollisionFlags();
        Set<Long> seen = new HashSet<>();
        for (Coord c : r.walk) {
            float f = z(scene, r, c.x, c.y);
            if (Float.isNaN(f)) continue;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int x = c.x + dx, y = c.y + dy;
                    float g = z(scene, r, x, y);
                    if (Float.isNaN(g) || Math.abs(f - g) <= 0.5f) continue;
                    Integer fl = flags.get(new Coord(x, y));
                    if (fl != null && (fl & 3) != 0) continue;
                    long a = key(c.x, c.y), b = key(x, y);
                    if (!seen.add(Math.min(a, b) * 31 + Math.max(a, b))) continue;
                    r.seams.add(new int[] {c.x, c.y, x, y});
                }
            }
        }
        // floor nothing blocks that the walkable map does not reach
        for (CoordIntMap.CoordIntEntry e : blocked.coordIntEntrySet()) {
            if (e.getIntValue() != 0) continue;
            Coord c = e.getKey();
            if (r.walk.contains(c) || Float.isNaN(z(scene, r, c.x, c.y))) continue;
            r.lost.add(new Coord(c.x, c.y));
        }
        return r;
    }

    @SuppressWarnings("unchecked")
    private static Set<Coord> cast(Object o) {
        return (Set<Coord>) o;
    }

    private static long key(int x, int y) {
        return ((long) x << 32) ^ (y & 0xffffffffL);
    }

    private static float z(TudeySceneModel scene, Result r, int x, int y) {
        Coord c = new Coord(x, y);
        Float v = r.z.get(c);
        if (v == null) {
            v = scene.getFloorZ(x, y, Float.NaN);
            r.z.put(c, v);
        }
        return v;
    }

    /** Groups of cells that touch (sides or corners), largest first. */
    static List<List<Coord>> groups(Set<Coord> cells) {
        Set<Coord> left = new HashSet<>(cells);
        List<List<Coord>> out = new ArrayList<>();
        while (!left.isEmpty()) {
            Coord start = left.iterator().next();
            left.remove(start);
            List<Coord> g = new ArrayList<>();
            ArrayDeque<Coord> q = new ArrayDeque<>();
            q.add(start);
            while (!q.isEmpty()) {
                Coord c = q.poll();
                g.add(c);
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    Coord n = new Coord(c.x + dx, c.y + dy);
                    if (left.remove(n)) q.add(n);
                }
            }
            out.add(g);
        }
        out.sort((a, b) -> b.size() - a.size());
        return out;
    }

    // ---- the panel ----

    private void refresh() {
        TudeySceneModel scene = scene();
        if (scene == null) return;
        Object type = host.loveType();
        last = look(scene, cfg(), type);
        render();
        draw();
    }

    private void render() {
        list.removeAll();
        Result r = last;
        if (r == null) return;
        if (r.failed != null) {
            list.add(Ui.item(Ui.Glyph.WARNING, Ui.Tone.WARNING, "Could Not Check the Level", new JComponent[] {Ui.wrap(r.failed, Ui.Role.MUTED, 260)}));
            status.say(" ", null);
            list.revalidate();
            list.repaint();
            return;
        }
        // the summary: how much is walkable, and the heights it is at
        Ui.Card sum = Ui.card(Ui.Tone.OK.color());
        JPanel s = Ui.stack(4);
        s.add(Ui.flow(Ui.chip(r.walk.size() + " walkable cells", Ui.Tone.OK, Ui.Glyph.STEPS),
            Ui.chip(r.seams.size() + (r.seams.size() == 1 ? " seam" : " seams"), r.seams.isEmpty() ? Ui.Tone.NEUTRAL : Ui.Tone.ERROR, Ui.Glyph.ERROR),
            Ui.chip(r.missing.size() + (r.missing.size() == 1 ? " hole" : " holes"), r.missing.isEmpty() ? Ui.Tone.NEUTRAL : Ui.Tone.ERROR, Ui.Glyph.WARNING),
            Ui.chip(r.lost.size() + " unreachable cells", r.lost.isEmpty() ? Ui.Tone.NEUTRAL : Ui.Tone.WARNING, Ui.Glyph.EYE)));
        TreeMap<Float, Integer> heights = new TreeMap<>();
        for (Coord c : r.walk) {
            Float v = r.z.get(c);
            if (v != null && !v.isNaN()) heights.merge(v, 1, Integer::sum);
        }
        if (!heights.isEmpty()) {
            List<java.awt.Component> hs = new ArrayList<>();
            int shown = 0;
            for (Map.Entry<Float, Integer> h : heights.entrySet()) {
                if (++shown > 10) break;
                hs.add(Ui.chip("Height " + num(h.getKey()) + ": " + h.getValue() + (h.getValue() == 1 ? " cell" : " cells"), Ui.Tone.NEUTRAL));
            }
            s.add(Ui.text("Walkable floor by height", Ui.Role.SMALL));
            s.add(Ui.flow(hs.toArray(new java.awt.Component[0])));
        }
        sum.add(s, BorderLayout.CENTER);
        list.add(sum);
        // the seams, grouped by where they are
        if (!r.seams.isEmpty()) {
            Map<Coord, List<int[]>> byCell = new HashMap<>();
            for (int[] seam : r.seams) {
                byCell.computeIfAbsent(new Coord(seam[0], seam[1]), k -> new ArrayList<>()).add(seam);
                byCell.computeIfAbsent(new Coord(seam[2], seam[3]), k -> new ArrayList<>()).add(seam);
            }
            List<List<Coord>> gs = groups(byCell.keySet());
            list.add(Ui.section("Floor heights do not meet", String.valueOf(gs.size())));
            int n = 0;
            for (List<Coord> g : gs) {
                if (++n > 40) break;
                Set<int[]> pairs = new java.util.LinkedHashSet<>();
                for (Coord c : g) pairs.addAll(byCell.get(c));
                list.add(seamCard(g, pairs, r));
            }
        }
        if (!r.missing.isEmpty()) {
            List<List<Coord>> gs = groups(r.missing);
            list.add(Ui.section("Holes beside walkable floor", String.valueOf(gs.size())));
            int n = 0;
            for (List<Coord> g : gs) {
                if (++n > 30) break;
                list.add(placeCard(g, Ui.Glyph.WARNING, Ui.Tone.ERROR, g.size() == 1 ? "A cell with no tile" : g.size() + " cells with no tile",
                    "Walkable floor runs up to it, so a player could step off the level. Fill it with floor, or put a wall there."));
            }
        }
        if (!r.notes.isEmpty()) {
            list.add(Ui.section("Connectors", String.valueOf(r.notes.size())));
            for (String note : r.notes) list.add(Ui.item(Ui.Glyph.ERROR, Ui.Tone.ERROR, note, new JComponent[0]));
        }
        if (!r.lost.isEmpty()) {
            List<List<Coord>> gs = groups(r.lost);
            list.add(Ui.section("Floor no player can reach", String.valueOf(gs.size())));
            int n = 0;
            for (List<Coord> g : gs) {
                if (++n > 30) break;
                list.add(placeCard(g, Ui.Glyph.EYE, Ui.Tone.WARNING, g.size() + (g.size() == 1 ? " cell" : " cells") + " cut off",
                    "No entrance leads to this open floor. It is not an error, but players will never stand there. Join it to the rest of the level, or block it off on purpose."));
            }
        }
        if (r.seams.isEmpty() && r.missing.isEmpty() && r.notes.isEmpty())
            list.add(Ui.empty(Ui.Glyph.CHECK, Ui.Tone.OK, "Every Step Can Be Walked", "There are no floor heights that do not meet, and no holes beside walkable floor."));
        status.say(r.seams.isEmpty() && r.missing.isEmpty() && r.notes.isEmpty() ? "The walkable area is continuous." : "Click a place to go there. The overlay shows all of them.",
            r.seams.isEmpty() && r.missing.isEmpty() && r.notes.isEmpty() ? Ui.Tone.OK : null);
        list.revalidate();
        list.repaint();
    }

    private JComponent seamCard(List<Coord> cells, Set<int[]> pairs, Result r) {
        TreeMap<Float, Integer> hs = new TreeMap<>();
        boolean diagonalOnly = true;
        float step = 0;
        for (int[] p : pairs) {
            float a = r.z.get(new Coord(p[0], p[1])), b = r.z.get(new Coord(p[2], p[3]));
            hs.merge(a, 1, Integer::sum);
            hs.merge(b, 1, Integer::sum);
            step = Math.max(step, Math.abs(a - b));
            if (p[0] == p[2] || p[1] == p[3]) diagonalOnly = false;
        }
        List<java.awt.Component> chips = new ArrayList<>();
        for (Float h : hs.keySet()) chips.add(Ui.chip("Height " + num(h), Ui.Tone.NEUTRAL));
        chips.add(Ui.chip("Step " + num(step), Ui.Tone.ERROR));
        if (diagonalOnly) chips.add(Ui.chip("Corners only", Ui.Tone.WARNING));
        int[] b = bounds(cells);
        String where = "near (" + b[0] + ", " + b[1] + ")";
        List<JComponent> lines = new ArrayList<>();
        lines.add(Ui.flow(chips.toArray(new java.awt.Component[0])));
        lines.add(Ui.wrap(diagonalOnly ? "The floors only touch at a corner, but the game still counts it. A ramp, matching heights, or a blocking tile at the corner fixes it."
            : "Put a ramp between them, make them the same height, or put a wall or blocking tile between them.", Ui.Role.SMALL, 240));
        return Ui.item(Ui.Glyph.ERROR, Ui.Tone.ERROR, pairs.size() + (pairs.size() == 1 ? " step " : " steps ") + where, lines.toArray(new JComponent[0]),
            Ui.icon(Ui.Glyph.GO, () -> go(b), "Move the camera there. The cells are outlined."));
    }

    private JComponent placeCard(List<Coord> cells, Ui.Glyph glyph, Ui.Tone tone, String title, String detail) {
        int[] b = bounds(cells);
        return Ui.item(glyph, tone, title + " near (" + b[0] + ", " + b[1] + ")", new JComponent[] {Ui.wrap(detail, Ui.Role.SMALL, 240)},
            Ui.icon(Ui.Glyph.GO, () -> go(b), "Move the camera there. The cells are outlined."));
    }

    /** {min x, min y, max x, max y} of the cells. */
    private static int[] bounds(List<Coord> cells) {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Coord c : cells) {
            b[0] = Math.min(b[0], c.x);
            b[1] = Math.min(b[1], c.y);
            b[2] = Math.max(b[2], c.x);
            b[3] = Math.max(b[3], c.y);
        }
        return b;
    }

    private void go(int[] b) {
        TudeySceneModel scene = scene();
        float z = scene == null ? 0f : scene.getFloorZ(b[0], b[1], 0f);
        host.moveCameraTo((b[0] + b[2] + 1) / 2f, (b[1] + b[3] + 1) / 2f, z);
        if (spot == null) spot = new Marker(_editor, 1f, 0.2f, 0.15f);
        spot.show(b[0], b[1], b[2] + 1, b[3] + 1, Math.round(z / Math.max(0.001f, com.threerings.tudey.util.TudeySceneMetrics.getTileZ(1))), 6f);
    }

    private static String num(float v) {
        return v == Math.rint(v) ? String.valueOf((int) v) : String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "");
    }

    // ---- the overlay ----

    private static final float[] GREEN = {0.25f, 0.85f, 0.3f}, RED = {1f, 0.25f, 0.2f}, AMBER = {1f, 0.7f, 0.1f};

    private void draw() {
        if (overlay == null) overlay = new Rays(_editor);
        Result r = last;
        if (r == null || r.failed != null) {
            overlay.clear();
            return;
        }
        List<Rays.Ray> rays = new ArrayList<>();
        if (showWalk.isSelected()) outline(rays, r.walk, r, GREEN);
        if (showLost.isSelected()) outline(rays, r.lost, r, AMBER);
        if (showSeams.isSelected()) {
            for (int[] p : r.seams) {
                float h = Math.max(r.z.get(new Coord(p[0], p[1])), r.z.get(new Coord(p[2], p[3]))) + 0.08f;
                int dx = p[2] - p[0], dy = p[3] - p[1];
                if (dx != 0 && dy != 0) {
                    // a corner: a small cross on the point the two cells share
                    float cx = Math.max(p[0], p[2]), cy = Math.max(p[1], p[3]);
                    rays.add(new Rays.Ray(cx - 0.3f, cy - 0.3f, cx + 0.3f, cy + 0.3f, RED[0], RED[1], RED[2], false, true).at(h));
                    rays.add(new Rays.Ray(cx - 0.3f, cy + 0.3f, cx + 0.3f, cy - 0.3f, RED[0], RED[1], RED[2], false, true).at(h));
                } else if (dx != 0) {
                    float x = Math.max(p[0], p[2]);
                    rays.add(new Rays.Ray(x, p[1], x, p[1] + 1, RED[0], RED[1], RED[2], false, true).at(h));
                } else {
                    float y = Math.max(p[1], p[3]);
                    rays.add(new Rays.Ray(p[0], y, p[0] + 1, y, RED[0], RED[1], RED[2], false, true).at(h));
                }
            }
            for (Coord c : r.missing) {
                float h = 0.08f;
                rays.add(new Rays.Ray(c.x + 0.15f, c.y + 0.15f, c.x + 0.85f, c.y + 0.85f, RED[0], RED[1], RED[2], false, true).at(h));
                rays.add(new Rays.Ray(c.x + 0.15f, c.y + 0.85f, c.x + 0.85f, c.y + 0.15f, RED[0], RED[1], RED[2], false, true).at(h));
            }
        }
        overlay.show(rays, 0f);
    }

    /** The edge of a set of cells: a line on every side of a cell that the set does not continue past, at the floor's height. */
    private static void outline(List<Rays.Ray> rays, Set<Coord> cells, Result r, float[] c) {
        for (Coord k : cells) {
            Float zz = r.z.get(k);
            float h = (zz == null || zz.isNaN() ? 0f : zz) + 0.05f;
            if (!cells.contains(new Coord(k.x, k.y - 1))) rays.add(new Rays.Ray(k.x, k.y, k.x + 1, k.y, c[0], c[1], c[2], false, true).at(h));
            if (!cells.contains(new Coord(k.x, k.y + 1))) rays.add(new Rays.Ray(k.x, k.y + 1, k.x + 1, k.y + 1, c[0], c[1], c[2], false, true).at(h));
            if (!cells.contains(new Coord(k.x - 1, k.y))) rays.add(new Rays.Ray(k.x, k.y, k.x, k.y + 1, c[0], c[1], c[2], false, true).at(h));
            if (!cells.contains(new Coord(k.x + 1, k.y))) rays.add(new Rays.Ray(k.x + 1, k.y, k.x + 1, k.y + 1, c[0], c[1], c[2], false, true).at(h));
        }
    }
}
