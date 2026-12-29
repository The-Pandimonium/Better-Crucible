package dev.skmods.editor;

import com.threerings.config.ConfigManager;
import com.threerings.math.Quaternion;
import com.threerings.math.Rect;
import com.threerings.math.Transform3D;
import com.threerings.math.Vector3f;
import com.threerings.tudey.data.TudeySceneModel;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.lwjgl.opengl.GL11;

/**
 * Handles to move, turn and resize what is selected, like the ones of Unity or Unreal: arrows (and squares between them) to move along an axis or in a
 * plane, rings to turn around an axis, cubes to resize. They are drawn over the scene at the middle of the selection, in the Select and Region tools,
 * while the tool's "Gizmo" box is ticked. Dragging one transforms everything selected at once, around the middle of the selection: props any way (all
 * three axes, any angle, any size), areas and paths as well, tiles by whole tiles and quarter turns around the vertical axis (what a tile is).
 *
 * <p>The world's axes are the handles' axes: X (red) and Y (green) along the ground, Z (blue) up. Drags snap by the steps set in the panel (Shift:
 * the other way). Tiles bind the whole selection: whole tiles (at least one, even unsnapped), quarter turns, and no scaling. A drag is one step of
 * Undo, and shows how far it has gone by the gizmo. Tiles are moved when the button is let go (they cannot be on top of each other on the way);
 * everything else follows the mouse.
 *
 * <p>The geometry and the maths are here and know nothing of the editor but what {@link Host} says, so they are tried on their own. The editor's part is
 * in {@link ControlledEditor}.
 */
final class Gizmo implements MouseListener, MouseMotionListener {
    /** What the gizmo needs of the editor. */
    interface Host {
        /** A ray into the scene through a pixel of the view (origin and direction, 3 numbers each); false when it cannot be told. */
        boolean pick(int x, int y, double[] origin, double[] direction);

        /** The size of the view in pixels. */
        int width();

        int height();

        /** Where the mouse is over the view (x, y), or null when it is not. */
        int[] mouse();

        /** The tool is one the gizmo is for (Select, Region) and the editor is not busy with the camera, a test or a closed scene. */
        boolean active();

        /** What is selected now (the scene's own entries; not to be changed). */
        TudeySceneModel.Entry[] selection();

        ConfigManager config();

        /** The height of the editor's grid, in world units: where things without a height of their own are taken to be. */
        float gridHeight();

        /** The scene the editor shows now (a drag stops when it is another). */
        Object scene();

        /** Starts a new step of Undo: everything until the next call is one. */
        void newStep();

        /** Replaces these entries (the same keys) by the new ones; one step of Undo together with the others since {@link #newStep}. */
        void update(TudeySceneModel.Entry[] entries);

        /**
         * Shows the tiles of the selection as they would be (by key: the old place, and where they would be), taking away what is under them. The
         * scene is changed without any Undo; every call replaces the one before, and {@link #clearPreview} puts it all back.
         */
        void previewTiles(Object[] oldKeys, TudeySceneModel.Entry[] tiles);

        /** Puts the scene back as it was before {@link #previewTiles} (nothing to do when there is no preview). */
        void clearPreview();

        /** Tiles: the ones that moved (by key: the old place), and where they are now. One step of Undo with the rest (it clears a preview itself). */
        void moveTiles(Object[] oldKeys, TudeySceneModel.Entry[] tiles);

        /** Selects exactly these. */
        void select(TudeySceneModel.Entry[] entries);

    }

    enum Mode {
        MOVE("Move", "Drag an arrow to move along an axis, or a square to move in a plane"),
        ROTATE("Rotate", "Drag a ring to turn around its axis"),
        SCALE("Scale", "Drag a cube to make the selection bigger or smaller (props, areas and paths); the X and Y cubes stretch areas along that axis only");

        final String label, tip;

        Mode(String label, String tip) {
            this.label = label;
            this.tip = tip;
        }

