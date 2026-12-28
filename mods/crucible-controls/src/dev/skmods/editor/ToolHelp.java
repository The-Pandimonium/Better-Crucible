package dev.skmods.editor;

import java.util.HashMap;
import java.util.Map;

/** The explanation shown at the top of the editor's own tools and of Wire and Errors (the other tools carry theirs). */
final class ToolHelp {
    private ToolHelp() {
    }

    private static final Map<String, String> TEXTS = new HashMap<>();

    static {
        String sel = "The menu bar shows how many things are selected.";
        String gizmo = "Tick <b>Gizmo</b> (key G) to get handles on the selection, and choose Move, Rotate or Scale (keys 1, 2, 3; change them in the controls): arrows and squares to move it, rings to turn it, cubes to resize it. <b>Snap</b> sets the step of each (hold Shift to drag the other way); with tiles selected everything moves by whole tiles and turns by 90°, and Scale is off. While dragging, the amount shows by the gizmo. One drag is one undo step.";
        TEXTS.put("arrow", "Click a thing to select it and edit its settings. Drag a selected thing to move it. " + sel + " " + gizmo);
        TEXTS.put("selector", "Drag a rectangle to select everything inside it. " + sel + " " + gizmo);
        TEXTS.put("mover", "Click a thing, or the selection, to pick it up. Move the mouse and click to put it down. The mouse wheel rotates what you carry (hold Shift for small steps).");
        TEXTS.put("eyedropper", "Click a thing to carry a copy of it, then click to put copies down. The mouse wheel rotates what you carry (hold Shift for small steps).");
        TEXTS.put("layer_changer", "Choose the target layer, then use <b>Move</b> or <b>Copy</b> to send the selected things to it. You can also click a single thing to send it.");
        TEXTS.put("palette", "Keeps the configurations you have picked so the other tools can reuse them quickly.");
        TEXTS.put("notepad", "Free text saved with the scene. The camera marks from the Marks tool are stored here too, but they are hidden so they cannot be edited by accident.");
        TEXTS.put("tile_brush", "Pick a tile from the list, then click or drag in the scene to paint it. The mouse wheel rotates the tile.");
        TEXTS.put("ground_brush", "Pick a ground from the list, then click or drag in the scene to paint it.");
        TEXTS.put("wall_brush", "Pick a wall from the list, then click or drag in the scene to build it.");
        TEXTS.put("placer", "Pick a prop or other object from the list, then click in the scene to place it. The mouse wheel rotates it (hold Shift for small steps).");
        TEXTS.put("area_definer", "Click points in the scene to outline an area, then finish it. Spawners, triggers and cameras use areas.");
        TEXTS.put("path_definer", "Click points in the scene to lay out a path for things to follow.");
        TEXTS.put("global_editor", "Lists the scene's global settings, which are not placed anywhere in the scene. You can add, edit or remove them. <b>Template</b> puts a whole set of them in at once, to make the scene look like one of the game's: <b>Apply</b> clears the scene's globals and puts the template's in their place (it asks first; Undo takes it back). <b>Save as Template</b> keeps the scene's globals as a template of your own, and the bin deletes one of yours; the built-in ones stay.");
        TEXTS.put("eraser", "Click a thing to erase it, or drag to erase everything the pointer passes over. Ctrl+Z undoes it.");
        TEXTS.put("wire", "Shows how signals travel. Click a prop to see lines in <b>orange</b> to everything it sends to and everything that sends to it. Choose two things to connect or disconnect them; each change is one undo step. In a rule, a step that sends a signal shows what it reaches on its own line; when nothing has the tag, click it to choose or pick a thing for it. The dice button (or Add Rule, Send at Random) sends to one of several things picked by chance, each with a weight.");
        TEXTS.put("errors", "Checks the scene the same way saving does and lists the problems. Click a line to move the camera to the problem, which is marked in <b>red</b>.");
        // selecting several things (see RegionPicks)
        TEXTS.put("arrow", TEXTS.get("arrow") + " <b>Ctrl</b> + click adds a thing to the selection, or takes it out.");
        TEXTS.put("selector", TEXTS.get("selector") + " With something selected, hold <b>Shift</b> and drag to add a rectangle to the selection, or hold <b>Shift</b> and click (without dragging) a second point to select everything between the selection and that point; the camera can be moved in between. <b>Ctrl</b> + click adds a thing to the selection, or takes it out.");
    }

    /** The explanation for the tool of this name, or null for a tool that has none (or carries its own). */
    static String of(String name) {
        return TEXTS.get(name);
    }
}
