package com.threerings.util;

/**
 * The names the mod's own preferences have in Edit > Preferences. The editor looks up "m." and a property's name in the message bundle of the class
 * that declares it (ControlledPrefs names "skmods_editor"); the bundle is put into the editor's message manager here, as if it had been read from the
 * game's files (a mod's files cannot add to those).
 */
public final class EditorMessages extends java.util.ListResourceBundle {
    @Override
    protected Object[][] getContents() {
        return new Object[][] {
            {"m.theme", "Theme"},
            {"m.light_legacy", "Light (Legacy)"},
            {"m.dark_legacy", "Dark (Legacy)"},
            {"m.light_flatlaf", "Light (FlatLaf)"},
            {"m.dark_flatlaf", "Dark (FlatLaf)"},
        };
    }

    public static void install(MessageManager msgs) {
        if (msgs == null || msgs._cache.containsKey("skmods_editor")) return;
        msgs._cache.put("skmods_editor", msgs.createBundle("skmods_editor", new EditorMessages(), null));
    }
}
