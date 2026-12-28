package dev.skmods.editor;

import com.threerings.config.ConfigReference;
import com.threerings.tudey.config.ActionConfig;
import com.threerings.tudey.config.ConditionConfig;
import com.threerings.tudey.config.HandlerConfig;
import com.threerings.tudey.config.TargetConfig;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The logic of a handling marker in words: what a handler waits for ("when it receives open", "every 2 seconds", "when something enters it"), the
 * conditions on the way ("if the activator is tagged guard") and what it does ("send open to gate", "spawn Jelly at spawn-1"). The game's classes are
 * read by their type and their public fields; a type this does not know is told by its name, with the fields that say most about it.
 */
final class Logic {
    private Logic() {
    }

    /** One line of what a handler does: how deep it is (0 = straight under the handler), whether it is a condition, and the words. */
    static final class Line {
        final int depth;
        final Kind kind;
        final String text;
        /** A send to tagged things: the signal and the tag (null for any other step). */
        final String signal, tag;

        Line(int depth, Kind kind, String text) {
            this(depth, kind, text, null, null);
        }

        Line(int depth, Kind kind, String text, String signal, String tag) {
            this.signal = signal;
            this.tag = tag;
            this.depth = depth;
            this.kind = kind;
            // each step reads as a sentence: it starts with a capital
            this.text = text == null || text.isEmpty() ? "" : Character.toUpperCase(text.charAt(0)) + text.substring(1);
        }
    }

    enum Kind {
        DO, IF, ELSE, WAIT, SIGNAL, SPAWN, VARIABLE, HARM, RANDOM
    }

    // ---- the handler: when ----

    /** "When it receives “open”", "Every 2 s", "When something enters it" ... */
    static String when(HandlerConfig h) {
        if (h == null) return "Never";
        String n = h.getClass().getSimpleName();
        switch (n) {
            case "Signal":
                return "When it receives “" + str(field(h, "name")) + "”";
            case "SignalStart":
                return "When “" + str(field(h, "name")) + "” starts";
            case "SignalStop":
                return "When “" + str(field(h, "name")) + "” stops";
            case "Startup":
                return "When the level starts";
            case "Shutdown":
                return "When it is removed";
            case "Tick":
                return "Every moment";
            case "Timer":
            case "WarnTimer": {
                Object limit = field(h, "limit");
                String times = limit instanceof Integer && (Integer) limit > 0 ? ", " + limit + " times" : "";
                return "Every " + seconds(field(h, "interval")) + times;
            }
            case "Intersection":
                return "While something touches it";
            case "IntersectionStart":
                return "When something enters it";
            case "IntersectionStop":
                return "When something leaves it";
            case "ThresholdIntersectionCount":
                return "When " + num(field(h, "threshold")) + " or more things are in it";
            case "OneTimeIntersection":
                return "The first time something enters it";
            case "IdleIntersection":
                return "When something stays in it";
            case "VariableChanged":
                return "When a variable changes";
            case "HealthChanged":
                return "When its health changes";
            case "Damage":
                return "When it is hit";
            case "TrapState":
                return "When the trap changes";
            case "None":
                return "Never (no trigger)";
            default:
                return "On " + words(n);
        }
    }

    /** The action a handler runs (null when it has none). */
    static ActionConfig action(HandlerConfig h) {
        return h instanceof HandlerConfig.ActionHandlerConfig ? ((HandlerConfig.ActionHandlerConfig) h).action : null;
    }

    /** The condition a handler checks before it runs (an intersection's "only for ..."), as words, or null. */
    static String only(HandlerConfig h) {
        Object c = field(h, "condition");
        return c instanceof ConditionConfig ? condition((ConditionConfig) c) : null;
    }

    // ---- actions: do ----

    /** What an action does, a line for each step, conditions and branches indented. */
    static List<Line> does(ActionConfig a) {
        List<Line> out = new ArrayList<>();
        add(out, a, 0);
        return out;
    }

