package dev.skmods.editor;

import com.google.common.base.Predicate;
import com.threerings.math.Ray3D;
import com.threerings.math.Rect;
import com.threerings.math.Vector2f;
import com.threerings.math.Vector3f;
import com.threerings.tudey.data.TudeySceneModel;
import com.threerings.tudey.shape.Polygon;
import com.threerings.tudey.tools.SceneEditor;
import java.awt.Point;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * What the Region tool is given by the mod, as in a list of files:
 * <ul>
 * <li><b>Shift + click</b> (a click, not a drag): what is selected is the first point, the thing under the pointer the second, and everything between
 * them is selected. The camera can be moved between the two. More Shift + clicks go on from the same first point.</li>
 * <li><b>Ctrl + click</b> (also with the Select tool): the thing under the pointer is added to the selection, or taken out of it.</li>
 * </ul>
 * Only a click is worked out (the button let go with the pointer hardly moved): a drag with Shift or Ctrl is whatever the controls in use make of it (the
 * tool's free rectangle, the camera), so this does not take a key or a button from any set of controls. The tool's own handling of the press goes on as it
 * was (a click selects the square under it); this puts the selection as it was before the press back, and works the result out on the release.
 */
final class RegionPicks {
    private static final int CLICK = 4; // pixels the pointer may move in a click

    private final SceneEditor editor;
    private final Object region; // the Region tool
    private boolean onRegion; // the press was made with the Region tool (else with the Select tool, which has only Ctrl + click)

    // the press being followed
    private MouseEvent press;
    private Point at;
    private Vector3f where;
    private TudeySceneModel.Entry[] before = new TudeySceneModel.Entry[0];

    // the first point of the Shift + clicks that went on from it: the rectangle it was, and the selection the last of them made
    private Rect from;
    private Object[] result = new Object[0];

    RegionPicks(SceneEditor editor, Object region) {
        this.editor = editor;
        this.region = region;
    }

    /** The selection as it is before the tool acts on a press (the tool clears it, and then selects the square under the pointer). */
    void remember(MouseEvent e, TudeySceneModel.Entry[] selection) {
        if (press == e) return;
        press = e;
        before = selection.clone();
        at = e.getPoint();
        where = null;
    }

    /** A press of the left button with Shift or Ctrl held (seen by the editor itself; the order of the tool's and the editor's is not known). */
    void pressed(MouseEvent e, TudeySceneModel.Entry[] selection, boolean onRegion) {
        this.onRegion = onRegion;
        remember(e, selection);
        where = pointUnderMouse();
    }

    /** The button is let go: a click (the pointer has hardly moved) with Ctrl or Shift is worked out. */
    void released(MouseEvent e, TudeySceneModel scene) {
        MouseEvent p = press;
        press = null;
        if (p == null || e.getButton() != p.getButton() || at == null) return;
        if (at.distance(e.getPoint()) > CLICK) {
            if (keepSelected(p)) editor.setSelectionAsRecent(); // a rectangle dragged with Shift: what was selected stays
            return;
        }
        if ((p.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) toggleUnderPointer(scene);
        else if (onRegion && (p.getModifiersEx() & InputEvent.SHIFT_DOWN_MASK) != 0) selectBetween(scene);
    }

    /**
     * With Shift held, a rectangle dragged with the Region tool adds to what was selected instead of replacing it: what was selected before the press is put
     * back in the selection the tool makes (each frame of the drag, and on the release). Returns whether the selection was changed.
     */
    boolean keepSelected(MouseEvent p) {
        if (p == null || !onRegion || before.length == 0) return false;
        int m = p.getModifiersEx();
        if ((m & InputEvent.SHIFT_DOWN_MASK) == 0 || (m & InputEvent.CTRL_DOWN_MASK) != 0) return false;
        TudeySceneModel.Entry[] now = editor.getSelection();
        java.util.Set<Object> have = new java.util.HashSet<>();
        for (TudeySceneModel.Entry e : now) have.add(e.getKey());
        List<TudeySceneModel.Entry> all = new ArrayList<>(java.util.Arrays.asList(now));
        for (TudeySceneModel.Entry e : before) if (have.add(e.getKey())) all.add(e);
        if (all.size() == now.length) return false;
        editor.setSelection(all.toArray(new TudeySceneModel.Entry[0]));
        return true;
    }

    /** During the drag (a frame of the editor). */
    void dragging() {
        keepSelected(press);
    }

    /** The point of the grid under the pointer (what the tools use for their own rectangles), or null when the pointer is not over it. */
    private Vector3f pointUnderMouse() {
        Ray3D ray = new Ray3D();
        Vector3f p = new Vector3f();
        return editor.getMouseRay(ray) && editor.getGrid().getPlane().getIntersection(ray, p) ? p : null;
    }

    /** The tool's tick boxes (Tiles, Props, Paths, Areas): what it lets through. */
    @SuppressWarnings("unchecked")
    private Predicate<TudeySceneModel.Entry> toolFilter() {
        try {
            Field options = findField(region.getClass(), "_options");
            Object o = options.get(region);
            return (Predicate<TudeySceneModel.Entry>) o.getClass().getField("filter").get(o);
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("[editor] the Region tool's filter could not be read, everything is let through: " + e);
            return entry -> true;
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> k = type; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // the class above
            }
        }
        throw new NoSuchFieldException(name);
    }

    private Predicate<TudeySceneModel.Entry> filter() {
        Predicate<TudeySceneModel.Entry> tool = onRegion ? toolFilter() : entry -> true; // the Select tool has no tick boxes
        Predicate<TudeySceneModel.Entry> layers = editor.getLayerPredicate();
        return entry -> tool.apply(entry) && layers.apply(entry);
    }

    /** Everything between what was selected and the point that was clicked is selected (instead of what was). */
    private void selectBetween(TudeySceneModel scene) {
        if (where == null) return;
        // a second Shift + click in a row goes on from the first point, not from the rectangle the last one made
        boolean again = before.length == result.length && before.length > 0;
        for (int i = 0; again && i < before.length; i++) again = before[i].getKey().equals(result[i]);
        if (!again || from == null) {
            Rect all = new Rect(), one = new Rect();
            all.setToEmpty();
            for (TudeySceneModel.Entry e : before) {
                e.getBounds(editor.getConfigManager(), one);
                all.addLocal(one);
            }
            if (before.length == 0) all.addLocal(new Vector2f(where.x, where.y)); // nothing selected: the point clicked is the first point
            from = all;
        }
        Rect box = new Rect(from);
        box.addLocal(new Vector2f(where.x, where.y));
        // the same squares the rectangle of the tool's drag takes: every tile touched is inside
        float x0 = (float) Math.floor(box.getMinimumExtent().x) + 0.01f, y0 = (float) Math.floor(box.getMinimumExtent().y) + 0.01f;
        float x1 = (float) Math.ceil(box.getMaximumExtent().x) - 0.01f, y1 = (float) Math.ceil(box.getMaximumExtent().y) - 0.01f;
        Polygon shape = new Polygon(new Vector2f(x0, y0), new Vector2f(x1, y0), new Vector2f(x1, y1), new Vector2f(x0, y1));
        List<TudeySceneModel.Entry> found = new ArrayList<>();
        scene.getEntries(shape, filter(), found);
        TudeySceneModel.Entry[] now = found.toArray(new TudeySceneModel.Entry[0]);
        result = new Object[now.length];
        for (int i = 0; i < now.length; i++) result[i] = now[i].getKey();
        editor.setSelection(now);
        editor.setSelectionAsRecent();
    }

    /**
     * The thing under the pointer: what the Select tool would pick (the same call), and when that finds nothing the tile of the square of the grid under
     * the pointer (the one at the height of the grid, or the highest there is).
     */
    private TudeySceneModel.Entry thingUnderPointer(TudeySceneModel scene) {
        Predicate<TudeySceneModel.Entry> tool = onRegion ? toolFilter() : entry -> true;
        TudeySceneModel.Entry hit = editor.getMouseEntry();
        if (hit != null && tool.apply(hit)) return hit;
        Vector3f p = pointUnderMouse();
        if (p == null) return null;
        float x = (float) Math.floor(p.x) + 0.5f, y = (float) Math.floor(p.y) + 0.5f;
        Polygon square = new Polygon(new Vector2f(x - 0.2f, y - 0.2f), new Vector2f(x + 0.2f, y - 0.2f), new Vector2f(x + 0.2f, y + 0.2f), new Vector2f(x - 0.2f, y + 0.2f));
        List<TudeySceneModel.Entry> found = new ArrayList<>();
        scene.getEntries(square, filter(), found);
        TudeySceneModel.TileEntry best = null;
        int level = editor.getGrid().getElevation();
        for (TudeySceneModel.Entry e : found) {
            if (!(e instanceof TudeySceneModel.TileEntry)) continue;
            TudeySceneModel.TileEntry t = (TudeySceneModel.TileEntry) e;
            if (best == null || Math.abs(t.getElevation() - level) < Math.abs(best.getElevation() - level)
                || Math.abs(t.getElevation() - level) == Math.abs(best.getElevation() - level) && t.getElevation() > best.getElevation()) best = t;
        }
        return best;
    }

    /** The thing under the pointer is added to what was selected, or taken out of it when it was in it (on nothing, what was selected is put back). */
    private void toggleUnderPointer(TudeySceneModel scene) {
        TudeySceneModel.Entry hit = thingUnderPointer(scene);
        if (hit == null) System.err.println("[editor] Ctrl + click: nothing found under the pointer");
        List<TudeySceneModel.Entry> now = new ArrayList<>();
        boolean was = false;
        for (TudeySceneModel.Entry e : before) {
            if (hit != null && e.getKey().equals(hit.getKey())) was = true;
            else now.add(e);
        }
        if (hit != null && !was) now.add(hit);
        TudeySceneModel.Entry[] all = now.toArray(new TudeySceneModel.Entry[0]);
        if (onRegion) editor.setSelection(all);
        else editor.select(all); // as the editor does for what the Select tool selects: one thing shows its settings, several go to the Region tool
        editor.setSelectionAsRecent();
    }
}
