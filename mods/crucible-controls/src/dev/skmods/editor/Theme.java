package dev.skmods.editor;

/**
 * The editor's look, chosen in Edit > Preferences: Swing's own look (Metal) in its light colours or in dark ones, or FlatLaf's light or dark theme
 * as Knight Launcher's editors have them (Dark (FlatLaf) is the default). The names shown are the constants' own (see {@link #toString}).
 */
@com.threerings.editor.EditorType1("skmods_editor")
public enum Theme {
    LIGHT_LEGACY("Light (Legacy)", false, false),
    DARK_LEGACY("Dark (Legacy)", true, false),
    LIGHT_FLATLAF("Light (FlatLaf)", false, true),
    DARK_FLATLAF("Dark (FlatLaf)", true, true);

    private final String label;
    /** Dark colours (the mod's panels, the editors' own colours, the view's grid and background). */
    public final boolean dark;
    /** FlatLaf, loaded from Knight Launcher's files; else Swing's Metal. */
    public final boolean flat;

    Theme(String label, boolean dark, boolean flat) {
        this.label = label;
        this.dark = dark;
        this.flat = flat;
    }

    @Override
    public String toString() {
        return label;
    }
}