    private static void add(List<Line> out, ActionConfig a, int d) {
        if (a == null) {
            out.add(new Line(d, Kind.DO, "do nothing"));
            return;
        }
        if (d > 8) {
            out.add(new Line(d, Kind.DO, "..."));
            return;
        }
        String n = a.getClass().getSimpleName();
        switch (n) {
            case "None":
                out.add(new Line(d, Kind.DO, "do nothing"));
                return;
            case "Compound": {
                Object[] list = (Object[]) field(a, "actions");
                if (list == null || list.length == 0) out.add(new Line(d, Kind.DO, "do nothing"));
                else for (Object o : list) add(out, (ActionConfig) o, d);
                return;
            }
            case "Conditional": {
                out.add(new Line(d, Kind.IF, ifLine(condition((ConditionConfig) field(a, "condition")))));
                add(out, (ActionConfig) field(a, "action"), d + 1);
                ActionConfig e = (ActionConfig) field(a, "elseAction");
                if (e != null && !e.getClass().getSimpleName().equals("None")) {
                    out.add(new Line(d, Kind.ELSE, "otherwise:"));
                    add(out, e, d + 1);
                }
                return;
            }
            case "Switch": {
                Object[] cases = (Object[]) field(a, "cases");
                if (cases != null) for (Object c : cases) {
                    out.add(new Line(d, Kind.IF, ifLine(condition((ConditionConfig) field(c, "condition")))));
                    add(out, (ActionConfig) field(c, "action"), d + 1);
                }
                ActionConfig def = (ActionConfig) field(a, "defaultAction");
                if (def != null && !def.getClass().getSimpleName().equals("None")) {
                    out.add(new Line(d, Kind.ELSE, "otherwise:"));
                    add(out, def, d + 1);
                }
                return;
            }
            case "ExpressionSwitch": {
                Object[] cases = (Object[]) field(a, "cases");
                out.add(new Line(d, Kind.IF, "depending on a value (" + (cases == null ? 0 : cases.length) + (cases != null && cases.length == 1 ? " case):" : " cases):")));
                if (cases != null) for (Object c : cases) add(out, (ActionConfig) field(c, "action"), d + 1);
                return;
            }
            case "Random": {
                Object[] list = (Object[]) field(a, "actions");
                out.add(new Line(d, Kind.RANDOM, "do one of these at random:"));
                if (list != null) for (Object w : list) add(out, (ActionConfig) field(w, "action"), d + 1);
                return;
            }
            case "Delayed":
                out.add(new Line(d, Kind.WAIT, "wait " + ms(field(a, "delay")) + (num0(field(a, "variance")) ? "" : " (up to " + ms(field(a, "variance")) + " more)") + ", then:"));
                add(out, (ActionConfig) field(a, "action"), d + 1);
                return;
            case "TargetedAction":
                out.add(new Line(d, Kind.DO, "for " + target((TargetConfig) field(a, "target")) + ":"));
                add(out, (ActionConfig) field(a, "action"), d + 1);
                return;
            case "Signal":
                TargetConfig to = (TargetConfig) field(a, "target");
                String toTag = to != null && to.getClass().getSimpleName().equals("Tagged") ? str(field(to, "tag")) : null;
                out.add(new Line(d, Kind.SIGNAL, "send “" + str(field(a, "name")) + "” to " + target(to), str(field(a, "name")), toTag));
                return;
            case "SpawnActor":
            case "SpawnRotatedActor":
            case "SpawnFacingActor":
            case "SpawnTransformedActor":
            case "SpawnRandomTranslatedActor":
                out.add(new Line(d, Kind.SPAWN, "spawn " + ref(field(a, "actor")) + " at " + target((TargetConfig) field(a, "location"))));
                return;
            case "SetVariable":
                out.add(new Line(d, Kind.VARIABLE, "set “" + str(field(a, "name")) + "” of " + target((TargetConfig) field(a, "target")) + " to " + expr(field(a, "value"))));
                return;
            case "StartTimer":
                out.add(new Line(d, Kind.WAIT, "start a timer" + named(a)));
                return;
            case "StopTimer":
                out.add(new Line(d, Kind.WAIT, "stop a timer" + named(a)));
                return;
            case "DestroyActor":
                out.add(new Line(d, Kind.HARM, "remove " + target((TargetConfig) field(a, "target"))));
                return;
            case "Heal":
                out.add(new Line(d, Kind.DO, "heal " + target((TargetConfig) field(a, "target")) + amount(a)));
                return;
            case "ClearStatus":
                out.add(new Line(d, Kind.DO, "clear the status of " + target((TargetConfig) field(a, "target"))));
                return;
            case "DamageTarget":
            case "DamageTargetFromPoint":
                out.add(new Line(d, Kind.HARM, "damage " + target((TargetConfig) field(a, "target")) + amount(a)));
                return;
            case "DamageRegion":
            case "DamageRegionFromPoint":
                out.add(new Line(d, Kind.HARM, "damage everything in an area" + amount(a)));
                return;
            default:
                out.add(new Line(d, Kind.DO, words(n).toLowerCase(Locale.ROOT) + brief(a)));
        }
    }

