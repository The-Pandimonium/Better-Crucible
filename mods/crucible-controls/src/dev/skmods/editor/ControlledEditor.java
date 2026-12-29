package dev.skmods.editor;

import com.threerings.opengl.GlCanvas;
import com.threerings.tudey.tools.EditorTool;
import java.awt.Component;
import java.awt.Frame;
import java.awt.KeyboardFocusManager;
import java.awt.Window;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import javax.swing.text.JTextComponent;

/**
 * The game's scene editor ({@code projectx.tools.h}) with controls you can assign. A <b>Controls</b> menu next to File, Edit and View opens the
 * preferences window ({@link ControlsDialog}); what each profile binds is in {@link Controls}. Under the built-in profiles <b>Legacy</b> and <b>Modern</b> (the editor's own controls, with its "modern controls" preference off or on) this class
 * changes nothing: the editor's own camera, mouse and shortcuts. Under <b>New</b> (the default):
 * <ul>
 * <li>Left click: use the tool. <b>Ctrl + right click</b> (hold to drag): erase / the secondary action. A plain right click does nothing.</li>
 * <li><b>Turn the camera</b> on the spot: <b>Ctrl + left drag</b>, <b>middle button drag</b> or the <b>arrow keys</b> (with Shift: swing around the point it looks at). <b>W A S D</b> move it
 * (hold Shift for fast).</li>
 * <li><b>Mouse wheel</b>: zoom in and out (no modifier).</li>
 * <li>Orbit: Shift + middle drag, or Z / C. Q / E, Alt + wheel and Shift + wheel rotate what you are placing (the stamp); with Shift (Shift + wheel, Shift + Q / E) by 5 degrees.</li>
 * <li>Page Up / Page Down raise and lower the whole grid (the arrow keys' old job); Ctrl + Up / Down raise and lower what is selected.</li>
 * </ul>
 * The names of the methods overridden here ({@code b, c, aeX, aeY, afb, afc} and the mouse fields) are the game's obfuscated ones and change
 * with an update. Only the Knight Launcher mod for the Crucible editor uses this class; the full editor of launch-editor.bat has its own.
 */
public abstract class ControlledEditor extends com.threerings.projectx.tools.SceneEditorImpl {
    /** The keys held that mean something to the camera or the stamp, with what they mean. */
    final Map<Integer, Controls.Act> down = new HashMap<>(); // the keys held (package-private for the checks)
    private boolean announced;
    private final Mouse mouse = new Mouse();
    private final Cam cam = new Cam();
    /** What the mouse button now held does (a camera drag, a stroke of the tool), and which button it is. */
    private Controls.Act held;
    private int heldButton;
    /** The game's own camera listeners, taken off the canvas under New and put back under Legacy and Modern. */
    private final List<MouseMotionListener> removedMotion = new ArrayList<>();
    private final List<MouseWheelListener> removedWheel = new ArrayList<>();
    private boolean restored = true;

    protected ControlledEditor(String scene) {
        super(DarkMode.early(scene)); // the dark look before the window is made
        Controls.onChange(() -> SwingUtilities.invokeLater(this::syncMenus));
    }

    private static boolean on() {
        return Controls.current().active;
    }

    /** The primary action: the tool. */
    @Override
    public boolean isMainAction(MouseEvent e) {
        // a press on a handle of the gizmo is the gizmo's, not the tool's
        return mainActionRaw(e) && !(gizmo != null && gizmo.claims(e));
    }

    private boolean mainActionRaw(MouseEvent e) {
        if (!on()) return super.isMainAction(e);
        return !isAdjustingView() && Controls.mouseAct(e) == Controls.Act.USE_TOOL;
    }

    /** A click that ends a drag of the gizmo is not a click on what is under it (a double click opens it). */
    @Override
    public void mouseClicked(MouseEvent e) {
        if (gizmo != null && gizmo.justDragged()) return;
        super.mouseClicked(e);
    }

    /** The secondary action (erase, in the brushes and definers). */
    @Override
    public boolean isDeleteAction(MouseEvent e) {
        if (!on()) return super.isDeleteAction(e);
        return !isAdjustingView() && Controls.mouseAct(e) == Controls.Act.ERASE;
    }

    /** Primary button held (dragging a stroke). */
    @Override
    public boolean isMainButtonDown() {
        return on() ? held == Controls.Act.USE_TOOL : super.isMainButtonDown();
    }

    /** Secondary stroke held. */
    @Override
    public boolean isDeleteButtonDown() {
        return on() ? held == Controls.Act.ERASE : super.isDeleteButtonDown();
    }

    /** The undo steps are joined while they share an id: during a drag on the arrows of a number the id is kept (see {@link SpinnerDrag}). */
    @Override
    public void incrementEditId() {
        if (!SpinnerDrag.held()) super.incrementEditId();
    }

    /** "The camera has the mouse": only while turning it, so the tools hide their cursor and do nothing. */
    @Override
    public boolean isCameraDown() {
        return on() ? cameraDrag(held) : super.isCameraDown();
    }

    private static boolean cameraDrag(Controls.Act a) {
        return a == Controls.Act.TURN_CAMERA || a == Controls.Act.ORBIT_CAMERA || a == Controls.Act.PAN_CAMERA || a == Controls.Act.ZOOM_DRAG;
    }

