package dev.skmods.editor;

import com.threerings.tudey.data.TudeySceneModel;
import com.threerings.tudey.tools.Layers;
import java.util.ArrayList;
import java.util.List;
import javax.swing.undo.AbstractUndoableEdit;
import javax.swing.undo.CannotRedoException;
import javax.swing.undo.CannotUndoException;

/**
 * Moving a layer up or down the Layers list (never the base layer, which stays the first).
 *
 * <p>A move is the swap of two neighbouring layers: their names, what is on them and whether each is shown. Nothing is rewritten in the scene but
 * that: an entry belongs to a layer by the layer's number, so the entries of the two layers get each other's number. The game only uses the NAME of a
 * layer ("included..." and "excluded..." at the start) so a layer keeps what it means when it moves.
 *
 * <p>The move is one step of the editor's Undo list ({@link Edit}), so nothing in that list is lost or rewritten: edits made before the move were made
 * with the old numbers and are undone only after the move itself is (they are in the list before it), the ones after it use the new numbers.
 */
final class LayerMover {
    private LayerMover() {
    }

    /** What the editor gives to a step: swaps layers {@code a} and {@code b} of a scene, then selects the layer {@code select} (-1: leaves the selection). */
    interface Swapper {
        void swap(TudeySceneModel scene, int a, int b, int select);
    }

    /** Whether layers {@code a} and {@code b} can be swapped in this scene (a number of an existing layer, not the base layer, two different ones). */
    static boolean canSwap(TudeySceneModel scene, int a, int b) {
        if (scene == null || a == b) return false;
        int n = scene.getLayers().size(); // with the base layer
        return a >= 1 && b >= 1 && a < n && b < n;
    }

    /**
     * Swaps two layers of the scene. With the Layers panel ({@code layers}, null when the scene is not the one shown) its list of shown layers goes with them
     * and its table is refreshed.
     */
    static void swap(TudeySceneModel scene, Layers layers, int a, int b, int select) {
        if (!canSwap(scene, a, b)) return;
        List<String> names = scene.getLayers();
        String nameA = names.get(a);
        String nameB = names.get(b);
        List<Object> inA = new ArrayList<>();
        List<Object> inB = new ArrayList<>();
        for (Object o : scene.getEntries()) {
            Object key = ((TudeySceneModel.Entry) o).getKey();
            int layer = scene.getLayer(key);
            if (layer == a) inA.add(key);
            else if (layer == b) inB.add(key);
        }
        List<Integer> shown = null;
        if (layers != null) {
            shown = new ArrayList<>(layers.getVisibleLayers());
            boolean showA = shown.contains(a);
            boolean showB = shown.contains(b);
            shown.remove(Integer.valueOf(a));
            shown.remove(Integer.valueOf(b));
            if (showA) shown.add(b);
            if (showB) shown.add(a);
        }
        scene.renameLayer(a, nameB);
        scene.renameLayer(b, nameA);
        for (Object key : inA) scene.setLayer(key, b);
        for (Object key : inB) scene.setLayer(key, a);
        scene.setDirty(true);
        if (layers == null) return;
        layers.handleCollection(shown); // the table: names and the shown ones, and the entries are shown or hidden by their new layer
        if (select >= 0) {
            if (layers.getSelectedLayer() == select) layers.setSelectedLayer(0); // a change of the selected layer is what makes the other tools read the names again
            layers.setSelectedLayer(select);
        }
    }

    /**
     * Moves the layer {@code from} to the place {@code to} (the layers between shift by one): a row of swaps of neighbours, the layer selected at the
     * end. One place is one swap, as with the two buttons.
     */
    static void path(TudeySceneModel scene, Swapper swapper, int from, int to, int select) {
        int step = from < to ? 1 : -1;
        for (int k = from; k != to; k += step) swapper.swap(scene, k, k + step, k + step == to ? select : -1);
    }

    /** The move as one step of the Undo list: Undo moves the layer back, Redo moves it again (one place or several). */
    static final class Edit extends AbstractUndoableEdit {
        private final TudeySceneModel scene;
        private final int from;
        private final int to;
        private final Swapper swapper;

        /** {@code from} is the number the moved layer had, {@code to} the one it has now. */
        Edit(TudeySceneModel scene, int from, int to, Swapper swapper) {
            this.scene = scene;
            this.from = from;
            this.to = to;
            this.swapper = swapper;
        }

        @Override
        public void undo() throws CannotUndoException {
            super.undo();
            path(scene, swapper, to, from, from);
        }

        @Override
        public void redo() throws CannotRedoException {
            super.redo();
            path(scene, swapper, from, to, to);
        }

        @Override
        public String getPresentationName() {
            return "Move Layer";
        }
    }
}