    // ---- conditions: if ----

    static String condition(ConditionConfig c) {
        if (c == null) return "always";
        String n = c.getClass().getSimpleName();
        boolean not = false; // the game has no "not" flag on these (its jar's "all" asks that every target match); Not wraps a condition instead
        switch (n) {
            case "Always":
                return "always";
            case "Tagged":
                return target((TargetConfig) field(c, "target")) + (not ? " is not" : " is") + " tagged “" + str(field(c, "tag")) + "”";
            case "InstanceOf":
                return target((TargetConfig) field(c, "target")) + (not ? " is not" : " is") + " a " + shortClass(str(field(c, "logicClass")));
            case "Random":
                return "a random roll succeeds (" + Math.round(100 * fl(field(c, "probability"))) + "% chance)";
            case "Limit":
                return "it has run fewer than " + num(field(c, "limit")) + " times so far";
            case "Cooldown":
                { String t = ms(field(c, "time")); return "at least " + t + (t.equals("1 second") ? " has" : " have") + " passed since the last time"; }
            case "DistanceWithin":
                return target((TargetConfig) field(c, "first")) + " is " + num(field(c, "minimum")) + " to " + num(field(c, "maximum")) + " tiles from " + target((TargetConfig) field(c, "second"));
            case "Intersecting":
                return "two areas overlap";
            case "IntersectsScene":
                return "an area touches the level";
            case "All":
            case "Any": {
                Object[] list = (Object[]) field(c, "conditions");
                List<String> parts = new ArrayList<>();
                if (list != null) for (Object o : list) parts.add(condition((ConditionConfig) o));
                return parts.isEmpty() ? (n.equals("All") ? "always" : "never") : "(" + String.join(n.equals("All") ? " and " : " or ", parts) + ")";
            }
            case "Not":
                return "not " + condition((ConditionConfig) field(c, "condition"));
            case "Action":
                return "an action succeeds";
            case "Health":
                return "the health of " + target((TargetConfig) field(c, "target")) + " is in range";
            case "HasLift":
                return target((TargetConfig) field(c, "target")) + " has a lift";
            case "HasPartyMemory":
                return "the party remembers it";
            default:
                // the all/any and not of the game are classes with plain names in some builds
                if (field(c, "conditions") instanceof Object[]) {
                    Object[] list = (Object[]) field(c, "conditions");
                    List<String> parts = new ArrayList<>();
                    for (Object o : list) parts.add(condition((ConditionConfig) o));
                    return "(" + String.join(n.toLowerCase(Locale.ROOT).contains("any") ? " or " : " and ", parts) + ")";
                }
                if (field(c, "condition") instanceof ConditionConfig) return "not " + condition((ConditionConfig) field(c, "condition"));
                return words(n).toLowerCase(Locale.ROOT) + brief(c);
        }
    }

    // ---- targets: who ----

    static String target(TargetConfig t) {
        if (t == null) return "nothing";
        String n = t.getClass().getSimpleName();
        switch (n) {
            case "Source":
                return "itself";
            case "Activator":
                return "the activator";
            case "ActivatorOf":
                return "the activator of " + target((TargetConfig) field(t, "target"));
            case "UltimateSource":
                return "the one behind it";
            case "Tagged":
                return "“" + str(field(t, "tag")) + "”";
            case "InstanceOf":
                return "every " + shortClass(str(field(t, "logicClass")));
            case "Intersecting":
                return "what is in an area";
            case "RandomSubset":
                return num(field(t, "size")) + " at random of " + target((TargetConfig) field(t, "target"));
            case "NearestSubset":
                return "the nearest " + num(field(t, "size")) + " of " + target((TargetConfig) field(t, "target"));
            case "FarthestSubset":
                return "the farthest " + num(field(t, "size")) + " of " + target((TargetConfig) field(t, "target"));
            case "Conditional":
                return target((TargetConfig) field(t, "target")) + " if " + condition((ConditionConfig) field(t, "condition"));
            case "Compound": {
                Object[] list = (Object[]) field(t, "targets");
                List<String> parts = new ArrayList<>();
                if (list != null) for (Object o : list) parts.add(target((TargetConfig) o));
                return parts.isEmpty() ? "nothing" : String.join(" and ", parts);
            }
            case "Excluding":
                return target((TargetConfig) field(t, "target")) + " except " + target((TargetConfig) field(t, "excluding"));
            case "Randomized":
                return target((TargetConfig) field(t, "target")) + " (in random order)";
            case "LowestHealth":
                return "the weakest of " + target((TargetConfig) field(t, "target"));
            case "HighestHealth":
                return "the strongest of " + target((TargetConfig) field(t, "target"));
            case "TeamMembers":
                return "the team";
            default:
                return words(n).toLowerCase(Locale.ROOT);
        }
    }

