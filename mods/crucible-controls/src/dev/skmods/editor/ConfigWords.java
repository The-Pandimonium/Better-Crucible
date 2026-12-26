package dev.skmods.editor;

/**
 * View > Hide Config Words: the editor labels a type by its outer class and its own name, "HandlerConfig / Signal", "ActionConfig / Compound",
 * "TudeySceneModel / Global". With the option on (the default) the first part is left out: "Signal", "Compound", "Global".
 *
 * <p>The game's label method ({@code BasePropertyEditor.getLabel(Class)}) hands its text to {@link #label} before returning it. Nothing here
 * knows the names of the config classes: any word of the label that looks like a class name (letters and digits, at least two capitals) followed by
 * " / " is dropped, so words the game adds in a later update go too, and ones it removes change nothing. A text without such a word, plain words
 * such as "Dungeon / Arena" included, is returned as it was. Labels are made when an editor is built, so the option is seen by the editors opened
 * after it is switched.
 */
public final class ConfigWords {
    private ConfigWords() {
    }

    private static final String SEP = " / ";
    private static volatile Boolean hidden;

    public static boolean hidden() {
        if (hidden == null) {
            try {
                hidden = ModConfig.settings().getBoolean("hideConfigWords", true);
            } catch (RuntimeException e) {
                hidden = true;
            }
        }
        return hidden;
    }

    static void setHidden(boolean on) {
        hidden = on;
        try {
            ModConfig.settings().putBoolean("hideConfigWords", on);
        } catch (RuntimeException e) {
            System.err.println("[editor] could not save the Hide Config Words setting: " + e);
        }
    }

    /** The hook of the game's label method: the label as it is shown. Never throws; the game's own text is returned if anything is odd. */
    public static String label(String text) {
        try {
            return text != null && hidden() ? strip(text) : text;
        } catch (RuntimeException | LinkageError e) {
            return text;
        }
    }

    /** The text without its class-name words that are followed by " / " (the text itself when there are none, or when nothing would be left). */
    static String strip(String text) {
        StringBuilder out = new StringBuilder();
        int from = 0;
        for (int at = text.indexOf(SEP); at >= 0; at = text.indexOf(SEP, from)) {
            int start = at;
            while (start > from && isWordChar(text.charAt(start - 1))) start--;
            if (start < at && capitals(text, start, at) >= 2) {
                out.append(text, from, start);
                from = at + SEP.length();
            } else {
                out.append(text, from, at + SEP.length());
                from = at + SEP.length();
            }
        }
        out.append(text, from, text.length());
        String s = out.toString();
        return s.isBlank() ? text : s;
    }

    private static boolean isWordChar(char c) {
        return c < 128 && Character.isLetterOrDigit(c);
    }

    private static int capitals(String s, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) if (Character.isUpperCase(s.charAt(i))) n++;
        return n;
    }
}