    /** The tools are switched off (and what is held hides) while the profile's suspend control is held: the right button in New, Alt in Legacy, Meta in Modern. */
    @Override
    public boolean isGridAdjustDown() {
        return on() ? held == Controls.Act.SUSPEND_MOUSE || down.containsValue(Controls.Act.SUSPEND_KEY) : super.isGridAdjustDown();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (!on() || typing()) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            Controls.Act act = Controls.keyAct(e);
            if (act != null) {
                boolean first = !down.containsKey(code);
                down.put(code, act);
                switch (act) {
                    case STAMP_LEFT: if (first) rotateStamp(-1, false); break;
                    case STAMP_RIGHT: if (first) rotateStamp(1, false); break;
                    case STAMP_LEFT_FINE: if (first) rotateStamp(-1, true); break;
                    case STAMP_RIGHT_FINE: if (first) rotateStamp(1, true); break;
                    case GIZMO_TOGGLE: case GIZMO_MOVE: case GIZMO_ROTATE: case GIZMO_SCALE: if (first) gizmoAct(act); break;
                    default: break;
                }
                // a modifier key still goes on to the editor, which keeps its own count of them
                if (!isModifier(code)) {
                    e.consume();
                    return true;
                }
            } else if (menuShortcut(e)) {
                e.consume();
                return true;
            }
        } else if (e.getID() == KeyEvent.KEY_RELEASED) {
            if (down.remove(code) != null && !isModifier(code)) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    // ---- the Region tool: Shift + click for the things between what is selected and the point, Ctrl + click for one thing (also in the Select tool) ----

    private RegionPicks picks;

    private RegionPicks picks() {
        if (picks == null && _selector != null) picks = new RegionPicks(this, _selector);
        return picks;
    }

    private boolean regionKeys(MouseEvent e) {
        if (_activeTool == null || _scene == null || e.getButton() != MouseEvent.BUTTON1) return false;
        return _activeTool == _selector && (e.isShiftDown() || e.isControlDown()) || _activeTool == _arrow && e.isControlDown();
    }

    /** The selection as it was the last time no button was down: the tool clears it when the press comes, and the click needs what it was. */
    private com.threerings.tudey.data.TudeySceneModel.Entry[] selectionBeforePress = new com.threerings.tudey.data.TudeySceneModel.Entry[0];
    private boolean buttonsDown;

    @Override
    public void mousePressed(MouseEvent e) {
        boolean first = !buttonsDown;
        buttonsDown = true;
        super.mousePressed(e);
        // nothing here may stop the press from reaching the listeners after this one: whatever goes wrong is told and left
        try {
            if (first && regionKeys(e) && picks() != null) picks().pressed(e, selectionBeforePress, _activeTool == _selector);
        } catch (RuntimeException | LinkageError x) {
            regionFailed(x);
        }
    }

    private boolean regionFailedTold;

    private void regionFailed(Throwable x) {
        if (regionFailedTold) return;
        regionFailedTold = true;
        System.err.println("[editor] the Region tool's Shift and Ctrl clicks failed: " + x);
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        super.mouseReleased(e);
        try {
            if (picks != null && (_activeTool == _selector || _activeTool == _arrow) && _scene != null) picks.released(e, _scene);
        } catch (RuntimeException | LinkageError x) {
            regionFailed(x);
        }
        buttonsDown = (e.getModifiersEx() & (MouseEvent.BUTTON1_DOWN_MASK | MouseEvent.BUTTON2_DOWN_MASK | MouseEvent.BUTTON3_DOWN_MASK)) != 0;
    }

    private static boolean isModifier(int c) {
        return c == KeyEvent.VK_SHIFT || c == KeyEvent.VK_CONTROL || c == KeyEvent.VK_ALT || c == KeyEvent.VK_META;
    }

    /** True when a key belongs to a text box or the editor is not the active window. */
    private boolean typing() {
        Component f = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        if (f == null) return true;
        if (f instanceof JTextComponent) return true;
        Window w = SwingUtilities.getWindowAncestor(f);
        return w != _frame;
    }

    @Override
    protected void didInit() {
        super.didInit();
        SpinnerDrag.install(super::incrementEditId); // a drag on the arrows of a number is one undo step
        _newKeys = Controls.isModern();
        com.threerings.util.EditorMessages.install(_msgmgr); // the names of the mod's preferences (Theme)
        PathCopier.install(); // the "Path" buttons of the config editors
        ColorCodes.install(); // the Color Code box in every tab of the colour windows
        syncCamera();
        SwingUtilities.invokeLater(this::syncMenus);
        SwingUtilities.invokeLater(this::addLayerControls);
        final Theme theme = DarkMode.wantedTheme();
        if (theme != Theme.LIGHT_LEGACY) SwingUtilities.invokeLater(() -> DarkMode.apply(this, theme));
    }

    /** A tool's button in the tool bar (with its name under the icon): the name is made to fit the button's width in the look in use (the Measure tool's was cut). */
    @Override
    protected javax.swing.JToggleButton createToggleButton(String name, boolean selectable) {
        javax.swing.JToggleButton b = super.createToggleButton(name, selectable);
        DarkMode.fitToolButton(b);
        return b;
    }

    // ---- layers: Ignore layers, the layer the brushes leave alone, the layer shown above the view ----

    private javax.swing.JCheckBox ignoreBox;
    private javax.swing.JLabel layerLabel;
    private static Boolean ignoreLayers;

    /** Ignore layers (in the Layers section): clicks and region selections take things in any visible layer, not only the selected one; remembered. */
    static boolean ignoreLayers() {
        if (ignoreLayers == null) {
            try {
                ignoreLayers = ModConfig.settings().getBoolean("ignoreLayers", false);
            } catch (RuntimeException e) {
                ignoreLayers = false;
            }
        }
        return ignoreLayers;
    }

    void setIgnoreLayers(boolean on) { // package-private for the checks
        ignoreLayers = on;
        if (ignoreBox != null && ignoreBox.isSelected() != on) ignoreBox.setSelected(on);
        try {
            ModConfig.settings().putBoolean("ignoreLayers", on);
        } catch (RuntimeException e) {
            System.err.println("[editor] could not save the Ignore layers setting: " + e);
        }
    }

    @Override
    public com.google.common.base.Predicate<com.threerings.tudey.data.TudeySceneModel.Entry> getLayerPredicate() {
        // what a click, a region, the Eraser and the definers may take: the selected layer, or with Ignore layers any layer that is shown
        if (ignoreLayers()) {
            try {
                return getVisiblePredicate();
            } catch (RuntimeException e) {
                // a scene being set: the Layers section does not have its layers yet (asked by the other tools as they are given the scene); with
                // Ignore layers on, that was an error on every frame, and a file could not be opened
            }
        }
        try {
            return super.getLayerPredicate();
        } catch (RuntimeException e) {
            return com.google.common.base.Predicates.alwaysTrue();
        }
    }

    // ---- layers: Move up / Move down ----

    private javax.swing.JButton moveUp;
    private javax.swing.JButton moveDown;

    /**
     * Two buttons (an arrow up and an arrow down) in the row above the list, after the "-": they move the selected layer up or down the list (the base
     * layer stays the first). When the row is not what is expected they go under Ignore layers instead.
     */
    private void addMoveButtons() {
        moveUp = LayerRow.arrow(true, "Move the selected layer up the list (what is on it goes with it; Undo takes it back)");
        moveUp.addActionListener(ev -> moveSelectedLayer(-1));
        moveDown = LayerRow.arrow(false, "Move the selected layer down the list (what is on it goes with it; Undo takes it back)");
        moveDown.addActionListener(ev -> moveSelectedLayer(1));
        if (!LayerRow.install(_layers, moveUp, moveDown)) {
            javax.swing.JPanel row = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
            row.setOpaque(false);
            row.add(moveUp);
            row.add(moveDown);
            _layers.add(row, com.samskivert.swing.GroupLayout.FIXED, 2);
        }
        _layers.revalidate();
        javax.swing.JTable table = LayerTable.find(_layers);
        if (table != null) {
            table.getSelectionModel().addListSelectionListener(ev -> updateMoveButtons());
            table.getModel().addTableModelListener(ev -> updateMoveButtons());
        }
        updateMoveButtons();
    }

    /** The buttons work for a layer that is not the base one and has room to go that way. */
    private void updateMoveButtons() {
        if (moveUp == null || _layers == null) return;
        int sel = _layers.getSelectedLayer();
        int n = _scene == null ? 0 : _scene.getLayers().size();
        boolean up = sel >= 2 && sel < n;
        boolean down = sel >= 1 && sel < n - 1;
        if (moveUp.isEnabled() != up) moveUp.setEnabled(up);
        if (moveDown.isEnabled() != down) moveDown.setEnabled(down);
    }

    /** The selected layer one place up (-1) or down (+1): one step of Undo, which nothing before it in the list is lost for. */
    private void moveSelectedLayer(int delta) {
        if (_layers == null || _scene == null) return;
        int from = _layers.getSelectedLayer();
        moveLayer(from, from + delta);
    }

    /** A layer put in another place (one or more away): one step of Undo however far it goes. */
    private void moveLayer(int from, int to) {
        if (_layers == null || _scene == null) return;
        if (!LayerMover.canSwap(_scene, from, to)) return;
        pendingLayer = -1; // a layer chosen before a stroke (see keepLayer) is a number that is not the same layer any more
        if (layerBack != null) layerBack.stop();
        com.threerings.tudey.data.TudeySceneModel scene = _scene;
        LayerMover.path(scene, this::swapLayers, from, to, to);
        _undoSupport.postEdit(new LayerMover.Edit(scene, from, to, this::swapLayers));
        updateLayerLabel();
        updateMoveButtons();
    }

    private void swapLayers(com.threerings.tudey.data.TudeySceneModel scene, int a, int b, int select) {
        boolean shown = scene == _scene; // an Undo of a tab that is not the one shown changes the scene only
        LayerMover.swap(scene, shown ? _layers : null, a, b, shown ? select : -1);
        if (shown) {
            updateLayerLabel();
            updateMoveButtons();
        }
    }

    /** The Ignore layers box under the Layers title, and the selected layer beside the mouse position above the view. */
    private void addLayerControls() {
        { // the order of the layers' columns: kept
            javax.swing.JTable list = LayerTable.find(_layers);
            if (list != null) ColumnOrder.keep(list, "layerColumns");
        }
        if (_layers != null && ignoreBox == null) {
            ignoreBox = new javax.swing.JCheckBox("Ignore layers", ignoreLayers());
            ignoreBox.setToolTipText("Click and select things in any layer that is shown, not only the selected one (what is placed still goes into the selected layer)");
            ignoreBox.addActionListener(ev -> setIgnoreLayers(ignoreBox.isSelected()));
            _layers.add(ignoreBox, com.samskivert.swing.GroupLayout.FIXED, 1);
            _layers.revalidate();
        }
        if (_layers != null && moveUp == null) addMoveButtons();
        if (_mouseLoc != null && layerLabel == null && _mouseLoc.getParent() != null) {
            layerLabel = new javax.swing.JLabel();
            layerLabel.setToolTipText("The layer that is selected: what is placed goes into it (tiles, ground and walls are always on the base layer)");
            java.awt.Container bar = _mouseLoc.getParent();
            int at = 0;
            for (int i = 0; i < bar.getComponentCount(); i++) if (bar.getComponent(i) == _mouseLoc) at = i;
            bar.add(layerLabel, com.samskivert.swing.GroupLayout.FIXED, at);
            bar.revalidate();
        }
        { // a layer that is hidden shows dimmed in the list
            javax.swing.JTable list = LayerTable.find(_layers);
            if (list != null) HiddenDim.install(list);
        }
        updateLayerLabel();
        { // the sign over the column that shows or hides a layer; a click on it shows or hides them all
            javax.swing.JTable list = LayerTable.find(_layers);
            if (list != null) LayerEye.eye(list, () -> {
                if (_layers == null || _scene == null) return;
                _layers.handleCollection(LayerEye.toggleAll(_layers.getVisibleLayers(), _scene.getLayers().size()));
            });
        }
        showLayers(_activeTool); // with room: a place of the divider remembered from a hidden section would leave it with no height
        { // a layer dragged to its place
            javax.swing.JTable list = LayerTable.find(_layers);
            if (list != null) LayerDrag.install(list, new LayerDrag.Host() {
                @Override
                public int layerCount() {
                    return _scene == null ? 0 : _scene.getLayers().size();
                }

                @Override
                public void move(int from, int to) {
                    moveLayer(from, to);
                }
            });
        }
    }

    /** The name of the selected layer, as the Layers list shows it. */
    String selectedLayerName() {
        if (_layers == null) return null;
        int row = _layers.getSelectedLayer();
        javax.swing.JTable table = null;
        java.util.ArrayDeque<Component> q = new java.util.ArrayDeque<>(List.of(_layers.getComponents()));
        while (!q.isEmpty() && table == null) {
            Component c = q.poll();
            if (c instanceof javax.swing.JTable) table = (javax.swing.JTable) c;
            else if (c instanceof java.awt.Container) q.addAll(List.of(((java.awt.Container) c).getComponents()));
        }
        if (table == null || row < 0 || row >= table.getRowCount()) return null;
        for (int col = 0; col < table.getColumnCount(); col++) {
            Object v = table.getValueAt(row, col);
            if (v instanceof String) return (String) v;
        }
        return row == 0 ? "Base" : "Layer " + row;
    }

    private void updateLayerLabel() {
        if (layerLabel == null) return;
        String name = selectedLayerName();
        String text = name == null ? "" : "Layer: " + name + (ignoreLayers() ? " (ignoring layers)" : "") + "   ";
        if (!text.equals(layerLabel.getText())) layerLabel.setText(text);
    }

    /**
     * The editor puts the selected layer back to the base layer for a brush and for every tile edit (tiles can only be on it): the choice is kept.
     * Not after every edit: a change of the selected layer rebuilds the Globals tool's list (and the Re-Layer tool's), and a brush stroke makes
     * three edits a tile, so a stroke on another layer lagged. The layer stays the base one while a stroke goes on (as it does without the mod,
     * which also keeps its edits on one layer: one Undo) and the chosen one is put back once, when the edits have stopped for a moment.
     */
    private int keepLayer() {
        if (pendingLayer >= 0) return pendingLayer; // a stroke going on: the layer chosen before it
        return _layers == null ? -1 : _layers.getSelectedLayer();
    }

    private int pendingLayer = -1;
    private javax.swing.Timer layerBack;

    private void restoreLayer(int was) {
        if (was < 0 || _layers == null) return;
        if (_layers.getSelectedLayer() == was) {
            pendingLayer = -1;
            return;
        }
        pendingLayer = was;
        if (layerBack == null) {
            layerBack = new javax.swing.Timer(250, ev -> putLayerBack());
            layerBack.setRepeats(false);
        }
        layerBack.restart();
    }

    /** Not later: at once (a tool chosen). */
    private void restoreLayerNow(int was) {
        pendingLayer = -1;
        if (layerBack != null) layerBack.stop();
        if (was >= 0 && _layers != null && _scene != null && _layers.getSelectedLayer() != was && was < _scene.getLayers().size() + 1) _layers.setSelectedLayer(was);
    }

    /** Whether there is a tile among them (the editor puts the base layer for those). */
    private static boolean anyTile(Object[] things) {
        for (Object o : things) if (o instanceof com.threerings.tudey.data.TudeySceneModel.TileEntry || o instanceof com.threerings.tudey.util.Coord) return true;
        return false;
    }

    /** The layer chosen before a stroke, chosen again (unless another was chosen meanwhile: the editor had put the base one). */
    void putLayerBack() {
        int was = pendingLayer;
        pendingLayer = -1;
        if (layerBack != null) layerBack.stop();
        if (was > 0 && _layers != null && _scene != null && _layers.getSelectedLayer() == 0 && was < _scene.getLayers().size() + 1) _layers.setSelectedLayer(was);
    }

    @Override
    public void handleEntrys(com.threerings.tudey.data.TudeySceneModel.Entry... entries) {
        if (pendingLayer >= 0 && entries.length > 0 && !anyTile(entries)) putLayerBack(); // no tile: it goes on the layer chosen, also right after a stroke
        Map<Integer, List<Object>> own = onOtherLayers(entries, true);
        if (!own.isEmpty()) { // things a move took from another layer (Ignore layers): put back on their own
            List<com.threerings.tudey.data.TudeySceneModel.Entry> rest = new ArrayList<>();
            for (com.threerings.tudey.data.TudeySceneModel.Entry e : entries) if (!inAny(own, e)) rest.add(e);
            boolean group = own.size() + (rest.isEmpty() ? 0 : 1) > 1;
            if (group) _undoSupport.beginUpdate();
            try {
                for (Map.Entry<Integer, List<Object>> en : own.entrySet()) {
                    com.threerings.tudey.data.TudeySceneModel.Entry[] add = en.getValue().toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]);
                    _undoSupport.postEdit(new com.threerings.tudey.tools.EntryEdit(_scene, _editId, en.getKey(), add, NO_ENTRIES, NO_KEYS));
                }
                if (!rest.isEmpty()) handleEntrys(rest.toArray(NO_ENTRIES));
            } finally {
                if (group) _undoSupport.endUpdate();
            }
            return;
        }
        int was = keepLayer();
        super.handleEntrys(entries);
        restoreLayer(was);
    }

    // ---- Ignore layers: a thing taken from another layer stays on its own layer ----
    //
    // The editor gives each edit the selected layer: what a move takes away is put down on it, and what a removal took comes back on it with Undo.
    // Without Ignore layers only the selected layer's things can be taken, so that is their own; with it, a thing of another layer that was moved, or
    // deleted and brought back with Undo, was left on the selected layer for good. Those things get edits of their own layer instead.

    private static final com.threerings.tudey.data.TudeySceneModel.Entry[] NO_ENTRIES = {};
    private static final Object[] NO_KEYS = {};

    /** The layers of the things a move took away (by key), until they are put down. */
    private final Map<Object, Integer> takenLayers = new HashMap<>();

    @Override
    public void removeAndMove(com.threerings.tudey.data.TudeySceneModel.Entry... entries) {
        takenLayers.clear();
        if (_scene != null) for (com.threerings.tudey.data.TudeySceneModel.Entry e : entries) {
            if (e != null && !(e instanceof com.threerings.tudey.data.TudeySceneModel.TileEntry)) takenLayers.put(e.getKey(), _scene.getLayer(e.getKey()));
        }
        super.removeAndMove(entries);
    }

    /**
     * The things (entries, or keys) that belong on a layer other than the selected one, by layer: for a removal the layer they are on, for things put
     * down ({@code taken}) the layer a move took them from. Tiles are always on the base layer, as the editor has them.
     */
    private Map<Integer, List<Object>> onOtherLayers(Object[] things, boolean taken) {
        Map<Integer, List<Object>> out = new java.util.TreeMap<>();
        if (_scene == null || _layers == null || things.length == 0 || taken && takenLayers.isEmpty()) return out;
        int selected = _layers.getSelectedLayer(), count = _scene.getLayers().size();
        for (Object o : things) {
            if (o == null || o instanceof com.threerings.tudey.data.TudeySceneModel.TileEntry || o instanceof com.threerings.tudey.util.Coord) continue;
            Object key = o instanceof com.threerings.tudey.data.TudeySceneModel.Entry ? ((com.threerings.tudey.data.TudeySceneModel.Entry) o).getKey() : o;
            if (!(key instanceof Integer)) continue; // only these have a layer (the scene puts the others on the base layer)
            Integer layer = taken ? takenLayers.remove(key) : (_scene.getEntry(key) == null ? null : Integer.valueOf(_scene.getLayer(key)));
            if (layer == null || layer == selected || layer < 0 || layer >= count) continue;
            out.computeIfAbsent(layer, l -> new ArrayList<>()).add(o);
        }
        return out;
    }

    private static boolean inAny(Map<Integer, List<Object>> groups, Object o) {
        for (List<Object> l : groups.values()) for (Object x : l) if (x == o) return true;
        return false;
    }

    @Override
    public void updateEntries(com.threerings.tudey.data.TudeySceneModel.Entry... entries) {
        if (pendingLayer >= 0 && entries.length > 0 && !anyTile(entries)) putLayerBack();
        int was = keepLayer();
        super.updateEntries(entries);
        restoreLayer(was);
    }

    @Override
    public void removeEntries(Object... keys) {
        if (pendingLayer >= 0 && keys.length > 0 && !anyTile(keys)) putLayerBack();
        Map<Integer, List<Object>> own = onOtherLayers(keys, false);
        if (!own.isEmpty()) { // things of another layer (Ignore layers): an Undo brings them back on it
            List<Object> rest = new ArrayList<>();
            for (Object k : keys) if (!inAny(own, k)) rest.add(k);
            boolean group = own.size() + (rest.isEmpty() ? 0 : 1) > 1;
            if (group) _undoSupport.beginUpdate();
            try {
                for (Map.Entry<Integer, List<Object>> en : own.entrySet()) {
                    _undoSupport.postEdit(new com.threerings.tudey.tools.EntryEdit(_scene, _editId, en.getKey(), NO_ENTRIES, NO_ENTRIES, en.getValue().toArray()));
                }
                if (!rest.isEmpty()) removeEntries(rest.toArray());
            } finally {
                if (group) _undoSupport.endUpdate();
            }
            return;
        }
        int was = keepLayer();
        super.removeEntries(keys);
        restoreLayer(was);
    }

    /**
     * A tile's paint (the Ground and Wall brushes set it after each tile they lay) is recorded on the base layer, as the tile is: the steps of one
     * stroke are one Undo only while they are all on the same layer. With the chosen layer kept (above), the paint went on it, between tiles on the
     * base layer, and every tile of a stroke took an Undo of its own.
     */
    @Override
    public void setPaint(com.threerings.opengl.gui.e.Rectangle area, com.threerings.tudey.data.TudeySceneModel.Paint paint) {
        int was = keepLayer();
        if (_layers != null && _layers.getSelectedLayer() != 0) _layers.setSelectedLayer(0);
        super.setPaint(area, paint);
        restoreLayer(was);
    }

    /** Dark mode's colours of the view (the grid and the background), as Knight Launcher's editors have them; null: the editor's own. */
    private float[] lightGrid, lightBack;

    void darkView(boolean on) {
        try {
            com.threerings.opengl.renderer.Color4f grid = _grid.getColor(), back = _compositor.getDefaultBackgroundColor();
            if (on) {
                if (lightGrid == null) {
                    lightGrid = new float[] {grid.r, grid.g, grid.b, grid.floatValue};
                    lightBack = new float[] {back.r, back.g, back.b, back.floatValue};
                }
                grid.set(0.21f, 0.21f, 0.21f, 0f);
                back.set(0.41f, 0.41f, 0.41f, 0f);
            } else if (lightGrid != null) {
                grid.set(lightGrid[0], lightGrid[1], lightGrid[2], lightGrid[3]);
                back.set(lightBack[0], lightBack[1], lightBack[2], lightBack[3]);
            }
        } catch (RuntimeException e) {
            System.err.println("[editor] could not change the view's colours: " + e);
        }
    }

    private int frames;

    @Override
    protected void updateView(float dt) {
        if (!buttonsDown && _scene != null) selectionBeforePress = getSelection();
        // the editor's "modern controls" preference is the profile's business now: Modern turns it on, everything else off
        _newKeys = Controls.isModern();
        syncCamera();
        if (++frames % 60 == 0) SwingUtilities.invokeLater(this::syncMenus);
        if (frames % 30 == 1) hookGizmo();
        if (frames % 10 == 0) SwingUtilities.invokeLater(this::updateLayerLabel);
        if (on() && !down.isEmpty() && !typing() && cam.ok()) {
            boolean fast = down.containsValue(Controls.Act.MOVE_FAST);
            float speed = Math.max(3f, cam.distance() * 0.9f) * (fast ? 3f : 1f) * dt;
            float x = count(Controls.Act.MOVE_RIGHT) - count(Controls.Act.MOVE_LEFT);
            float y = count(Controls.Act.MOVE_FORWARD) - count(Controls.Act.MOVE_BACK);
            float yaw = count(Controls.Act.TURN_LEFT) - count(Controls.Act.TURN_RIGHT);
            float pitch = count(Controls.Act.TURN_DOWN) - count(Controls.Act.TURN_UP);
            if (yaw != 0f || pitch != 0f) cam.look(yaw * 1.6f * dt, pitch * 1.6f * dt);
            float oyaw = count(Controls.Act.ORBIT_LEFT) - count(Controls.Act.ORBIT_RIGHT);
            float opitch = count(Controls.Act.ORBIT_DOWN) - count(Controls.Act.ORBIT_UP);
            if (oyaw != 0f || opitch != 0f) cam.orbit(oyaw * 1.6f * dt, opitch * 1.6f * dt);
            if (x != 0f || y != 0f) cam.pan(x * speed, y * speed);
            // where the camera is, at once: the scene (and its sky, which follows the camera) is ticked before the editor puts the camera where it now is,
            // so a camera moved here and placed only later would leave the sky a frame behind, shifted the way the camera moves (the mouse does this too)
            if (x != 0f || y != 0f || yaw != 0f || pitch != 0f || oyaw != 0f || opitch != 0f) cam.refresh();
        } else if (!down.isEmpty() && typing()) {
            down.clear();
        }
        super.updateView(dt);
        try {
            if (buttonsDown && picks != null && _activeTool == _selector && _scene != null) picks.dragging(); // Shift + drag adds to the selection
        } catch (RuntimeException | LinkageError x) {
            regionFailed(x);
        }
    }

    /**
     * The tools the Layers section does nothing for: they neither pick things nor put them in a layer (the panels read the whole scene, the Prefab tool
     * has layers of its own). The section is hidden for them, as the editor already hides it for the Notes, unless View > Always Show Layers is on.
     */
    private static final java.util.Set<String> NO_LAYERS = java.util.Set.of(
        "palette", "notepad", "errors", "find", "tags", "lint", "stats", "marks", "measure", "walkable", "prefab");
    private static Boolean alwaysLayers;

    /** View > Always Show Layers: the Layers section for every tool; off until switched on, and remembered. */
    static boolean alwaysLayers() {
        if (alwaysLayers == null) {
            try {
                alwaysLayers = ModConfig.settings().getBoolean("alwaysShowLayers", false);
            } catch (RuntimeException e) {
                alwaysLayers = false;
            }
        }
        return alwaysLayers;
    }

    void setAlwaysLayers(boolean on) { // package-private for the checks
        alwaysLayers = on;
        try {
            ModConfig.settings().putBoolean("alwaysShowLayers", on);
        } catch (RuntimeException e) {
            System.err.println("[editor] could not save the Always Show Layers setting: " + e);
        }
        showLayers(_activeTool);
    }

    /**
     * The tools told of a scene only when they are chosen. Every tool is told of the scene shown (a tab switched to, a level opened), and the
     * Globals tool rebuilds its panel and the Place, Tiles, Ground, Wall and Areas tools their configuration trees: most of the time a switch
     * took. The one chosen is told at once, the others when they are chosen (they are not shown before).
     */
    private final java.util.Set<EditorTool> behind = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private static boolean heavy(EditorTool t) {
        return t instanceof com.threerings.tudey.tools.ConfigTool || t instanceof com.threerings.tudey.tools.GlobalEditor;
    }

    @Override
    protected void setScene(com.threerings.tudey.data.TudeySceneModel scene) {
        // the Layer tool listens to the Layers panel, which the game may tell of the scene first (the tools are told in the order of a hash map):
        // it would then read a scene it has not been given, throw, and stop the editor starting. It is given the scene before the others.
        for (EditorTool t : _tools.values()) if (t instanceof com.threerings.tudey.tools.LayerChanger) t.sceneChanged(scene);
        java.util.Map<String, EditorTool> held = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, EditorTool> en : _tools.entrySet()) if (en.getValue() != _activeTool && heavy(en.getValue())) held.put(en.getKey(), en.getValue());
        for (String k : held.keySet()) _tools.remove(k);
        try {
            super.setScene(scene);
        } finally {
            _tools.putAll(held);
        }
        behind.addAll(held.values());
        behind.remove(_activeTool);
    }

    /** A tool that was not told of the scene shown is told now, before it is shown. */
    private void catchUp(EditorTool tool) {
        if (tool == null || _scene == null || !behind.remove(tool)) return;
        tool.sceneChanged(_scene);
        if (tool instanceof com.threerings.tudey.tools.ConfigTool) ((com.threerings.tudey.tools.ConfigTool<?>) tool).stateChanged(null); // its new tree shows what it has chosen
    }

    @Override
    protected void setActiveTool(EditorTool tool) {
        int was = keepLayer(); // a brush would put the selected layer back to the base layer
        catchUp(tool);
        if (_activeTool != null && _activeTool != tool) unmixed(_activeTool);
        super.setActiveTool(tool);
        restoreLayerNow(was);
        showLayers(tool);
    }

    /**
     * Makes a tool's panel quick to take away. The editor takes the old tool's panel out of the window when another tool is chosen, and AWT then
     * works out again, for each component in it, the shape of the 3D view (a native window) left uncovered: a third of a second for a tool with a
     * long list, on a big scene. AWT skips that for a component whose container is waiting to be laid out again, which the panel is anyway when it
     * is next shown: every container in it is marked so first.
     */
    private static void unmixed(java.awt.Component c) {
        if (!(c instanceof java.awt.Container k)) return;
        k.invalidate();
        for (java.awt.Component child : k.getComponents()) unmixed(child);
    }

    /** Shows the Layers section for the tool, or hides it (see {@link #NO_LAYERS}). */
    private void showLayers(EditorTool tool) {
        if (_layers == null || _layerSplit == null) return;
        String name = null;
        for (Object e : _tools.entrySet()) {
            Map.Entry<?, ?> en = (Map.Entry<?, ?>) e;
            if (en.getValue() == tool) name = String.valueOf(en.getKey());
        }
        boolean show = alwaysLayers() || name == null || !NO_LAYERS.contains(name);
        if (show != _layers.isVisible()) {
            if (show) {
                _layers.setVisible(true);
            } else {
                int at = _layerSplit.getDividerLocation();
                if (at >= MIN_LAYERS) _layerDividerPos = at;
                _layers.setVisible(false);
            }
        }
        if (show) roomForLayers();
        _layerSplit.revalidate();
    }

    /** The least height the Layers section is given when it is shown (its title, the Ignore layers box and a few layers). */
    private static final int MIN_LAYERS = 80;

    /**
     * The Layers section shown with room: while it is hidden the divider above the tool's panel goes to the top, and the editor remembers that place
     * (Edit > Preferences keeps it), so the section came back with no height, at once or at the next start.
     */
    private void roomForLayers() {
        if (_layers == null || _layerSplit == null || !_layers.isVisible() || _layerSplit.getDividerLocation() >= MIN_LAYERS) return;
        _layerSplit.setDividerLocation(_layerDividerPos >= MIN_LAYERS ? _layerDividerPos : 160);
    }

    private float count(Controls.Act a) {
        return down.containsValue(a) ? 1f : 0f;
    }

    // ---- the Errors tool ----

    /** The Errors tool; set while the editor builds its tool bar (before this class's own fields are set up, so it has no initializer). */
    private ErrorsTool errors;
    WireTool wire;
    /** The extra tools of the third row (set while the tool bar is built, so no initializer). */
    private java.util.List<PanelTool> panelTools;
    /** The tool bar, and its buttons by the name of the tool (set when the tool bar is complete). */
    private javax.swing.JComponent toolbarComponent;
    private java.util.List<String> toolNames;
    private java.util.Map<String, javax.swing.JToggleButton> toolButtons;
    private javax.swing.JLabel selectionLabel;
    private JMenu toolsMenu;
    /** The Measure tool: its two points are kept per scene tab. */
    private MeasureTool measure;
    private ToolsDialog toolsDialog;

    /** The tool bar: the editor's own tools, with the Wire tool after the notepad (the end of the first row) and the Errors tool after the last of them (the eraser). */
    @Override
    protected void addTool(javax.swing.JComponent toolbar, javax.swing.ButtonGroup group, String name, EditorTool tool) {
        record(name);
        // the Notes tool without the block of camera marks
        if ("notepad".equals(name) && tool.getClass() == com.threerings.tudey.tools.Notepad.class) tool = new HiddenMarksNotepad(this);
        explain(name, tool);
        if ("arrow".equals(name) || "selector".equals(name)) attachGizmo(tool);
        if ("global_editor".equals(name) && tool.getLayout() instanceof com.samskivert.swing.GroupLayout) { // the templates, under the explanation
            int at = Math.min(1, tool.getComponentCount());
            tool.add(GlobalTemplates.bar(() -> _scene, this::applyAsOneStep), com.samskivert.swing.GroupLayout.FIXED, at);
        }
        super.addTool(toolbar, group, name, tool);
        if ("notepad".equals(name) && wire == null) {
            wire = new WireTool(this, new WireTool.Host() {
                @Override
                public float[] lookAt() {
                    float[] s = cam.state();
                    return s == null ? null : new float[] {s[0], s[1], s[2]};
                }

                @Override
                public com.threerings.tudey.data.TudeySceneModel scene() {
                    return _scene;
                }

                @Override
                public void moveCameraTo(float x, float y, float z) {
                    cam.moveTo(x, y, z);
                }

                @Override
                public void apply(WireModel.Change change) {
                    // one undo step for the whole change: the prop that sends, the one that receives, the relay that goes
                    _undoSupport.beginUpdate();
                    try {
                        if (!change.added.isEmpty()) ControlledEditor.this.handleEntrys(change.added.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                        if (!change.updated.isEmpty()) ControlledEditor.this.updateEntries(change.updated.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                        if (!change.removed.isEmpty()) ControlledEditor.this.removeEntries(change.removed.toArray());
                    } finally {
                        _undoSupport.endUpdate();
                    }
                }
            });
            record("wire");
            explain("wire", wire);
            super.addTool(toolbar, group, "wire", wire);
        }
        if ("eraser".equals(name) && errors == null) {
            errors = new ErrorsTool(this, new ErrorsTool.Host() {
                @Override
                public java.util.List<String> validationErrors() {
                    com.samskivert.util.Tuple<Boolean, java.util.List<String>> r = handleActionEvent();
                    return r.right == null ? new ArrayList<String>() : new ArrayList<String>(r.right);
                }

                @Override
                public com.threerings.tudey.data.TudeySceneModel scene() {
                    return _scene;
                }

                @Override
                public void moveCameraTo(float x, float y, float z) {
                    cam.moveTo(x, y, z);
                }
            });
            record("errors");
            explain("errors", errors);
            super.addTool(toolbar, group, "errors", errors);
            // the tools of the third row: Find, Tags, Lint, Stats, Marks, Measure, Replace
            panelTools = new java.util.ArrayList<>();
            PanelTool.Host panel = panelHost();
            addPanel(toolbar, group, "find", new FindTool(this, panel));
            addPanel(toolbar, group, "tags", new TagsTool(this, panel));
            addPanel(toolbar, group, "lint", new LintTool(this, panel));
            addPanel(toolbar, group, "stats", new StatsTool(this, panel));
            addPanel(toolbar, group, "marks", new BookmarksTool(this, panel));
            addPanel(toolbar, group, "measure", measure = new MeasureTool(this, panel));
            addPanel(toolbar, group, "replace", new ReplaceTool(this, panel));
            WalkTool walk = new WalkTool(this, panel);
            addPanel(toolbar, group, "walkable", walk);
            errors.showWalkable = () -> setActiveTool(walk);
            captureToolbar(toolbar);
        }
    }

    /** Makes the change in the scene as one step of Undo. */
    void applyAsOneStep(WireModel.Change change) {
        _undoSupport.beginUpdate();
        try {
            if (!change.added.isEmpty()) handleEntrys(change.added.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
            if (!change.updated.isEmpty()) updateEntries(change.updated.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
            if (!change.removed.isEmpty()) removeEntries(change.removed.toArray());
        } finally {
            _undoSupport.endUpdate();
        }
    }

    /** The collapsible "How it works" at the top of a tool that has none of its own. */
    private static void explain(String name, EditorTool tool) {
        String text = ToolHelp.of(name);
        if (text == null || tool instanceof PanelTool) return;
        Explainer x = new Explainer(text);
        java.awt.LayoutManager layout = tool.getLayout();
        if (layout instanceof com.samskivert.swing.GroupLayout) {
            tool.add(x, com.samskivert.swing.GroupLayout.FIXED, 0); // fixed: the tool's layout would stretch it over the whole panel
        } else {
            // any other layout: what the tool has goes under the explanation, as it was
            javax.swing.JPanel inner = new javax.swing.JPanel(layout);
            for (Component c : tool.getComponents()) {
                Object constraint = layout instanceof java.awt.BorderLayout ? ((java.awt.BorderLayout) layout).getConstraints(c) : null;
                tool.remove(c);
                inner.add(c, constraint);
            }
            tool.setLayout(new java.awt.BorderLayout());
            tool.add(x, java.awt.BorderLayout.NORTH);
            tool.add(inner, java.awt.BorderLayout.CENTER);
        }
    }

    private void record(String name) {
        if (toolNames == null) toolNames = new ArrayList<>();
        toolNames.add(name);
    }

    /**
     * The editor's own layout puts the tools of the vertical tool bar (the one on the left) in a single column, so the tools that do not fit in the height of
     * the window cannot be reached. In that bar the tools wrap into more columns when, and only when, they do not fit; see {@link ToolGridLayout}.
     */
    @Override
    protected void configureToolGridLayout() {
        if (toolBarHider != null) toolBarHider.set(false); // the setting of the vertical tool bar was changed: the tools are shown again
        super.configureToolGridLayout();
        if (_toolgrid != null && _toolgrid.getOrientation() == javax.swing.SwingConstants.VERTICAL) ToolGridLayout.install(_toolgrid);
        if (_toolgrid != null && _toolbar != null && _toolbar.getParent() != null) {
            if (toolBarHider == null) toolBarHider = new ToolBarHider(_toolgrid, _toolbar.getParent());
            toolBarHider.update(); // the arrow that hides the vertical tool bar (not in the horizontal one)
        }
    }

    private ToolBarHider toolBarHider;

    /** The tool bar is complete: its buttons are kept by tool, and it is arranged as the Tools menu says. */
    private void captureToolbar(javax.swing.JComponent toolbar) {
        toolbarComponent = toolbar;
        toolButtons = new java.util.LinkedHashMap<>();
        int i = 0;
        for (Component c : toolbar.getComponents()) {
            if (c instanceof javax.swing.JToggleButton && i < toolNames.size()) toolButtons.put(toolNames.get(i++), (javax.swing.JToggleButton) c);
        }
        ToolLayout.onChange(() -> SwingUtilities.invokeLater(this::arrangeToolbar));
        arrangeToolbar();
    }

    /** Puts the buttons in the tool bar in the order of the Tools menu, the ones that are not shown left out (and the empty slot the editor leaves after Notes gone). */
    private void arrangeToolbar() {
        if (toolbarComponent == null || toolButtons == null) return;
        toolbarComponent.removeAll();
        for (String id : ToolLayout.order(new ArrayList<>(toolButtons.keySet()))) {
            if (ToolLayout.visible(id)) toolbarComponent.add(toolButtons.get(id));
        }
        if (toolBarHider != null && toolbarComponent == _toolgrid) toolBarHider.update(); // the buttons were taken out and put back: the arrow too
        toolbarComponent.revalidate();
        toolbarComponent.repaint();
        java.awt.Container up = toolbarComponent.getParent();
        if (up != null) {
            up.revalidate();
            up.repaint();
        }
    }

    private void addPanel(javax.swing.JComponent toolbar, javax.swing.ButtonGroup group, String name, PanelTool tool) {
        panelTools.add(tool);
        record(name);
        super.addTool(toolbar, group, name, tool);
    }

    /** The game's validation messages for the scene shown now; for the checks. */
    java.util.List<String> validationNow() {
        com.samskivert.util.Tuple<Boolean, java.util.List<String>> r = handleActionEvent();
        return r.right == null ? new ArrayList<String>() : new ArrayList<String>(r.right);
    }

    /** The kind of level shown now; for the checks. */
    Object loveTypeNow() {
        return loveType;
    }

    /** Where the camera is (see {@code Cam.state}); null when it cannot be told. */
    protected float[] cameraState() {
        return cam.state();
    }

    /** Puts the camera where {@link #cameraState} said. */
    protected void setCameraState(float[] state) {
        cam.restore(state);
    }

    // ---- scene tabs ----

    /**
     * One open scene. The tab shown lives in the editor's own state ({@code _scene}, {@code _file}, {@code _undomgr}, the camera, the scene type and what a subclass
     * keeps: {@link #tabState}); the others keep theirs here until they are shown again. A scene's changed flag is the scene model's own.
     */
    private static final class Tab {
        com.threerings.tudey.data.TudeySceneModel scene;
        java.io.File file;
        javax.swing.undo.UndoManager undo;
        float[] camera;
        com.threerings.projectx.love.data.LoveType type;
        Object extra;
        /** The tool chosen in the tab, what was selected in its scene, and the Measure tool's two points. */
        EditorTool tool;
        com.threerings.tudey.data.TudeySceneModel.Entry[] selection;
        float[][] measured;
        final javax.swing.JLabel label = new javax.swing.JLabel();
        javax.swing.JComponent component;
        String shown;
    }

    private final List<Tab> tabs = new ArrayList<>();
    private Tab active;
    private javax.swing.JTabbedPane strip;
    /** Set while the strip is changed here, so its own selection events do nothing. */
    private boolean switching;
    /** Set while a tab is put back: the scene type is set to the tab's, and the Crucible editor's "a new type, so a new scene" does not happen. */
    private boolean restoringTab;
    /** File, Revert: the scene shown is read again (any other open of a file already in a tab shows that tab). */
    private boolean reverting;
    /** The tab names again now and then: a scene marks itself changed without telling the editor. */
    private javax.swing.Timer labelTimer;

    /** What a subclass keeps for the tab shown besides the scene (the full editor: its Prefab panel); given back to {@link #restoreTabState} when the tab is shown again. */
    protected Object tabState() {
        return null;
    }

    /** Puts back what {@link #tabState} kept. */
    protected void restoreTabState(Object state) {
    }

    /** A scene was read (or made new: null) into the tab shown. */
    protected void tabOpened(java.io.File file) {
    }

    /** Each edit (and undo, redo): the tab names at once, with the star of a changed scene. */
    @Override
    protected void updateUndoActions() {
        super.updateUndoActions();
        if (tabs != null) updateLabels();
    }

    /** The tab strip goes between the editor's view tool bar and the scene view (the canvas itself is not moved: it holds the GL context). */
    @Override
    protected javax.swing.JComponent createCanvasContainer() {
        javax.swing.JComponent pane = super.createCanvasContainer();
        java.awt.Container left = _toolbar.getParent();
        if (left != null && left.getLayout() instanceof java.awt.BorderLayout) {
            strip = new javax.swing.JTabbedPane(javax.swing.JTabbedPane.TOP, javax.swing.JTabbedPane.SCROLL_TAB_LAYOUT);
            strip.setFocusable(false);
            strip.addChangeListener(e -> {
                if (switching) return;
                int i = strip.getSelectedIndex();
                if (i >= 0 && i < tabs.size()) showTab(tabs.get(i));
            });
            // the strip goes on top of the scene view, not beside the tool bar: the tool bar stays where it was, so it can still be dragged to a side of the view
            // and docked there (vertical), which the strip and the view are not pushed away by
            java.awt.Component view = ((java.awt.BorderLayout) left.getLayout()).getLayoutComponent(java.awt.BorderLayout.CENTER);
            if (view != null) {
                left.remove(view);
                javax.swing.JPanel center = new javax.swing.JPanel(new java.awt.BorderLayout());
                center.add(strip, java.awt.BorderLayout.NORTH);
                center.add(view, java.awt.BorderLayout.CENTER);
                left.add(center, java.awt.BorderLayout.CENTER);
            }
        }
        return pane;
    }

    /** New and Open make a new tab, so they no longer ask to discard the changes of the scene shown; Revert reads the tab's own file again. */
    @Override
    public void actionPerformed(java.awt.event.ActionEvent e) {
        String c = e.getActionCommand();
        if ("open".equals(c)) {
            open();
        } else if ("new".equals(c)) {
            newScene();
        } else if ("revert".equals(c)) {
            reverting = true;
            try {
                super.actionPerformed(e);
            } finally {
                reverting = false;
            }
        } else {
            super.actionPerformed(e);
        }
    }

    @Override
    protected void open(java.io.File f) {
        Tab there = tabOf(f);
        if (there != null && !(reverting && there == active)) {
            showTab(there);
            return;
        }
        Tab before = active;
        boolean fresh = there == null && !reusable();
        com.threerings.tudey.data.TudeySceneModel was = _scene;
        if (fresh) beginTab();
        super.open(f);
        if (_scene == was) { // not read (the editor logged why): back to the tab shown before
            if (fresh) dropNew(before);
            return;
        }
        if (measure != null && !reverting) measure.points(null); // a scene of its own: nothing measured in it yet
        tabOpened(f);
        endTab();
    }

    @Override
    protected void newScene() {
        if (restoringTab) return; // (the Crucible editor makes a new scene when the type is changed on an untouched one: not when a tab's type is put back)
        Tab before = active;
        boolean fresh = !reusable();
        com.threerings.tudey.data.TudeySceneModel was = _scene;
        if (fresh) beginTab();
        super.newScene();
        if (_scene == was) {
            if (fresh) dropNew(before);
            return;
        }
        if (measure != null && !reverting) measure.points(null); // a scene of its own: nothing measured in it yet
        tabOpened(null);
        endTab();
    }

    /** The tab of a file, if it is open. */
    private Tab tabOf(java.io.File f) {
        if (f == null) return null;
        for (Tab t : tabs) {
            java.io.File tf = t == active ? _file : t.file;
            if (tf != null && same(tf, f)) return t;
        }
        return null;
    }

    private static boolean same(java.io.File a, java.io.File b) {
        try {
            return a.getCanonicalFile().equals(b.getCanonicalFile());
        } catch (java.io.IOException e) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }

    /** The tab shown is a new scene nothing was done to: what is opened goes into it rather than beside it. */
    private boolean reusable() {
        return active == null || (_file == null && (_scene == null || !_scene.isDirty()) && !_undomgr.canUndo() && !_undomgr.canRedo());
    }

    /** Before a scene is read into a new tab: the tab shown is put away and the new one gets an undo history of its own. */
    private void beginTab() {
        if (active != null) stash(active);
        Tab t = new Tab();
        t.undo = newUndo();
        useUndo(t.undo);
        tabs.add(t);
        active = t;
    }

    /** The scene is in the tab shown: the strip shows it. */
    private void endTab() {
        if (active == null) { // the editor's first scene
            Tab t = new Tab();
            t.undo = _undomgr;
            tabs.add(t);
            active = t;
        }
        if (labelTimer == null) {
            labelTimer = new javax.swing.Timer(400, e -> updateLabels());
            labelTimer.start();
        }
        syncStrip();
    }

    /** A new tab whose scene could not be read: away again, and the tab before it shown. */
    private void dropNew(Tab before) {
        tabs.remove(active);
        active = null;
        if (before != null) restore(before);
        syncStrip();
    }

    private static javax.swing.undo.UndoManager newUndo() {
        javax.swing.undo.UndoManager m = new javax.swing.undo.UndoManager();
        m.setLimit(10000); // as the editor's own
        return m;
    }

    /** The editor's edits go to this undo history from now on (in the place of the one before, so the Undo menu still hears of an edit after it does). */
    private void useUndo(javax.swing.undo.UndoManager m) {
        if (m == _undomgr) return;
        javax.swing.event.UndoableEditListener[] ls = _undoSupport.getUndoableEditListeners();
        for (javax.swing.event.UndoableEditListener l : ls) _undoSupport.removeUndoableEditListener(l);
        for (javax.swing.event.UndoableEditListener l : ls) _undoSupport.addUndoableEditListener(l == _undomgr ? m : l);
        _undomgr = m;
        updateUndoActions();
    }

    /** What the tab shown has in the editor, kept in the tab. */
    private void stash(Tab t) {
        t.scene = _scene;
        t.file = _file;
        t.undo = _undomgr;
        t.camera = cameraState();
        t.type = loveType;
        t.extra = tabState();
        t.tool = _activeTool;
        t.selection = getSelection();
        t.measured = measure == null ? null : measure.points();
    }

    /** Shows another tab. */
    private void showTab(Tab t) {
        if (t != active && tabs.contains(t)) {
            if (active != null) stash(active);
            restore(t);
        }
        syncStrip();
    }

    /** Puts a tab's scene type, scene, file, undo history, camera and the subclass's state back in the editor. */
    private void restore(Tab t) {
        active = t;
        javax.swing.undo.UndoManager keep = _undomgr;
        _undomgr = newUndo(); // showing a scene clears the undo history: a throwaway one, not the tab's
        restoringTab = true;
        try {
            if (t.type != loveType && arrayList != null && arrayList.contains(t.type)) handleLoveType2(t.type); // the type first: the Crucible editor fits the scene to it
            setScene(t.scene);
        } finally {
            restoringTab = false;
            _undomgr = keep;
        }
        useUndo(t.undo);
        setFile(t.file);
        if (t.camera != null) setCameraState(t.camera);
        if (t.extra != null) restoreTabState(t.extra);
        t.extra = null;
        restoreTools(t);
    }

    /** The tab's tool, selection and measured points again (a tab never shown yet keeps the tool chosen, with nothing selected or measured). */
    private void restoreTools(Tab t) {
        if (measure != null) measure.points(t.measured);
        if (t.tool != null && t.tool != _activeTool) setActiveTool(t.tool);
        List<com.threerings.tudey.data.TudeySceneModel.Entry> still = new ArrayList<>();
        if (t.selection != null && _scene != null) for (com.threerings.tudey.data.TudeySceneModel.Entry e : t.selection) {
            com.threerings.tudey.data.TudeySceneModel.Entry now = _scene.getEntry(e.getKey()); // (as it is now: undone or changed since, or gone)
            if (now != null) still.add(now);
        }
        if (still.size() == 1 && _activeTool == _arrow) _arrow.edit(still.get(0)); // the Select tool shows the properties of the one thing selected
        else setSelection(still.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
        t.selection = null;
        t.measured = null;
    }

    /** Closes a tab, asking first when its scene has changes. Closing the last tab leaves a new scene. */
    private void closeTab(Tab t) {
        if (!tabs.contains(t)) return;
        if (t != active) showTab(t);
        if (!saveWarning("close this tab")) return;
        int i = tabs.indexOf(t);
        tabs.remove(t);
        active = null;
        if (tabs.isEmpty()) {
            Tab n = new Tab();
            n.undo = newUndo();
            useUndo(n.undo);
            tabs.add(n);
            active = n;
            super.newScene();
            tabOpened(null);
            if (measure != null) measure.points(null);
        } else {
            restore(tabs.get(Math.min(i, tabs.size() - 1)));
        }
        syncStrip();
    }

    /** Quitting asks about every tab with changes, not only the one shown. */
    @Override
    public void shutdown() {
        Tab shown = active;
        for (Tab t : new ArrayList<>(tabs)) {
            if (t == active || t.scene == null || !t.scene.isDirty()) continue;
            showTab(t);
            if (!saveWarning("quit")) return;
            if (_scene != null) _scene.setDirty(false); // discarded or saved: not asked about again
        }
        if (shown != null && tabs.contains(shown)) showTab(shown);
        super.shutdown();
    }

    /** The strip as the tabs are: one per tab, the one shown selected. */
    private void syncStrip() {
        if (strip == null) return;
        switching = true;
        try {
            while (strip.getTabCount() > tabs.size()) strip.removeTabAt(strip.getTabCount() - 1);
            while (strip.getTabCount() < tabs.size()) {
                javax.swing.JPanel empty = new javax.swing.JPanel();
                empty.setPreferredSize(new java.awt.Dimension(0, 0));
                strip.addTab("", empty);
            }
            for (int i = 0; i < tabs.size(); i++) {
                Tab t = tabs.get(i);
                if (strip.getTabComponentAt(i) != tabComponent(t)) strip.setTabComponentAt(i, tabComponent(t));
            }
            if (active != null) strip.setSelectedIndex(tabs.indexOf(active));
        } finally {
            switching = false;
        }
        updateLabels();
        strip.revalidate();
        strip.repaint();
    }

    /** A tab's title with its close button (a middle click on the tab closes it too). */
    private javax.swing.JComponent tabComponent(Tab t) {
        if (t.component != null) return t.component;
        javax.swing.JPanel p = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
        p.setOpaque(false);
        javax.swing.JButton x = new javax.swing.JButton("\u00d7");
        x.setMargin(new java.awt.Insets(0, 3, 0, 3));
        x.setFocusable(false);
        x.setBorderPainted(false);
        x.setContentAreaFilled(false);
        x.setToolTipText("Close this tab");
        x.addActionListener(e -> closeTab(t));
        java.awt.event.MouseAdapter m = new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                if (SwingUtilities.isMiddleMouseButton(e)) closeTab(t);
                else if (SwingUtilities.isLeftMouseButton(e)) showTab(t);
            }
        };
        t.label.addMouseListener(m);
        p.addMouseListener(m);
        p.add(t.label);
        p.add(x);
        t.component = p;
        return p;
    }

    /** Each tab's name, with a star when its scene has changes (the window's title is the editor's own, for the tab shown). */
    private void updateLabels() {
        if (strip == null) return;
        boolean changed = false;
        for (Tab t : tabs) {
            java.io.File f = t == active ? _file : t.file;
            com.threerings.tudey.data.TudeySceneModel s = t == active ? _scene : t.scene;
            String name = (f == null ? "(new scene)" : f.getName()) + (s != null && s.isDirty() ? " *" : "");
            if (!name.equals(t.shown)) {
                t.shown = name;
                t.label.setText(name);
                t.label.setToolTipText(f == null ? "Not saved yet" : f.getPath());
                changed = true;
            }
        }
        if (changed) strip.revalidate();
    }

    /** What the extra tools ask of the editor. */
    private PanelTool.Host panelHost() {
        return new PanelTool.Host() {
            @Override
            public Object loveType() {
                return loveType;
            }

            @Override
            public com.threerings.tudey.data.TudeySceneModel scene() {
                return _scene;
            }

            @Override
            public void moveCameraTo(float x, float y, float z) {
                cam.moveTo(x, y, z);
            }

            @Override
            public void apply(WireModel.Change change) {
                // one undo step for the whole change
                _undoSupport.beginUpdate();
                try {
                    if (!change.added.isEmpty()) ControlledEditor.this.handleEntrys(change.added.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                    if (!change.updated.isEmpty()) ControlledEditor.this.updateEntries(change.updated.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                    if (!change.removed.isEmpty()) ControlledEditor.this.removeEntries(change.removed.toArray());
                } finally {
                    _undoSupport.endUpdate();
                }
            }

            @Override
            public float[] cameraState() {
                return cam.state();
            }

            @Override
            public void setCameraState(float[] state) {
                cam.restore(state);
            }

            @Override
            public float[] cameraAxes() {
                return cam.axes();
            }

            @Override
            public java.io.File sceneFile() {
                return _file;
            }

            @Override
            public void select(com.threerings.tudey.data.TudeySceneModel.Entry... entries) {
                if (entries.length == 1) {
                    ControlledEditor.this.select(entries[0]); // the Select tool, with the thing to edit
                } else if (entries.length > 1) {
                    ControlledEditor.this.setActiveTool(_arrow); // the Select tool (not the Region), which moves what is selected
                    ControlledEditor.this.setSelection(entries);
                }
            }

            @Override
            public String notes() {
                return _scene == null || _scene.getNotes() == null ? "" : _scene.getNotes();
            }

            @Override
            public void setNotes(String notes) {
                if (_scene == null) return;
                _scene.setNotes(notes);
                EditorTool pad = (EditorTool) _tools.get("notepad"); // what the Notes tool shows must be what the scene has, or it would write its old text back
                if (pad != null) pad.sceneChanged(_scene);
            }

            @Override
            public com.threerings.tudey.data.TudeySceneModel.Entry[] selection() {
                return getSelection();
            }
        };
    }

    /** The Errors tool's icon is drawn, and so are those of the extra tools; everything else is the editor's. */
    @Override
    protected javax.swing.ImageIcon createIcon(String name) {
        javax.swing.ImageIcon extra = ToolIcons.of(name);
        if (extra != null) return extra;
        if ("errors".equals(name)) return ErrorsTool.icon();
        if ("wire".equals(name)) return WireTool.icon();
        return super.createIcon(name);
    }

    /** The scene the editor shows (the outlines of the tools are each for one scene: one tab's are not drawn over another's). */
    /** The scene shown (for the tests). */
    com.threerings.tudey.data.TudeySceneModel shownSceneModel() {
        return _scene;
    }

    static Object shownScene(com.threerings.tudey.tools.SceneEditor e) {
        return e instanceof ControlledEditor c ? c._scene : null;
    }

    /** The red mark of the Errors tool shows whichever tool is chosen. */
    @Override
    protected void compositeView() {
        super.compositeView();
        if (errors != null) errors.compositeHighlight();
        if (wire != null) wire.compositeHighlight();
        if (panelTools != null) for (PanelTool t : panelTools) t.compositeHighlight();
        if (gizmo != null) {
            gizmo.tags(measure != null && _activeTool == measure ? measure.tags() : null); // the Measure tool's numbers, in the gizmo's boxes
            gizmo.composite();
        }
    }

    /** What is selected is counted in the menu bar (the editor outlines it in the scene itself). */
    @Override
    public void setSelection(com.threerings.tudey.data.TudeySceneModel.Entry... entries) {
        super.setSelection(entries);
        if (selectionLabel != null) {
            final String text = describeSelection(entries);
            SwingUtilities.invokeLater(() -> selectionLabel.setText(text));
        }
    }

    private static String describeSelection(com.threerings.tudey.data.TudeySceneModel.Entry[] entries) {
        if (entries == null || entries.length == 0) return " nothing selected ";
        java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
        for (com.threerings.tudey.data.TudeySceneModel.Entry e : entries) kinds.merge(SceneTools.kindOf(e), 1, Integer::sum);
        StringBuilder sb = new StringBuilder(" " + entries.length + " selected (");
        boolean first = true;
        for (java.util.Map.Entry<String, Integer> en : kinds.entrySet()) {
            sb.append(first ? "" : ", ").append(en.getValue()).append(' ').append(en.getKey()).append(en.getValue() == 1 ? "" : "s");
            first = false;
        }
        return sb.append(") ").toString();
    }

    /**
     * The Preferences window, made again (in the same place) in the look now in use. The game makes it once and shows the same one each time; after a
     * change from one kind of look to the other its sizes were still the first look's. Closed and asked for again, it is made as at a start.
     */
    void renewPreferences() {
        javax.swing.JDialog old = _pdialog;
        if (old == null || !old.isShowing()) return;
        java.awt.Point at = old.getLocation();
        old.dispose();
        _pdialog = null; // the game makes a new one when it is asked for
        actionPerformed(new java.awt.event.ActionEvent(this, java.awt.event.ActionEvent.ACTION_PERFORMED, "preferences"));
        if (_pdialog != null) _pdialog.setLocation(at);
    }

    // ---- the menus: the Controls menu, and the shortcuts of the profile ----

    private JMenu controlsMenu;
    private javax.swing.JCheckBoxMenuItem pathItem, layersItem, wordsItem;
    private ControlsDialog dialog;
    private final Map<String, KeyStroke> originals = new HashMap<>();
    private final Map<String, JMenuItem> items = new LinkedHashMap<>();

    private JFrame frame() {
        try {
            Window w = SwingUtilities.getWindowAncestor((Component) getCanvas());
            return w instanceof JFrame ? (JFrame) w : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** On the Swing thread: puts the Controls menu in the bar (after View), finds the editor's commands and gives them the shortcuts of the profile in use. */
    private void syncMenus() {
        JFrame f = frame();
        if (f == null || f.getJMenuBar() == null) return;
        JMenuBar bar = f.getJMenuBar();
        if (controlsMenu == null) {
            controlsMenu = new JMenu("Controls");
            controlsMenu.addMenuListener(new MenuListener() {
                @Override
                public void menuSelected(MenuEvent e) {
                    // a click on the name itself opens the window (there is nothing to drop down)
                    SwingUtilities.invokeLater(() -> {
                        javax.swing.MenuSelectionManager.defaultManager().clearSelectedPath();
                        openDialog();
                    });
                }

                @Override
                public void menuDeselected(MenuEvent e) {
                }

                @Override
                public void menuCanceled(MenuEvent e) {
                }
            });
        }
        if (bar.getComponentIndex(controlsMenu) < 0) {
            int at = bar.getMenuCount();
            for (int i = 0; i < bar.getMenuCount(); i++) {
                JMenu m = bar.getMenu(i);
                if (m != null && "View".equals(m.getText())) at = i + 1;
            }
            bar.add(controlsMenu, at);
            bar.revalidate();
            bar.repaint();
        }
        if (toolsMenu == null) {
            toolsMenu = new JMenu("Tools");
            toolsMenu.addMenuListener(new MenuListener() {
                @Override
                public void menuSelected(MenuEvent e) {
                    // a click on the name itself opens the window (there is nothing to drop down)
                    SwingUtilities.invokeLater(() -> {
                        javax.swing.MenuSelectionManager.defaultManager().clearSelectedPath();
                        openToolsDialog();
                    });
                }

                @Override
                public void menuDeselected(MenuEvent e) {
                }

                @Override
                public void menuCanceled(MenuEvent e) {
                }
            });
        }
        if (bar.getComponentIndex(toolsMenu) < 0) {
            bar.add(toolsMenu, Math.min(bar.getMenuCount(), bar.getComponentIndex(controlsMenu) + 1));
            bar.revalidate();
            bar.repaint();
        }
        if (selectionLabel == null) {
            selectionLabel = new javax.swing.JLabel(describeSelection(getSelection()));
            selectionLabel.setForeground(Colors.awt(Colors.SELECTED).darker());
            selectionLabel.setToolTipText("What is selected");
        }
        if (selectionLabel.getParent() != bar) {
            bar.add(javax.swing.Box.createHorizontalGlue());
            bar.add(selectionLabel);
            bar.revalidate();
        }
        if (pathItem == null) {
            pathItem = new javax.swing.JCheckBoxMenuItem("Path Buttons", PathCopier.shown());
            pathItem.setToolTipText("Show a Path button on every property of the config editors (copies the property's path)");
            pathItem.addActionListener(ev -> PathCopier.setShown(pathItem.isSelected()));
        }
        if (layersItem == null) {
            layersItem = new javax.swing.JCheckBoxMenuItem("Always Show Layers", alwaysLayers());
            layersItem.setToolTipText("Show the Layers section whatever the tool (else only for the tools that pick things or put them in a layer)");
            layersItem.addActionListener(ev -> setAlwaysLayers(layersItem.isSelected()));
        }
        if (wordsItem == null) {
            wordsItem = new javax.swing.JCheckBoxMenuItem("Hide Config Words", ConfigWords.hidden());
            wordsItem.setToolTipText("Leave out the class name before the type, \"ActionConfig / Compound\" becomes \"Compound\" (editors opened from now on)");
            wordsItem.addActionListener(ev -> ConfigWords.setHidden(wordsItem.isSelected()));
        }
        if (pathItem.getParent() == null) {
            for (int i = 0; i < bar.getMenuCount(); i++) {
                JMenu m = bar.getMenu(i);
                if (m != null && "View".equals(m.getText())) {
                    m.addSeparator();
                    m.add(layersItem);
                    m.add(pathItem);
                    m.add(wordsItem);
                    break;
                }
            }
        }
        items.clear();
        for (int i = 0; i < bar.getMenuCount(); i++) {
            JMenu m = bar.getMenu(i);
            if (m != null && m != controlsMenu && m != toolsMenu) scan(m, m.getText());
        }
        Controls.Profile p = Controls.current();
        for (Map.Entry<String, JMenuItem> en : items.entrySet()) {
            KeyStroke want = p.active && p.accel.containsKey(en.getKey()) ? p.accel.get(en.getKey()) : originals.get(en.getKey());
            if (!Objects.equals(en.getValue().getAccelerator(), want)) en.getValue().setAccelerator(want);
        }
    }

    private void scan(JMenu menu, String path) {
        for (Component c : menu.getMenuComponents()) {
            if (c instanceof JMenu) {
                scan((JMenu) c, path + "/" + ((JMenu) c).getText());
            } else if (c == pathItem || c == wordsItem) {
                continue; // ours, not a command of the editor
            } else if (c instanceof JMenuItem && ((JMenuItem) c).getText() != null && !((JMenuItem) c).getText().isEmpty()) {
                String p = path + "/" + ((JMenuItem) c).getText();
                if (items.containsKey(p)) continue;
                items.put(p, (JMenuItem) c);
                if (!originals.containsKey(p)) originals.put(p, ((JMenuItem) c).getAccelerator());
            }
        }
    }

    private void openToolsDialog() {
        if (toolButtons == null) return;
        if (toolsDialog != null) {
            if (toolsDialog.isShowing()) {
                toolsDialog.toFront();
                return;
            }
            toolsDialog.dispose(); // closed with the window's button: made again
        }
        toolsDialog = new ToolsDialog(frame(), toolButtons);
        toolsDialog.setVisible(true);
    }

    private void openDialog() {
        if (dialog != null) {
            if (dialog.isShowing()) {
                dialog.toFront();
                return;
            }
            dialog.dispose();
        }
        JFrame f = frame();
        syncMenus();
        dialog = new ControlsDialog(f, new ControlsDialog.Menus() {
            @Override
            public Map<String, JMenuItem> items() {
                return items;
            }

            @Override
            public KeyStroke original(String path) {
                return originals.get(path);
            }
        });
        dialog.setVisible(true);
    }

    /**
     * A key that is a menu shortcut of the profile's own (one it changed, or the selection's Raise / Lower): does the command. Raise and Lower are
     * only allowed while something is selected, so the window's title says why a press did nothing. Shortcuts the profile left as the editor has
     * them are the editor's.
     */
    private boolean menuShortcut(KeyEvent e) {
        Controls.Profile p = Controls.current();
        int mods = e.getModifiersEx() & Controls.MASK;
        for (Map.Entry<String, JMenuItem> en : items.entrySet()) {
            JMenuItem item = en.getValue();
            KeyStroke k = item.getAccelerator();
            if (k == null || k.getKeyCode() != e.getKeyCode() || (k.getModifiers() & Controls.MASK) != mods) continue;
            String text = item.getText();
            boolean raise = "Raise".equals(text) || "Lower".equals(text);
            if (!raise && !p.accel.containsKey(en.getKey())) continue;
            if (item.isEnabled()) {
                item.doClick(0);
                if (raise) hint("Selection " + text.toLowerCase() + "ed");
            } else if (raise) {
                System.err.println("[editor] " + text + ": the editor has nothing selected");
                hint("Nothing is selected to " + text.toLowerCase() + ": select an object first (Select tool)");
            }
            return true;
        }
        return false;
    }

    private String plainTitle;
    private javax.swing.Timer titleTimer;

    /** Says something in the editor's window title for a few seconds. */
    private void hint(String text) {
        final JFrame f = frame();
        if (f == null) return;
        if (plainTitle == null) plainTitle = f.getTitle();
        f.setTitle(plainTitle + "   -   " + text);
        if (titleTimer != null) titleTimer.stop();
        titleTimer = new javax.swing.Timer(3000, ev -> {
            f.setTitle(plainTitle);
            plainTitle = null;
        });
        titleTimer.setRepeats(false);
        titleTimer.start();
    }

    /** One notch of the wheel for the tool: the stamp turns a step (with {@code fine}, Shift held, the small step: 5 degrees). */
    private void rotateStamp(int dir, boolean fine) {
        if (_activeTool == null) return;
        Component c = (Component) getCanvas();
        _activeTool.mouseWheelMoved(new MouseWheelEvent(c, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), fine ? InputEvent.SHIFT_DOWN_MASK : 0, 0, 0, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, dir));
    }

    // ---- the gizmo: handles on the selection ----

    /** The handles are drawn on the finished picture, after the scene has been drawn. */
    @Override
    protected void renderView() {
        super.renderView();
        if (gizmo != null) {
            try {
                gizmo.drawNow();
            } catch (RuntimeException e) {
                System.err.println("[editor] could not draw the gizmo: " + e);
            }
        }
    }

    private Gizmo gizmo;
    private int gizmoStep;

    /** A key of the gizmo (G: on and off; 1, 2, 3: Move, Rotate, Scale, which tiles in the selection do not allow). */
    void gizmoAct(Controls.Act act) {
        if (gizmo == null) return;
        switch (act) {
            case GIZMO_TOGGLE: gizmo.setEnabled(!gizmo.enabled()); break;
            case GIZMO_MOVE: gizmo.setMode(Gizmo.Mode.MOVE); break;
            case GIZMO_ROTATE: gizmo.setMode(Gizmo.Mode.ROTATE); break;
            case GIZMO_SCALE: if (gizmo.canScale()) gizmo.setMode(Gizmo.Mode.SCALE); break;
            default: break;
        }
    }
    private final java.awt.event.MouseAdapter gizmoMouse = new java.awt.event.MouseAdapter() {
        @Override
        public void mousePressed(MouseEvent e) {
            if (gizmo != null && mainActionRaw(e)) gizmo.mousePressed(e);
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (gizmo != null) gizmo.mouseDragged(e);
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            if (gizmo != null) gizmo.mouseReleased(e);
        }
    };

    /** The "Gizmo" options in the Select and Region tools (the same box and modes in both). */
    private void attachGizmo(EditorTool tool) {
        if (gizmo == null) gizmo = new Gizmo(gizmoHost());
        javax.swing.JPanel panel = gizmo.panel();
        java.awt.LayoutManager layout = tool.getLayout();
        boolean groups = layout instanceof com.samskivert.swing.GroupLayout;
        if (groups && tool.getComponentCount() > 0 && tool.getComponent(0) instanceof Explainer) {
            // the two folding lines stand right under each other: they are put in one block, so the editor's own space between the parts of a tool
            // is not between them
            Explainer x = (Explainer) tool.getComponent(0);
            tool.remove(x);
            x.setBorder(javax.swing.BorderFactory.createEmptyBorder());
            javax.swing.JPanel both = new javax.swing.JPanel(new java.awt.BorderLayout());
            both.setOpaque(false);
            both.add(x, java.awt.BorderLayout.NORTH);
            both.add(panel, java.awt.BorderLayout.CENTER);
            tool.add(both, com.samskivert.swing.GroupLayout.FIXED, 0);
        } else if (groups) {
            tool.add(panel, com.samskivert.swing.GroupLayout.FIXED, 0);
        } else {
            tool.add(panel, tool.getComponentCount() > 0 && tool.getComponent(0) instanceof Explainer ? 1 : 0);
        }
    }

    /** The gizmo's listener is on the canvas (put back whenever it is not there). */
    private void hookGizmo() {
        if (gizmo == null) return;
        try {
            Component awt = awtCanvas();
            if (awt == null) return;
            for (MouseListener l : awt.getMouseListeners()) if (l == gizmoMouse) return;
            awt.addMouseListener(gizmoMouse);
            awt.addMouseMotionListener(gizmoMouse);
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("[editor] could not put the gizmo on the view: " + e);
        }
    }

    private Gizmo.Host gizmoHost() {
        return new Gizmo.Host() {
            @Override
            public boolean pick(int x, int y, double[] origin, double[] direction) {
                try {
                    com.threerings.math.Ray3D ray = new com.threerings.math.Ray3D();
                    getPickRay(x, y, ray);
                    com.threerings.math.Vector3f o = ray.getOrigin(), d = ray.getDirection();
                    origin[0] = o.x;
                    origin[1] = o.y;
                    origin[2] = o.z;
                    direction[0] = d.x;
                    direction[1] = d.y;
                    direction[2] = d.z;
                    return true;
                } catch (RuntimeException e) {
                    return false;
                }
            }

            @Override
            public int width() {
                return ((Component) getCanvas()).getWidth();
            }

            @Override
            public int height() {
                return ((Component) getCanvas()).getHeight();
            }

            @Override
            public int[] mouse() {
                java.awt.Point p = ((Component) getCanvas()).getMousePosition();
                return p == null ? null : new int[] {p.x, p.y};
            }

            @Override
            public boolean active() {
                return _scene != null && !_testing && (_activeTool == _arrow || _activeTool == _selector);
            }

            @Override
            public com.threerings.tudey.data.TudeySceneModel.Entry[] selection() {
                return getSelection();
            }

            @Override
            public com.threerings.config.ConfigManager config() {
                return getConfigManager();
            }

            @Override
            public float gridHeight() {
                return com.threerings.tudey.util.TudeySceneMetrics.getTileZ(getGrid().getElevation());
            }

            @Override
            public Object scene() {
                return _scene;
            }

            @Override
            public void newStep() {
                incrementEditId();
                gizmoStep = _editId;
            }

            @Override
            public void update(com.threerings.tudey.data.TudeySceneModel.Entry[] entries) {
                // on the base layer whatever layer is chosen: the tiles of a selection are put back on it, and the steps of one drag are one Undo only while they
                // are on the same layer (what is updated keeps its own layer)
                // always layer 0: the layer only matters to what an edit adds or removes, and the editor puts tile edits on layer 0, so a drag with tiles stays one edit
                _undoSupport.postEdit(new com.threerings.tudey.tools.EntryEdit(_scene, gizmoStep, 0, new com.threerings.tudey.data.TudeySceneModel.Entry[0], entries,
                        new Object[0]));
            }

            private final java.util.LinkedHashMap<Object, com.threerings.tudey.data.TudeySceneModel.Entry> previewTaken = new java.util.LinkedHashMap<>();
            private final java.util.LinkedHashMap<Object, com.threerings.tudey.data.TudeySceneModel.Entry> previewLaid = new java.util.LinkedHashMap<>();
            private final java.util.HashMap<Object, Integer> previewLayers = new java.util.HashMap<>();
            /** the keys of what was selected when the preview began (null when there is none) */
            private ArrayList<Object> previewSelected;
            private final java.util.HashMap<Object, com.threerings.opengl.gui.e.Rectangle> previewRegions = new java.util.HashMap<>();

            /**
             * Shows the tiles where the drag would put them. Only what changed since the last step is touched: the tiles laid as they were stay, what
             * is no longer under one comes back, and only the new places are taken and laid (taking a tile from the scene and laying one are slow: the
             * scene makes or drops its models).
             */
            @Override
            public void previewTiles(Object[] oldKeys, com.threerings.tudey.data.TudeySceneModel.Entry[] tiles) {
                if (_scene == null) return;
                // taking tiles out of the scene takes them out of the selection: what was selected is remembered, to select it again if the preview ends
                // with the tiles back where they were
                if (previewTaken.isEmpty() && previewLaid.isEmpty()) {
                    previewSelected = new ArrayList<>();
                    for (com.threerings.tudey.data.TudeySceneModel.Entry s : getSelection()) previewSelected.add(s.getKey());
                }
                com.threerings.config.ConfigManager cm = getConfigManager();
                java.util.LinkedHashMap<Object, com.threerings.tudey.data.TudeySceneModel.Entry> want = new java.util.LinkedHashMap<>();
                ArrayList<com.threerings.opengl.gui.e.Rectangle> regions = new ArrayList<>();
                for (com.threerings.tudey.data.TudeySceneModel.Entry e : tiles) {
                    want.put(e.getKey(), e);
                    regions.add(regionOf(e, cm));
                }
                // the tiles laid that are not wanted as they are go
                for (java.util.Iterator<java.util.Map.Entry<Object, com.threerings.tudey.data.TudeySceneModel.Entry>> it = previewLaid.entrySet().iterator(); it.hasNext();) {
                    java.util.Map.Entry<Object, com.threerings.tudey.data.TudeySceneModel.Entry> m = it.next();
                    com.threerings.tudey.data.TudeySceneModel.Entry w = want.get(m.getKey());
                    if (w == null || !w.equals(m.getValue())) {
                        _scene.removeEntry(m.getKey());
                        it.remove();
                    }
                }
                // what was taken and is neither of the selection nor under a tile to lay comes back
                java.util.HashSet<Object> sel = new java.util.HashSet<>(java.util.Arrays.asList(oldKeys));
                for (java.util.Iterator<java.util.Map.Entry<Object, com.threerings.tudey.data.TudeySceneModel.Entry>> it = previewTaken.entrySet().iterator(); it.hasNext();) {
                    java.util.Map.Entry<Object, com.threerings.tudey.data.TudeySceneModel.Entry> m = it.next();
                    Object key = m.getKey();
                    if (sel.contains(key) || want.containsKey(key)) continue;
                    com.threerings.opengl.gui.e.Rectangle r = previewRegions.get(key);
                    boolean under = false;
                    if (r != null) for (com.threerings.opengl.gui.e.Rectangle w : regions) if (overlaps(r, w)) {
                        under = true;
                        break;
                    }
                    if (under) continue;
                    Integer layer = previewLayers.remove(key);
                    previewRegions.remove(key);
                    _scene.addEntry(m.getValue(), layer == null ? 0 : layer, false);
                    it.remove();
                }
                // the selection's own tiles and whatever is under the tiles to lay are taken (not the tiles laid already)
                for (Object key : oldKeys) takeForPreview(key, cm);
                ArrayList<com.threerings.tudey.data.TudeySceneModel.TileEntry> under = new ArrayList<>();
                for (com.threerings.opengl.gui.e.Rectangle r : regions) {
                    under.clear();
                    _scene.getTileEntries(r, under);
                    for (com.threerings.tudey.data.TudeySceneModel.TileEntry u : under) if (!previewLaid.containsKey(u.getKey())) takeForPreview(u.getKey(), cm);
                }
                for (com.threerings.tudey.data.TudeySceneModel.Entry e : tiles) {
                    if (previewLaid.containsKey(e.getKey())) continue;
                    if (_scene.getEntry(e.getKey()) != null) takeForPreview(e.getKey(), cm);
                    if (_scene.addEntry(e, 0, false)) previewLaid.put(e.getKey(), e);
                }
            }

            private com.threerings.opengl.gui.e.Rectangle regionOf(com.threerings.tudey.data.TudeySceneModel.Entry e, com.threerings.config.ConfigManager cm) {
                com.threerings.opengl.gui.e.Rectangle region = new com.threerings.opengl.gui.e.Rectangle();
                if (e instanceof com.threerings.tudey.data.TudeySceneModel.TileEntry) {
                    com.threerings.tudey.data.TudeySceneModel.TileEntry tile = (com.threerings.tudey.data.TudeySceneModel.TileEntry) e;
                    tile.getRegion(tile.getConfig(cm), region);
                }
                return region;
            }

            private boolean overlaps(com.threerings.opengl.gui.e.Rectangle a, com.threerings.opengl.gui.e.Rectangle b) {
                return a.width > 0 && b.width > 0 && a.intValue < b.intValue + b.width && b.intValue < a.intValue + a.width && a.intValue2 < b.intValue2 + b.height
                        && b.intValue2 < a.intValue2 + a.height;
            }

            private void takeForPreview(Object key, com.threerings.config.ConfigManager cm) {
                if (previewTaken.containsKey(key)) return;
                int layer = _scene.getLayer(key);
                com.threerings.tudey.data.TudeySceneModel.Entry was = _scene.removeEntry(key);
                if (was != null) {
                    previewTaken.put(key, was);
                    previewLayers.put(key, layer);
                    previewRegions.put(key, regionOf(was, cm));
                }
            }

            @Override
            public void clearPreview() {
                endPreview(true);
            }

            private void endPreview(boolean reselect) {
                ArrayList<Object> selected = previewSelected;
                previewSelected = null;
                if (_scene == null) {
                    previewTaken.clear();
                    previewLaid.clear();
                    previewLayers.clear();
                    previewRegions.clear();
                    return;
                }
                for (Object key : previewLaid.keySet()) _scene.removeEntry(key);
                previewLaid.clear();
                for (java.util.Map.Entry<Object, com.threerings.tudey.data.TudeySceneModel.Entry> t : previewTaken.entrySet()) {
                    Integer layer = previewLayers.get(t.getKey());
                    _scene.addEntry(t.getValue(), layer == null ? 0 : layer, false);
                }
                previewTaken.clear();
                previewLayers.clear();
                previewRegions.clear();
                if (reselect && selected != null) {
                    // the tiles are back: what was selected is selected again
                    ArrayList<com.threerings.tudey.data.TudeySceneModel.Entry> back = new ArrayList<>();
                    for (Object key : selected) {
                        com.threerings.tudey.data.TudeySceneModel.Entry now = _scene.getEntry(key);
                        if (now != null) back.add(now);
                    }
                    setSelection(back.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                }
            }

            @Override
            public void moveTiles(Object[] oldKeys, com.threerings.tudey.data.TudeySceneModel.Entry[] tiles) {
                // as the editor turns a selection: the tiles that changed place are taken away and laid again (what is under them goes), the others updated
                endPreview(false); // the selection is set at the end
                ArrayList<Object> remove = new ArrayList<>();
                ArrayList<com.threerings.tudey.data.TudeySceneModel.Entry> add = new ArrayList<>(), same = new ArrayList<>();
                for (int i = 0; i < tiles.length; i++) {
                    if (!oldKeys[i].equals(tiles[i].getKey())) {
                        remove.add(oldKeys[i]);
                        add.add(tiles[i]);
                    } else {
                        same.add(tiles[i]);
                    }
                }
                // what stays selected: the things that are not tiles (as they are now), and the tiles where they are now
                ArrayList<com.threerings.tudey.data.TudeySceneModel.Entry> keep = new ArrayList<>();
                for (com.threerings.tudey.data.TudeySceneModel.Entry s : getSelection()) {
                    if (!(s instanceof com.threerings.tudey.data.TudeySceneModel.TileEntry)) keep.add(s);
                }
                // the tiles leave the selection first: the editor takes each removed entry out of its selection by selecting all the rest again, which
                // with hundreds of tiles selected is most of the time of the move
                setSelection(keep.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                // the steps of the editor's own operations belong to the step of the drag, whatever the editor did with its counter since
                int was = _editId;
                _editId = gizmoStep;
                try {
                    removeEntries(remove.toArray());
                    updateEntries(same.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                    overwriteEntries(add.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
                } finally {
                    _editId = was;
                }
                for (com.threerings.tudey.data.TudeySceneModel.Entry t : tiles) {
                    com.threerings.tudey.data.TudeySceneModel.Entry now = _scene.getEntry(t.getKey());
                    if (now != null) keep.add(now);
                }
                setSelection(keep.toArray(new com.threerings.tudey.data.TudeySceneModel.Entry[0]));
            }

            @Override
            public void select(com.threerings.tudey.data.TudeySceneModel.Entry[] entries) {
                setSelection(entries);
            }

        };
    }

    // ---- the camera listeners ----

    private void syncCamera() {
        if (on()) {
            restored = false;
            takeOverCamera();
        } else if (!restored) {
            restoreCamera();
        }
    }

    /** Legacy, Modern: the game's own camera listeners back, ours off. */
    private void restoreCamera() {
        restored = true;
        held = null;
        down.clear();
        try {
            Component awt = awtCanvas();
            if (awt == null) return;
            awt.removeMouseListener(mouse);
            awt.removeMouseMotionListener(mouse);
            awt.removeMouseWheelListener(mouse);
            for (MouseMotionListener l : removedMotion) awt.addMouseMotionListener(l);
            for (MouseWheelListener l : removedWheel) awt.addMouseWheelListener(l);
            removedMotion.clear();
            removedWheel.clear();
            announced = false;
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("[editor] could not restore the editor's own camera controls: " + e);
        }
    }

    private Component awtCanvas() throws ReflectiveOperationException {
        Field f = GlCanvas.class.getDeclaredField("_awtCanvas");
        f.setAccessible(true);
        return (Component) f.get(getCanvas());
    }

    /**
     * The game's camera controller (class {@code tudey.tools.o}) wants a modifier for everything and orbits on the left button: take it
     * off the canvas, keep the tools from seeing the wheel (it zooms now), and put {@link Mouse} on instead. Tools add their listeners
     * whenever one is selected, so this looks again on every frame.
     */
    private void takeOverCamera() {
        try {
            Component awt = awtCanvas();
            if (awt == null) return;
            boolean have = false;
            for (MouseMotionListener l : awt.getMouseMotionListeners()) {
                if (l == mouse) {
                    have = true;
                } else if (l.getClass().getName().equals("com.threerings.tudey.tools.o")) {
                    awt.removeMouseMotionListener(l);
                    if (!removedMotion.contains(l)) removedMotion.add(l);
                }
            }
            for (MouseWheelListener l : awt.getMouseWheelListeners()) {
                if (l == mouse) continue;
                if (l.getClass().getName().equals("com.threerings.tudey.tools.o") || l instanceof EditorTool) {
                    awt.removeMouseWheelListener(l);
                    if (!removedWheel.contains(l)) removedWheel.add(l);
                }
            }
            if (!have) {
                awt.addMouseListener(mouse);
                awt.addMouseMotionListener(mouse);
                awt.addMouseWheelListener(mouse);
                if (!announced) {
                    announced = true;
                    System.err.println("[editor] controls: profile " + Controls.current().name + " (Controls menu: assign them)");
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (!announced) {
                announced = true;
                System.err.println("[editor] could not take over the camera controls: " + e);
            }
        }
    }

    /**
     * The game's orbit camera ({@code opengl.a.d}), called by reflection: {@code com.threerings.opengl.a} is both a class and a package
     * in the obfuscated jar, so javac cannot spell the camera's type name.
     */
    private final class Cam {
        private java.lang.reflect.Method panXY, orbit, zoom, getCoords, getTarget, getEye, isAdded, updatePosition;
        private Field distance;
        private Class<?> type;

        boolean ok() {
            Object h = _camhand;
            if (h == null) return false;
            try {
                if (type == null) {
                    type = dev.skmods.editor.Game.cls("com.threerings.opengl.a.Camhand");
                    panXY = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#panXY"), float.class, float.class);
                    orbit = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#orbit"), float.class, float.class);
                    zoom = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#zoom"), float.class);
                    getCoords = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#getCoords"));
                    getTarget = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#getTarget"));
                    getEye = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#getViewerTranslation"));
                    isAdded = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#isAdded"));
                    updatePosition = type.getMethod(dev.skmods.editor.Game.methodName("com.threerings.opengl.a.Camhand#updatePosition"));
                    distance = getCoords.getReturnType().getField("distance");
                }
                return type.isInstance(h);
            } catch (ReflectiveOperationException e) {
                return false;
            }
        }

        float distance() {
            try {
                return distance.getFloat(getCoords.invoke(_camhand));
            } catch (ReflectiveOperationException e) {
                return 10f;
            }
        }

        void pan(float x, float y) {
            call(panXY, x, y);
        }

        void orbit(float az, float el) {
            call(orbit, az, el);
        }

        /**
         * Turns the camera on the spot, as a head turns: the game's camera hangs on a point it looks at, so turning it with orbit swings it around
         * that point; here the point moves the other way so the camera itself stays where it is.
         */
        void look(float az, float el) {
            try {
                Object target = getTarget.invoke(_camhand);
                float x = (Float) target.getClass().getField("x").get(target), y = (Float) target.getClass().getField("y").get(target), z = (Float) target.getClass().getField("z").get(target);
                float[] before = eye();
                orbit.invoke(_camhand, az, el);
                float[] after = eye();
                setTarget(target, x + before[0] - after[0], y + before[1] - after[1], z + before[2] - after[2]);
            } catch (ReflectiveOperationException e) {
                call(orbit, az, el); // at least it turns
            }
        }

        /**
         * The directions the camera's right and up point in, in the world: the camera's own rotation turns its right (+x) and up (+y) to them. It is the same looking
         * straight down as from the side; null when it cannot be told.
         */
        float[] axes() {
            if (!ok()) return null;
            try {
                Object q = type.getMethod("getViewerRotation").invoke(_camhand);
                Class<?> c = q.getClass();
                float qx = (Float) c.getField("x").get(q), qy = (Float) c.getField("y").get(q), qz = (Float) c.getField("z").get(q), qw = (Float) c.getField("w").get(q);
                float[] r = rotate(qx, qy, qz, qw, 1f, 0f, 0f), u = rotate(qx, qy, qz, qw, 0f, 1f, 0f);
                return new float[] {r[0], r[1], r[2], u[0], u[1], u[2]};
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return null;
            }
        }

        private float[] rotate(float qx, float qy, float qz, float qw, float vx, float vy, float vz) {
            // v + w t + q x t, with t = 2 (q x v)
            float tx = 2f * (qy * vz - qz * vy), ty = 2f * (qz * vx - qx * vz), tz = 2f * (qx * vy - qy * vx);
            return new float[] {vx + qw * tx + (qy * tz - qz * ty), vy + qw * ty + (qz * tx - qx * tz), vz + qw * tz + (qx * ty - qy * tx)};
        }

        /** Where the camera stands (the game's own answer). */
        private float[] eye() throws ReflectiveOperationException {
            Object v = getEye.invoke(_camhand);
            Class<?> c = v.getClass();
            return new float[]{(Float) c.getField("x").get(v), (Float) c.getField("y").get(v), (Float) c.getField("z").get(v)};
        }

        private void setTarget(Object target, float x, float y, float z) throws ReflectiveOperationException {
            target.getClass().getField("x").set(target, x);
            target.getClass().getField("y").set(target, y);
            target.getClass().getField("z").set(target, z);
        }

        void zoom(float d) {
            call(zoom, d);
        }

        /** Where the camera is: the point it looks at, then azimuth, elevation and distance; null when it cannot be told. */
        float[] state() {
            if (!ok()) return null;
            try {
                Object t = getTarget.invoke(_camhand), c = getCoords.invoke(_camhand);
                return new float[] {field(t, "x"), field(t, "y"), field(t, "z"), field(c, "azimuth"), field(c, "elevation"), field(c, "distance")};
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }

        /** Puts the camera as {@link #state} said. */
        void restore(float[] s) {
            if (!ok() || s == null || s.length < 6) return;
            try {
                setTarget(getTarget.invoke(_camhand), s[0], s[1], s[2]);
                Object c = getCoords.invoke(_camhand);
                c.getClass().getField("azimuth").set(c, s[3]);
                c.getClass().getField("elevation").set(c, s[4]);
                c.getClass().getField("distance").set(c, s[5]);
                refresh();
            } catch (ReflectiveOperationException e) {
                System.err.println("[editor] could not put the camera back: " + e);
            }
        }

        private float field(Object o, String name) throws ReflectiveOperationException {
            return (Float) o.getClass().getField(name).get(o);
        }

        /** The camera looks at this point now (keeping its direction; a camera too far away comes in to a distance where a tile can be seen). */
        void moveTo(float x, float y, float z) {
            if (!ok()) return;
            try {
                setTarget(getTarget.invoke(_camhand), x, y, z);
                float d = distance();
                if (d > 24f) {
                    zoom(24f - d);
                    if (distance() > d) zoom(2f * (d - 24f)); // zoom takes the other sign than assumed
                }
                refresh();
            } catch (ReflectiveOperationException e) {
                System.err.println("[editor] could not move the camera: " + e);
            }
        }

        void refresh() {
            try {
                if ((Boolean) isAdded.invoke(_camhand)) updatePosition.invoke(_camhand);
            } catch (ReflectiveOperationException e) {
                // the next frame updates it anyway
            }
        }

        private void call(java.lang.reflect.Method m, Object... a) {
            try {
                m.invoke(_camhand, a);
            } catch (ReflectiveOperationException e) {
                // ignored: the camera simply does not move
            }
        }
    }

    /** The mouse of the profile in use: turning and swinging the camera (drags), zoom and the stamp (the wheel). */
    private final class Mouse implements MouseListener, MouseMotionListener, MouseWheelListener {
        private int lx, ly;

        @Override
        public void mouseDragged(MouseEvent e) {
            int dx = e.getX() - lx, dy = e.getY() - ly;
            lx = e.getX();
            ly = e.getY();
            if (!cam.ok()) return;
            if (held == Controls.Act.TURN_CAMERA) cam.look(-dx * 0.0031415927f, dy * 0.0031415927f);
            else if (held == Controls.Act.ORBIT_CAMERA) cam.orbit(-dx * 0.0031415927f, dy * 0.0031415927f);
            else if (held == Controls.Act.PAN_CAMERA) cam.pan(-dx * 0.02f, dy * 0.02f);
            else if (held == Controls.Act.ZOOM_DRAG) cam.zoom(dy * 0.02f);
            else return;
            cam.refresh();
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            lx = e.getX();
            ly = e.getY();
        }

        @Override
        public void mousePressed(MouseEvent e) {
            lx = e.getX();
            ly = e.getY();
            if (held == null) {
                held = Controls.mouseAct(e);
                heldButton = e.getButton();
            }
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            if (held != null && e.getButton() == heldButton) held = null;
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            Controls.Act act = Controls.wheelAct(e);
            if (act == Controls.Act.ZOOM) {
                if (cam.ok()) {
                    cam.zoom(e.getWheelRotation() * Math.max(0.3f, cam.distance() * 0.06f));
                    cam.refresh();
                }
            } else if (act == Controls.Act.GRID_WHEEL && _grid != null) {
                _grid.setElevation(_grid.getElevation() + e.getWheelRotation());
            } else if ((act == Controls.Act.STAMP_WHEEL || act == Controls.Act.STAMP_WHEEL_FINE) && _activeTool != null) {
                // the tool's own wheel: it turns what is being placed (Shift: by 5 degrees, as in the game's own editor)
                _activeTool.mouseWheelMoved(new MouseWheelEvent((Component) e.getSource(), e.getID(), e.getWhen(), act == Controls.Act.STAMP_WHEEL_FINE ? InputEvent.SHIFT_DOWN_MASK : 0,
                    e.getX(), e.getY(), e.getClickCount(), false, e.getScrollType(), e.getScrollAmount(), e.getWheelRotation()));
            }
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
    }
}