    // ---- the words ----

    /** "SpawnRotatedActor" → "Spawn rotated actor". */
    static String words(String camel) {
        String s = camel.replaceAll("Config(Impl)?$", "").replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z])([A-Z][a-z])", "$1 $2");
        if (s.isEmpty()) return camel;
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    /** The simple fields of an object that say what it is (a name, a tag, a number), as " (name x, tag y)". */
    private static String brief(Object o) {
        List<String> parts = new ArrayList<>();
        for (Field f : o.getClass().getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            Object v;
            try {
                v = f.get(o);
            } catch (IllegalAccessException e) {
                continue;
            }
            if (v instanceof String && !((String) v).isEmpty()) parts.add(f.getName() + " “" + v + "”");
            else if (v instanceof ConfigReference) parts.add(ref(v));
            else if (v instanceof TargetConfig) parts.add("on " + target((TargetConfig) v));
            if (parts.size() >= 3) break;
        }
        return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
    }

    private static String amount(Object a) {
        Object v = field(a, "amount");
        if (v == null) v = field(a, "damage");
        return v instanceof Number ? " by " + num(v) : "";
    }

    private static String named(Object a) {
        Object v = field(a, "name");
        return v instanceof String && !((String) v).isEmpty() ? " “" + v + "”" : "";
    }

    private static String expr(Object e) {
        if (e == null) return "nothing";
        Object v = field(e, "value");
        if (v != null && !(v instanceof Object[])) return String.valueOf(v);
        Object s = field(e, "expression");
        if (s instanceof String) return (String) s;
        return "a value";
    }

    static String ref(Object r) {
        if (!(r instanceof ConfigReference)) return "nothing";
        String name = ((ConfigReference<?>) r).getName();
        if (name == null) return "nothing";
        int i = name.lastIndexOf('/');
        return i >= 0 ? name.substring(i + 1) : name;
    }

    private static String shortClass(String c) {
        if (c == null) return "thing";
        int i = Math.max(c.lastIndexOf('.'), c.lastIndexOf('$'));
        return words(i >= 0 ? c.substring(i + 1) : c).toLowerCase(Locale.ROOT);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static float fl(Object o) {
        return o instanceof Number ? ((Number) o).floatValue() : 0f;
    }

    private static String num(Object o) {
        if (!(o instanceof Number)) return "?";
        double v = ((Number) o).doubleValue();
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "");
    }

    private static boolean num0(Object o) {
        return !(o instanceof Number) || ((Number) o).doubleValue() == 0;
    }

    /** Milliseconds as seconds: "1.5 s". */
    private static String ms(Object o) {
        if (!(o instanceof Number)) return "?";
        return seconds(((Number) o).doubleValue() / 1000.0);
    }

    /** A time in seconds, in words: "1 second", "2.5 seconds". */
    private static String seconds(Object o) {
        if (!(o instanceof Number)) return "?";
        double v = ((Number) o).doubleValue();
        return num(v) + (v == 1 ? " second" : " seconds");
    }

    /** The line of a condition: "if ...", or "always" when it always holds. */
    private static String ifLine(String condition) {
        return condition.equals("always") ? "always:" : "if " + condition + ":";
    }

    /** A public field of the object, found by name in it or above it; null when it has none. */
    static Object field(Object o, String name) {
        if (o == null) return null;
        try {
            Field f = o.getClass().getField(name);
            return f.get(o);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            return null;
        }
    }
}
