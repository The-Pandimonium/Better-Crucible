package com.threerings.tudey.tools;

/**
 * The Crucible editor's preferences without the editor's own "modern controls" checkbox: which controls are in use is chosen in the Controls
 * menu now (the profiles Legacy and Modern are that checkbox's two states). The two methods are overridden without the annotation the editor's
 * preference window looks for, so the property is not listed; the game's class {@code CrucibleSceneEditor$a} is rebuilt on this one.
 */
@com.threerings.editor.EditorType1("skmods_editor") // the names of the properties declared here (Dark Mode): see com.threerings.util.EditorMessages
public class ControlledPrefs extends SceneEditor.SceneEditorPrefs {
    private final SceneEditor editor;

    public ControlledPrefs(SceneEditor editor, java.util.prefs.Preferences prefs) {
        editor.super(prefs);
        this.editor = editor;
    }

    /** Dark Mode: the dark look of Knight Launcher's other editors (see DarkMode); kept by the mod, not in the editor's preferences. */
    @com.threerings.editor.Editable
    public void setDarkMode(boolean on) {
        dev.skmods.editor.DarkMode.set(editor, on);
    }

    @com.threerings.editor.Editable
    public boolean getDarkMode() {
        return dev.skmods.editor.DarkMode.wanted();
    }

    @Override
    public void setNewKeyBindings(boolean on) {
        // chosen by the profile, not here
    }

    @Override
    public boolean getNewKeyBindings() {
        return dev.skmods.editor.Controls.isModern();
    }
}
