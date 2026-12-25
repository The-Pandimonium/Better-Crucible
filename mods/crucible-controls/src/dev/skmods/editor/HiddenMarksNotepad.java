package dev.skmods.editor;

import com.threerings.tudey.data.TudeySceneModel;
import com.threerings.tudey.tools.Notepad;
import com.threerings.tudey.tools.SceneEditor;
import javax.swing.event.DocumentEvent;

/**
 * The editor's Notes tool, without the block of camera marks (see {@link MarksNotes}): what is shown is only what the designer wrote, and whatever is
 * typed is saved in the scene with the block put back after it, so the marks stay in the scene file.
 */
final class HiddenMarksNotepad extends Notepad {
    HiddenMarksNotepad(SceneEditor editor) {
        super(editor);
    }

    @Override
    public void insertUpdate(DocumentEvent e) {
        save();
    }

    @Override
    public void removeUpdate(DocumentEvent e) {
        save();
    }

    @Override
    public void changedUpdate(DocumentEvent e) {
        save();
    }

    /** the text is being put in the Notes tool by the editor (a scene shown): that is not a change of the notes */
    private boolean loading;

    /**
     * Writes what is typed (with the block of marks put back) in the scene's notes. Not when the text is only being shown, and not when the notes would be
     * the same: setting the notes marks the scene as changed, and a scene with marks in its notes asked "Discard changes?" as soon as it was opened.
     */
    private void save() {
        if (_scene == null || loading) return;
        String shown = _area.getText();
        String merged = MarksNotes.merge(shown, _scene.getNotes());
        String now = _scene.getNotes() == null ? "" : _scene.getNotes();
        if (merged.equals(now)) return;
        _scene.setNotes(merged);
    }

    @Override
    public void sceneChanged(TudeySceneModel scene) {
        loading = true;
        try {
            super.sceneChanged(scene); // fills the text with the notes, block and all (the block is kept by save)
            String notes = scene.getNotes();
            String shown = MarksNotes.strip(notes);
            if (!shown.equals(_area.getText())) _area.setText(shown);
            _area.setCaretPosition(0);
        } finally {
            loading = false;
        }
    }
}