        /**
         * Its picture: the handle it puts in the scene, drawn as shapes (sharp at any scale of the screen), in the handles' colours (red X, green Y,
         * blue Z). Move: three arrows from one corner; Rotate: the three rings around a ball; Scale: three axes ending in cubes.
         */
        javax.swing.Icon icon() {
            final Mode m = this;
            return new javax.swing.Icon() {
                @Override
                public int getIconWidth() {
                    return 24;
                }

                @Override
                public int getIconHeight() {
                    return 24;
                }

                @Override
                public void paintIcon(java.awt.Component c, java.awt.Graphics g0, int x, int y) {
                    java.awt.Graphics2D g = (java.awt.Graphics2D) g0.create();
                    g.translate(x, y);
                    g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setRenderingHint(java.awt.RenderingHints.KEY_STROKE_CONTROL, java.awt.RenderingHints.VALUE_STROKE_PURE);
                    boolean off = c != null && !c.isEnabled();
                    java.awt.Color red = tone(new java.awt.Color(235, 72, 64), off), green = tone(new java.awt.Color(80, 200, 90), off), blue = tone(new java.awt.Color(70, 150, 255), off);
                    java.awt.Color core = tone(new java.awt.Color(235, 235, 235), off);
                    // the origin of the axes, low and to the left; the third axis (Z) leans back up and to the right
                    float ox = 6.5f, oy = 17.5f;
                    switch (m) {
                        case MOVE -> {
                            // the plane handle between X and Y, faint
                            g.setColor(new java.awt.Color(250, 205, 60, off ? 40 : 90));
                            g.fill(new java.awt.geom.Rectangle2D.Float(ox, oy - 5.5f, 5.5f, 5.5f));
                            arrow(g, blue, ox, oy, ox + 9.5f, oy - 9.5f);
                            arrow(g, red, ox, oy, ox + 15f, oy);
                            arrow(g, green, ox, oy, ox, oy - 15f);
                            g.setColor(core);
                            g.fill(new java.awt.geom.Ellipse2D.Float(ox - 1.8f, oy - 1.8f, 3.6f, 3.6f));
                        }
                        case ROTATE -> {
                            float cx = 12f, cy = 12f, r = 9f;
                            g.setColor(new java.awt.Color(255, 255, 255, off ? 15 : 30));
                            g.fill(new java.awt.geom.Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
                            g.setStroke(new java.awt.BasicStroke(1.7f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                            g.setColor(red); // the ring around X: seen edge on, tall and thin
                            g.draw(new java.awt.geom.Ellipse2D.Float(cx - r * 0.38f, cy - r, 2 * r * 0.38f, 2 * r));
                            g.setColor(blue); // around Z: flat and wide
                            g.draw(new java.awt.geom.Ellipse2D.Float(cx - r, cy - r * 0.38f, 2 * r, 2 * r * 0.38f));
                            g.setColor(green); // around Y: the outline, with the way it turns
                            g.draw(new java.awt.geom.Arc2D.Float(cx - r, cy - r, 2 * r, 2 * r, 120, 290, java.awt.geom.Arc2D.OPEN));
                            double a = Math.toRadians(120);
                            float ax = cx + (float) (r * Math.cos(a)), ay = cy - (float) (r * Math.sin(a));
                            java.awt.geom.Path2D.Float head = new java.awt.geom.Path2D.Float();
                            head.moveTo(ax - 4.2f, ay - 1.2f);
                            head.lineTo(ax + 1.8f, ay - 3.6f);
                            head.lineTo(ax + 0.6f, ay + 2.8f);
                            head.closePath();
                            g.fill(head);
                        }
                        case SCALE -> {
                            stroke(g, blue, ox, oy, ox + 9.5f, oy - 9.5f);
                            stroke(g, red, ox, oy, ox + 13f, oy);
                            stroke(g, green, ox, oy, ox, oy - 13f);
                            cube(g, blue, ox + 9.5f, oy - 9.5f, 4.4f);
                            cube(g, red, ox + 14f, oy, 4.8f);
                            cube(g, green, ox, oy - 14f, 4.8f);
                            cube(g, core, ox, oy, 4.4f);
                        }
                    }
                    g.dispose();
                }
            };
        }

        private static java.awt.Color tone(java.awt.Color c, boolean off) {
            if (!off) return c;
            int v = (c.getRed() + c.getGreen() + c.getBlue()) / 3;
            return new java.awt.Color(v, v, v, 110);
        }

        private static void stroke(java.awt.Graphics2D g, java.awt.Color c, float x1, float y1, float x2, float y2) {
            g.setColor(c);
            g.setStroke(new java.awt.BasicStroke(1.8f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
            g.draw(new java.awt.geom.Line2D.Float(x1, y1, x2, y2));
        }

        /** A shaft and a pointed head along it. */
        private static void arrow(java.awt.Graphics2D g, java.awt.Color c, float x1, float y1, float x2, float y2) {
            double len = Math.hypot(x2 - x1, y2 - y1), ux = (x2 - x1) / len, uy = (y2 - y1) / len;
            float hl = 5.2f, hw = 3.3f;
            float bx = (float) (x2 - ux * hl), by = (float) (y2 - uy * hl);
            stroke(g, c, x1, y1, bx, by);
            java.awt.geom.Path2D.Float head = new java.awt.geom.Path2D.Float();
            head.moveTo(x2, y2);
            head.lineTo(bx - uy * hw, by + ux * hw);
            head.lineTo(bx + uy * hw, by - ux * hw);
            head.closePath();
            g.fill(head);
        }

        /** A small cube seen from above and to the side: a lit top, a front, and a darker side. */
        private static void cube(java.awt.Graphics2D g, java.awt.Color c, float cx, float cy, float s) {
            float h = s / 2, d = s * 0.35f;
            float l = cx - h, t = cy - h + d / 2;
            g.setColor(c.darker());
            java.awt.geom.Path2D.Float side = new java.awt.geom.Path2D.Float();
            side.moveTo(l + s, t);
            side.lineTo(l + s + d, t - d);
            side.lineTo(l + s + d, t + s - d);
            side.lineTo(l + s, t + s);
            side.closePath();
            g.fill(side);
            g.setColor(c.brighter());
            java.awt.geom.Path2D.Float top = new java.awt.geom.Path2D.Float();
            top.moveTo(l, t);
            top.lineTo(l + d, t - d);
            top.lineTo(l + s + d, t - d);
            top.lineTo(l + s, t);
            top.closePath();
            g.fill(top);
            g.setColor(c);
            g.fill(new java.awt.geom.Rectangle2D.Float(l, t, s, s));
        }
    }

    // ---- what is chosen ----

    private final Host host;
    private boolean enabled;
    private Mode mode = Mode.MOVE;

    Gizmo(Host host) {
        this.host = host;
        try {
            enabled = ModConfig.settings().getBoolean("gizmo", false);
            mode = Mode.valueOf(ModConfig.settings().get("gizmoMode", "MOVE"));
            snapOn = ModConfig.settings().getBoolean("gizmoSnap", true);
            moveStep = clampStep(ModConfig.settings().getDouble("gizmoMoveStep", 0.5), 0.01, 100);
            turnStep = clampStep(ModConfig.settings().getDouble("gizmoTurnStep", 15), 0.1, 180);
            scaleStep = clampStep(ModConfig.settings().getDouble("gizmoScaleStep", 0.05), 0.001, 10);
        } catch (RuntimeException e) {
            // the defaults
        }
    }

    boolean enabled() {
        return enabled;
    }

    // ---- snapping ----

    /** Whether a drag snaps (Shift held does the other); and the steps it snaps to: along a line, of a turn (degrees), of a size. */
    private boolean snapOn = true;
    private double moveStep = 0.5, turnStep = 15, scaleStep = 0.05;

    private static double clampStep(double v, double lo, double hi) {
        return Double.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
    }

    boolean snapOn() {
        return snapOn;
    }

    double moveStep() {
        return moveStep;
    }

    double turnStep() {
        return turnStep;
    }

    double scaleStep() {
        return scaleStep;
    }

    /** Sets the snapping (and keeps it for the next time). */
    void setSnap(boolean on, double move, double turn, double scale) {
        snapOn = on;
        moveStep = clampStep(move, 0.01, 100);
        turnStep = clampStep(turn, 0.1, 180);
        scaleStep = clampStep(scale, 0.001, 10);
        try {
            ModConfig.settings().putBoolean("gizmoSnap", snapOn);
            ModConfig.settings().putDouble("gizmoMoveStep", moveStep);
            ModConfig.settings().putDouble("gizmoTurnStep", turnStep);
            ModConfig.settings().putDouble("gizmoScaleStep", scaleStep);
        } catch (RuntimeException e) {
            // not kept
        }
        refresh();
    }

    /*
     * The steps of a drag, on a common basis: what everything selected can do. Tiles are the most bound: they move by whole tiles (at least one, even
     * with snapping off), go up and down by the step of a tile's height, and turn by quarter turns only. Without tiles, the steps set in the panel, or
     * none at all when snapping is off.
     */

    /** The step along the ground (0: none). */
    static double groundStep(boolean tiles, boolean snap, double move) {
        if (tiles) return snap ? Math.max(1, Math.round(move)) : 1;
        return snap ? move : 0;
    }

    /** The step up and down (0: none). */
    static double upStep(boolean tiles, boolean snap, double move) {
        double u = tileHeight();
        if (tiles) return snap ? Math.max(u, Math.round(move / u) * u) : u;
        return snap ? move : 0;
    }

    /** The step of a turn, in radians (0: none). */
    static double turnStepRad(boolean tiles, boolean snap, double turnDegrees) {
        if (tiles) return Math.PI / 2;
        return snap ? Math.toRadians(turnDegrees) : 0;
    }

    private static double tileHeight() {
        try {
            return com.threerings.tudey.util.TudeySceneMetrics.getTileZ(1);
        } catch (RuntimeException | LinkageError e) {
            return 0.5;
        }
    }

    /** In words, what the selection's drags snap to now (for the panel). */
    String rulesText(boolean tiles) {
        boolean snap = snapOn;
        if (tiles) return "<html><div style='width:250px'>Tiles are selected, so everything follows their rules: it moves by " + fmt(groundStep(true, snap, moveStep)) + " tile"
                + (groundStep(true, snap, moveStep) == 1 ? "" : "s") + " at a time, turns by 90\u00b0 only, and cannot be scaled.</html>";
        if (!snap) return "<html><div style='width:250px'>No snapping (hold Shift to snap while dragging).</html>";
        return "<html><div style='width:250px'>Moves by " + fmt(moveStep) + ", turns by " + fmt(turnStep) + "\u00b0, scales by " + fmt(scaleStep) + " (hold Shift for none).</html>";
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(Math.round(v * 1000) / 1000.0);
    }

    /** Whether what is selected now has tiles in it (the panel greys Scale out). */
    private volatile boolean selectionHasTiles;

    void setEnabled(boolean on) {
        if (enabled == on) return;
        enabled = on;
        try {
            ModConfig.settings().putBoolean("gizmo", on);
        } catch (RuntimeException e) {
            // not kept
        }
        if (!on) cancel();
        refresh();
    }

    Mode mode() {
        return mode;
    }

    void setMode(Mode m) {
        if (mode == m) return;
        if (dragging) cancel();
        mode = m;
        try {
            ModConfig.settings().put("gizmoMode", m.name());
        } catch (RuntimeException e) {
            // not kept
        }
        refresh();
    }

    // ---- maths on 3 numbers (doubles; kept apart from the game's classes) ----

    private static double[] v(double x, double y, double z) {
        return new double[] {x, y, z};
    }

    private static double[] add(double[] a, double[] b) {
        return v(a[0] + b[0], a[1] + b[1], a[2] + b[2]);
    }

    private static double[] sub(double[] a, double[] b) {
        return v(a[0] - b[0], a[1] - b[1], a[2] - b[2]);
    }

    private static double[] mul(double[] a, double s) {
        return v(a[0] * s, a[1] * s, a[2] * s);
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return v(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]);
    }

    private static double len(double[] a) {
        return Math.sqrt(dot(a, a));
    }

    private static double[] unit(double[] a) {
        double l = len(a);
        return l < 1e-12 ? v(0, 0, 0) : mul(a, 1 / l);
    }

    private static final double[][] AXES = {v(1, 0, 0), v(0, 1, 0), v(0, 0, 1)};
    private static final String[] AXIS_NAME = {"X", "Y", "Z"};

    /** The point of a rotated about the axis (a unit vector) by the angle (right-handed). */
    static double[] rotate(double[] a, double[] axis, double angle) {
        double c = Math.cos(angle), s = Math.sin(angle);
        // Rodrigues
        return add(add(mul(a, c), mul(cross(axis, a), s)), mul(axis, dot(axis, a) * (1 - c)));
    }

    /**
     * Distance from the line (o + t * d, d a unit vector) to the segment a-b. out[0] is the segment's parameter (0..1) of the closest point, out[1] the
     * line's t there.
     */
    private static double rayToSegment(double[] o, double[] d, double[] a, double[] b, double[] out) {
        double[] vv = sub(b, a), w0 = sub(o, a);
        double bb = dot(d, vv), cc = dot(vv, vv), dd = dot(d, w0), ee = dot(vv, w0);
        double denom = cc - bb * bb;
        double s = denom < 1e-9 * Math.max(1, cc) ? 0 : (ee - bb * dd) / denom;
        s = Math.max(0, Math.min(1, s));
        double[] p = add(a, mul(vv, s));
        double t = dot(d, sub(p, o));
        double[] q = add(o, mul(d, t));
        if (out != null) {
            out[0] = s;
            out[1] = t;
        }
        return len(sub(q, p));
    }

    /** The parameter along the line (p0 + tau * u, u a unit vector) of the point closest to the ray (o + t * d, d a unit vector); NaN when they are nearly parallel. */
    static double rayToLine(double[] o, double[] d, double[] p0, double[] u) {
        double[] w0 = sub(o, p0);
        double b = dot(d, u), dd = dot(d, w0), e = dot(u, w0);
        double denom = 1 - b * b;
        if (denom < 1e-4) return Double.NaN;
        // line 1: o + t d; line 2: p0 + tau u: tau = (e - b * dd) / denom
        return (e - b * dd) / denom;
    }

    /** Where the ray meets the plane through p0 with the normal n, or null when it is parallel (or behind). */
    static double[] rayToPlane(double[] o, double[] d, double[] p0, double[] n) {
        double den = dot(d, n);
        if (Math.abs(den) < 1e-5) return null;
        double t = dot(sub(p0, o), n) / den;
        return add(o, mul(d, t));
    }

    // ---- the camera, as the view's rays tell it ----

    /** One frame's view: where the eye is, which way it looks, how big a pixel is at a distance. */
    private static final class View {
        double[] eye, forward, right, up;
        int w, h;
        boolean ortho;
        double pixelAngle, pixelSize;

        double depth(double[] p) {
            return dot(sub(p, eye), forward);
        }

        /** The size of a pixel at this point, in world units. */
        double pixel(double[] p) {
            return ortho ? pixelSize : Math.max(1e-6, depth(p)) * pixelAngle;
        }
    }

    private View view() {
        int w = host.width(), h = host.height();
        if (w < 4 || h < 4) return null;
        double[] o0 = new double[3], d0 = new double[3], o1 = new double[3], d1 = new double[3];
        if (!host.pick(w / 2, h / 2, o0, d0) || !host.pick(w / 2 + 1, h / 2, o1, d1)) return null;
        View vw = new View();
        double[] n0 = unit(d0), n1 = unit(d1);
        vw.forward = n0;
        vw.ortho = len(sub(n0, n1)) < 1e-7;
        if (vw.ortho) {
            vw.eye = o0;
            vw.pixelSize = len(sub(o1, o0));
        } else {
            // the rays pass through the eye: where two of them meet
            vw.eye = eyeOf(o0, n0, o1, n1);
            vw.pixelAngle = len(sub(n1, n0));
        }
        if (vw.eye == null || Double.isNaN(vw.eye[0])) return null;
        double[] across = vw.ortho ? sub(o1, o0) : sub(n1, n0);
        double[] r = sub(across, mul(n0, dot(across, n0)));
        if (len(r) < 1e-12) return null;
        vw.right = unit(r);
        vw.up = cross(vw.right, vw.forward);
        vw.w = w;
        vw.h = h;
        return vw;
    }

    /** Where two rays through the same point meet (the closest point between them). */
    private static double[] eyeOf(double[] o0, double[] n0, double[] o1, double[] n1) {
        double[] w = sub(o0, o1);
        double b = dot(n0, n1), d = dot(n0, w), e = dot(n1, w);
        double den = 1 - b * b;
        if (den < 1e-12) return null;
        double s = (b * e - d) / den, t = (e - b * d) / den;
        double[] p = add(o0, mul(n0, s)), q = add(o1, mul(n1, t));
        return mul(add(p, q), 0.5);
    }

    // ---- the selection ----

    /** What the selection is made of, and where its middle is. */
    private static final class Selected {
        double[] pivot;
        boolean tiles, others, scalable, areas;
        int count;
        long stamp;
    }

    private Selected selected;
    private long selectedStamp = Long.MIN_VALUE;

    /** A number that changes when what is selected, or any of it, is replaced (an update puts a new entry in its place). */
    private static long stampOf(TudeySceneModel.Entry[] sel) {
        long h = sel.length;
        for (TudeySceneModel.Entry e : sel) h = h * 31 + System.identityHashCode(e);
        return h;
    }

    private Selected selected(TudeySceneModel.Entry[] sel) {
        long st = stampOf(sel);
        if (selected != null && selectedStamp == st) return selected;
        selectedStamp = st;
        selected = measure(sel);
        if (selected.tiles != selectionHasTiles) {
            selectionHasTiles = selected.tiles;
            javax.swing.SwingUtilities.invokeLater(this::refresh);
        }
        return selected;
    }

    private Selected measure(TudeySceneModel.Entry[] sel) {
        Selected s = new Selected();
        s.count = sel.length;
        if (sel.length == 0) return s;
        ConfigManager cm = host.config();
        Rect all = new Rect();
        Rect one = new Rect();
        double zSum = 0;
        int zCount = 0;
        TudeySceneModel.PlaceableEntry single = null;
        boolean first = true;
        for (TudeySceneModel.Entry e : sel) {
            if (e instanceof TudeySceneModel.TileEntry) {
                s.tiles = true;
                zSum += com.threerings.tudey.util.TudeySceneMetrics.getTileZ(e.getElevation());
                zCount++;
            } else {
                s.others = true;
                s.scalable = true;
                if (e instanceof TudeySceneModel.AreaEntry) s.areas = true;
                if (e instanceof TudeySceneModel.PlaceableEntry) {
                    TudeySceneModel.PlaceableEntry p = (TudeySceneModel.PlaceableEntry) e;
                    p.transform.update(1);
                    zSum += p.transform.getTranslation().z;
                    zCount++;
                    if (sel.length == 1) single = p;
                }
            }
            e.getBounds(cm, one);
            if (first) {
                all.set(one);
                first = false;
            } else {
                all.addLocal(one);
            }
        }
        if (s.tiles) s.scalable = false; // a tile has no size: with tiles in it, nothing of the selection is scaled
        com.threerings.math.Vector2f c = all.getCenter();
        double x = c.x, y = c.y, z = zCount > 0 ? zSum / zCount : host.gridHeight();
        if (single != null) {
            single.transform.update(1);
            Vector3f t = single.transform.getTranslation();
            x = t.x;
            y = t.y;
            z = t.z;
        } else if (s.tiles) {
            // as the editor turns a selection with tiles: around a corner or the middle of a tile, so they land on the grid
            double rx = Math.round(x), ry = Math.round(y), fx = Math.floor(x) + 0.5, fy = Math.floor(y) + 0.5;
            if (Math.hypot(x - rx, y - ry) < Math.hypot(x - fx, y - fy)) {
                x = rx;
                y = ry;
            } else {
                x = fx;
                y = fy;
            }
        }
        s.pivot = v(x, y, z);
        return s;
    }

    // ---- the handles ----

    private enum Kind { AXIS, PLANE, RING, CUBE, CENTER }

    private static final class Handle {
        final Kind kind;
        /** The axis (AXIS, RING, CUBE), or the axis that is left out (PLANE: the plane's normal). */
        final int axis;
        /** The axes of a plane, in the order of its sides. */
        final int a, b;

        Handle(Kind kind, int axis, int a, int b) {
            this.kind = kind;
            this.axis = axis;
            this.a = a;
            this.b = b;
        }

        String id() {
            return kind + ":" + axis;
        }
    }

    /** Everything about one frame: where the gizmo is, how big, and the handles. */
    private static final class Frame {
        View view;
        double[] pivot;
        double size;
        Selected sel;
        List<Handle> handles = new ArrayList<>();
    }

    private volatile Frame frame;
    private Handle hover;

    private static final double ARM_PIXELS = 96, PICK_PIXELS = 9;

    private Frame frame(Selected sel, double[] pivotNow) {
        View vw = view();
        if (vw == null) return null;
        Frame f = new Frame();
        f.view = vw;
        f.sel = sel;
        f.pivot = pivotNow;
        if (vw.depth(pivotNow) < 0.2 && !vw.ortho) return null; // behind the camera
        f.size = ARM_PIXELS * vw.pixel(pivotNow);
        if (mode == Mode.MOVE) {
            for (int i = 0; i < 3; i++) f.handles.add(new Handle(Kind.AXIS, i, 0, 0));
            f.handles.add(new Handle(Kind.PLANE, 2, 0, 1));
            f.handles.add(new Handle(Kind.PLANE, 1, 0, 2));
            f.handles.add(new Handle(Kind.PLANE, 0, 1, 2));
        } else if (mode == Mode.ROTATE) {
            for (int i = 0; i < 3; i++) {
                if (sel.tiles && i != 2) continue; // tiles only turn around the vertical axis
                f.handles.add(new Handle(Kind.RING, i, 0, 0));
            }
        } else if (sel.scalable) {
            f.handles.add(new Handle(Kind.CENTER, -1, 0, 0));
            for (int i = 0; i < 3; i++) f.handles.add(new Handle(Kind.CUBE, i, 0, 0));
        }
        return f;
    }

    private static final int RING_SEGMENTS = 64;

    private static double[][] ringPoints(double[] pivot, int axis, double radius) {
        double[] u = AXES[axis], w1 = AXES[(axis + 1) % 3], w2 = AXES[(axis + 2) % 3];
        double[][] pts = new double[RING_SEGMENTS + 1][];
        for (int i = 0; i <= RING_SEGMENTS; i++) {
            double a = 2 * Math.PI * i / RING_SEGMENTS;
            pts[i] = add(pivot, add(mul(w1, Math.cos(a) * radius), mul(w2, Math.sin(a) * radius)));
        }
        return pts;
    }

    /** How near the mouse ray is to a handle, in the picking distance (below 1 is a hit); a big number when it is far. */
    private double score(Frame f, Handle h, double[] o, double[] d) {
        double L = f.size;
        double tol = PICK_PIXELS;
        double[] out = new double[2];
        switch (h.kind) {
            case AXIS: {
                double[] a = add(f.pivot, mul(AXES[h.axis], 0.12 * L)), b = add(f.pivot, mul(AXES[h.axis], L));
                double dist = rayToSegment(o, d, a, b, out);
                return dist / (tol * f.view.pixel(add(a, mul(sub(b, a), out[0]))));
            }
            case PLANE: {
                double[] n = AXES[h.axis];
                double[] hit = rayToPlane(o, d, f.pivot, n);
                if (hit == null) return 1e9;
                double[] r = sub(hit, f.pivot);
                double pa = dot(r, AXES[h.a]) / L, pb = dot(r, AXES[h.b]) / L;
                return pa >= 0.28 && pa <= 0.55 && pb >= 0.28 && pb <= 0.55 ? 0.97 : 1e9;
            }
            case RING: {
                double[][] pts = ringPoints(f.pivot, h.axis, 0.82 * L);
                double best = 1e9;
                double[] toEye = f.view.ortho ? mul(f.view.forward, -1) : unit(sub(f.view.eye, f.pivot));
                for (int i = 0; i < RING_SEGMENTS; i++) {
                    // only the half that faces the eye can be taken (the other half is behind the selection)
                    double[] mid = mul(add(pts[i], pts[i + 1]), 0.5);
                    if (dot(sub(mid, f.pivot), toEye) < -0.05 * L) continue;
                    double dist = rayToSegment(o, d, pts[i], pts[i + 1], out);
                    double sc = dist / (tol * f.view.pixel(mid));
                    if (sc < best) best = sc;
                }
                return best;
            }
            case CUBE: {
                double[] a = f.pivot, b = add(f.pivot, mul(AXES[h.axis], 0.9 * L));
                double dist = rayToSegment(o, d, a, b, out);
                double[] near = add(a, mul(sub(b, a), out[0]));
                double sc = dist / (tol * f.view.pixel(near));
                // the cube at the end is bigger to take than the line
                double dc = rayToSegment(o, d, b, b, out) / (Math.max(tol * f.view.pixel(b), 0.09 * L));
                return Math.min(sc, dc);
            }
            default: { // CENTER
                double dc = rayToSegment(o, d, f.pivot, f.pivot, out) / Math.max(tol * f.view.pixel(f.pivot), 0.1 * L);
                return dc * 0.9; // it is under the lines: it wins where it is
            }
        }
    }

    private Handle pick(Frame f, double[] o, double[] d) {
        Handle best = null;
        double bestScore = 1.0;
        for (Handle h : f.handles) {
            double sc = score(f, h, o, d);
            if (sc < bestScore) {
                bestScore = sc;
                best = h;
            }
        }
        return best;
    }

    private Handle pickAt(int x, int y) {
        Frame f = frame;
        if (f == null) return null;
        double[] o = new double[3], d = new double[3];
        if (!host.pick(x, y, o, d)) return null;
        return pick(f, o, unit(d));
    }

    // ---- what the editor asks ----

    /** Whether the press at the mouse is for the gizmo (a handle is under it, or one is being dragged): the tool must leave it alone. */
    boolean claims(MouseEvent e) {
        if (dragging) return e.getButton() == dragButton;
        if (!enabled || e.getID() != MouseEvent.MOUSE_PRESSED || frame == null || !host.active()) return false;
        return pickAt(e.getX(), e.getY()) != null;
    }

    private long lastDrag;

    /** A click that ends a drag of the gizmo (a double click on a handle is not a click on what is under it). */
    boolean justDragged() {
        return System.currentTimeMillis() - lastDrag < 600;
    }

    // ---- dragging ----

    private boolean dragging;
    private int dragButton;
    private Handle grabbed;
    private double[] pivot0;
    private TudeySceneModel.Entry[] original;
    private Object[] keys;
    private boolean anyTile;
    private Object dragScene;
    private double startT, startAngle, lastAngle, totalAngle;
    private double[] startHit;
    private int startX, startY;
    private double[] lastDelta;
    private double lastScale = 1;
    /** The axis (0 = X, 1 = Y) the drag of a cube stretches the areas along, or -1 when it makes everything bigger the same on all sides. */
    private int stretchAxis = -1;
    private Transform3D lastTransform;
    private int liveCount;
    private Selected dragSelected;
    private boolean previewing;

    /** The editor's own wish for what this click means is asked by the caller; this is told when it is the main one. */
    void press(MouseEvent e) {
        if (dragging || !enabled || frame == null || !host.active()) return;
        Handle h = pickAt(e.getX(), e.getY());
        if (h == null) return;
        TudeySceneModel.Entry[] sel = host.selection();
        if (sel.length == 0) return;
        Selected s = selected(sel);
        dragSelected = s;
        double[] o = new double[3], d = new double[3];
        if (!host.pick(e.getX(), e.getY(), o, d)) return;
        d = unit(d);
        grabbed = h;
        pivot0 = s.pivot.clone();
        original = new TudeySceneModel.Entry[sel.length];
        keys = new Object[sel.length];
        anyTile = false;
        for (int i = 0; i < sel.length; i++) {
            original[i] = (TudeySceneModel.Entry) sel[i].clone();
            keys[i] = sel[i].getKey();
            anyTile |= sel[i] instanceof TudeySceneModel.TileEntry;
        }
        dragScene = host.scene();
        startX = e.getX();
        startY = e.getY();
        lastDelta = v(0, 0, 0);
        lastScale = 1;
        stretchAxis = h.kind == Kind.CUBE && h.axis < 2 && s.areas ? h.axis : -1;
        totalAngle = 0;
        lastTransform = null;
        liveCount = 0;
        ghost = null;
        appliedSig = null;
        switch (h.kind) {
            case AXIS:
                startT = rayToLine(o, d, pivot0, AXES[h.axis]);
                if (Double.isNaN(startT)) startT = 0;
                break;
            case PLANE:
                startHit = rayToPlane(o, d, pivot0, AXES[h.axis]);
                if (startHit == null) return;
                break;
            case RING: {
                double[] hit = rayToPlane(o, d, pivot0, AXES[h.axis]);
                if (hit == null) return;
                startAngle = lastAngle = angleOf(h.axis, sub(hit, pivot0));
                startHit = hit;
                break;
            }
            case CUBE:
                if (stretchAxis >= 0) {
                    startT = rayToLine(o, d, pivot0, AXES[h.axis]);
                    if (Double.isNaN(startT)) startT = 0;
                }
                break;
            default:
                break;
        }
        dragging = true;
        dragButton = e.getButton();
        host.newStep();
    }

    private static double angleOf(int axis, double[] r) {
        return Math.atan2(dot(r, AXES[(axis + 2) % 3]), dot(r, AXES[(axis + 1) % 3]));
    }

    private static double wrap(double a) {
        while (a > Math.PI) a -= 2 * Math.PI;
        while (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }

    private static double snap(double value, double step, boolean free) {
        return free || step <= 0 ? value : Math.round(value / step) * step;
    }

    /** Whether this drag snaps: the panel's choice, turned round while Shift is held. */
    private boolean snapping;

    private double groundStep() {
        return groundStep(anyTile, snapping, moveStep);
    }

    private double upStep() {
        return upStep(anyTile, snapping, moveStep);
    }

    /** The transform the drag has made so far: from the mouse now (null when it cannot be told: the ray is parallel to what is dragged). */
    private Transform3D transformAt(MouseEvent e) {
        snapping = snapOn != e.isShiftDown();
        boolean free = false; // the steps say it: 0 is no snapping
        double[] o = new double[3], d = new double[3];
        if (!host.pick(e.getX(), e.getY(), o, d)) return lastTransform;
        d = unit(d);
        Handle h = grabbed;
        switch (h.kind) {
            case AXIS: {
                double t = rayToLine(o, d, pivot0, AXES[h.axis]);
                if (Double.isNaN(t)) return lastTransform;
                double step = h.axis == 2 ? upStep() : groundStep();
                double delta = snap(t - startT, step, free);
                lastDelta = mul(AXES[h.axis], delta);
                break;
            }
            case PLANE: {
                double[] hit = rayToPlane(o, d, pivot0, AXES[h.axis]);
                if (hit == null) return lastTransform;
                double[] r = sub(hit, startHit);
                double da = snap(dot(r, AXES[h.a]), h.a == 2 ? upStep() : groundStep(), free);
                double db = snap(dot(r, AXES[h.b]), h.b == 2 ? upStep() : groundStep(), free);
                lastDelta = add(mul(AXES[h.a], da), mul(AXES[h.b], db));
                break;
            }
            case RING: {
                double[] hit = rayToPlane(o, d, pivot0, AXES[h.axis]);
                if (hit == null) return lastTransform;
                double[] r = sub(hit, pivot0);
                if (len(r) < 1e-6) return lastTransform;
                double a = angleOf(h.axis, r);
                totalAngle += wrap(a - lastAngle);
                lastAngle = a;
                double step = turnStepRad(anyTile, snapping, turnStep);
                lastScale = 1;
                double ang = snap(totalAngle, step, false);
                lastDelta = v(ang, 0, 0);
                break;
            }
            default: { // CUBE, CENTER: the further the mouse goes right and up, the bigger
                if (stretchAxis >= 0) {
                    // the X and Y cubes, with areas selected: the cube is pulled along its line, and the areas get longer or shorter along that axis only
                    double t = rayToLine(o, d, pivot0, AXES[h.axis]);
                    if (Double.isNaN(t)) return lastTransform;
                    double f = 1 + (t - startT) / Math.max(Math.abs(startT), 1.0);
                    f = Math.max(0.01, Math.min(100, f));
                    if (snapping) f = Math.max(scaleStep, Math.round(f / scaleStep) * scaleStep);
                    lastScale = f;
                    break;
                }
                double dx = e.getX() - startX, dy = e.getY() - startY;
                double f = Math.exp((dx - dy) * 0.006);
                f = Math.max(0.01, Math.min(100, f));
                if (snapping) f = Math.max(scaleStep, Math.round(f / scaleStep) * scaleStep);
                lastScale = f;
                break;
            }
        }
        lastTransform = build();
        return lastTransform;
    }

    /** The transform of the drag as it stands: from lastDelta, lastScale and the handle. */
    private Transform3D build() {
        Handle h = grabbed;
        switch (h.kind) {
            case AXIS:
            case PLANE:
                return new Transform3D(new Vector3f((float) lastDelta[0], (float) lastDelta[1], (float) lastDelta[2]), new Quaternion(), 1f);
            case RING: {
                double ang = lastDelta[0];
                double[] u = AXES[h.axis];
                Quaternion q = new Quaternion().fromAngleAxis((float) ang, new Vector3f((float) u[0], (float) u[1], (float) u[2]));
                double[] t = sub(pivot0, rotate(pivot0, u, ang));
                return new Transform3D(new Vector3f((float) t[0], (float) t[1], (float) t[2]), q, 1f);
            }
            default: {
                double s = lastScale;
                double[] t = mul(pivot0, 1 - s);
                return new Transform3D(new Vector3f((float) t[0], (float) t[1], (float) t[2]), new Quaternion(), (float) s);
            }
        }
    }

    /** The entries as the transform makes them. Tiles are left out unless asked for (they move at the end). */
    private TudeySceneModel.Entry[] transformed(ConfigManager cm, TudeySceneModel.Entry[] original, Transform3D t, boolean tiles, boolean scale) {
        return transformed(cm, original, t, tiles, scale, scale ? stretchAxis : -1, lastScale, pivot0);
    }

    /** As above; with an axis (0 or 1) the areas are stretched by the factor along that axis from the pivot, the rest is made bigger all round. */
    static TudeySceneModel.Entry[] transformed(ConfigManager cm, TudeySceneModel.Entry[] original, Transform3D t, boolean tiles, boolean scale, int stretch, double factor, double[] pivot) {
        List<TudeySceneModel.Entry> out = new ArrayList<>();
        for (TudeySceneModel.Entry e : original) {
            boolean tile = e instanceof TudeySceneModel.TileEntry;
            if (tile && !tiles) continue;
            if (tile && scale) continue; // a tile has no size to change
            TudeySceneModel.Entry c = (TudeySceneModel.Entry) e.clone();
            if (stretch >= 0 && c instanceof TudeySceneModel.AreaEntry) {
                for (TudeySceneModel.Vertex v : ((TudeySceneModel.AreaEntry) c).vertices) {
                    if (stretch == 0) v.x = (float) (pivot[0] + (v.x - pivot[0]) * factor);
                    else v.y = (float) (pivot[1] + (v.y - pivot[1]) * factor);
                }
                out.add(c);
                continue;
            }
            c.transform(cm, new Transform3D(t));
            out.add(c);
        }
        return out.toArray(new TudeySceneModel.Entry[0]);
    }

    private void apply(MouseEvent e, boolean last) {
        Transform3D t = transformAt(e);
        if (t == null) return;
        applyTransform(t, last);
    }

    /** What the last step of the drag applied (the handle and its amount), so a step that changes nothing is skipped. */
    private String appliedSig;

    /** For the checks: a whole drag of everything selected, through these amounts (moved along X, or turned around Z); the milliseconds of each step. */
    long[] perfDrag(Mode kind, double[] amounts) {
        TudeySceneModel.Entry[] sel = host.selection();
        Selected s = selected(sel);
        dragSelected = s;
        pivot0 = s.pivot.clone();
        original = new TudeySceneModel.Entry[sel.length];
        keys = new Object[sel.length];
        anyTile = false;
        for (int i = 0; i < sel.length; i++) {
            original[i] = (TudeySceneModel.Entry) sel[i].clone();
            keys[i] = sel[i].getKey();
            anyTile |= sel[i] instanceof TudeySceneModel.TileEntry;
        }
        dragScene = host.scene();
        grabbed = kind == Mode.MOVE ? new Handle(Kind.AXIS, 0, 0, 0) : new Handle(Kind.RING, 2, 0, 0);
        lastScale = 1;
        stretchAxis = -1;
        liveCount = 0;
        ghost = null;
        appliedSig = null;
        lastTransform = null;
        dragging = true;
        host.newStep();
        long[] ms = new long[amounts.length];
        try {
            for (int i = 0; i < amounts.length; i++) {
                long t0 = System.nanoTime();
                snapping = snapOn;
                lastDelta = kind == Mode.MOVE ? v(snap(amounts[i], groundStep(), false), 0, 0) : v(snap(amounts[i], turnStepRad(anyTile, snapping, turnStep), false), 0, 0);
                lastTransform = build();
                applyTransform(lastTransform, i == amounts.length - 1);
                ms[i] = (System.nanoTime() - t0) / 1_000_000;
            }
        } finally {
            dragging = false;
            grabbed = null;
            original = null;
            lastTransform = null;
        }
        return ms;
    }

    private void applyTransform(Transform3D t, boolean last) {
        // the mouse moves far more often than a snapped amount changes: a step that lands where the last one did changes nothing
        String sig = grabbed.kind + "/" + grabbed.axis + "/" + lastDelta[0] + "/" + lastDelta[1] + "/" + lastDelta[2] + "/" + lastScale + "/" + stretchAxis;
        if (!last && sig.equals(appliedSig)) return;
        appliedSig = sig;
        boolean scale = grabbed.kind == Kind.CUBE || grabbed.kind == Kind.CENTER;
        ConfigManager cm = host.config();
        boolean still = grabbed.kind == Kind.RING ? lastDelta[0] == 0 : scale ? lastScale == 1 : lastDelta[0] == 0 && lastDelta[1] == 0 && lastDelta[2] == 0;
        if (still && liveCount == 0) {
            if (previewing) {
                // back where it started: the tiles are put back as they were
                previewing = false;
                host.clearPreview();
            }
            // back where it started: the outline of the squares goes back there too (it showed the last place)
            if (anyTile && !scale) {
                TudeySceneModel.Entry[] tiles = tilesOf(transformed(cm, original, t, true, scale));
                ghost = tiles.length > LIVE_TILES ? ghostCells(cm, tiles) : null;
            } else {
                ghost = null;
            }
            say(t);
            return; // nothing has moved (a click on a handle): no step of Undo for it
        }
        TudeySceneModel.Entry[] live = transformed(cm, original, t, false, scale);
        if (anyTile && !scale) {
            // tiles that stay on their square (turned, raised) are updated as they change; when any changes square the tiles are shown in their new
            // places by taking them from the scene and laying them again (nothing is kept of it until the button is let go)
            TudeySceneModel.Entry[] tiles = tilesOf(transformed(cm, original, t, true, scale));
            List<Object> oldKeys = new ArrayList<>();
            boolean sameSquares = true;
            for (int i = 0, k = 0; i < original.length; i++) {
                if (!(original[i] instanceof TudeySceneModel.TileEntry)) continue;
                oldKeys.add(keys[i]);
                if (!tiles[k++].getKey().equals(keys[i])) sameSquares = false;
            }
            if (tiles.length > LIVE_TILES) {
                // many tiles: the scene is left as it is until the button is let go (taking tiles from it and laying them is slow, the more so the
                // more there are); where they would go is drawn instead, as the outline of their squares
                ghost = ghostCells(cm, tiles);
            } else if (sameSquares && !previewing) {
                List<TudeySceneModel.Entry> inPlace = new ArrayList<>(Arrays.asList(live));
                inPlace.addAll(Arrays.asList(tiles));
                live = inPlace.toArray(new TudeySceneModel.Entry[0]);
            } else if (!last) {
                host.previewTiles(oldKeys.toArray(), tiles);
                previewing = true;
            }
        }
        if (live.length > 0) {
            host.update(live);
            liveCount++;
        }
        if (last && anyTile && !(still && liveCount == 0)) {
            TudeySceneModel.Entry[] tiles = tilesOf(transformed(cm, original, t, true, scale));
            List<Object> oldKeys = new ArrayList<>();
            List<TudeySceneModel.Entry> moved = new ArrayList<>();
            for (int i = 0, k = 0; i < original.length; i++) {
                if (!(original[i] instanceof TudeySceneModel.TileEntry)) continue;
                if (scale) continue;
                oldKeys.add(keys[i]);
                moved.add(tiles[k++]);
            }
            previewing = false;
            if (!moved.isEmpty()) host.moveTiles(oldKeys.toArray(), moved.toArray(new TudeySceneModel.Entry[0]));
        }
        say(t);
    }

    /** Above this many tiles a drag shows where they would go as an outline, and moves them only when the button is let go. */
    static final int LIVE_TILES = 48;

    /** The squares the dragged tiles would cover (x, y, height of the top), while there are too many to show in the scene; null otherwise. */
    private volatile double[][] ghost;

    private static double[][] ghostCells(ConfigManager cm, TudeySceneModel.Entry[] tiles) {
        Map<Long, double[]> cells = new java.util.LinkedHashMap<>();
        com.threerings.opengl.gui.e.Rectangle r = new com.threerings.opengl.gui.e.Rectangle();
        for (TudeySceneModel.Entry e : tiles) {
            TudeySceneModel.TileEntry t = (TudeySceneModel.TileEntry) e;
            t.getRegion(t.getConfig(cm), r);
            double z = com.threerings.tudey.util.TudeySceneMetrics.getTileZ(t.getElevation());
            for (int x = r.intValue; x < r.intValue + Math.max(1, r.width); x++) {
                for (int y = r.intValue2; y < r.intValue2 + Math.max(1, r.height); y++) {
                    long k = ((long) x << 32) ^ (y & 0xffffffffL);
                    double[] c = cells.get(k);
                    if (c == null) cells.put(k, new double[] {x, y, z});
                    else c[2] = Math.max(c[2], z);
                }
            }
        }
        return cells.values().toArray(new double[0][]);
    }

    /** The outline of the squares the tiles would cover, and a light fill over them. */
    private static void ghost(Prims p, double[][] cells) {
        java.util.Set<Long> at = new java.util.HashSet<>();
        for (double[] c : cells) at.add(((long) c[0] << 32) ^ ((long) c[1] & 0xffffffffL));
        float[] fill = alpha(HOT, 0.22f), edge = alpha(HOT, 0.95f);
        for (double[] c : cells) {
            long x = (long) c[0], y = (long) c[1];
            double z = c[2] + 0.02;
            double[] a = v(x, y, z), b = v(x + 1, y, z), d = v(x + 1, y + 1, z), e = v(x, y + 1, z);
            p.tri(fill, a, b, d);
            p.tri(fill, a, d, e);
            if (!at.contains(((x) << 32) ^ ((y - 1) & 0xffffffffL))) p.edged(edge, 1.6f, a, b);
            if (!at.contains(((x + 1) << 32) ^ (y & 0xffffffffL))) p.edged(edge, 1.6f, b, d);
            if (!at.contains(((x) << 32) ^ ((y + 1) & 0xffffffffL))) p.edged(edge, 1.6f, d, e);
            if (!at.contains(((x - 1) << 32) ^ (y & 0xffffffffL))) p.edged(edge, 1.6f, e, a);
        }
    }

    /** Scale can be chosen (nothing selected is a tile). */
    boolean canScale() {
        return !selectionHasTiles;
    }

    private static TudeySceneModel.Entry[] tilesOf(TudeySceneModel.Entry[] all) {
        List<TudeySceneModel.Entry> r = new ArrayList<>();
        for (TudeySceneModel.Entry e : all) if (e instanceof TudeySceneModel.TileEntry) r.add(e);
        return r.toArray(new TudeySceneModel.Entry[0]);
    }

    private void say(Transform3D t) {
        Handle h = grabbed;
        String s;
        switch (h.kind) {
            case AXIS:
            case PLANE:
                s = String.format("Move  X %+.2f  Y %+.2f  Z %+.2f", lastDelta[0], lastDelta[1], lastDelta[2]);
                break;
            case RING:
                s = String.format("Rotate %s  %+.1f\u00b0", AXIS_NAME[h.axis], Math.toDegrees(lastDelta[0]));
                break;
            default:
                s = stretchAxis >= 0 ? String.format("Stretch %s  \u00d7%.2f", AXIS_NAME[stretchAxis], lastScale) : String.format("Scale  \u00d7%.2f", lastScale);
                break;
        }
        said(s);
    }

    private void cancel() {
        if (previewing) {
            previewing = false;
            try {
                host.clearPreview();
            } catch (RuntimeException e) {
                System.err.println("[editor] could not clear the preview of the gizmo: " + e);
            }
        }
        dragSelected = null;
        dragging = false;
        grabbed = null;
        original = null;
        keys = null;
        ghost = null;
        said(null);
    }

    @Override
    public void mousePressed(MouseEvent e) {
        press(e);
    }

    @Override
    public void mouseDragged(MouseEvent e) {
        if (!dragging) return;
        if (host.scene() != dragScene) {
            cancel();
            return;
        }
        apply(e, false);
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        if (!dragging || e.getButton() != dragButton) return;
        try {
            if (host.scene() == dragScene) {
                apply(e, true);
            }
        } finally {
            lastDrag = System.currentTimeMillis();
            cancel();
        }
    }

    @Override
    public void mouseMoved(MouseEvent e) {
    }

    @Override
    public void mouseClicked(MouseEvent e) {
    }

    @Override
    public void mouseEntered(MouseEvent e) {
    }

    @Override
    public void mouseExited(MouseEvent e) {
    }

    // ---- drawing ----

    /** What is drawn, as lists of numbers (kept apart from the game's classes). */
    private static final class Prims {
        final List<float[]> lines = new ArrayList<>(); // r g b a width then x y z ...
        final List<float[]> tris = new ArrayList<>(); // r g b a then x y z ... (triangles)
        float baseZ;

        /** A line with a dark edge under it, to be seen on light ground as on dark. */
        void edged(float[] c, float width, double[]... pts) {
            line(new float[] {0.05f, 0.05f, 0.06f, Math.min(0.75f, c[3] + 0.15f)}, width + 2.5f, pts);
            line(c, width, pts);
        }

        void line(float[] c, float width, double[]... pts) {
            float[] a = new float[5 + pts.length * 3];
            System.arraycopy(c, 0, a, 0, 4);
            a[4] = width;
            for (int i = 0; i < pts.length; i++) {
                a[5 + i * 3] = (float) pts[i][0];
                a[6 + i * 3] = (float) pts[i][1];
                a[7 + i * 3] = (float) pts[i][2] - baseZ;
            }
            lines.add(a);
        }

        /** Flat on the screen, in pixels of the canvas (y down): lines (r g b a width, then x y ...) and triangles (r g b a, then 3 x y). */
        final List<float[]> flatLines = new ArrayList<>();
        final List<float[]> flatTris = new ArrayList<>();

        void flatLine(float[] c, float width, double... xy) {
            float[] a = new float[5 + xy.length];
            System.arraycopy(c, 0, a, 0, 4);
            a[4] = width;
            for (int i = 0; i < xy.length; i++) a[5 + i] = (float) xy[i];
            flatLines.add(a);
        }

        void flatRect(float[] c, double x, double y, double w, double h) {
            flatTris.add(new float[] {c[0], c[1], c[2], c[3], (float) x, (float) y, (float) (x + w), (float) y, (float) (x + w), (float) (y + h)});
            flatTris.add(new float[] {c[0], c[1], c[2], c[3], (float) x, (float) y, (float) (x + w), (float) (y + h), (float) x, (float) (y + h)});
        }

        void tri(float[] c, double[]... pts) {
            float[] a = new float[4 + pts.length * 3];
            System.arraycopy(c, 0, a, 0, 4);
            for (int i = 0; i < pts.length; i++) {
                a[4 + i * 3] = (float) pts[i][0];
                a[5 + i * 3] = (float) pts[i][1];
                a[6 + i * 3] = (float) pts[i][2] - baseZ;
            }
            tris.add(a);
        }
    }

    private static final float[][] AXIS_COLOR = {{0.92f, 0.25f, 0.25f, 1f}, {0.40f, 0.80f, 0.25f, 1f}, {0.25f, 0.50f, 0.95f, 1f}};
    private static final float[] HOT = {1f, 0.87f, 0.24f, 1f};
    private static final float[] WHITE = {0.92f, 0.92f, 0.92f, 1f};

    private static float[] alpha(float[] c, float a) {
        return new float[] {c[0], c[1], c[2], a};
    }

    /** Whether this handle is the one held (each frame makes its handles anew: the same kind on the same axis). */
    private boolean held(Handle h) {
        Handle g = grabbed;
        return g != null && g.kind == h.kind && g.axis == h.axis && g.a == h.a && g.b == h.b;
    }

    private float[] colour(Handle h, int axis) {
        boolean hot = grabbed != null ? held(h) : h == hover;
        return hot ? HOT : AXIS_COLOR[axis];
    }

    /** A cone from the base point to the tip (a fan of triangles around the axis). */
    private static void cone(Prims p, float[] c, double[] base, double[] tip, double radius, int axis) {
        double[] u = unit(sub(tip, base)), w1 = AXES[(axis + 1) % 3], w2 = AXES[(axis + 2) % 3];
        int n = 12;
        for (int i = 0; i < n; i++) {
            double a0 = 2 * Math.PI * i / n, a1 = 2 * Math.PI * (i + 1) / n;
            double[] p0 = add(base, add(mul(w1, Math.cos(a0) * radius), mul(w2, Math.sin(a0) * radius)));
            double[] p1 = add(base, add(mul(w1, Math.cos(a1) * radius), mul(w2, Math.sin(a1) * radius)));
            p.tri(c, p0, p1, tip);
            p.tri(c, p1, p0, base);
        }
    }

    private static void cube(Prims p, float[] c, double[] centre, double half) {
        double[][] k = new double[8][];
        for (int i = 0; i < 8; i++) {
            k[i] = add(centre, v(((i & 1) == 0 ? -1 : 1) * half, ((i & 2) == 0 ? -1 : 1) * half, ((i & 4) == 0 ? -1 : 1) * half));
        }
        int[][] faces = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};
        for (int[] f : faces) {
            p.tri(c, k[f[0]], k[f[1]], k[f[2]]);
            p.tri(c, k[f[0]], k[f[2]], k[f[3]]);
        }
    }

    // ---- the readout while dragging (as Unreal's: the amount moved, turned or scaled, by the gizmo) ----

    /** A small font of strokes, on a grid 4 wide and 6 high (y down): each glyph a set of lines. */
    private static final Map<Character, double[][]> GLYPHS = new java.util.HashMap<>();

    static {
        GLYPHS.put('0', new double[][] {{0, 0, 4, 0, 4, 6, 0, 6, 0, 0}, {4, 0, 0, 6}});
        GLYPHS.put('1', new double[][] {{2, 0, 2, 6}, {0.8, 1.2, 2, 0}, {0.8, 6, 3.2, 6}});
        GLYPHS.put('2', new double[][] {{0, 0, 4, 0, 4, 3, 0, 3, 0, 6, 4, 6}});
        GLYPHS.put('3', new double[][] {{0, 0, 4, 0, 4, 6, 0, 6}, {1, 3, 4, 3}});
        GLYPHS.put('4', new double[][] {{0, 0, 0, 3.4, 4, 3.4}, {3, 0, 3, 6}});
        GLYPHS.put('5', new double[][] {{4, 0, 0, 0, 0, 3, 4, 3, 4, 6, 0, 6}});
        GLYPHS.put('6', new double[][] {{4, 0, 0, 0, 0, 6, 4, 6, 4, 3, 0, 3}});
        GLYPHS.put('7', new double[][] {{0, 0, 4, 0, 1.5, 6}});
        GLYPHS.put('8', new double[][] {{0, 0, 4, 0, 4, 6, 0, 6, 0, 0}, {0, 3, 4, 3}});
        GLYPHS.put('9', new double[][] {{4, 3, 0, 3, 0, 0, 4, 0, 4, 6, 0, 6}});
        GLYPHS.put('+', new double[][] {{2, 1.4, 2, 4.6}, {0.4, 3, 3.6, 3}});
        GLYPHS.put('-', new double[][] {{0.4, 3, 3.6, 3}});
        GLYPHS.put('.', new double[][] {{1.6, 5.4, 2.4, 5.4, 2.4, 6, 1.6, 6, 1.6, 5.4}});
        GLYPHS.put('\u00b0', new double[][] {{0.8, 0, 2.8, 0, 2.8, 2, 0.8, 2, 0.8, 0}});
        GLYPHS.put('\u00d7', new double[][] {{0.6, 1.6, 3.4, 4.4}, {3.4, 1.6, 0.6, 4.4}});
        GLYPHS.put('X', new double[][] {{0, 0, 4, 6}, {4, 0, 0, 6}});
        GLYPHS.put('Y', new double[][] {{0, 0, 2, 3, 4, 0}, {2, 3, 2, 6}});
        GLYPHS.put('Z', new double[][] {{0, 0, 4, 0, 0, 6, 4, 6}});
        GLYPHS.put('/', new double[][] {{4, 0, 0, 6}});
        GLYPHS.put('=', new double[][] {{0.4, 2, 3.6, 2}, {0.4, 4, 3.6, 4}});
    }

    /** A run of text in one colour. */
    record Run(String text, float[] colour) {
    }

    private static final double GLYPH_PX = 2.0, ADVANCE = 6;

    private static double textWidth(List<Run> runs) {
        int n = 0;
        for (Run r : runs) n += r.text().length();
        return n * ADVANCE * GLYPH_PX - 2 * GLYPH_PX;
    }

    /** A box of text on the screen, its top left corner at (x, y): a dark backing, then each glyph in strokes. */
    private static void label(Prims p, double x, double y, List<Run> runs) {
        double pad = 5, w = textWidth(runs), h = 6 * GLYPH_PX;
        p.flatRect(new float[] {0.08f, 0.08f, 0.09f, 0.82f}, x - pad, y - pad, w + 2 * pad, h + 2 * pad);
        p.flatLine(new float[] {1f, 1f, 1f, 0.25f}, 1f, x - pad, y - pad, x + w + pad, y - pad, x + w + pad, y + h + pad, x - pad, y + h + pad, x - pad, y - pad);
        double cx = x;
        for (Run r : runs) {
            for (char ch : r.text().toCharArray()) {
                double[][] g = GLYPHS.get(ch);
                if (g != null) for (double[] stroke : g) {
                    double[] xy = new double[stroke.length];
                    for (int i = 0; i < stroke.length; i += 2) {
                        xy[i] = cx + stroke[i] * GLYPH_PX;
                        xy[i + 1] = y + stroke[i + 1] * GLYPH_PX;
                    }
                    p.flatLine(r.colour(), 1.6f, xy);
                }
                cx += ADVANCE * GLYPH_PX;
            }
        }
    }

    private static String signed(double v, int places) {
        String s = String.format(java.util.Locale.ROOT, "%." + places + "f", v);
        return v >= 0 ? "+" + s : s;
    }

    /** The readout and the marks of the drag in progress: where it began, how far it has gone, in numbers by the gizmo. */
    private void progress(Prims p, Frame f, double[] centre) {
        Handle h = grabbed;
        if (h == null || f.view == null) return;
        double L = f.size;
        List<Run> runs = new ArrayList<>();
        double[] anchor;
        switch (h.kind) {
            case AXIS:
            case PLANE: {
                // where it began: a small cross, and a line from there to where it is now
                double cs = 0.06 * L;
                p.edged(alpha(WHITE, 0.7f), 1.5f, add(pivot0, v(-cs, 0, 0)), add(pivot0, v(cs, 0, 0)));
                p.edged(alpha(WHITE, 0.7f), 1.5f, add(pivot0, v(0, -cs, 0)), add(pivot0, v(0, cs, 0)));
                p.edged(alpha(HOT, 0.9f), 2f, pivot0, centre);
                // the steps it went by, as ticks along an axis that is dragged
                if (h.kind == Kind.AXIS) {
                    double step = h.axis == 2 ? upStep() : groundStep();
                    double moved = lastDelta[h.axis];
                    if (step > 0 && Math.abs(moved) / step <= 60) {
                        double[] side = AXES[(h.axis + 1) % 3];
                        for (int i = 1; i * step <= Math.abs(moved) + 1e-9; i++) {
                            double[] at = add(pivot0, mul(AXES[h.axis], Math.signum(moved) * i * step));
                            p.edged(alpha(WHITE, 0.9f), 1.5f, add(at, mul(side, -0.05 * L)), add(at, mul(side, 0.05 * L)));
                        }
                    }
                }
                boolean any = false;
                for (int i = 0; i < 3; i++) {
                    boolean dragged = h.kind == Kind.AXIS ? i == h.axis : i == h.a || i == h.b;
                    if (!dragged) continue;
                    if (any) runs.add(new Run("  ", WHITE));
                    runs.add(new Run(AXIS_NAME[i] + " ", AXIS_COLOR[i]));
                    runs.add(new Run(signed(lastDelta[i], 2), WHITE));
                    any = true;
                }
                anchor = centre;
                break;
            }
            case RING: {
                // the dial of the turn: a tick at every step of the snap (every 15 degrees when nothing snaps), longer at each quarter
                double[] w1 = AXES[(h.axis + 1) % 3], w2 = AXES[(h.axis + 2) % 3];
                double r = 0.82 * L;
                double step = turnStepRad(anyTile, snapping, turnStep);
                double tick = step > 0 ? step : Math.toRadians(15);
                int n = (int) Math.min(360, Math.round(2 * Math.PI / tick));
                for (int i = 0; i < n; i++) {
                    double a = startAngle + i * tick;
                    boolean quarter = Math.abs(Math.IEEEremainder(i * tick, Math.PI / 2)) < 1e-6;
                    double r1 = quarter ? r * 1.12 : r * 1.06;
                    double[] q0 = add(centre, add(mul(w1, Math.cos(a) * r), mul(w2, Math.sin(a) * r)));
                    double[] q1 = add(centre, add(mul(w1, Math.cos(a) * r1), mul(w2, Math.sin(a) * r1)));
                    p.edged(alpha(WHITE, quarter ? 1f : 0.85f), quarter ? 2.2f : 1.4f, q0, q1);
                }
                double a1 = startAngle + lastDelta[0];
                anchor = add(centre, add(mul(w1, Math.cos(a1) * r * 1.25), mul(w2, Math.sin(a1) * r * 1.25)));
                runs.add(new Run(AXIS_NAME[h.axis] + " ", AXIS_COLOR[h.axis]));
                runs.add(new Run(signed(Math.toDegrees(lastDelta[0]), 1) + "\u00b0", WHITE));
                break;
            }
            default: {
                if (stretchAxis >= 0) runs.add(new Run(AXIS_NAME[stretchAxis] + " ", AXIS_COLOR[stretchAxis]));
                runs.add(new Run("\u00d7" + String.format(java.util.Locale.ROOT, "%.2f", lastScale), WHITE));
                anchor = centre;
                break;
            }
        }
        double[] sp = screen(f.view, anchor);
        if (sp == null || runs.isEmpty()) return;
        boolean ring = h.kind == Kind.RING;
        double w = textWidth(runs);
        double x = ring ? sp[0] - w / 2 : sp[0] + 18, y = ring ? sp[1] - 6 * GLYPH_PX / 2 : sp[1] + 18;
        x = Math.max(8, Math.min(f.view.w - w - 8, x));
        y = Math.max(8, Math.min(f.view.h - 6 * GLYPH_PX - 8, y));
        label(p, x, y, runs);
    }

    private Prims build(Frame f, double[] centre) {
        Prims p = new Prims();
        p.baseZ = (float) centre[2];
        double L = f.size;
        boolean busy = grabbed != null;
        for (Handle h : f.handles) {
            if (busy && !held(h)) continue;
            switch (h.kind) {
                case AXIS: {
                    float[] c = colour(h, h.axis);
                    double[] a = add(centre, mul(AXES[h.axis], 0.12 * L)), tipBase = add(centre, mul(AXES[h.axis], 0.8 * L)), tip = add(centre, mul(AXES[h.axis], L));
                    p.line(c, 3f, a, tipBase);
                    cone(p, c, tipBase, tip, 0.065 * L, h.axis);
                    break;
                }
                case PLANE: {
                    float[] c = colour(h, h.axis);
                    double[] ua = AXES[h.a], ub = AXES[h.b];
                    double[] p0 = add(centre, add(mul(ua, 0.28 * L), mul(ub, 0.28 * L))), p1 = add(centre, add(mul(ua, 0.55 * L), mul(ub, 0.28 * L)));
                    double[] p2 = add(centre, add(mul(ua, 0.55 * L), mul(ub, 0.55 * L))), p3 = add(centre, add(mul(ua, 0.28 * L), mul(ub, 0.55 * L)));
                    boolean hot = grabbed != null ? held(h) : h == hover;
                    float[] fill = alpha(c, hot ? 0.55f : 0.30f);
                    p.tri(fill, p0, p1, p2);
                    p.tri(fill, p0, p2, p3);
                    p.line(alpha(c, 1f), 2f, p0, p1, p2, p3, p0);
                    break;
                }
                case RING: {
                    float[] c = colour(h, h.axis);
                    double[][] pts = ringPoints(centre, h.axis, 0.82 * L);
                    double[] toEye = f.view.ortho ? mul(f.view.forward, -1) : unit(sub(f.view.eye, centre));
                    // the half facing the eye whole, the half behind it faint
                    List<double[]> run = new ArrayList<>();
                    boolean front = true;
                    for (int i = 0; i <= RING_SEGMENTS; i++) {
                        boolean fr = dot(sub(pts[i], centre), toEye) >= 0;
                        if (i > 0 && fr != front) {
                            run.add(pts[i]);
                            p.line(front ? c : alpha(c, 0.28f), front ? 3f : 1.5f, run.toArray(new double[0][]));
                            run.clear();
                        }
                        front = fr;
                        run.add(pts[i]);
                    }
                    if (run.size() > 1) p.line(front ? c : alpha(c, 0.28f), front ? 3f : 1.5f, run.toArray(new double[0][]));
                    if (held(h)) {
                        // the angle turned: the line it began at, and the line it is at
                        double[] u = AXES[h.axis], w1 = AXES[(h.axis + 1) % 3], w2 = AXES[(h.axis + 2) % 3];
                        double a0 = startAngle, a1 = startAngle + lastDelta[0];
                        double[] r0 = add(centre, add(mul(w1, Math.cos(a0) * 0.82 * L), mul(w2, Math.sin(a0) * 0.82 * L)));
                        double[] r1 = add(centre, add(mul(w1, Math.cos(a1) * 0.82 * L), mul(w2, Math.sin(a1) * 0.82 * L)));
                        p.line(alpha(WHITE, 0.6f), 1.5f, centre, r0);
                        p.line(HOT, 2.5f, centre, r1);
                        int steps = Math.max(2, (int) Math.ceil(Math.abs(lastDelta[0]) / (Math.PI / 24)));
                        for (int i = 0; i < steps; i++) {
                            double b0 = a0 + lastDelta[0] * i / steps, b1 = a0 + lastDelta[0] * (i + 1) / steps;
                            double[] q0 = add(centre, add(mul(w1, Math.cos(b0) * 0.82 * L), mul(w2, Math.sin(b0) * 0.82 * L)));
                            double[] q1 = add(centre, add(mul(w1, Math.cos(b1) * 0.82 * L), mul(w2, Math.sin(b1) * 0.82 * L)));
                            p.tri(alpha(HOT, 0.28f), centre, q0, q1);
                        }
                    }
                    break;
                }
                case CUBE: {
                    float[] c = colour(h, h.axis);
                    double[] end = add(centre, mul(AXES[h.axis], 0.9 * L));
                    p.line(c, 2.5f, centre, end);
                    boolean hot = grabbed != null ? held(h) : h == hover;
                    cube(p, hot ? HOT : WHITE, end, 0.07 * L);
                    break;
                }
                default: {
                    boolean hot = grabbed != null ? held(h) : h == hover;
                    cube(p, hot ? HOT : WHITE, centre, 0.09 * L);
                    break;
                }
            }
        }
        if (dragging && ghost != null) ghost(p, ghost);
        if (dragging) progress(p, f, centre);
        return p;
    }

    private static final int GL_ENABLE_BIT = 0x2000, GL_LINE_BIT = 4, GL_COLOR_BUFFER_BIT = 0x4000, GL_DEPTH_TEST = 0xB71, GL_LIGHTING = 0xB50,
            GL_TEXTURE_2D = 0xDE1, GL_CULL_FACE = 0xB44, GL_BLEND = 0xBE2, GL_SRC_ALPHA = 0x302, GL_ONE_MINUS_SRC_ALPHA = 0x303, GL_TRIANGLES = 4,
            GL_LINE_STRIP = 3, GL_CURRENT_BIT = 1, GL_DEPTH_BUFFER_BIT = 0x100, GL_STENCIL_TEST = 0xB90, GL_SCISSOR_TEST = 0xC11, GL_ALPHA_TEST = 0xBC0, GL_POLYGON_OFFSET_FILL = 0x8037;
    private static final Map<String, java.lang.reflect.Method> GL_CALLS = new java.util.HashMap<>();

    /** A call of GL11 that the build stub lacks (looked up once); what it returns, or null. */
    private static Object gl(String name, Object... args) {
        return glIn("org.lwjgl.opengl.GL11", name, args);
    }

    private static boolean fits(java.lang.reflect.Method m, Object[] args) {
        Class<?>[] t = m.getParameterTypes();
        if (t.length != args.length) return false;
        for (int i = 0; i < t.length; i++) {
            Class<?> a = args[i].getClass();
            if (t[i].isPrimitive()) {
                if (t[i] == int.class ? a != Integer.class : t[i] == float.class ? a != Float.class : t[i] == double.class ? a != Double.class
                        : t[i] == boolean.class ? a != Boolean.class : true) return false;
            } else if (!t[i].isAssignableFrom(a)) {
                return false;
            }
        }
        return true;
    }

    private static Object glIn(String type, String name, Object... args) {
        try {
            String key = type + "#" + name + "/" + args.length;
            java.lang.reflect.Method m = GL_CALLS.get(key);
            if (m == null) {
                for (java.lang.reflect.Method c : Class.forName(type).getMethods()) if (c.getName().equals(name) && fits(c, args)) m = c;
                if (m == null) return null;
                GL_CALLS.put(key, m);
            }
            return m.invoke(null, args);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null; // a missing call only costs the look of the gizmo
        }
    }

    /** Called on every frame the editor draws (after the scene). */
    void composite() {
        Frame f = null;
        try {
            if (enabled && host.active()) {
                TudeySceneModel.Entry[] sel = dragging && original != null ? original : host.selection();
                if (sel.length > 0) {
                    Selected s = dragging && dragSelected != null ? dragSelected : selected(sel);
                    double[] centre = s.pivot;
                    if (dragging && lastTransform != null) {
                        // while it is dragged, a move carries the gizmo along; a turn or a resize leaves it where it is
                        if (grabbed.kind == Kind.AXIS || grabbed.kind == Kind.PLANE) centre = add(pivot0, lastDelta);
                        else centre = pivot0;
                    } else if (dragging) {
                        centre = pivot0;
                    }
                    f = frame(s, centre);
                    if (f != null && !dragging) {
                        int[] m = host.mouse();
                        hover = null;
                        if (m != null) {
                            double[] o = new double[3], d = new double[3];
                            if (host.pick(m[0], m[1], o, d)) hover = pick(f, o, unit(d));
                        }
                    }
                    if (f != null) {
                        frame = f;
                        pending = build(f, centre);
                        pendingView = f.view;
                    }
                }
            }
        } catch (RuntimeException ex) {
            System.err.println("[editor] could not draw the gizmo: " + ex);
            f = null;
        }
        if (f == null) {
            frame = null;
            hover = null;
            pending = null;
        }
        List<Tag> t = tags;
        if (t != null && !t.isEmpty()) {
            try {
                View v = pending != null ? pendingView : view();
                if (v != null) {
                    Prims p = pending != null ? pending : new Prims();
                    for (Tag tag : t) {
                        double[] sp = screen(v, tag.at());
                        if (sp == null) continue;
                        double w = textWidth(tag.runs());
                        double h = 6 * GLYPH_PX;
                        double x = tag.place() == Tag.ABOVE_RIGHT ? sp[0] + 14 : sp[0] - w / 2;
                        double y = tag.place() == Tag.ABOVE_RIGHT ? sp[1] - h - 16 : tag.place() == Tag.BELOW ? sp[1] + 12 : sp[1] - h / 2;
                        if (tag.place() == Tag.BELOW) {
                            // clear of whatever it is to stay under (the ruler's numbers) across its whole width, with the same gap
                            for (double[] q : tag.below()) {
                                double[] sq = screen(v, q);
                                if (sq != null && sq[0] > x - 10 && sq[0] < x + w + 10) y = Math.max(y, sq[1] + 12);
                            }
                        }
                        label(p, x, y, tag.runs());
                    }
                    pending = p;
                    pendingView = v;
                }
            } catch (RuntimeException ex) {
                System.err.println("[editor] could not draw the labels: " + ex);
            }
        }
    }

    /** A box of text other tools put in the view (the Measure tool's): by a point of the scene (above and right of it, or centred on it). */
    record Tag(double[] at, List<Run> runs, int place, List<double[]> below) {
        Tag(double[] at, List<Run> runs, int place) {
            this(at, runs, place, List.of());
        }

        /** Above the point and to its right; centred on it; centred under it, with a gap. */
        static final int ABOVE_RIGHT = 0, CENTRED = 1, BELOW = 2;
    }

    private volatile List<Tag> tags;

    /** The boxes of text to draw by points of the scene, whatever tool is chosen (null: none). */
    void tags(List<Tag> t) {
        tags = t;
    }

    /** For the checks: the point of the plane at this height that the view's pixel (fx, fy of its width and height) looks at, or null. */
    double[] groundAt(double fx, double fy, double z) {
        double[] o = new double[3], d = new double[3];
        if (!host.pick((int) (host.width() * fx), (int) (host.height() * fy), o, d) || Math.abs(d[2]) < 1e-9) return null;
        double t = (z - o[2]) / d[2];
        return t < 0 ? null : add(o, mul(d, t));
    }

    /** For the checks: where a point of the scene is in the view now (pixels, y down), or null. */
    double[] project(double[] p) {
        View v = view();
        return v == null ? null : screen(v, p);
    }

    static float[] axisColour(int axis) {
        return AXIS_COLOR[axis];
    }

    static float[] white() {
        return WHITE;
    }

    private Prims pending;
    private View pendingView;

    /** Where a point of the scene is in the view, in pixels of the canvas (y down); null when it is behind the eye. */
    private static double[] screen(View v, double[] p) {
        double[] c = sub(p, v.eye);
        double x, y;
        if (v.ortho) {
            x = dot(c, v.right) / v.pixelSize;
            y = dot(c, v.up) / v.pixelSize;
        } else {
            double z = dot(c, v.forward);
            if (z < 0.05) return null;
            x = dot(c, v.right) / z / v.pixelAngle;
            y = dot(c, v.up) / z / v.pixelAngle;
        }
        return new double[] {v.w / 2.0 + x, v.h / 2.0 - y};
    }

    /**
     * Draws the handles straight onto the finished picture, flat over everything, in pixels, with the drawing state set from nothing (the scene's own
     * passes leave stencils, shaders and clips behind that cut them away). Called by the editor after it has drawn the scene.
     */
    void drawNow() {
        Prims p = pending;
        View v = pendingView;
        if (p == null || v == null) return; // pending is only kept while the gizmo is on, or for the labels of another tool
        int[] vp = new int[4];
        Object savedProgram = null;
        try {
            gl("glGetIntegerv", 0xBA2, vp);
            if (vp[2] <= 0 || vp[3] <= 0) return;
            savedProgram = gl("glGetInteger", 0x8B8D);
        } catch (RuntimeException e) {
            return;
        }
        double k = vp[2] / (double) v.w, kh = vp[3] / (double) v.h;
        GL11.glPushAttrib(0xFFFFF);
        try {
            gl("glMatrixMode", 0x1701);
            gl("glPushMatrix");
            gl("glLoadIdentity");
            gl("glOrtho", 0.0, (double) vp[2], 0.0, (double) vp[3], -1.0, 1.0);
            gl("glMatrixMode", 0x1700);
            gl("glPushMatrix");
            gl("glLoadIdentity");
            glIn("org.lwjgl.opengl.GL20", "glUseProgram", 0);
            for (int cap : new int[] {GL_DEPTH_TEST, GL_LIGHTING, GL_TEXTURE_2D, GL_CULL_FACE, GL_STENCIL_TEST, GL_SCISSOR_TEST, GL_ALPHA_TEST, 0xB60, 0xBF1,
                    0x3000, 0x3001, 0x3002, 0x3003, 0x3004, 0x3005, GL_POLYGON_OFFSET_FILL}) {
                gl("glDisable", cap);
            }
            gl("glEnable", GL_BLEND);
            gl("glBlendFunc", GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            gl("glPolygonMode", 0x408, 0x1B02);
            gl("glColorMask", true, true, true, true);
            gl("glDepthMask", false);
            double off = p.baseZ;
            GL11.glBegin(GL_TRIANGLES);
            for (float[] t : p.tris) {
                boolean ok = true;
                float[] xy = new float[6];
                for (int i = 0, j = 0; i < 3 && ok; i++) {
                    double[] sp = screen(v, v(t[4 + i * 3], t[5 + i * 3], t[6 + i * 3] + off));
                    if (sp == null) ok = false;
                    else {
                        xy[j++] = (float) (sp[0] * k);
                        xy[j++] = (float) (vp[3] - sp[1] * kh);
                    }
                }
                if (!ok) continue;
                GL11.glColor4f(t[0], t[1], t[2], t[3]);
                for (int i = 0; i < 3; i++) GL11.glVertex3f(xy[i * 2], xy[i * 2 + 1], 0f);
            }
            GL11.glEnd();
            for (float[] l : p.lines) {
                gl("glLineWidth", l[4]);
                GL11.glColor4f(l[0], l[1], l[2], l[3]);
                GL11.glBegin(GL_LINE_STRIP);
                boolean open = false;
                for (int i = 5; i + 2 < l.length; i += 3) {
                    double[] sp = screen(v, v(l[i], l[i + 1], l[i + 2] + off));
                    if (sp == null) {
                        if (open) {
                            GL11.glEnd();
                            GL11.glBegin(GL_LINE_STRIP);
                            open = false;
                        }
                        continue;
                    }
                    GL11.glVertex3f((float) (sp[0] * k), (float) (vp[3] - sp[1] * kh), 0f);
                    open = true;
                }
                GL11.glEnd();
            }
            // the readout, flat on the screen, over the handles
            GL11.glBegin(GL_TRIANGLES);
            for (float[] t : p.flatTris) {
                GL11.glColor4f(t[0], t[1], t[2], t[3]);
                for (int i = 0; i < 3; i++) GL11.glVertex3f((float) (t[4 + i * 2] * k), (float) (vp[3] - t[5 + i * 2] * kh), 0f);
            }
            GL11.glEnd();
            for (float[] l : p.flatLines) {
                gl("glLineWidth", (float) (l[4] * Math.max(1, k)));
                GL11.glColor4f(l[0], l[1], l[2], l[3]);
                GL11.glBegin(GL_LINE_STRIP);
                for (int i = 5; i + 1 < l.length; i += 2) GL11.glVertex3f((float) (l[i] * k), (float) (vp[3] - l[i + 1] * kh), 0f);
                GL11.glEnd();
            }
        } finally {
            gl("glMatrixMode", 0x1701);
            gl("glPopMatrix");
            gl("glMatrixMode", 0x1700);
            gl("glPopMatrix");
            GL11.glPopAttrib();
            if (savedProgram instanceof Integer) glIn("org.lwjgl.opengl.GL20", "glUseProgram", savedProgram);
        }
    }

    // ---- the panel in the tool ----

    private final List<Runnable> refreshers = new ArrayList<>();
    private final List<javax.swing.JLabel> labels = new ArrayList<>();

    private void refresh() {
        for (Runnable r : new ArrayList<>(refreshers)) r.run();
    }

    /** What the gizmo is doing, in the panels (null: nothing). */
    private void said(String text) {
        final String shownText = text == null ? " " : text;
        Runnable r = () -> {
            for (javax.swing.JLabel l : labels) l.setText(shownText);
        };
        if (javax.swing.SwingUtilities.isEventDispatchThread()) r.run();
        else javax.swing.SwingUtilities.invokeLater(r);
    }

    /** The options of the gizmo for a tool's panel: the box that turns it on, its three modes, and a line that says what a drag is doing. */
    javax.swing.JPanel panel() {
        final javax.swing.JCheckBox box = new javax.swing.JCheckBox("Gizmo");
        box.setToolTipText("Handles on what is selected: move, turn and resize it by dragging (Shift: no snapping)");
        box.setOpaque(false);
        box.addActionListener(ev -> setEnabled(box.isSelected()));
        // the modes as the Prefab tool's palette has its tools: a square button, its picture over its name
        final javax.swing.JPanel modes = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 2, 2));
        modes.setOpaque(false);
        final javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
        final List<javax.swing.JToggleButton> toggles = new ArrayList<>();
        for (final Mode m : Mode.values()) {
            javax.swing.JToggleButton b = new javax.swing.JToggleButton(m.label, m.icon());
            b.setToolTipText("<html><b>" + m.label + "</b><br>" + m.tip + "</html>");
            b.setFocusable(false);
            b.setFocusPainted(false);
            b.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
            b.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
            b.setMargin(new java.awt.Insets(2, 1, 2, 1));
            b.setFont(b.getFont().deriveFont(11f));
            b.setPreferredSize(new java.awt.Dimension(68, 52));
            b.addActionListener(ev -> setMode(m));
            group.add(b);
            modes.add(b);
            toggles.add(b);
        }
        final javax.swing.JLabel status = new javax.swing.JLabel(" ");
        status.setFont(status.getFont().deriveFont(status.getFont().getSize2D() - 1f));
        labels.add(status);
        // snapping: on or off, and the step of each kind of drag
        final javax.swing.JCheckBox snapBox = new javax.swing.JCheckBox("Snap");
        snapBox.setOpaque(false);
        snapBox.setToolTipText("Drags go by steps (hold Shift while dragging for the other way). Tiles always go by whole tiles and quarter turns.");
        final javax.swing.JSpinner moveBox = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(moveStep, 0.01, 100.0, 0.25));
        final javax.swing.JSpinner turnBox = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(turnStep, 0.1, 180.0, 5.0));
        final javax.swing.JSpinner scaleBox = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(scaleStep, 0.001, 10.0, 0.05));
        moveBox.setToolTipText("The step of a move (units: a tile is 1). With tiles selected it is rounded to whole tiles, at least 1.");
        turnBox.setToolTipText("The step of a turn, in degrees. With tiles selected turns are always 90\u00b0.");
        scaleBox.setToolTipText("The step of a scale (0.05: 5% at a time). Tiles cannot be scaled.");
        final boolean[] syncing = {false};
        Runnable push = () -> {
            if (syncing[0]) return;
            setSnap(snapBox.isSelected(), ((Number) moveBox.getValue()).doubleValue(), ((Number) turnBox.getValue()).doubleValue(), ((Number) scaleBox.getValue()).doubleValue());
        };
        snapBox.addActionListener(ev -> push.run());
        for (javax.swing.JSpinner sp : new javax.swing.JSpinner[] {moveBox, turnBox, scaleBox}) {
            sp.addChangeListener(ev -> push.run());
            // the number at the left of its box, as typed
            if (sp.getEditor() instanceof javax.swing.JSpinner.DefaultEditor de) {
                de.getTextField().setHorizontalAlignment(javax.swing.JTextField.LEFT);
                de.getTextField().setColumns(4);
            }
        }
        final javax.swing.JLabel moveL = new javax.swing.JLabel("Move"), turnL = new javax.swing.JLabel("Turn (\u00b0)"), scaleL = new javax.swing.JLabel("Scale");
        // Snap on a line of its own; under it, indented, the three steps: each a name over its box, in even columns
        final javax.swing.JPanel amounts = new javax.swing.JPanel(new java.awt.GridLayout(2, 3, 10, 2));
        amounts.setOpaque(false);
        for (javax.swing.JLabel l : new javax.swing.JLabel[] {moveL, turnL, scaleL}) {
            l.setFont(l.getFont().deriveFont(l.getFont().getSize2D() - 1f));
            amounts.add(l);
        }
        amounts.add(moveBox);
        amounts.add(turnBox);
        amounts.add(scaleBox);
        final javax.swing.JPanel amountsRow = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        amountsRow.setOpaque(false);
        amountsRow.setBorder(javax.swing.BorderFactory.createEmptyBorder(2, 22, 4, 0));
        amountsRow.add(amounts);
        final javax.swing.JPanel steps = new javax.swing.JPanel();
        steps.setOpaque(false);
        steps.setLayout(new javax.swing.BoxLayout(steps, javax.swing.BoxLayout.Y_AXIS));
        steps.setBorder(javax.swing.BorderFactory.createEmptyBorder(6, 0, 0, 0));
        snapBox.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        amountsRow.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        steps.add(snapBox);
        steps.add(amountsRow);
        final javax.swing.JLabel rules = new javax.swing.JLabel();
        rules.setFont(rules.getFont().deriveFont(rules.getFont().getSize2D() - 1f));
        Runnable sync = () -> {
            syncing[0] = true;
            try {
                box.setSelected(enabled);
                boolean tiles = selectionHasTiles;
                for (int i = 0; i < toggles.size(); i++) {
                    Mode m = Mode.values()[i];
                    boolean usable = !(m == Mode.SCALE && tiles);
                    toggles.get(i).setEnabled(enabled && usable);
                    toggles.get(i).setSelected(m == mode);
                    toggles.get(i).setToolTipText("<html><b>" + m.label + "</b><br>" + m.tip + (usable ? "" : "<br><i>Tiles are selected, and tiles cannot be scaled.</i>") + "</html>");
                }
                snapBox.setSelected(snapOn);
                moveBox.setValue(moveStep);
                turnBox.setValue(turnStep);
                scaleBox.setValue(scaleStep);
                snapBox.setEnabled(enabled);
                moveL.setEnabled(enabled);
                // what tiles bind cannot be set: greyed while they are selected
                turnBox.setEnabled(enabled && snapOn && !tiles);
                turnL.setEnabled(enabled && !tiles);
                scaleBox.setEnabled(enabled && snapOn && !tiles);
                scaleL.setEnabled(enabled && !tiles);
                moveBox.setEnabled(enabled && snapOn);
                rules.setText(rulesText(tiles));
                rules.setEnabled(enabled);
            } finally {
                syncing[0] = false;
            }
        };
        refreshers.add(sync);
        sync.run();
        javax.swing.JPanel body = new javax.swing.JPanel();
        body.setOpaque(false);
        body.setLayout(new javax.swing.BoxLayout(body, javax.swing.BoxLayout.Y_AXIS));
        for (javax.swing.JComponent c : new javax.swing.JComponent[] {box, modes, steps, rules, status}) {
            c.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
            body.add(c);
        }
        body.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        // the section folds: a "Transform" line that opens and closes it, as "How it works" does; one setting for the Select and Region tools
        final Ui.Text header = Ui.text("Transform", Ui.Role.SMALL);
        header.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        header.setBorder(javax.swing.BorderFactory.createEmptyBorder(2, 0, 2, 2));
        header.setIconTextGap(4);
        header.setToolTipText("Show or hide the gizmo's options");
        header.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        javax.swing.JPanel p = new javax.swing.JPanel();
        p.setOpaque(false);
        p.setLayout(new javax.swing.BoxLayout(p, javax.swing.BoxLayout.Y_AXIS));
        // the line stands at the left edge like "How it works"; what it folds keeps its place (4 px in)
        body.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 4, 0, 4));
        p.add(header);
        p.add(body);
        p.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 0, 4, 0));
        Runnable show = () -> {
            header.setIcon((transformOpen ? Ui.Glyph.CHEVRON_DOWN : Ui.Glyph.CHEVRON_RIGHT).icon(11, Ui.Tone.NEUTRAL));
            body.setVisible(transformOpen);
            p.revalidate();
            p.repaint();
        };
        synchronized (FOLDS) {
            FOLDS.add(new java.lang.ref.WeakReference<>(show));
            folds.add(show); // held by this gizmo as long as its panels are
        }
        header.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                setTransformOpen(!transformOpen);
            }
        });
        show.run();
        return p;
    }

    private static final java.util.List<java.lang.ref.WeakReference<Runnable>> FOLDS = new java.util.ArrayList<>();
    private final java.util.List<Runnable> folds = new java.util.ArrayList<>();
    private static boolean transformOpen = loadOpen();

    private static boolean loadOpen() {
        try {
            return ModConfig.settings().getBoolean("transformOpen", true);
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** Opens or closes the Transform section of every tool's panel; remembered. */
    static void setTransformOpen(boolean open) {
        transformOpen = open;
        try {
            ModConfig.settings().putBoolean("transformOpen", open);
        } catch (RuntimeException e) {
            // kept for this session
        }
        synchronized (FOLDS) {
            FOLDS.removeIf(w -> w.get() == null);
            for (java.lang.ref.WeakReference<Runnable> w : FOLDS) {
                Runnable r = w.get();
                if (r != null) r.run();
            }
        }
    }

    static boolean transformOpen() {
        return transformOpen;
    }

    /** For the checks: holds a drag still, as if a handle (MOVE: the X arrow; ROTATE: the Z ring; SCALE: the middle cube) had gone this far. */
    void holdDrag(Mode kind, double amount) {
        dragging = false;
        if (mode != kind) setMode(kind); // the frame drawn has the handle held
        TudeySceneModel.Entry[] sel = host.selection();
        if (sel.length == 0) return;
        Selected s = selected(sel);
        dragSelected = s;
        pivot0 = s.pivot.clone();
        original = sel;
        anyTile = s.tiles;
        snapping = snapOn;
        startAngle = 0;
        stretchAxis = -1;
        lastScale = 1;
        lastDelta = v(0, 0, 0);
        Mode was = mode;
        mode = kind;
        Frame fr = frame(s, pivot0);
        mode = was;
        Kind want = kind == Mode.MOVE ? Kind.AXIS : kind == Mode.ROTATE ? Kind.RING : Kind.CENTER;
        int axis = kind == Mode.MOVE ? 0 : kind == Mode.ROTATE ? 2 : -1;
        grabbed = new Handle(want, axis, 0, 0);
        if (fr != null) for (Handle hd : fr.handles) if (hd.kind == want && hd.axis == axis) grabbed = hd;

        if (kind == Mode.MOVE) lastDelta = v(snap(amount, groundStep(), false), 0, 0);
        else if (kind == Mode.ROTATE) lastDelta = v(snap(amount, turnStepRad(anyTile, snapping, turnStep), false), 0, 0);
        else lastScale = amount;
        lastTransform = build();
        dragging = true;
    }

    /** For the checks: lets go of a held drag, changing nothing. */
    void releaseHeld() {
        dragging = false;
        grabbed = null;
        original = null;
        lastTransform = null;
    }

    /** For the checks: the amount a held drag stands at (moved, turned in radians, or scaled). */
    double heldAmount() {
        return grabbed == null ? Double.NaN : grabbed.kind == Kind.CENTER ? lastScale : lastDelta[0];
    }

    /** For the checks: how many flat strokes the last frame drew (the readout). */
    int readoutStrokes() {
        Prims p = pending;
        return p == null ? 0 : p.flatLines.size();
    }

    /** For the checks: the handles of this frame, as the picking sees them. */
    int handleCount() {
        Frame f = frame;
        return f == null ? 0 : f.handles.size();
    }

    /** For the checks: the name of the handle under the pixel, or null. */
    String handleAt(int x, int y) {
        Handle h = pickAt(x, y);
        return h == null ? null : h.id();
    }

    /** For the checks: lays out one frame as {@link #composite} does, without drawing. */
    boolean layoutOnly() {
        try {
            if (!(enabled && host.active())) {
                frame = null;
                return false;
            }
            TudeySceneModel.Entry[] sel = host.selection();
            if (sel.length == 0) {
                frame = null;
                return false;
            }
            Selected s = selected(sel);
            frame = frame(s, dragging ? pivot0 : s.pivot);
            return frame != null;
        } catch (RuntimeException ex) {
            frame = null;
            return false;
        }
    }

    double[] pivotNow() {
        Frame f = frame;
        return f == null ? null : f.pivot;
    }

    double sizeNow() {
        Frame f = frame;
        return f == null ? 0 : f.size;
    }
}
