import dev.skmods.modapi.*;

/**
 * The Crucible editor keeps being the game's own, with one change: it extends the mod's editor (the editor with assignable controls), and its
 * preferences extend the mod's, which leave out the checkbox for the editor's own "modern controls" (the Controls menu chooses now).
 */
public final class Patches implements ModPatches {
    @Override
    public void apply(Patcher p) throws Exception {
        p.retargetSuper("com.threerings.projectx.tools.CrucibleSceneEditor", "dev.skmods.editor.ControlledEditor");
        p.retargetSuper("com.threerings.projectx.tools.CrucibleSceneEditor$SceneEditorPrefsImpl", "com.threerings.tudey.tools.ControlledPrefs");
        // the Ground and Wall brushes fill an area a tile at a time, searching all that is left for each: quick searches in place of the game's (see FastPaint)
        String painter = "com.threerings.tudey.util.TilePainter", set = "com.threerings.tudey.util.CoordSet", rect = "Lcom/threerings/opengl/gui/e/Rectangle;", coord = "Lcom/threerings/tudey/util/Coord;";
        p.redirectCalls(painter, null, set, "getLargestRegion", "(" + rect + ")" + rect,
            Hook.of("dev.skmods.editor.FastPaint", "largestRegion", "(Lcom/threerings/tudey/util/CoordSet;" + rect + ")" + rect));
        p.redirectCalls(painter, null, set, "pickRandom", "(II" + coord + ")" + coord,
            Hook.of("dev.skmods.editor.FastPaint", "pickRandom", "(Lcom/threerings/tudey/util/CoordSet;II" + coord + ")" + coord));
        // the cells of each tile laid are taken out of the set: the searches' grid is kept up to date instead of being made again for the next tile
        p.redirectCalls(painter, null, set, "removeAll", "(" + rect + ")Z",
            Hook.of("dev.skmods.editor.FastPaint", "removeAll", "(Lcom/threerings/tudey/util/CoordSet;" + rect + ")Z"));
        // the settings panel of the Select tool is filled with each thing selected: hidden while it is emptied and filled (see QuickPanel)
        p.redirectCalls("com.threerings.tudey.tools.Arrow", null, "com.threerings.editor.swing.EditorPanel", "setObject", "(Ljava/lang/Object;)V",
            Hook.of("dev.skmods.editor.QuickPanel", "setObject", "(Lcom/threerings/editor/swing/EditorPanel;Ljava/lang/Object;)V"));
        // the label of a type, "ActionConfig / Compound": the mod can leave the first part out (View > Hide Config Words)
        p.wrapReturn("com.threerings.editor.swing.BasePropertyEditor", "getLabel", "(Ljava/lang/Class;)Ljava/lang/String;",
            Hook.of("dev.skmods.editor.ConfigWords", "label", "(Ljava/lang/String;)Ljava/lang/String;"));
    }
}
