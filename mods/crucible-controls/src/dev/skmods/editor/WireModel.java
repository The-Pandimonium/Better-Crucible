package dev.skmods.editor;

import com.threerings.config.ArgumentMap;
import com.threerings.config.ConfigManager;
import com.threerings.config.ConfigReference;
import com.threerings.config.ManagedConfig;
import com.threerings.config.Parameter;
import com.threerings.config.ParameterizedConfig;
import com.threerings.tudey.config.ActionConfig;
import com.threerings.tudey.config.HandlerConfig;
import com.threerings.tudey.config.TagConfig;
import com.threerings.tudey.config.TargetConfig;
import com.threerings.tudey.data.TudeySceneModel;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the Wire tool knows about wiring in a scene, apart from any window.
 *
 * <p>How the game wires things. A thing in the scene (a prop, a tile, an area ...) answers to <b>tags</b>. A signal is sent <i>to a tag</i> and is
 * <i>named</i> ({@code open}); the things with that tag that have a handler for that signal react. Nothing here goes by what a parameter is called:
 * a configuration is <i>read</i> for what it is made of. A signal that is sent is an {@code ActionConfig.Signal} (a name, and a target that is a
 * {@code TargetConfig.Tagged}, or several of them); a signal that is heard is a {@code HandlerConfig.Signal}; a tag is a {@code TagConfig}. The
 * configuration of a thing (and of the actors and props it spawns, through their references) is resolved with the arguments the thing has, and
 * walked for these; then each is traced back to the <i>parameters</i> that set it (a parameter says where it writes, as a path through the
 * configuration), so that it can be changed by writing arguments on the thing, the way the editor does.
 *
 * <p>Changes are never made in place: the methods return a {@link Change}, the entries to add and to put in the scene (copies, changed) and those to
 * remove, and the editor applies it as one undoable step.
 */
final class WireModel {
    private WireModel() {
    }

    static final String MARKER = "Handling Marker";

    // ---- entries ----

    /** True when the entry has a configuration at all (anything in the scene that is made of one). */
    static boolean hasConfig(TudeySceneModel.Entry e) {
        try {
            return e != null && e.getReference() != null;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    static ConfigReference<?> ref(TudeySceneModel.Entry e) {
        return e.getReference();
    }

    @SuppressWarnings("unchecked")
    static Class<? extends ManagedConfig> cls(TudeySceneModel.Entry e) {
        return (Class<? extends ManagedConfig>) e.getReferenceType();
    }

    static TudeySceneModel.PlaceableEntry placeable(TudeySceneModel.Entry e) {
        return e instanceof TudeySceneModel.PlaceableEntry && ((TudeySceneModel.PlaceableEntry) e).placeable != null ? (TudeySceneModel.PlaceableEntry) e : null;
    }

    /** What a thing is called to a person: its config's last name ("Pressure Plate"), with where it is. */
    static String describe(TudeySceneModel.Entry e, ConfigManager cfg) {
        TudeySceneModel.PlaceableEntry p = placeable(e);
        String name;
        if (p != null) name = p.placeable.getName();
        else if (hasConfig(e)) name = ref(e).getName();
        else name = String.valueOf(e);
        int i = name.lastIndexOf('/');
        String shortName = i >= 0 && i < name.length() - 1 ? name.substring(i + 1) : name;
        int slash = name.lastIndexOf('/', i - 1);
        if (i > 0 && slash >= 0 && shortName.matches("(?i)(base|parts|trigger.*|[0-9x ]+)")) shortName = name.substring(slash + 1);
        if (e instanceof TudeySceneModel.TileEntry) shortName += " tile";
        else if (e instanceof TudeySceneModel.AreaEntry) shortName += " area";
        else if (e instanceof TudeySceneModel.PathEntry) shortName += " path";
        try {
            com.threerings.math.Vector2f at = cfg == null ? null : e.getTranslation(cfg);
            if (at != null) return shortName + " at (" + Math.round(at.x) + ", " + Math.round(at.y) + ")";
        } catch (RuntimeException ignored) {
            // no position
        }
        return shortName;
    }

    /** What a thing is, in a word for a tag: its config's last name, or the one before when that is a generic part ("Base", "Trigger 3"). */
    static String nameWord(TudeySceneModel.Entry e) {
        String[] parts = ref(e).getName().split("/");
        String word = parts[parts.length - 1];
        for (int i = parts.length - 1; i > 0 && word.toLowerCase().matches("(base|parts|trigger.*|[0-9x ]+|.*\\(.*\\))"); i--) word = parts[i - 1];
        String t = word.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return t.isEmpty() ? "prop" : t;
    }

    /** An entry's key as a word for a tag (a prop's id, or a tile's place: "17-12"). */
    static String keyWord(TudeySceneModel.Entry e) {
        String t = String.valueOf(e.getKey()).replaceAll("[^0-9a-zA-Z]+", "-").replaceAll("^-|-$", "");
        return t.isEmpty() ? "x" : t;
    }

    /** A value in parentheses ("(Door Tag)", "((On))") is a stand-in the game's configs use for "not set": it is never kept as it is. */
    static boolean isPlaceholder(String s) {
        if (s == null) return false;
        String t = s.trim();
        return t.length() >= 2 && t.startsWith("(") && t.endsWith(")");
    }

    static boolean real(String s) {
        return s != null && !s.isEmpty() && !isPlaceholder(s);
    }

    /** The arguments of a reference, created when there are none and {@code create}. */
    static ArgumentMap args(ConfigReference<?> ref, boolean create) {
        ArgumentMap m = ref.getArguments();
        if (m == null && create) {
            m = new ArgumentMap();
            try {
                Field f = ConfigReference.class.getDeclaredField("_arguments");
                f.setAccessible(true);
                f.set(ref, m);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("cannot give the reference arguments: " + ex);
            }
        }
        return m;
    }

    private static Parameter[] params(ManagedConfig c) {
        return c instanceof ParameterizedConfig && ((ParameterizedConfig) c).parameters != null ? ((ParameterizedConfig) c).parameters : new Parameter[0];
    }

    private static String[] pathsOf(Parameter p) {
        return p instanceof Parameter.Direct && ((Parameter.Direct) p).paths != null ? ((Parameter.Direct) p).paths : new String[0];
    }

    // ---- paths into configs ("implementation.handlers[0].action.actor") ----

    private static final Pattern TOKEN = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)|\\[(\\d+)\\]|\\[\"([^\"]*)\"\\]");

    static Object read(Object root, String path) {
        Object cur = root;
        Matcher m = TOKEN.matcher(path);
        while (m.find() && cur != null) {
            if (m.group(1) != null) {
                Field f = field(cur.getClass(), m.group(1));
                if (f == null) return null;
                try {
                    cur = f.get(cur);
                } catch (IllegalAccessException e) {
                    return null;
                }
            } else if (m.group(2) != null) {
                int i = Integer.parseInt(m.group(2));
                if (cur.getClass().isArray()) cur = i < Array.getLength(cur) ? Array.get(cur, i) : null;
                else if (cur instanceof List) cur = i < ((List<?>) cur).size() ? ((List<?>) cur).get(i) : null;
                else return null;
            } else {
                String key = m.group(3);
                if (cur instanceof ConfigReference) cur = ((ConfigReference<?>) cur).getArguments() == null ? null : ((ConfigReference<?>) cur).getArguments().get(key);
                else if (cur instanceof Map) cur = ((Map<?, ?>) cur).get(key);
                else return null;
            }
        }
        return cur;
    }

    /** A field by the name a path gives it: the configuration files spell names with underscores ("state_actions"), the classes in camel case ("stateActions"). */
    private static Field field(Class<?> c, String name) {
        Field f = fieldExact(c, name);
        if (f != null || name.indexOf('_') < 0) return f;
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char ch : name.toCharArray()) {
            if (ch == '_') up = true;
            else {
                sb.append(up ? Character.toUpperCase(ch) : ch);
                up = false;
            }
        }
        return fieldExact(c, sb.toString());
    }

    private static Field fieldExact(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // up one
            }
        }
        return null;
    }

    /** A path cut in front of its last step: where the thing is that the parameter writes into, and what it writes (a field, an array element, an argument). */
    private static final class Split {
        String prefix;
        String field;
        String index;
        String key;
    }

    private static Split split(String path) {
        Matcher m = TOKEN.matcher(path);
        int start = -1;
        String g1 = null, g2 = null, g3 = null;
        while (m.find()) {
            start = m.start();
            g1 = m.group(1);
            g2 = m.group(2);
            g3 = m.group(3);
        }
        if (start < 0) return null;
        Split s = new Split();
        String before = path.substring(0, start);
        s.prefix = before.endsWith(".") ? before.substring(0, before.length() - 1) : before;
        if (g1 != null) s.field = g1;
        else if (g2 != null) s.index = "[" + g2 + "]";
        else s.key = g3;
        return s;
    }

    /** The declared type of what a path ends at (null when it ends at an array element or an argument). */
    private static Class<?> fieldType(Object root, String path) {
        Split s = split(path);
        if (s == null || s.field == null) return null;
        Object holder = s.prefix.isEmpty() ? root : read(root, s.prefix);
        if (holder == null) return null;
        Field f = field(holder.getClass(), s.field);
        return f == null ? null : f.getType();
    }

    // ---- a thing's configuration, read for what it is made of ----

    /** One configuration in the chain from a thing's own to the ones it spawns: the reference, the configuration as written, and as resolved with the arguments. */
    static final class Level {
        final ConfigReference<?> ref;
        final ManagedConfig base, resolved;

        Level(ConfigReference<?> ref, ManagedConfig base, ManagedConfig resolved) {
            this.ref = ref;
            this.base = base;
            this.resolved = resolved;
        }
    }

    /** Something found in a configuration, with the chain of configurations it was reached through and the objects it sits inside. */
    static final class Found {
        final Object node;
        final List<Level> chain;
        final List<Object> trail;

        Found(Object node, List<Level> chain, List<Object> trail) {
            this.node = node;
            this.chain = chain;
            this.trail = trail;
        }

        int level() {
            return chain.size() - 1;
        }
    }

    /** What the walk of one configuration found. */
    static final class Scan {
        final List<Level> root = new ArrayList<>();
        final List<Found> sends = new ArrayList<>();
        final List<Found> tags = new ArrayList<>();
        final List<Found> hears = new ArrayList<>();
        final Set<String> intrinsic = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    }

    private static final Map<Object, Scan> SCANS = new HashMap<>();
    private static ConfigManager scansFor;

    private static final class Key {
        final Class<?> cls;
        final ConfigReference<?> ref;

        Key(Class<?> cls, ConfigReference<?> ref) {
            this.cls = cls;
            this.ref = ref;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key && ((Key) o).cls == cls && ((Key) o).ref.equals(ref);
        }

        @Override
        public int hashCode() {
            return cls.hashCode() * 31 + ref.hashCode();
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Level level(ConfigManager cfg, Class<? extends ManagedConfig> cls, ConfigReference<?> ref) {
        try {
            ManagedConfig base = cfg.getConfig((Class) cls, ref.getName());
            ManagedConfig resolved = cfg.getConfig((Class) cls, (ConfigReference) ref);
            return resolved == null ? null : new Level(ref, base, resolved);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** The configuration of a thing, walked (and remembered: things made from the same configuration with the same arguments share it). */
    static synchronized Scan scan(TudeySceneModel.Entry e, ConfigManager cfg) {
        if (scansFor != cfg) {
            SCANS.clear();
            scansFor = cfg;
        }
        if (!hasConfig(e)) return new Scan();
        Key key = new Key(cls(e), ref(e));
        Scan s = SCANS.get(key);
        if (s != null) return s;
        s = new Scan();
        Level l0 = level(cfg, cls(e), ref(e));
        if (l0 != null) {
            List<Level> chain = new ArrayList<>();
            chain.add(l0);
            s.root.addAll(chain);
            walk(l0.resolved, chain, new ArrayList<>(), cfg, s, new IdentityHashMap<>(), 0);
        }
        SCANS.put(key, s);
        return s;
    }

    private static final int DEPTH = 16;

    private static void walk(Object o, List<Level> chain, List<Object> trail, ConfigManager cfg, Scan out, IdentityHashMap<Object, Boolean> seen, int depth) {
        if (o == null || depth > DEPTH) return;
        Class<?> c = o.getClass();
        // a trap cycle (the "Cycle" a trap tile is given) says it is a trap, whatever configuration it is made from: its logic answers to these signals
        if (o instanceof com.threerings.projectx.dungeon.config.DungeonActorConfig.Trap.Cycle) {
            out.intrinsic.add("RESET");
            out.intrinsic.add("DOWN");
            out.intrinsic.add("UP");
            out.intrinsic.add("toggle");
            return;
        }
        if (c.isPrimitive() || o instanceof String || o instanceof Number || o instanceof Boolean || o instanceof Enum || o instanceof Character) return;
        if (seen.put(o, Boolean.TRUE) != null) return;
        // signals the game's own logic of a kind of actor answers to, which no handler in the config names
        if (o instanceof com.threerings.projectx.dungeon.config.DungeonActorConfig.Door) {
            out.intrinsic.add("open");
            out.intrinsic.add("close");
            out.intrinsic.add("toggle");
        } else if (o instanceof com.threerings.projectx.dungeon.config.DungeonActorConfig.Trap) {
            out.intrinsic.add("RESET");
            out.intrinsic.add("DOWN");
            out.intrinsic.add("UP");
            out.intrinsic.add("toggle");
        }
        if (o instanceof ActionConfig.Signal) out.sends.add(new Found(o, chain, new ArrayList<>(trail)));
        else if (o instanceof TagConfig) out.tags.add(new Found(o, chain, new ArrayList<>(trail)));
        else if (o instanceof HandlerConfig.Signal || o instanceof HandlerConfig.SignalStart || o instanceof HandlerConfig.SignalStop) out.hears.add(new Found(o, chain, new ArrayList<>(trail)));
        if (c.isArray()) {
            if (c.getComponentType().isPrimitive()) return;
            trail.add(o);
            for (int i = 0; i < Array.getLength(o); i++) walk(Array.get(o, i), chain, trail, cfg, out, seen, depth + 1);
            trail.remove(trail.size() - 1);
            return;
        }
        if (o instanceof Collection) {
            trail.add(o);
            for (Object x : (Collection<?>) o) walk(x, chain, trail, cfg, out, seen, depth + 1);
            trail.remove(trail.size() - 1);
            return;
        }
        if (o instanceof ConfigReference) return;
        String name = c.getName();
        if (!(name.startsWith("com.threerings.tudey") || name.startsWith("com.threerings.projectx") || name.startsWith("com.threerings.config"))) return;
        trail.add(o);
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class || Modifier.isTransient(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    if (v instanceof ConfigReference) {
                        Class<? extends ManagedConfig> target = refTarget(f);
                        if (target != null) {
                            Level nl = level(cfg, target, (ConfigReference<?>) v);
                            if (nl != null) {
                                List<Level> deeper = new ArrayList<>(chain);
                                deeper.add(nl);
                                walk(nl.resolved, deeper, new ArrayList<>(), cfg, out, seen, depth + 1);
                            }
                        }
                    } else {
                        walk(v, chain, trail, cfg, out, seen, depth + 1);
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // a field that cannot be read or a reference that does not resolve adds nothing
                }
            }
        }
        trail.remove(trail.size() - 1);
    }

    @SuppressWarnings("unchecked")
    private static Class<? extends ManagedConfig> refTarget(Field f) {
        Type t = f.getGenericType();
        if (t instanceof ParameterizedType) {
            Type[] a = ((ParameterizedType) t).getActualTypeArguments();
            if (a.length == 1 && a[0] instanceof Class && ManagedConfig.class.isAssignableFrom((Class<?>) a[0])) return (Class<? extends ManagedConfig>) a[0];
        }
        return null;
    }

    // ---- tags and signals of a thing ----

    /** The tags a thing answers to: the ones it has in its own right and the ones in its configuration (and the actors it spawns). */
    static List<String> tagsOf(TudeySceneModel.Entry e, ConfigManager cfg) {
        List<String> out = new ArrayList<>();
        if (!hasConfig(e)) return out;
        try {
            String[] own = e.getTags(cfg);
            if (own != null) for (String t : own) if (real(t) && !out.contains(t)) out.add(t);
        } catch (RuntimeException ignored) {
            // no tags of its own
        }
        for (Found f : scan(e, cfg).tags) {
            String[] all = ((TagConfig) f.node).tags;
            if (all != null) for (String t : all) if (real(t) && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** The tag a thing answers to (the first), or null when it has none (or only a stand-in). */
    static String tagOf(TudeySceneModel.Entry e, ConfigManager cfg) {
        List<String> t = tagsOf(e, cfg);
        return t.isEmpty() ? null : t.get(0);
    }

    /** The signals a thing has a handler for, and the ones its kind of logic answers to. */
    static Set<String> signalsOf(TudeySceneModel.Entry e, ConfigManager cfg) {
        Set<String> found = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (!hasConfig(e)) return found;
        Scan s = scan(e, cfg);
        boolean any = false;
        for (Found f : s.hears) {
            String n = heardName(f.node);
            if (real(n)) found.add(n);
            else if (n == null || n.trim().isEmpty()) any = true; // a handler with no name answers every signal
        }
        if (any) found.addAll(Arrays.asList(COMMON));
        found.addAll(s.intrinsic);
        // handlers the thing carries as an argument (a handling marker's)
        for (Slot slot : slots(e, cfg)) if (slot instanceof HandlerSlot) found.add(((HandlerSlot) slot).signalName(e, cfg));
        found.removeIf(x -> !real(x));
        return found;
    }

    /** The signals the game's scenes send most (and a handler with no name answers to): offered whenever a signal is chosen. */
    static final String[] COMMON = {"activate", "next", "open", "close", "toggle", "reset"};

    /** The name of the signal a handler of the signal kinds waits for. */
    static String heardName(Object handler) {
        if (handler instanceof HandlerConfig.Signal) return ((HandlerConfig.Signal) handler).name;
        if (handler instanceof HandlerConfig.SignalStart) return ((HandlerConfig.SignalStart) handler).name;
        if (handler instanceof HandlerConfig.SignalStop) return ((HandlerConfig.SignalStop) handler).name;
        return null;
    }

    /** Every signal the scene sends or listens for by name, with the common ones: what a person can choose from for any target. */
    static Set<String> signalsInScene(TudeySceneModel scene, ConfigManager cfg) {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        out.addAll(Arrays.asList(COMMON));
        for (TudeySceneModel.Entry en : scene.getEntries()) {
            if (!hasConfig(en)) continue;
            try {
                for (Slot s : slots(en, cfg)) for (Hop h : s.allSends(scene, cfg)) if (real(h.signal)) out.add(h.signal);
                for (String n : signalsOf(en, cfg)) if (real(n)) out.add(n);
            } catch (RuntimeException ignored) {
                // a thing that cannot be read adds none
            }
        }
        return out;
    }

    /** True when a thing has anything to do with wiring: a tag (or one to set), a signal it hears or a signal it sends to a tag. */
    static boolean valid(TudeySceneModel.Entry e, ConfigManager cfg) {
        if (!hasConfig(e)) return false;
        try {
            if (!tagsOf(e, cfg).isEmpty()) return true;
            Scan s = scan(e, cfg);
            if (!s.hears.isEmpty() || !s.intrinsic.isEmpty()) return true; // it reacts to a signal
            if (tagControl(e, cfg) != null) return true; // it can be given a tag
            return !slots(e, cfg).isEmpty(); // it sends a signal to a tag
        } catch (RuntimeException ex) {
            return false;
        }
    }

    // ---- parameters that set a thing: where a value can be written ----

    /** One argument to set, at the level of the chain that owns the parameter. */
    static final class Step {
        final String key;
        final Level level;

        Step(String key, Level level) {
            this.key = key;
            this.level = level;
        }
    }

    /** The arguments to write, from the thing's own down: {@code [key]}, or {@code [Actor, (State 0 Tag)]} when the first is a whole reference and the second a key inside it. */
    static final class Control {
        final List<Step> steps;
        /** True when the value is a whole target ({@code TargetConfig}), not a string. */
        final boolean target;

        Control(List<Step> steps, boolean target) {
            this.steps = steps;
            this.target = target;
        }

        boolean sameAs(Control o) {
            if (o == null || o.steps.size() != steps.size() || o.target != target) return false;
            for (int i = 0; i < steps.size(); i++) if (!steps.get(i).key.equals(o.steps.get(i).key)) return false;
            return true;
        }

        /** Writes the value into the arguments of a copy of the thing. */
        void write(TudeySceneModel.Entry copy, Object value) {
            ConfigReference<?> holder = ref(copy);
            for (int i = 0; i < steps.size() - 1; i++) {
                Step s = steps.get(i);
                ArgumentMap a = args(holder, true);
                Object v = a.get(s.key);
                if (!(v instanceof ConfigReference)) {
                    v = defaultRef(s.level, s.key);
                    if (v == null) throw new IllegalStateException("no default for " + s.key);
                    a.put(s.key, v);
                }
                holder = (ConfigReference<?>) v;
            }
            args(holder, true).put(steps.get(steps.size() - 1).key, value);
        }
    }

    /** A copy of the reference a parameter has as its default (without the arguments that only pass the parent's parameters along: "(State 0 Tag)" = "(State 0 Tag)"). */
    private static ConfigReference<?> defaultRef(Level level, String key) {
        for (Parameter p : params(level.base)) {
            if (!key.equals(p.name)) continue;
            for (String path : pathsOf(p)) {
                Object def = read(level.base, path);
                if (!(def instanceof ConfigReference)) continue;
                ConfigReference<?> copy = new ConfigReference<>(((ConfigReference<?>) def).getName());
                ArgumentMap from = ((ConfigReference<?>) def).getArguments();
                if (from != null) {
                    ArgumentMap to = args(copy, true);
                    for (Map.Entry<String, Object> en : from.entrySet()) if (!(en.getValue() instanceof String && isPlaceholder((String) en.getValue()))) to.put(en.getKey(), en.getValue());
                }
                return copy;
            }
        }
        return null;
    }

    /**
     * The parameters that set {@code field} of {@code container} (found in the configuration at chain index {@code at}), as the arguments to write; null
     * when none does (the value is fixed in the configuration). A parameter says where it writes by a path: through the level's own configuration, or
     * into the arguments of a reference to the next level's.
     */
    private static List<Step> trace(List<Level> chain, int from, int at, Object container, String field) {
        if (from >= chain.size()) return null;
        Level level = chain.get(from);
        for (Parameter p : params(level.base)) {
            for (String path : pathsOf(p)) {
                Split s = split(path);
                if (s == null) continue;
                Object holder = s.prefix.isEmpty() ? level.resolved : read(level.resolved, s.prefix);
                if (holder == null) continue;
                if (from == at) {
                    boolean hit = holder == container && ((s.field != null && s.field.equals(field)) || (s.index != null && s.index.equals(field)));
                    if (hit) {
                        List<Step> out = new ArrayList<>();
                        out.add(new Step(p.name, level));
                        return out;
                    }
                } else {
                    // the path may go through more than one level's reference on its way ("placeable[\"Actor\"][\"(Tag)\"]" reaches the reference two levels down)
                    for (int j = from + 1; j <= at; j++) {
                        Object next = chain.get(j).ref;
                        if (s.key != null && sameRef(holder, next)) {
                            // the parameter passes its value on as an argument of that level's reference: that level's parameter of that name does the rest
                            List<Step> sub = trace(chain, j, at, container, field);
                            if (sub != null && sub.get(0).key.equals(s.key)) {
                                // (when that parameter is itself a whole reference, what is written goes into its arguments: the steps below it stay)
                                List<Step> out = new ArrayList<>();
                                out.add(new Step(p.name, level));
                                out.addAll(sub.subList(1, sub.size()));
                                return out;
                            }
                        } else if (s.field != null && sameRef(read(level.resolved, path), next)) {
                            // the parameter is the whole reference: what is written goes into its arguments
                            List<Step> sub = trace(chain, j, at, container, field);
                            if (sub != null) {
                                List<Step> out = new ArrayList<>();
                                out.add(new Step(p.name, level));
                                out.addAll(sub);
                                return out;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /** The same reference: resolving a configuration copies the references in it, so the one a path reaches and the one the walk found are equal, not identical. */
    private static boolean sameRef(Object a, Object b) {
        return a == b || (a instanceof ConfigReference && b instanceof ConfigReference && a.equals(b));
    }

    private static Control control(Found f, Object container, String field, boolean target) {
        List<Step> steps = trace(f.chain, 0, f.level(), container, field);
        return steps == null ? null : new Control(steps, target);
    }

    /** The control of the tag a thing answers to (its first {@code TagConfig}'s first tag), or null when it has none to set. */
    static Control tagControl(TudeySceneModel.Entry e, ConfigManager cfg) {
        for (Found f : scan(e, cfg).tags) {
            TagConfig t = (TagConfig) f.node;
            if (t.tags == null) continue;
            Control c = control(f, t.tags, "[0]", false);
            if (c != null) return c;
        }
        return null;
    }

    // ---- actions: the signals inside them ----

    static boolean isMarker(TudeySceneModel.Entry e) {
        return hasConfig(e) && MARKER.equals(ref(e).getName());
    }

    /** One thing a connection does: sends this signal to the things with this tag. */
    static final class Hop {
        final String signal, tag;
        /** The timer of the connection: how long after the signal would have gone it is sent, and by how much that can vary (milliseconds); 0 for none. */
        final int delay, variance;
        /** It was written inside a delay of no time at all: that stays around it (it makes it run after what the action does before it). */
        final boolean wrap;

        Hop(String signal, String tag) {
            this(signal, tag, 0, 0, false);
        }

        Hop(String signal, String tag, int delay, int variance) {
            this(signal, tag, delay, variance, false);
        }

        Hop(String signal, String tag, int delay, int variance, boolean wrap) {
            this.signal = signal;
            this.tag = tag;
            this.delay = Math.max(0, delay);
            this.variance = Math.max(0, variance);
            this.wrap = wrap;
        }

        /** The same connection with this timer (0 and 0 take it away). */
        Hop withTimer(int delay, int variance) {
            return new Hop(signal, tag, delay, variance, false);
        }

        boolean timed() {
            return delay > 0 || variance > 0;
        }

        /** The timer in words ("after 2.5 s, up to 0.5 s more"), or an empty text. */
        String timerText() {
            if (!timed()) return "";
            return "after " + seconds(delay) + " s" + (variance > 0 ? ", up to " + seconds(variance) + " s more" : "");
        }

        private static String seconds(int ms) {
            String t = String.format(java.util.Locale.ROOT, "%.2f", ms / 1000.0);
            return t.replaceAll("0+$", "").replaceAll("\\.$", "");
        }

        boolean same(Hop o) {
            return o != null && signal.equalsIgnoreCase(o.signal) && tag.equals(o.tag);
        }
    }

    /** What an action does when it only sends signals to tagged things; null when it does anything else. */
    static List<Hop> hops(ActionConfig a) {
        List<Hop> hops = new ArrayList<>();
        List<ActionConfig> others = new ArrayList<>();
        scan(a, hops, others);
        return others.isEmpty() ? hops : null;
    }

    /** Splits an action into the signals it sends to tags (one hop per tag) and everything else it does. */
    static void scan(ActionConfig a, List<Hop> hops, List<ActionConfig> others) {
        if (a == null) return;
        if (a instanceof ActionConfig.Signal) {
            ActionConfig.Signal s = (ActionConfig.Signal) a;
            List<Hop> mine = new ArrayList<>();
            if (s.name != null && tags(s.target, s.name, mine)) hops.addAll(mine);
            else others.add(a);
        } else if (a instanceof ActionConfig.Compound && !((ActionConfig.Compound) a).stopOnFailure) {
            ActionConfig[] all = ((ActionConfig.Compound) a).actions;
            if (all != null) for (ActionConfig x : all) scan(x, hops, others);
        } else if (a instanceof ActionConfig.Delayed) {
            // a delay around signals is a timer on each of them (whatever else it holds stays as it is)
            ActionConfig.Delayed dl = (ActionConfig.Delayed) a;
            List<Hop> inner = dl.action == null ? null : hops(dl.action);
            if (inner != null && !inner.isEmpty()) for (Hop h : inner) hops.add(new Hop(h.signal, h.tag, h.delay + dl.delay, h.variance + dl.variance, true));
            else others.add(a);
        } else {
            others.add(a);
        }
    }

    private static boolean tags(TargetConfig t, String signal, List<Hop> out) {
        if (t instanceof TargetConfig.Tagged) {
            out.add(new Hop(signal, ((TargetConfig.Tagged) t).tag));
            return true;
        }
        if (t instanceof TargetConfig.Compound) {
            TargetConfig[] all = ((TargetConfig.Compound) t).targets;
            if (all == null) return true;
            for (TargetConfig x : all) if (!tags(x, signal, out)) return false;
            return true;
        }
        return false;
    }

    /**
     * The one action a wrapper action (a delayed one, a conditional one ...) holds: an action with a single field of type {@code ActionConfig}. The
     * Start Up Trigger's action is a delay around the signals, say; the signals are in it, and the delay stays.
     */
    private static Field wrapped(ActionConfig a) {
        if (a == null || a instanceof ActionConfig.Signal || a instanceof ActionConfig.Compound || a instanceof ActionConfig.Delayed) return null;
        Field found = null;
        for (Class<?> k = a.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !ActionConfig.class.isAssignableFrom(f.getType())) continue;
                if (found != null) return null;
                f.setAccessible(true);
                found = f;
            }
        }
        return found;
    }

    /** Like {@link #scan}, but through the wrappers at the root of the action: what they hold is what is read. */
    static void scanRoot(ActionConfig a, List<Hop> hops, List<ActionConfig> others) {
        Field w = wrapped(a);
        if (w != null) {
            try {
                scanRoot((ActionConfig) w.get(a), hops, others);
                return;
            } catch (IllegalAccessException ignored) {
                // read it as it is
            }
        }
        scan(a, hops, others);
    }

    /** The action with these signals as the ones it sends, and the rest of it as it was: a wrapper at the root stays around what it holds. */
    static ActionConfig rewrite(ActionConfig a, List<Hop> hops) {
        Field w = wrapped(a);
        if (w != null) {
            try {
                ActionConfig inner = (ActionConfig) w.get(a);
                ActionConfig copy = (ActionConfig) a.clone();
                w.set(copy, rewrite(inner, hops));
                return copy;
            } catch (IllegalAccessException ignored) {
                // write it without the wrapper's care
            }
        }
        List<ActionConfig> others = new ArrayList<>();
        scan(a, new ArrayList<>(), others);
        ActionConfig built = build(others, hops);
        return built == null ? emptyAction() : built;
    }

    /** An action that does what {@code others} do and sends these signals (one action per hop, so each can be changed on its own). */
    static ActionConfig build(List<ActionConfig> others, List<Hop> hops) {
        List<ActionConfig> all = new ArrayList<>(others);
        for (Hop h : hops) {
            ActionConfig.Signal s = new ActionConfig.Signal();
            s.name = h.signal;
            TargetConfig.Tagged t = new TargetConfig.Tagged();
            t.tag = h.tag;
            s.target = t;
            if (h.timed() || h.wrap) {
                ActionConfig.Delayed dl = new ActionConfig.Delayed();
                dl.delay = h.delay;
                dl.variance = h.variance;
                dl.action = s;
                all.add(dl);
            } else {
                all.add(s);
            }
        }
        if (all.size() == 1) return all.get(0);
        ActionConfig.Compound c = new ActionConfig.Compound();
        c.actions = all.toArray(new ActionConfig[0]);
        return c;
    }

    static ActionConfig emptyAction() {
        ActionConfig.Compound c = new ActionConfig.Compound();
        c.actions = new ActionConfig[0];
        return c;
    }

    // ---- change ----

    /** A change to the scene: entries to add, copies of entries with their new values, and the keys of entries to remove. */
    static final class Change {
        final List<TudeySceneModel.Entry> added = new ArrayList<>();
        final List<TudeySceneModel.Entry> updated = new ArrayList<>();
        final List<Object> removed = new ArrayList<>();
        /** What was done, for the status line. */
        final List<String> notes = new ArrayList<>();
        /** The tag of what the change made, when it made one thing to go on with (a new logic marker). */
        String tag;

        boolean isEmpty() {
            return added.isEmpty() && updated.isEmpty() && removed.isEmpty();
        }
    }

    static TudeySceneModel.Entry copyIn(Change change, TudeySceneModel.Entry original) {
        for (TudeySceneModel.Entry u : change.updated) if (u.getKey().equals(original.getKey())) return u;
        TudeySceneModel.Entry c = (TudeySceneModel.Entry) original.clone();
        change.updated.add(c);
        return c;
    }

    /** Adds the entries and changes of one change to another (the later change wins on the same entry). */
    static void merge(Change into, Change other) {
        into.added.addAll(other.added);
        for (TudeySceneModel.Entry u : other.updated) {
            into.updated.removeIf(x -> x.getKey().equals(u.getKey()));
            into.updated.add(u);
        }
        into.removed.addAll(other.removed);
        into.notes.addAll(other.notes);
    }

    // ---- markers and the paths through them ----

    /** The handling marker that answers to this tag, or null. */
    static TudeySceneModel.Entry markerOf(TudeySceneModel scene, ConfigManager cfg, String tag) {
        if (tag == null || tag.isEmpty()) return null;
        TudeySceneModel.Entry found = null;
        for (TudeySceneModel.Entry en : scene.getEntries()) {
            if (!hasConfig(en)) continue;
            if (isMarker(en)) {
                if (found == null && tag.equals(tagOf(en, cfg))) found = en;
            } else if (tagsOf(en, cfg).contains(tag)) {
                return null; // a marker that shares a thing's tag listens to what the thing is told: it is not the thing, nor a relay to it
            }
        }
        return found;
    }

    // ---- slots: the places where a thing sends signals ----

    /** One connection of a slot, as shown. */
    static final class Link {
        final Hop hop;
        /** What it goes through (a handling marker, as text), or null when it goes straight to its targets. */
        final String via;
        /** How many other slots send through the same marker handler (changing this connection changes theirs too). */
        final int sharedWith;

        /** Where in its action it is sent, when that is inside a choice (a random roll, an if or its otherwise, a switch): shown, not changed here. */
        final String branch;

        Link(Hop hop, String via, int sharedWith) {
            this(hop, via, sharedWith, null);
        }

        Link(Hop hop, String via, int sharedWith, String branch) {
            this.hop = hop;
            this.via = via;
            this.sharedWith = sharedWith;
            this.branch = branch;
        }
    }

    /** A signal sent inside a choice of an action: the hop, and in words where. */
    record Branched(Hop hop, String where) {
    }

    /** The signals an action sends inside its choices (random rolls, ifs and otherwises, switches): those its plain sends leave out. */
    static List<Branched> branched(ActionConfig a) {
        List<Branched> out = new ArrayList<>();
        List<ActionConfig> others = new ArrayList<>();
        scanRoot(a, new ArrayList<>(), others);
        for (ActionConfig o : others) inside(o, null, 0, 0, out, 0);
        return out;
    }

    private static void inside(ActionConfig a, String where, int delay, int variance, List<Branched> out, int depth) {
        if (a == null || depth > DEPTH) return;
        if (a instanceof ActionConfig.Signal s) {
            List<Hop> mine = new ArrayList<>();
            if (s.name != null && tags(s.target, s.name, mine)) for (Hop h : mine) if (real(h.tag) && real(h.signal)) out.add(new Branched(new Hop(h.signal, h.tag, delay, variance), where == null ? "inside its action" : where));
            return;
        }
        if (a instanceof ActionConfig.Compound c) {
            if (c.actions != null) for (ActionConfig x : c.actions) inside(x, where, delay, variance, out, depth + 1);
            return;
        }
        if (a instanceof ActionConfig.Delayed d) {
            inside(d.action, where, delay + d.delay, variance + d.variance, out, depth + 1);
            return;
        }
        if (a instanceof ActionConfig.Conditional c) {
            String cond = Logic.condition(c.condition);
            inside(c.action, "if " + cond, delay, variance, out, depth + 1);
            inside(c.elseAction, "otherwise", delay, variance, out, depth + 1);
            return;
        }
        if (a instanceof ActionConfig.Random r) {
            float total = 0;
            if (r.actions != null) for (ActionConfig.WeightedAction w : r.actions) total += w.weight;
            if (r.actions != null) for (ActionConfig.WeightedAction w : r.actions)
                inside(w.action, "random pick (" + Math.round(total <= 0 ? 0 : 100 * w.weight / total) + "%)", delay, variance, out, depth + 1);
            return;
        }
        // any other action holding actions (a switch's cases, an action on other targets ...): what it holds, as one of its branches
        String kind = Logic.words(a.getClass().getSimpleName());
        for (Class<?> k = a.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(a);
                    String w = where != null ? where : "in its " + kind.toLowerCase(java.util.Locale.ROOT);
                    if (v instanceof ActionConfig x) inside(x, w, delay, variance, out, depth + 1);
                    else if (v instanceof Object[] arr) for (Object e : arr) {
                        if (e instanceof ActionConfig x) inside(x, w, delay, variance, out, depth + 1);
                        else if (e != null && !(e instanceof String)) for (Field g : e.getClass().getFields()) if (ActionConfig.class.isAssignableFrom(g.getType())) inside((ActionConfig) g.get(e), w, delay, variance, out, depth + 1);
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // what cannot be read sends nothing
                }
            }
        }
    }

    /** What a person picks to connect to: a thing (with the tag it answers to) and the signal to send it. */
    static final class Target {
        final TudeySceneModel.Entry entry;
        final String tag, signal;

        Target(TudeySceneModel.Entry entry, String tag, String signal) {
            this.entry = entry;
            this.tag = tag;
            this.signal = signal;
        }

        Hop hop() {
            return new Hop(signal, tag);
        }
    }

    /**
     * A place where a thing sends signals: a signal action whose name and tag parameters can be set, a handler of a handling marker (what it does when
     * it hears a signal, or at start up), the action of a trigger, or a signal fixed in a configuration (shown, not changed). Each has a list of
     * connections that can be added to, changed and removed one by one; {@link #set} writes the whole list back in the way that takes the fewest parts.
     */
    abstract static class Slot {
        final Object ownerKey;
        final String label;

        Slot(Object ownerKey, String label) {
            this.ownerKey = ownerKey;
            this.label = label;
        }

        /** What to call it (a switch's outputs are told apart by name, so two of the same label get a number). */
        String title() {
            return label;
        }

        /** The same slot of the same thing (the label says which). */
        boolean is(Slot o) {
            return o != null && ownerKey.equals(o.ownerKey) && label.equals(o.label);
        }

        abstract List<Link> links(TudeySceneModel scene, ConfigManager cfg);

        /** The signals it sends itself (not through a marker it points at), for finding who else uses a path. */
        abstract List<Hop> sends(TudeySceneModel scene, ConfigManager cfg);

        /** What it does besides sending signals, as text (null when nothing). */
        String other(TudeySceneModel scene, ConfigManager cfg) {
            return null;
        }

        /** Makes the slot send exactly these, in the change. */
        abstract void set(TudeySceneModel scene, ConfigManager cfg, List<Hop> hops, Change change);

        boolean removable() {
            return false;
        }

        /** False for what is fixed in a configuration. */
        boolean editable() {
            return true;
        }

        /** The handling marker the slot's connections go through, or null. */
        TudeySceneModel.Entry relay(TudeySceneModel scene, ConfigManager cfg) {
            return null;
        }

        /** Its connections that can be changed here (those inside a choice of its action are not). */
        List<Hop> hops(TudeySceneModel scene, ConfigManager cfg) {
            List<Hop> out = new ArrayList<>();
            for (Link l : links(scene, cfg)) if (l.branch == null) out.add(l.hop);
            return out;
        }

        /** The signals it sends inside the choices of its action (none for most). */
        List<Branched> branched(TudeySceneModel scene, ConfigManager cfg) {
            return new ArrayList<>();
        }

        /** Everything it sends, its plain sends and those inside choices: who it reaches. */
        List<Hop> allSends(TudeySceneModel scene, ConfigManager cfg) {
            List<Hop> out = new ArrayList<>(sends(scene, cfg));
            for (Branched b : branched(scene, cfg)) out.add(b.hop());
            return out;
        }

        TudeySceneModel.Entry owner(TudeySceneModel scene) {
            return scene.getEntry(ownerKey);
        }
    }

    /** The slots a thing has. */
    static List<Slot> slots(TudeySceneModel.Entry e, ConfigManager cfg) {
        List<Slot> out = new ArrayList<>();
        if (!hasConfig(e)) return out;
        Scan scan = scan(e, cfg);
        if (scan.root.isEmpty()) return out;
        Level l0 = scan.root.get(0);
        // values the thing's own parameters hold whole: a list of handlers, an action
        List<Object> wholes = new ArrayList<>();
        for (Parameter p : params(l0.base)) {
            String[] paths = pathsOf(p);
            if (paths.length == 0) continue;
            Class<?> type = fieldType(l0.resolved, paths[0]);
            Object arg = ref(e).getArguments() == null ? null : ref(e).getArguments().get(p.name);
            Object value = arg != null ? arg : read(l0.base, paths[0]);
            if ((type != null && HandlerConfig[].class.isAssignableFrom(type)) || value instanceof HandlerConfig[]) {
                HandlerConfig[] all = value instanceof HandlerConfig[] ? (HandlerConfig[]) value : new HandlerConfig[0];
                for (int i = 0; i < all.length; i++) if (all[i] instanceof HandlerConfig.ActionHandlerConfig) out.add(new HandlerSlot(e.getKey(), p.name, i, handlerLabel(all[i])));
                wholes.add(read(l0.resolved, paths[0]));
            } else if ((type != null && ActionConfig.class.isAssignableFrom(type)) || value instanceof ActionConfig) {
                out.add(new ParamSlot(e.getKey(), p.name, value instanceof ActionConfig ? (ActionConfig) value : null));
                wholes.add(read(l0.resolved, paths[0]));
            }
        }
        List<ControlSlot> controlled = new ArrayList<>();
        List<Slot> fixed = new ArrayList<>();
        for (Found f : scan.sends) {
            boolean inside = false;
            for (Object w : wholes) if (w != null && (f.node == w || f.trail.stream().anyMatch(t -> t == w))) inside = true;
            if (inside) continue;
            ActionConfig.Signal s = (ActionConfig.Signal) f.node;
            Control nameCtl = control(f, s, "name", false);
            Control tagCtl = null;
            if (s.target instanceof TargetConfig.Tagged) tagCtl = control(f, s.target, "tag", false);
            if (tagCtl == null) tagCtl = control(f, s, "target", true);
            if (nameCtl != null && tagCtl != null) {
                boolean dup = false;
                for (ControlSlot c : controlled) if (c.nameCtl.sameAs(nameCtl) && c.tagCtl.sameAs(tagCtl)) dup = true;
                if (!dup) controlled.add(new ControlSlot(e.getKey(), s, nameCtl, tagCtl));
            } else {
                FixedSlot fs = new FixedSlot(e.getKey(), s, fixed.size() + 1);
                if (!fs.hops.isEmpty()) fixed.add(fs); // a signal sent to nothing a tag names (the activator, itself) is nothing to wire
            }
        }
        for (ControlSlot c : controlled) for (ControlSlot o : controlled) if (o != c && o.tagCtl.sameAs(c.tagCtl)) c.sharedTag = true;
        // controlled ones first (their labels made unique), then handlers and actions, then what is fixed
        Set<String> labels = new LinkedHashSet<>();
        List<Slot> result = new ArrayList<>();
        for (ControlSlot c : controlled) {
            String l = c.label;
            for (int i = 2; !labels.add(l); i++) l = c.label + " " + i;
            c.rename(l);
            result.add(c);
        }
        result.addAll(out);
        result.addAll(fixed);
        return result;
    }

    static String handlerLabel(HandlerConfig h) {
        if (h instanceof HandlerConfig.Signal) return "When it receives “" + ((HandlerConfig.Signal) h).name + "”";
        String n = h.getClass().getSimpleName();
        if (n.equals("Startup")) return "When the scene starts";
        return "On " + n.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase();
    }

    /** How many other slots send this signal to this tag (through a marker's handler, say). */
    static int usersOf(TudeySceneModel scene, ConfigManager cfg, String tag, String signal, Slot except) {
        int n = 0;
        for (TudeySceneModel.Entry en : scene.getEntries()) {
            if (!hasConfig(en)) continue;
            for (Slot s : slots(en, cfg)) {
                if (except != null && except.is(s)) continue;
                for (Hop h : s.sends(scene, cfg)) if (tag.equals(h.tag) && signal.equalsIgnoreCase(h.signal)) {
                    n++;
                    break;
                }
            }
        }
        return n;
    }

    /** True when something other than {@code except} still sends to this tag at all. */
    static boolean tagUsed(TudeySceneModel scene, ConfigManager cfg, String tag, Slot except) {
        for (TudeySceneModel.Entry en : scene.getEntries()) {
            if (!hasConfig(en)) continue;
            for (Slot s : slots(en, cfg)) {
                if (except != null && except.is(s)) continue;
                for (Hop h : s.allSends(scene, cfg)) if (tag.equals(h.tag)) return true;
            }
        }
        return false;
    }

    // ---- the slot kinds ----

    private static String labelOf(String param) {
        String s = param.trim();
        if (s.startsWith("(") && s.endsWith(")")) s = s.substring(1, s.length() - 1).trim();
        String t = s.replaceAll("(?i)\\s*signal\\s*$", "").trim();
        return t.isEmpty() ? "Signal" : t;
    }

    /**
     * A signal action whose name and tag are set by parameters: a switch's output. Several connections go through a handling marker this slot makes
     * and looks after. Some props send their outputs to one shared tag (a pressure plate's On and Off): a tag change then touches the others, so the
     * others are kept working by giving the marker a handler for each of their signals too.
     */
    static final class ControlSlot extends Slot {
        final Control nameCtl, tagCtl;
        final String signal, tag;
        boolean sharedTag;
        private String shown;

        ControlSlot(Object ownerKey, ActionConfig.Signal action, Control nameCtl, Control tagCtl) {
            super(ownerKey, labelOf(nameCtl.steps.get(nameCtl.steps.size() - 1).key));
            this.shown = label;
            this.nameCtl = nameCtl;
            this.tagCtl = tagCtl;
            this.signal = real(action.name) ? action.name : null;
            List<Hop> hs = new ArrayList<>();
            WireModel.tags(action.target, action.name == null ? "" : action.name, hs);
            this.tag = hs.size() == 1 && real(hs.get(0).tag) ? hs.get(0).tag : null;
        }

        void rename(String l) {
            this.shown = l;
        }

        @Override
        String title() {
            return shown;
        }

        @Override
        boolean is(Slot o) {
            return o instanceof ControlSlot && ownerKey.equals(o.ownerKey) && nameCtl.sameAs(((ControlSlot) o).nameCtl);
        }

        boolean connected() {
            return signal != null && tag != null;
        }

        private Hop direct() {
            return connected() ? new Hop(signal, tag) : null;
        }

        @Override
        List<Hop> sends(TudeySceneModel scene, ConfigManager cfg) {
            List<Hop> l = new ArrayList<>();
            if (direct() != null) l.add(direct());
            return l;
        }

        /** The marker and the handler this output goes through, when it goes through a pure relay; else null. */
        private TudeySceneModel.Entry relayWith(TudeySceneModel scene, ConfigManager cfg, List<Hop> into) {
            if (!connected()) return null;
            TudeySceneModel.Entry m = markerOf(scene, cfg, tag);
            if (m == null) return null;
            HandlerSlot h = handlerSlot(m, cfg, signal);
            if (h == null) return null;
            List<Hop> hs = WireModel.hops(h.action(m, cfg));
            if (hs == null) return null;
            if (into != null) into.addAll(hs);
            return m;
        }

        @Override
        TudeySceneModel.Entry relay(TudeySceneModel scene, ConfigManager cfg) {
            return relayWith(scene, cfg, null);
        }

        /** The other outputs of the thing that use the same tag parameter, and are connected. */
        private List<ControlSlot> liveSiblings(TudeySceneModel scene, ConfigManager cfg) {
            List<ControlSlot> l = new ArrayList<>();
            if (!sharedTag) return l;
            TudeySceneModel.Entry o = owner(scene);
            if (o == null) return l;
            for (Slot s : slots(o, cfg)) if (s instanceof ControlSlot && !s.is(this) && ((ControlSlot) s).tagCtl.sameAs(tagCtl) && ((ControlSlot) s).connected()) l.add((ControlSlot) s);
            return l;
        }

        @Override
        List<Link> links(TudeySceneModel scene, ConfigManager cfg) {
            List<Link> l = new ArrayList<>();
            List<Hop> hs = new ArrayList<>();
            TudeySceneModel.Entry m = relayWith(scene, cfg, hs);
            if (m != null) {
                int shared = usersOf(scene, cfg, tag, signal, this);
                for (Hop h : hs) l.add(new Link(h, describe(m, cfg), shared));
            } else if (direct() != null) {
                l.add(new Link(direct(), null, 0));
            }
            return l;
        }

        @Override
        void set(TudeySceneModel scene, ConfigManager cfg, List<Hop> hops, Change change) {
            TudeySceneModel.Entry owner = owner(scene);
            if (owner == null) return;
            List<ControlSlot> sibs = liveSiblings(scene, cfg);
            boolean hasSibs = !sibs.isEmpty();
            TudeySceneModel.Entry m = relayWith(scene, cfg, null);
            int shared = m == null ? 0 : usersOf(scene, cfg, tag, signal, this);
            String oldTag = tag == null ? "" : tag, oldSignal = signal == null ? "" : signal;
            if (hops.isEmpty()) {
                write(change, owner, hasSibs ? oldTag : "", ""); // the others keep the tag
                if (m != null && shared == 0) sweep(scene, cfg, oldTag, oldSignal, this, change);
                return;
            }
            if (m != null) {
                if (hops.size() == 1 && shared == 0 && !hasSibs && !hops.get(0).timed()) {
                    // one connection left: straight to it, and the relay goes
                    write(change, owner, hops.get(0).tag, hops.get(0).signal);
                    sweep(scene, cfg, oldTag, oldSignal, this, change);
                } else {
                    changeHandler(scene, cfg, change, m, handlerSlot(m, cfg, oldSignal), hops);
                    change.notes.add("the path through " + describe(m, cfg) + " now sends " + hops.size() + " signal" + (hops.size() == 1 ? "" : "s") + (shared > 0 ? " (shared with " + shared + " other" + (shared == 1 ? "" : "s") + ")" : ""));
                }
                return;
            }
            if (hops.size() == 1 && !hops.get(0).timed() && (!hasSibs || hops.get(0).tag.equals(oldTag))) {
                write(change, owner, hops.get(0).tag, hops.get(0).signal);
                return;
            }
            // several connections (or one that must not disturb the other outputs sharing the tag): through a handling marker
            String mine = !oldSignal.isEmpty() ? oldSignal : slug(label);
            TudeySceneModel.Entry existing = oldTag.isEmpty() ? null : markerOf(scene, cfg, oldTag);
            if (existing != null && handlerSlot(existing, cfg, mine) == null) {
                // the tag already is a marker's (the others use it): this output gets a handler there
                merge(change, addHandler(scene, cfg, existing, false, mine));
                TudeySceneModel.Entry pending = copyIn(change, existing);
                changeHandler(scene, cfg, change, existing, handlerSlot(pending, cfg, mine), hops);
                write(change, owner, oldTag, mine);
                return;
            }
            String newTag = freshPathTag(scene, cfg, owner, label, change);
            List<String> names = new ArrayList<>();
            List<List<Hop>> lists = new ArrayList<>();
            names.add(mine);
            lists.add(hops);
            for (ControlSlot s : sibs) {
                String n = s.signal;
                if (names.stream().anyMatch(x -> x.equalsIgnoreCase(n))) {
                    change.notes.add("not changed: " + s.title() + " and " + shown + " send the same signal on a shared tag");
                    return;
                }
                names.add(n);
                List<Hop> keep = new ArrayList<>();
                keep.add(new Hop(n, oldTag));
                lists.add(keep);
            }
            change.added.add(newMarker(owner, cfg, newTag, names, lists));
            write(change, owner, newTag, mine);
            change.notes.add("made a handling marker for " + hops.size() + " connections from " + describe(owner, cfg) + " (" + shown + ")");
            if (!sibs.isEmpty()) change.notes.add("the other output" + (sibs.size() == 1 ? "" : "s") + " of it go" + (sibs.size() == 1 ? "es" : "") + " through it too, unchanged");
        }

        private void write(Change change, TudeySceneModel.Entry owner, String tagValue, String signalValue) {
            TudeySceneModel.Entry s = copyIn(change, owner);
            nameCtl.write(s, signalValue);
            if (tagCtl.target) {
                TargetConfig.Tagged t = new TargetConfig.Tagged();
                t.tag = tagValue;
                tagCtl.write(s, t);
            } else {
                tagCtl.write(s, tagValue);
            }
            change.notes.add(describe(owner, null) + ": " + shown + (signalValue.isEmpty() ? " is not connected" : " sends \"" + signalValue + "\" to " + tagValue));
        }
    }

    /** A signal sent from something fixed in a configuration: shown (and drawn), not changed. */
    static final class FixedSlot extends Slot {
        final List<Hop> hops = new ArrayList<>();

        FixedSlot(Object ownerKey, ActionConfig.Signal action, int n) {
            super(ownerKey, "Fixed signal " + n);
            if (action.name != null) WireModel.tags(action.target, action.name, hops);
            hops.removeIf(h -> !real(h.tag) || !real(h.signal));
        }

        @Override
        List<Link> links(TudeySceneModel scene, ConfigManager cfg) {
            List<Link> l = new ArrayList<>();
            for (Hop h : hops) l.add(new Link(h, null, 0));
            return l;
        }

        @Override
        List<Hop> sends(TudeySceneModel scene, ConfigManager cfg) {
            return new ArrayList<>(hops);
        }

        @Override
        String other(TudeySceneModel scene, ConfigManager cfg) {
            return "is fixed in its configuration (no parameter sets it)";
        }

        @Override
        void set(TudeySceneModel scene, ConfigManager cfg, List<Hop> hops, Change change) {
            change.notes.add("not changed: this signal is fixed in the configuration");
        }

        @Override
        boolean editable() {
            return false;
        }
    }

    /** A handler of a thing that holds its handlers in a parameter (a handling marker's): what it does when it hears a signal, or at start up. */
    static final class HandlerSlot extends Slot {
        final String param;
        final int index;

        HandlerSlot(Object ownerKey, String param, int index, String label) {
            super(ownerKey, label);
            this.param = param;
            this.index = index;
        }

        HandlerConfig[] all(TudeySceneModel.Entry owner, ConfigManager cfg) {
            return handlersOf(owner, cfg, param);
        }

        ActionConfig action(TudeySceneModel.Entry owner, ConfigManager cfg) {
            HandlerConfig[] all = owner == null ? new HandlerConfig[0] : all(owner, cfg);
            return index < all.length && all[index] instanceof HandlerConfig.ActionHandlerConfig ? ((HandlerConfig.ActionHandlerConfig) all[index]).action : null;
        }

        /** The name of the signal it hears (empty for other kinds of handler). */
        String signalName(TudeySceneModel.Entry owner, ConfigManager cfg) {
            HandlerConfig[] all = owner == null ? new HandlerConfig[0] : all(owner, cfg);
            return index < all.length && all[index] instanceof HandlerConfig.Signal ? ((HandlerConfig.Signal) all[index]).name : "";
        }

        @Override
        List<Hop> sends(TudeySceneModel scene, ConfigManager cfg) {
            List<Hop> hs = new ArrayList<>();
            scanRoot(action(owner(scene), cfg), hs, new ArrayList<>());
            return hs;
        }

        @Override
        List<Link> links(TudeySceneModel scene, ConfigManager cfg) {
            List<Link> l = new ArrayList<>();
            for (Hop h : sends(scene, cfg)) l.add(new Link(h, null, 0));
            for (Branched b : branched(scene, cfg)) l.add(new Link(b.hop(), null, 0, b.where()));
            return l;
        }

        @Override
        List<Branched> branched(TudeySceneModel scene, ConfigManager cfg) {
            return WireModel.branched(action(owner(scene), cfg));
        }

        @Override
        String other(TudeySceneModel scene, ConfigManager cfg) {
            List<ActionConfig> others = new ArrayList<>();
            scanRoot(action(owner(scene), cfg), new ArrayList<>(), others);
            return others.isEmpty() ? null : "also does " + others.size() + " other thing" + (others.size() == 1 ? "" : "s") + " (left alone)";
        }

        @Override
        void set(TudeySceneModel scene, ConfigManager cfg, List<Hop> hops, Change change) {
            TudeySceneModel.Entry o = owner(scene);
            if (o != null) changeHandler(scene, cfg, change, o, this, hops);
        }

        @Override
        boolean removable() {
            return true;
        }
    }

    /** The action a thing's parameter holds whole (a trigger's "Action"). */
    static final class ParamSlot extends Slot {
        final String param;
        final ActionConfig dflt;

        ParamSlot(Object ownerKey, String param, ActionConfig dflt) {
            super(ownerKey, param);
            this.param = param;
            this.dflt = dflt;
        }

        private ActionConfig action(TudeySceneModel scene) {
            TudeySceneModel.Entry o = owner(scene);
            ArgumentMap a = o == null ? null : ref(o).getArguments();
            Object v = a == null ? null : a.get(param);
            return v instanceof ActionConfig ? (ActionConfig) v : dflt;
        }

        @Override
        List<Hop> sends(TudeySceneModel scene, ConfigManager cfg) {
            List<Hop> hs = new ArrayList<>();
            scanRoot(action(scene), hs, new ArrayList<>());
            return hs;
        }

        @Override
        List<Link> links(TudeySceneModel scene, ConfigManager cfg) {
            List<Link> l = new ArrayList<>();
            for (Hop h : sends(scene, cfg)) l.add(new Link(h, null, 0));
            for (Branched b : branched(scene, cfg)) l.add(new Link(b.hop(), null, 0, b.where()));
            return l;
        }

        @Override
        List<Branched> branched(TudeySceneModel scene, ConfigManager cfg) {
            return WireModel.branched(action(scene));
        }

        @Override
        String other(TudeySceneModel scene, ConfigManager cfg) {
            List<ActionConfig> others = new ArrayList<>();
            scanRoot(action(scene), new ArrayList<>(), others);
            return others.isEmpty() ? null : "also does " + others.size() + " other thing" + (others.size() == 1 ? "" : "s") + " (left alone)";
        }

        @Override
        void set(TudeySceneModel scene, ConfigManager cfg, List<Hop> hops, Change change) {
            TudeySceneModel.Entry o = owner(scene);
            if (o == null) return;
            args(ref(copyIn(change, o)), true).put(param, rewrite(action(scene), hops));
            change.notes.add(describe(o, cfg) + ": " + param + " now sends " + hops.size() + " signal" + (hops.size() == 1 ? "" : "s"));
        }
    }

    /** The handlers a thing's parameter holds: the argument if it has one, else the configuration's own. */
    static HandlerConfig[] handlersOf(TudeySceneModel.Entry owner, ConfigManager cfg, String param) {
        ArgumentMap a = ref(owner).getArguments();
        Object h = a == null ? null : a.get(param);
        if (h instanceof HandlerConfig[]) return (HandlerConfig[]) h;
        Scan scan = scan(owner, cfg);
        if (!scan.root.isEmpty()) {
            Level l0 = scan.root.get(0);
            for (Parameter p : params(l0.base)) {
                if (!param.equals(p.name) || pathsOf(p).length == 0) continue;
                Object def = read(l0.base, pathsOf(p)[0]);
                if (def instanceof HandlerConfig[]) return (HandlerConfig[]) def;
            }
        }
        return new HandlerConfig[0];
    }

    /** The handler slot of a thing that hears this signal, or null. */
    static HandlerSlot handlerSlot(TudeySceneModel.Entry e, ConfigManager cfg, String signal) {
        if (signal == null) return null;
        for (Slot s : slots(e, cfg)) if (s instanceof HandlerSlot && signal.equals(((HandlerSlot) s).signalName(e, cfg))) return (HandlerSlot) s;
        return null;
    }

    /** Puts a new action in one handler of a thing: the signals are {@code hops}, whatever else the handler did stays. */
    static void changeHandler(TudeySceneModel scene, ConfigManager cfg, Change change, TudeySceneModel.Entry marker, HandlerSlot slot, List<Hop> hops) {
        if (slot == null) return;
        TudeySceneModel.Entry copy = copyIn(change, marker);
        HandlerConfig[] all = handlersOf(copy, cfg, slot.param);
        if (slot.index < 0 || slot.index >= all.length || !(all[slot.index] instanceof HandlerConfig.ActionHandlerConfig)) return;
        HandlerConfig.ActionHandlerConfig h = (HandlerConfig.ActionHandlerConfig) all[slot.index].clone();
        h.action = rewrite(h.action, hops);
        HandlerConfig[] next = all.clone();
        next[slot.index] = h;
        args(ref(copy), true).put(slot.param, next);
    }

    /** The parameter of a thing that holds its handlers, or null. */
    static String handlersParam(TudeySceneModel.Entry e, ConfigManager cfg) {
        Scan scan = scan(e, cfg);
        if (scan.root.isEmpty()) return null;
        Level l0 = scan.root.get(0);
        for (Parameter p : params(l0.base)) {
            String[] paths = pathsOf(p);
            if (paths.length > 0) {
                Class<?> type = fieldType(l0.resolved, paths[0]);
                if (type != null && HandlerConfig[].class.isAssignableFrom(type)) return p.name;
            }
        }
        return null;
    }

    /** Takes a handler away (a handling marker's way of hearing a signal). */
    static void removeHandler(TudeySceneModel scene, ConfigManager cfg, Change change, TudeySceneModel.Entry marker, HandlerSlot slot) {
        TudeySceneModel.Entry copy = copyIn(change, marker);
        HandlerConfig[] all = handlersOf(copy, cfg, slot.param);
        if (slot.index < 0 || slot.index >= all.length) return;
        List<HandlerConfig> keep = new ArrayList<>(java.util.Arrays.asList(all));
        keep.remove(slot.index);
        args(ref(copy), true).put(slot.param, keep.toArray((HandlerConfig[]) Array.newInstance(HandlerConfig.class, 0)));
        change.notes.add("removed a handler of " + describe(marker, cfg));
    }

    /** Gives a handling marker a new handler: for a signal it hears (by name), or for the start of the scene. */
    static Change addHandler(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry marker, boolean startup, String signalName) {
        Change change = new Change();
        String param = handlersParam(marker, cfg);
        if (param == null) {
            change.notes.add("not changed: " + describe(marker, cfg) + " has no handlers to add to");
            return change;
        }
        TudeySceneModel.Entry copy = copyIn(change, marker);
        HandlerConfig[] all = handlersOf(copy, cfg, param);
        HandlerConfig.ActionHandlerConfig h;
        if (startup) {
            h = new HandlerConfig.Startup();
        } else {
            HandlerConfig.Signal s = new HandlerConfig.Signal();
            s.name = signalName;
            h = s;
        }
        h.action = emptyAction();
        HandlerConfig[] next = java.util.Arrays.copyOf(all, all.length + 1);
        next[all.length] = h;
        args(ref(copy), true).put(param, next);
        change.notes.add("gave " + describe(marker, cfg) + " a handler " + (startup ? "for the start of the scene" : "for \"" + signalName + "\""));
        return change;
    }

    /** Puts a whole new list of handlers in a thing (its logic: a rule added, changed, moved or taken away), as one change. */
    static Change setHandlers(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry owner, HandlerConfig[] next, String note) {
        return setHandlers(new Change(), scene, cfg, owner, next, note);
    }

    /**
     * A chance in a rule: the rule also picks one of these things at random, by their weights, and sends it the signal (with a weight for sending
     * nothing, when that is above 0). Things with no tag are given one; the pick is added after what the rule does already.
     */
    static Change addRandomPick(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry owner, HandlerConfig[] all, int rule, String signal, List<TudeySceneModel.Entry> things,
            float[] weights, float nothing) {
        Change change = new Change();
        if (all == null || rule < 0 || rule >= all.length || !(all[rule] instanceof HandlerConfig.ActionHandlerConfig)) {
            change.notes.add("not changed: that rule does nothing it can add to");
            return change;
        }
        List<Target> asked = new ArrayList<>();
        for (TudeySceneModel.Entry t : things) asked.add(new Target(t, null, signal));
        List<Target> ready = prepare(scene, cfg, null, owner, asked, change);
        List<ActionConfig.WeightedAction> picks = new ArrayList<>();
        for (int i = 0; i < ready.size(); i++) {
            ActionConfig.WeightedAction w = new ActionConfig.WeightedAction();
            w.weight = weights[i];
            w.action = build(new ArrayList<>(), java.util.Collections.singletonList(new Hop(signal, ready.get(i).tag, 0, 0)));
            picks.add(w);
        }
        if (nothing > 0) {
            ActionConfig.WeightedAction w = new ActionConfig.WeightedAction();
            w.weight = nothing;
            w.action = emptyAction();
            picks.add(w);
        }
        ActionConfig.Random random = new ActionConfig.Random();
        random.actions = picks.toArray(new ActionConfig.WeightedAction[0]);
        HandlerConfig[] next = all.clone();
        HandlerConfig.ActionHandlerConfig h = (HandlerConfig.ActionHandlerConfig) all[rule].clone();
        ActionConfig now = h.action;
        if (now == null || (now instanceof ActionConfig.Compound c && c.actions.length == 0)) {
            h.action = random;
        } else if (now instanceof ActionConfig.Compound c) {
            ActionConfig.Compound more = (ActionConfig.Compound) c.clone();
            more.actions = java.util.Arrays.copyOf(c.actions, c.actions.length + 1);
            more.actions[c.actions.length] = random;
            h.action = more;
        } else {
            ActionConfig.Compound more = new ActionConfig.Compound();
            more.actions = new ActionConfig[] {now, random};
            h.action = more;
        }
        next[rule] = (HandlerConfig) h;
        float total = nothing;
        for (float w : weights) total += w;
        return setHandlers(change, scene, cfg, owner, next, "the rule picks one of " + things.size() + " thing" + (things.size() == 1 ? "" : "s") + " at random to send "
            + signal + (nothing > 0 ? String.format(java.util.Locale.ROOT, " (nothing %.0f%% of the time)", 100 * nothing / total) : ""));
    }

    static Change setHandlers(Change change, TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry owner, HandlerConfig[] next, String note) {
        String param = handlersParam(owner, cfg);
        if (param == null) {
            change.notes.add("not changed: " + describe(owner, cfg) + " has no logic to change");
            return change;
        }
        TudeySceneModel.Entry copy = copyIn(change, owner);
        HandlerConfig[] out = (HandlerConfig[]) Array.newInstance(HandlerConfig.class, next.length);
        for (int i = 0; i < next.length; i++) out[i] = next[i] == null ? null : (HandlerConfig) next[i].clone();
        args(ref(copy), true).put(param, out);
        change.notes.add(note);
        return change;
    }

    /** The handlers of a thing that has them (a handling marker's logic), or null when it has none to hold. */
    static HandlerConfig[] logicOf(TudeySceneModel.Entry e, ConfigManager cfg) {
        if (!hasConfig(e)) return null;
        String param = handlersParam(e, cfg);
        return param == null ? null : handlersOf(e, cfg, param);
    }

    /** A new handling marker with no logic yet, at a point, with a tag of its own ("logic-1", "logic-2" ...). */
    static Change newLogicMarker(TudeySceneModel scene, ConfigManager cfg, float x, float y, float z) {
        Change change = new Change();
        Set<String> used = tagsInUse(scene, cfg, null);
        String tag = "logic-1";
        for (int i = 2; used.contains(tag); i++) tag = "logic-" + i;
        TudeySceneModel.PlaceableEntry m = new TudeySceneModel.PlaceableEntry();
        m.placeable = new ConfigReference<com.threerings.tudey.config.PlaceableConfig>(MARKER);
        m.transform = new com.threerings.math.Transform3D(new com.threerings.math.Vector3f((float) Math.floor(x) + 0.5f, (float) Math.floor(y) + 0.5f, z), new com.threerings.math.Quaternion());
        ArgumentMap a = args(m.placeable, true);
        a.put("Tag", tag);
        a.put("Handlers", new HandlerConfig[0]);
        change.added.add(m);
        change.notes.add("placed a logic marker tagged " + tag);
        change.tag = tag;
        return change;
    }

    /**
     * A rule for a thing that holds no rules itself, threaded through a new logic marker beside it (one change, one undo):
     * <ul><li>with a slot: the thing sends {@code signal} from that slot to the marker, whose rule ({@code rule}, a handler for that signal) does the rest;</li>
     * <li>without one: the marker's rule acts on the thing (its action sends to the thing's tag, which the thing is given here when it has none).</li></ul>
     */
    static Change ruleMarker(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry near, HandlerConfig rule, Slot from, String signal) {
        if (from != null) {
            // the send already goes to a handling marker: the rule joins it, hearing the signal the send already sends there (the path stays as it is)
            for (Hop d : from.sends(scene, cfg)) {
                TudeySceneModel.Entry m = markerOf(scene, cfg, d.tag);
                if (m == null || logicOf(m, cfg) == null) continue;
                HandlerConfig r = (HandlerConfig) rule.clone();
                if (r instanceof HandlerConfig.Signal) ((HandlerConfig.Signal) r).name = d.signal;
                Change change = new Change();
                addRuleTo(change, cfg, m, r, near);
                if (r instanceof HandlerConfig.Signal) change.notes.add("it runs when " + describe(near, cfg) + " sends \u201c" + d.signal + "\u201d (" + from.title() + ")");
                change.tag = d.tag;
                return change;
            }
        }
        TudeySceneModel.Entry home = ruleHome(scene, cfg, near);
        if (home != null) {
            // the thing already has a handling marker: the rule joins its rules there, rather than a second marker beside the first
            Change change = new Change();
            addRuleTo(change, cfg, home, rule, near);
            String tag = tagOf(home, cfg);
            if (from != null) {
                List<Hop> hops = from.hops(scene, cfg);
                boolean already = false;
                for (Hop h : hops) if (signal.equals(h.signal) && tag.equals(h.tag)) already = true;
                if (!already) {
                    hops.add(new Hop(signal, tag));
                    from.set(scene, cfg, hops, change);
                    change.notes.add(describe(near, cfg) + " sends \u201c" + signal + "\u201d to it");
                }
            } else if (tagOf(near, cfg) == null) {
                Control ctl = tagControl(near, cfg);
                if (ctl != null) {
                    String t = plannedTag(scene, cfg, near);
                    ctl.write(copyIn(change, near), t);
                    change.notes.add("gave " + describe(near, cfg) + " the tag " + t);
                }
            }
            change.tag = tag;
            return change;
        }
        float[] b = bounds(near, cfg);
        int step = elevationOf(scene, near, cfg, 0);
        Change change = newLogicMarker(scene, cfg, b[2] + 0.5f, (b[1] + b[3]) / 2f, com.threerings.tudey.util.TudeySceneMetrics.getTileZ(step));
        TudeySceneModel.PlaceableEntry m = (TudeySceneModel.PlaceableEntry) change.added.get(0);
        args(m.placeable, true).put("Handlers", new HandlerConfig[] {fitted(rule, cfg, near, m, change)});
        keptFor(scene, cfg, change, near);
        if (from != null) {
            List<Hop> hops = from.hops(scene, cfg);
            hops.add(new Hop(signal, change.tag));
            from.set(scene, cfg, hops, change);
            change.notes.add(describe(near, cfg) + " sends \u201c" + signal + "\u201d to it");
        } else {
            String tag = tagOf(near, cfg);
            if (tag == null) {
                tag = plannedTag(scene, cfg, near);
                Control ctl = tagControl(near, cfg);
                if (ctl != null) {
                    ctl.write(copyIn(change, near), tag);
                    change.notes.add("gave " + describe(near, cfg) + " the tag " + tag);
                }
            }
        }
        return change;
    }

    /** A new logic marker beside a thing holding one rule, and nothing else changed (one change, one undo). */
    static Change ruleBeside(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry near, HandlerConfig rule) {
        TudeySceneModel.Entry home = ruleHome(scene, cfg, near);
        if (home != null) {
            Change change = new Change();
            addRuleTo(change, cfg, home, rule, near);
            change.tag = tagOf(home, cfg);
            return change;
        }
        float[] b = bounds(near, cfg);
        int step = elevationOf(scene, near, cfg, 0);
        Change change = newLogicMarker(scene, cfg, b[2] + 0.5f, (b[1] + b[3]) / 2f, com.threerings.tudey.util.TudeySceneMetrics.getTileZ(step));
        TudeySceneModel.PlaceableEntry m = (TudeySceneModel.PlaceableEntry) change.added.get(0);
        args(m.placeable, true).put("Handlers", new HandlerConfig[] {fitted(rule, cfg, near, m, change)});
        keptFor(scene, cfg, change, near);
        return change;
    }

    /**
     * The handling marker a thing's rules already live in, so that a new rule joins them instead of being put in a second marker: one the thing sends
     * to (a logic marker made for it first), or else one whose rules send to the thing; the nearest when there are several. Null when there is none.
     */
    static TudeySceneModel.Entry ruleHome(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry near) {
        Set<String> sendsTo = new LinkedHashSet<>();
        for (Slot s : slots(near, cfg)) for (Hop h : s.allSends(scene, cfg)) if (h.tag != null) sendsTo.add(h.tag);
        Set<String> own = new LinkedHashSet<>(tagsOf(near, cfg));
        TudeySceneModel.Entry best = null;
        int bestRank = Integer.MAX_VALUE;
        float bestDist = Float.MAX_VALUE;
        float[] nb = bounds(near, cfg);
        for (TudeySceneModel.Entry e : scene.getEntries()) {
            if (e == near || !hasConfig(e) || e.getKey().equals(near.getKey())) continue;
            HandlerConfig[] logic = logicOf(e, cfg);
            String tag = tagOf(e, cfg);
            if (logic == null || tag == null) continue;
            int rank;
            if (isKeptFor(scene, cfg, e, near)) rank = -1;
            else if (sendsTo.contains(tag)) rank = tag.startsWith("logic-") ? 0 : 1;
            else {
                boolean controls = false;
                if (!own.isEmpty()) for (Slot s : slots(e, cfg)) for (Hop h : s.allSends(scene, cfg)) if (own.contains(h.tag)) controls = true;
                if (!controls) continue;
                rank = tag.startsWith("logic-") ? 2 : 3;
            }
            float[] b = bounds(e, cfg);
            float dx = (b[0] + b[2] - nb[0] - nb[2]) / 2, dy = (b[1] + b[3] - nb[1] - nb[3]) / 2, d = dx * dx + dy * dy;
            if (rank < bestRank || (rank == bestRank && d < bestDist)) {
                best = e;
                bestRank = rank;
                bestDist = d;
            }
        }
        return best;
    }

    /** A rule kept in a handling marker for a thing (one shown in the thing's own Rules list): where it is, which one, and why it is the thing's. */
    static final class OwnRule {
        final TudeySceneModel.Entry marker;
        final int index;
        final String why;

        OwnRule(TudeySceneModel.Entry marker, int index, String why) {
            this.marker = marker;
            this.index = index;
            this.why = why;
        }
    }

    /**
     * The rules kept in handling markers for a thing that holds none itself (Add Rule puts them there): those of a marker it sends to that are not
     * set off by its signals (every few seconds, when the level starts ...; the ones its signals set off are shown under its sends), and every rule
     * that sends signals to it (one that controls it).
     */
    static List<OwnRule> rulesFor(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry thing) {
        List<OwnRule> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Set<String> sendsTo = new LinkedHashSet<>();
        for (Slot s : slots(thing, cfg)) for (Hop h : s.allSends(scene, cfg)) if (h.tag != null) sendsTo.add(h.tag);
        Set<String> own = new LinkedHashSet<>(tagsOf(thing, cfg));
        for (TudeySceneModel.Entry m : scene.getEntries()) {
            if (m == thing || !hasConfig(m) || m.getKey().equals(thing.getKey())) continue;
            HandlerConfig[] all = logicOf(m, cfg);
            if (all == null) continue;
            String tag = tagOf(m, cfg);
            // a marker it sends to (one that shares another thing's tag only listens to that thing: sending there is sending to the thing)
            boolean mine = tag != null && sendsTo.contains(tag) && markerOf(scene, cfg, tag) != null, kept = isKeptFor(scene, cfg, m, thing);
            boolean listens = kept && own.contains(tag);
            for (int i = 0; i < all.length; i++) {
                // the rules its own signals set off are shown under its sends
                boolean setOff = all[i] instanceof HandlerConfig.Signal && mine;
                if ((kept || mine) && !setOff && seen.add(m.getKey() + "#" + i))
                    out.add(new OwnRule(m, i, "In " + describe(m, cfg) + (listens ? ", which hears what it is told" : kept ? ", kept for it" : ", which it sends to")));
            }
            if (own.isEmpty()) continue;
            for (Slot s : slots(m, cfg)) {
                if (!(s instanceof HandlerSlot)) continue;
                boolean controls = false;
                for (Hop h : s.allSends(scene, cfg)) if (own.contains(h.tag)) controls = true;
                int i = ((HandlerSlot) s).index;
                if (controls && seen.add(m.getKey() + "#" + i)) out.add(new OwnRule(m, i, "In " + describe(m, cfg) + "; it sends signals to this"));
            }
        }
        return out;
    }

    /** What sort of thing it is, for the rules that fit it (by its configuration's name). */
    enum ThingKind { LEVER, BUTTON, PLAYER_AREA, STARTUP, REMOVED, INTERVAL, TRIGGER, DOOR, TRAP, OTHER }

    static ThingKind kindOf(TudeySceneModel.Entry e, ConfigManager cfg) {
        if (!hasConfig(e)) return ThingKind.OTHER;
        String n = String.valueOf(ref(e).getName()).toLowerCase(java.util.Locale.ROOT);
        if (n.contains("/switch/lever") || n.contains("toggle") && n.contains("switch")) return ThingKind.LEVER;
        if (n.contains("/switch/button") || n.contains("pressure plate")) return ThingKind.BUTTON;
        if (e instanceof TudeySceneModel.AreaEntry && n.startsWith("player enter")) return ThingKind.PLAYER_AREA;
        if (n.startsWith("trigger/start up")) return ThingKind.STARTUP;
        if (n.startsWith("trigger/actor removed")) return ThingKind.REMOVED;
        if (n.startsWith("trigger/interval")) return ThingKind.INTERVAL;
        if (n.startsWith("trigger/")) return ThingKind.TRIGGER;
        if (n.contains("/door/") || n.contains("/barrier/") || n.contains("gate")) return ThingKind.DOOR;
        if (isTrap(e, cfg)) return ThingKind.TRAP;
        return ThingKind.OTHER;
    }

    /**
     * A rule set off by several sends of a thing (a lever hit either way: both its states): each send sends the rule's signal to the marker that
     * keeps the thing's rules, or the rule hears what a send already sends there (one rule for each signal, when they differ). One change.
     */
    static Change ruleOnSends(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry thing, HandlerConfig.Signal rule, List<Slot> from) {
        // a marker they all send to already, else the thing's own (or a new one beside it)
        TudeySceneModel.Entry shared = null;
        boolean all = !from.isEmpty();
        for (Slot s : from) {
            TudeySceneModel.Entry m = null;
            for (Hop d : s.sends(scene, cfg)) {
                TudeySceneModel.Entry x = markerOf(scene, cfg, d.tag);
                if (x != null && logicOf(x, cfg) != null) m = x;
            }
            if (m == null || shared != null && !shared.getKey().equals(m.getKey())) all = false;
            else shared = m;
        }
        Change change;
        TudeySceneModel.Entry home = all ? shared : ruleHome(scene, cfg, thing);
        String tag;
        Set<String> signals = new LinkedHashSet<>();
        if (home == null) {
            float[] b = bounds(thing, cfg);
            change = newLogicMarker(scene, cfg, b[2] + 0.5f, (b[1] + b[3]) / 2f, com.threerings.tudey.util.TudeySceneMetrics.getTileZ(elevationOf(scene, thing, cfg, 0)));
            keptFor(scene, cfg, change, thing);
            tag = change.tag;
        } else {
            change = new Change();
            tag = tagOf(home, cfg);
        }
        for (Slot s : from) {
            String heard = null;
            for (Hop d : s.sends(scene, cfg)) if (tag.equals(d.tag)) heard = d.signal;
            if (heard == null) {
                List<Hop> hops = s.hops(scene, cfg);
                hops.add(new Hop(rule.name, tag));
                s.set(scene, cfg, hops, change);
                heard = rule.name;
            }
            signals.add(heard);
        }
        List<HandlerConfig> rules = new ArrayList<>();
        for (String sig : signals) {
            HandlerConfig.Signal r = (HandlerConfig.Signal) rule.clone();
            r.name = sig;
            rules.add(r);
        }
        if (home == null) {
            TudeySceneModel.PlaceableEntry m = (TudeySceneModel.PlaceableEntry) change.added.get(0);
            args(m.placeable, true).put("Handlers", rules.toArray(new HandlerConfig[0]));
        } else {
            for (HandlerConfig r : rules) addRuleTo(change, cfg, home, r, thing);
        }
        change.notes.add("it runs when " + describe(thing, cfg) + " sends " + (signals.size() == 1 ? "\u201c" + signals.iterator().next() + "\u201d" : signals.size() + " signals (a rule for each)"));
        change.tag = tag;
        return change;
    }

    /**
     * A rule set off by what a thing is told (a gate told to open): it is kept in a marker that shares the thing's tag, so that it hears what the
     * thing hears. The thing is given a tag when it has none; an existing marker of that tag keeps the new rule too. One change.
     */
    static Change ruleOnHeard(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry thing, HandlerConfig rule) {
        Change change = new Change();
        String tag = tagOf(thing, cfg);
        if (tag == null) {
            Control ctl = tagControl(thing, cfg);
            if (ctl == null) {
                change.notes.add("not changed: " + describe(thing, cfg) + " can have no tag, so nothing can hear what it is told");
                return change;
            }
            tag = plannedTag(scene, cfg, thing);
            ctl.write(copyIn(change, thing), tag);
            change.notes.add("gave " + describe(thing, cfg) + " the tag " + tag);
        }
        TudeySceneModel.Entry listener = null;
        for (TudeySceneModel.Entry en : scene.getEntries()) if (isMarker(en) && logicOf(en, cfg) != null && tag.equals(tagOf(en, cfg))) listener = en;
        if (listener != null) {
            addRuleTo(change, cfg, listener, rule, thing);
        } else {
            float[] b = bounds(thing, cfg);
            Change made = newLogicMarker(scene, cfg, b[2] + 0.5f, (b[1] + b[3]) / 2f, com.threerings.tudey.util.TudeySceneMetrics.getTileZ(elevationOf(scene, thing, cfg, 0)));
            TudeySceneModel.PlaceableEntry m = (TudeySceneModel.PlaceableEntry) made.added.get(0);
            args(m.placeable, true).put("Tag", tag);
            args(m.placeable, true).put("Handlers", new HandlerConfig[] {fitted(rule, cfg, thing, m, change)});
            change.added.add(m);
            change.notes.add("placed a logic marker that hears what " + describe(thing, cfg) + " is told (tagged " + tag + ")");
        }
        change.tag = tag;
        return change;
    }

    /** True when a thing is a trap (its configuration says so, or it answers a trap's signals). */
    static boolean isTrap(TudeySceneModel.Entry e, ConfigManager cfg) {
        if (!hasConfig(e)) return false;
        String name = ref(e).getName();
        if (name != null && name.toLowerCase(java.util.Locale.ROOT).contains("trap")) return true;
        Set<String> s = signalsOf(e, cfg);
        return s.contains("RESET") && s.contains("DOWN");
    }

    /**
     * A copy of a rule for a thing, to be kept in a marker: a rule about something entering, leaving or touching is given the thing's outline (an
     * area's own shape, else the thing's footprint), in the marker's own space, so that it watches the thing and not the marker. A shape chosen in
     * the rule window is kept.
     */
    static HandlerConfig fitted(HandlerConfig rule, ConfigManager cfg, TudeySceneModel.Entry thing, TudeySceneModel.Entry marker, Change change) {
        HandlerConfig r = (HandlerConfig) rule.clone();
        if (thing == null || marker == null || thing == marker || !(marker instanceof TudeySceneModel.PlaceableEntry)) return r;
        boolean base = r instanceof HandlerConfig.BaseIntersection && !(r instanceof com.threerings.projectx.dungeon.config.DungeonHandlerConfig.Damage);
        boolean once = r instanceof com.threerings.projectx.dungeon.config.DungeonHandlerConfig.OneTimeIntersection;
        if (!base && !once) return r;
        HandlerConfig.IntersectionShape cur = base ? ((HandlerConfig.BaseIntersection) r).shape : ((com.threerings.projectx.dungeon.config.DungeonHandlerConfig.OneTimeIntersection) r).shape;
        if (cur != null && !(cur instanceof HandlerConfig.DefaultShape)) return r;
        HandlerConfig.IntersectionShape s = outlineIn(cfg, thing, ((TudeySceneModel.PlaceableEntry) marker).transform);
        if (s == null) return r;
        if (base) ((HandlerConfig.BaseIntersection) r).shape = s;
        else ((com.threerings.projectx.dungeon.config.DungeonHandlerConfig.OneTimeIntersection) r).shape = s;
        if (change != null) change.notes.add("the rule watches the outline of " + describe(thing, cfg) + ", not the marker");
        return r;
    }

    /** A thing's outline (an area's own shape, a polygon footprint, else its bounds), as an intersection shape in the space of a marker's transform. */
    static HandlerConfig.IntersectionShape outlineIn(ConfigManager cfg, TudeySceneModel.Entry thing, com.threerings.math.Transform3D at) {
        List<float[]> pts = new ArrayList<>();
        try {
            com.threerings.tudey.shape.Shape sh = thing.createShape(cfg);
            if (sh instanceof com.threerings.tudey.shape.Polygon) {
                com.threerings.tudey.shape.Polygon p = (com.threerings.tudey.shape.Polygon) sh;
                for (int i = 0; i < p.getVertexCount(); i++) pts.add(new float[] {p.getVertex(i).x, p.getVertex(i).y});
            }
        } catch (RuntimeException e) {
            // no shape of its own: its bounds
        }
        if (pts.size() < 3) {
            pts.clear();
            float[] b = bounds(thing, cfg);
            if (b[2] - b[0] <= 0 || b[3] - b[1] <= 0) return null;
            pts.add(new float[] {b[0], b[1]});
            pts.add(new float[] {b[2], b[1]});
            pts.add(new float[] {b[2], b[3]});
            pts.add(new float[] {b[0], b[3]});
        }
        com.threerings.math.Transform3D inv = at == null ? new com.threerings.math.Transform3D() : at.invert();
        float z = at == null ? 0f : at.getTranslation().z;
        com.threerings.tudey.shape.config.ShapeConfig.Polygon poly = new com.threerings.tudey.shape.config.ShapeConfig.Polygon();
        poly.vertices = new com.threerings.tudey.shape.config.ShapeConfig.Vertex[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            com.threerings.math.Vector3f v = inv.transformPoint(new com.threerings.math.Vector3f(pts.get(i)[0], pts.get(i)[1], z), new com.threerings.math.Vector3f());
            com.threerings.tudey.shape.config.ShapeConfig.Vertex vx = new com.threerings.tudey.shape.config.ShapeConfig.Vertex();
            vx.x = v.x;
            vx.y = v.y;
            poly.vertices[i] = vx;
        }
        HandlerConfig.TransformedShape ts = new HandlerConfig.TransformedShape();
        ts.shape = poly;
        return ts;
    }

    /** The tag of the logic marker that keeps a thing's rules: named after the thing, so that the marker is known to be its own. */
    static String rulesTag(TudeySceneModel.Entry e) {
        return "_" + nameWord(e) + "-" + keyWord(e) + "-rules";
    }

    /** Names the new marker of a change after the thing it keeps rules for (unless that tag is taken). */
    private static void keptFor(TudeySceneModel scene, ConfigManager cfg, Change change, TudeySceneModel.Entry near) {
        String t = rulesTag(near);
        if (tagsInUse(scene, cfg, null).contains(t)) return;
        TudeySceneModel.PlaceableEntry m = (TudeySceneModel.PlaceableEntry) change.added.get(0);
        String old = change.tag;
        args(m.placeable, true).put("Tag", t);
        change.tag = t;
        for (int i = 0; i < change.notes.size(); i++) change.notes.set(i, change.notes.get(i).replace("tagged " + old, "tagged " + t + ", for " + describe(near, cfg)));
    }

    /**
     * True when a handling marker keeps rules for a thing: it is tagged after the thing, or it is a logic marker in the place Add Rule puts one beside
     * the thing that nothing sends to (one made before markers were named after their things).
     */
    static boolean isKeptFor(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry marker, TudeySceneModel.Entry thing) {
        String tag = tagOf(marker, cfg);
        if (tag == null) return false;
        if (tag.equals(rulesTag(thing))) return true;
        if (isMarker(marker) && !isMarker(thing) && tagsOf(thing, cfg).contains(tag)) return true; // it hears what the thing is told
        if (!tag.startsWith("logic-")) return false;
        float[] b = bounds(thing, cfg), mb = bounds(marker, cfg);
        float x = (float) Math.floor(b[2] + 0.5f) + 0.5f, y = (float) Math.floor((b[1] + b[3]) / 2f) + 0.5f;
        if (Math.abs((mb[0] + mb[2]) / 2 - x) > 0.01f || Math.abs((mb[1] + mb[3]) / 2 - y) > 0.01f) return false;
        for (TudeySceneModel.Entry s : scene.getEntries()) {
            if (s == marker || !hasConfig(s)) continue;
            for (Slot sl : slots(s, cfg)) for (Hop h : sl.allSends(scene, cfg)) if (tag.equals(h.tag)) return false;
        }
        return true;
    }

    /** The signal a rule made for a send hears: the one the send already sends to a handling marker, or one named after the send. */
    static String ruleSignal(TudeySceneModel scene, ConfigManager cfg, Slot slot, String named) {
        for (Hop d : slot.sends(scene, cfg)) {
            TudeySceneModel.Entry m = markerOf(scene, cfg, d.tag);
            if (m != null && logicOf(m, cfg) != null) return d.signal;
        }
        return named;
    }

    /** Adds a rule at the end of a handling marker's rules, in a change. */
    static void addRuleTo(Change change, ConfigManager cfg, TudeySceneModel.Entry marker, HandlerConfig rule, TudeySceneModel.Entry thing) {
        String param = handlersParam(marker, cfg);
        TudeySceneModel.Entry copy = copyIn(change, marker);
        HandlerConfig[] all = handlersOf(copy, cfg, param);
        HandlerConfig[] next = (HandlerConfig[]) Array.newInstance(HandlerConfig.class, all.length + 1);
        System.arraycopy(all, 0, next, 0, all.length);
        next[all.length] = fitted(rule, cfg, thing, marker, change);
        args(ref(copy), true).put(param, next);
        change.notes.add("added the rule to " + describe(marker, cfg) + " (it has " + next.length + " rules)");
    }

    /** What a send does, as an action of its own: its signals to its targets, with their timers (nothing when it is not connected yet). */
    static ActionConfig sendsOf(TudeySceneModel scene, ConfigManager cfg, Slot slot) {
        List<Hop> hops = slot.hops(scene, cfg);
        return hops.isEmpty() ? emptyAction() : build(new ArrayList<>(), hops);
    }

    /** The tag a thing answers to, or the one it would be given (a new one, used by nothing). */
    static String plannedTag(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry e) {
        String cur = tagOf(e, cfg);
        if (cur != null) return cur;
        Set<String> used = tagsInUse(scene, cfg, null);
        String base = "_" + nameWord(e) + "-" + keyWord(e);
        String t = base;
        for (int i = 2; used.contains(t); i++) t = base + "-" + i;
        return t;
    }

    /** An action that sends one signal to the things with a tag. */
    static ActionConfig sendTo(String signal, String tag) {
        List<Hop> hops = new ArrayList<>();
        hops.add(new Hop(signal, tag));
        return build(new ArrayList<>(), hops);
    }

    // ---- making and sweeping markers ----

    private static String slug(String s) {
        String t = s.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return t.isEmpty() ? "go" : t;
    }

    /** Every tag in use in the scene, and in a change not yet applied. */
    private static Set<String> tagsInUse(TudeySceneModel scene, ConfigManager cfg, Change pending) {
        Set<String> used = new LinkedHashSet<>();
        for (TudeySceneModel.Entry en : scene.getEntries()) if (hasConfig(en)) used.addAll(tagsOf(en, cfg));
        if (pending != null) {
            for (TudeySceneModel.Entry en : pending.updated) if (hasConfig(en)) used.addAll(tagsOf(en, cfg));
            for (TudeySceneModel.Entry en : pending.added) {
                TudeySceneModel.PlaceableEntry p = placeable(en);
                if (p != null && p.placeable.getArguments() != null && p.placeable.getArguments().get("Tag") instanceof String) used.add((String) p.placeable.getArguments().get("Tag"));
            }
        }
        return used;
    }

    /** A tag no thing has yet, for the marker that carries one thing's several connections. */
    private static String freshPathTag(TudeySceneModel scene, ConfigManager cfg, TudeySceneModel.Entry owner, String label, Change pending) {
        Set<String> used = tagsInUse(scene, cfg, pending);
        String base = "_" + nameWord(owner) + "-" + keyWord(owner) + "_" + slug(label) + "-path";
        String t = base;
        for (int i = 2; used.contains(t); i++) t = base + "-" + i;
        return t;
    }

    /** A tag made for one connection: it names both ends ("_pressure-plate-403_to_iron-gate-401"), and nothing has it yet. */
    static String connectionTag(TudeySceneModel.Entry from, TudeySceneModel.Entry to, ConfigManager cfg, TudeySceneModel scene, Change pending) {
        Set<String> used = tagsInUse(scene, cfg, pending);
        String base = "_" + nameWord(from) + "-" + keyWord(from) + "_to_" + nameWord(to) + "-" + keyWord(to);
        String t = base;
        for (int i = 2; used.contains(t); i++) t = base + "-" + i;
        return t;
    }

    /** A handling marker next to a thing, with the tag and a handler for each of the signals it hears, which sends the hops on. */
    private static TudeySceneModel.PlaceableEntry newMarker(TudeySceneModel.Entry near, ConfigManager cfg, String tag, List<String> signals, List<List<Hop>> hops) {
        TudeySceneModel.PlaceableEntry m = new TudeySceneModel.PlaceableEntry();
        m.placeable = new ConfigReference<com.threerings.tudey.config.PlaceableConfig>(MARKER);
        com.threerings.math.Vector2f at = near.getTranslation(cfg);
        TudeySceneModel.PlaceableEntry np = placeable(near);
        float z = np == null || np.transform == null ? 0f : np.transform.getTranslation().z;
        m.transform = new com.threerings.math.Transform3D(new com.threerings.math.Vector3f((at == null ? 0f : at.x) + 0.5f, (at == null ? 0f : at.y) + 0.5f, z), new com.threerings.math.Quaternion());
        HandlerConfig[] hs = new HandlerConfig[signals.size()];
        for (int i = 0; i < hs.length; i++) {
            HandlerConfig.Signal h = new HandlerConfig.Signal();
            h.name = signals.get(i);
            h.action = build(new ArrayList<>(), hops.get(i));
            hs[i] = h;
        }
        ArgumentMap a = args(m.placeable, true);
        a.put("Tag", tag);
        a.put("Handlers", hs);
        return m;
    }

    /**
     * An output no longer sends this signal to this tag: if the tag belongs to a handling marker whose handler for the signal nobody uses any more
     * (and does nothing but pass signals on), the handler goes, and the marker with it when it has no handlers left and nothing sends to it.
     */
    static void sweep(TudeySceneModel scene, ConfigManager cfg, String tag, String signal, Slot except, Change change) {
        if (tag == null || tag.isEmpty() || signal == null || signal.isEmpty()) return;
        TudeySceneModel.Entry m = markerOf(scene, cfg, tag);
        if (m == null) return;
        HandlerSlot h = handlerSlot(m, cfg, signal);
        if (h == null) return;
        // only a handler that does nothing but pass signals on is a relay that can go; one that does more is left for its owner
        if (WireModel.hops(h.action(m, cfg)) == null) return;
        if (usersOf(scene, cfg, tag, signal, except) > 0) return;
        if (h.all(m, cfg).length == 1 && !tagUsed(scene, cfg, tag, except)) {
            change.removed.add(m.getKey());
            change.updated.removeIf(u -> u.getKey().equals(m.getKey()));
            change.notes.add("removed the handling marker " + describe(m, cfg) + " (nothing used it any more)");
            return;
        }
        removeHandler(scene, cfg, change, m, h);
        change.notes.add("(the handler for \"" + signal + "\" was a relay nothing used any more)");
    }

    /**
     * The elevation step a thing stands at. Areas and paths have none (it reads as the smallest int, which put their rays billions of units under the scene):
     * they take the one of the tile under their middle, and the given one where there is no tile.
     */
    static int elevationOf(TudeySceneModel scene, TudeySceneModel.Entry e, ConfigManager cfg, int fallback) {
        int own = e.getElevation();
        if (own != Integer.MIN_VALUE) return own;
        try {
            float[] b = bounds(e, cfg);
            TudeySceneModel.TileEntry tile = scene.getTileEntry((int) Math.floor((b[0] + b[2]) / 2f), (int) Math.floor((b[1] + b[3]) / 2f));
            if (tile != null) return tile.getElevation();
        } catch (RuntimeException ignored) {
            // no tile under it
        }
        return fallback;
    }

    /** Where a thing is, as a rectangle in the scene: {minX, minY, maxX, maxY} and its elevation step; at least a little over a tile when it has no size. */
    static float[] bounds(TudeySceneModel.Entry e, ConfigManager cfg) {
        com.threerings.math.Rect r = new com.threerings.math.Rect();
        e.getBounds(cfg, r);
        float minX = r.getMinimumExtent().x, minY = r.getMinimumExtent().y, maxX = r.getMaximumExtent().x, maxY = r.getMaximumExtent().y;
        if (!(maxX - minX > 0.01f) || !(maxY - minY > 0.01f)) {
            com.threerings.math.Vector2f at = e.getTranslation(cfg);
            float cx = at == null ? 0f : at.x, cy = at == null ? 0f : at.y;
            minX = cx - 0.5f;
            maxX = cx + 0.5f;
            minY = cy - 0.5f;
            maxY = cy + 0.5f;
        }
        return new float[]{minX, minY, maxX, maxY, e.getElevation()};
    }

    // ---- what can be connected to ----

    /** Everything in the scene that answers to this tag: props, tiles, areas ... */
    static List<TudeySceneModel.Entry> tagged(TudeySceneModel scene, ConfigManager cfg, String tag) {
        List<TudeySceneModel.Entry> out = new ArrayList<>();
        if (tag == null || tag.isEmpty()) return out;
        for (TudeySceneModel.Entry en : scene.getEntries()) if (hasConfig(en) && tagsOf(en, cfg).contains(tag)) out.add(en);
        return out;
    }

    /** The tiles of the scene that have a tag, by tag (a floor of traps is many tiles with one tag). */
    static Map<String, List<TudeySceneModel.Entry>> tileGroups(TudeySceneModel scene, ConfigManager cfg) {
        Map<String, List<TudeySceneModel.Entry>> out = new java.util.TreeMap<>();
        for (TudeySceneModel.Entry en : scene.getEntries()) {
            if (!(en instanceof TudeySceneModel.TileEntry)) continue;
            for (String t : tagsOf(en, cfg)) out.computeIfAbsent(t, k -> new ArrayList<>()).add(en);
        }
        return out;
    }

    /** The signals a group of tagged things reacts to. */
    static Set<String> groupSignals(List<TudeySceneModel.Entry> group, ConfigManager cfg) {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (TudeySceneModel.Entry e : group) out.addAll(signalsOf(e, cfg));
        return out;
    }

    /** Things that can be connected to one at a time: those with a tag or a tag to set; tiles that have a tag come as groups by tag instead. */
    static List<TudeySceneModel.Entry> receivers(TudeySceneModel scene, ConfigManager cfg) {
        List<TudeySceneModel.Entry> out = new ArrayList<>();
        for (TudeySceneModel.Entry en : scene.getEntries()) {
            if (!hasConfig(en)) continue;
            try {
                if (en instanceof TudeySceneModel.TileEntry) {
                    // a tile with a tag is in a group; one with none that can be given one (a spike floor, say) is offered by itself
                    if (tagOf(en, cfg) == null && tagControl(en, cfg) != null) out.add(en);
                } else if (tagOf(en, cfg) != null || tagControl(en, cfg) != null) {
                    out.add(en);
                }
            } catch (RuntimeException ignored) {
                // a thing whose config cannot be read is not offered
            }
        }
        return out;
    }

    // ---- changing ----

    /**
     * Settles the tags of the things to be connected, so each connection reaches the thing it is made to and no other:
     * <ul><li>a thing with no tag, or a stand-in such as "(Door Tag)", gets a tag made for this connection;</li>
     * <li>a thing whose tag other things have too gets a tag of its own, unless something else already sends to that shared tag
     * (it would stop reaching the others), in which case the tag stays and a note says so;</li>
     * <li>a thing with a tag of its own keeps it.</li></ul>
     * Returns the targets with the tags to use.
     */
    static List<Target> prepare(TudeySceneModel scene, ConfigManager cfg, Slot slot, TudeySceneModel.Entry from, List<Target> targets, Change change) {
        List<Target> out = new ArrayList<>();
        // tiles of one kind that have no tag and are given one together (a field of spikes) get the same new tag
        Map<String, String> sharedNew = new HashMap<>();
        for (Target t : targets) {
            if (t.entry == null) {
                out.add(t);
                continue;
            }
            String cur = tagOf(t.entry, cfg);
            Control ctl = tagControl(t.entry, cfg);
            String tag = cur;
            if (isMarker(t.entry) && cur != null) {
                tag = cur; // a marker is a path others share: its tag stays
            } else if (cur == null) {
                String kind = t.entry instanceof TudeySceneModel.TileEntry ? ref(t.entry).getName() : null;
                if (kind != null && sharedNew.containsKey(kind)) tag = sharedNew.get(kind);
                else tag = real(t.tag) ? t.tag : connectionTag(from, t.entry, cfg, scene, change);
                if (kind != null) sharedNew.put(kind, tag);
                if (ctl != null) {
                    ctl.write(copyIn(change, t.entry), tag);
                    change.notes.add("gave " + describe(t.entry, cfg) + " the tag " + tag);
                }
            } else {
                int holders = 0;
                for (TudeySceneModel.Entry en : scene.getEntries()) if (hasConfig(en) && tagsOf(en, cfg).contains(cur)) holders++;
                if (holders > 1) {
                    if (ctl != null && !tagUsed(scene, cfg, cur, slot)) {
                        tag = connectionTag(from, t.entry, cfg, scene, change);
                        ctl.write(copyIn(change, t.entry), tag);
                        change.notes.add(describe(t.entry, cfg) + " shared the tag " + cur + " with " + (holders - 1) + " other thing" + (holders == 2 ? "" : "s") + ": it has its own tag " + tag + " now");
                    } else {
                        change.notes.add(describe(t.entry, cfg) + " shares the tag " + cur + " with " + (holders - 1) + " other thing" + (holders == 2 ? "" : "s") + ", which will react too (something else sends to it, so it was left alone)");
                    }
                }
            }
            out.add(new Target(t.entry, tag, t.signal));
        }
        return out;
    }

    /**
     * Makes a connection that reaches nothing reach this thing. A thing with no tag is given the tag sent to (nothing else changes); one with a tag
     * keeps it, and the send is made to send to that tag instead: in a rule, wherever the send is in its action (in a random pick or an "otherwise"
     * as well), and elsewhere as the connection is changed.
     */
    static Change reachWith(TudeySceneModel scene, ConfigManager cfg, Slot slot, Link link, TudeySceneModel.Entry thing) {
        Change change = new Change();
        String cur = tagOf(thing, cfg);
        Control ctl = tagControl(thing, cfg);
        if (ctl != null && (cur == null || cur.isEmpty())) {
            ctl.write(copyIn(change, thing), link.hop.tag);
            change.notes.add("gave " + describe(thing, cfg) + " the tag " + link.hop.tag);
            return change;
        }
        if (cur == null || cur.isEmpty()) {
            change.notes.add("not changed: " + describe(thing, cfg) + " cannot be given a tag");
            return change;
        }
        if (slot instanceof HandlerSlot hs) {
            TudeySceneModel.Entry owner = slot.owner(scene);
            HandlerConfig[] all = logicOf(owner, cfg);
            if (all != null && hs.index >= 0 && hs.index < all.length && all[hs.index] instanceof HandlerConfig.ActionHandlerConfig) {
                HandlerConfig[] next = all.clone();
                HandlerConfig.ActionHandlerConfig h = (HandlerConfig.ActionHandlerConfig) all[hs.index].clone();
                int n = retag(h.action, link.hop.signal, link.hop.tag, cur, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
                if (n > 0) {
                    next[hs.index] = (HandlerConfig) h;
                    return setHandlers(change, scene, cfg, owner, next, "the rule sends " + link.hop.signal + " to " + describe(thing, cfg) + " (its tag " + cur + ") instead of "
                        + link.hop.tag + ", which nothing has");
                }
            }
        }
        if (link.branch == null && slot.editable()) return replace(scene, cfg, slot, link, new Target(thing, null, link.hop.signal));
        change.notes.add("not changed: the send could not be found to change (change it in the rule)");
        return change;
    }

    /** In an action (and everything inside it), sends of this signal to {@code from} are made to send to {@code to}; how many there were. */
    private static int retag(Object o, String signal, String from, String to, Set<Object> seen) {
        if (o == null || !seen.add(o)) return 0;
        if (o instanceof ActionConfig.Signal s && signal.equals(s.name) && s.target instanceof TargetConfig.Tagged t && from.equals(t.tag)) {
            t.tag = to;
            return 1;
        }
        if (o instanceof Object[] arr) {
            int n = 0;
            for (Object x : arr) n += retag(x, signal, from, to, seen);
            return n;
        }
        if (!o.getClass().getName().startsWith("com.threerings.tudey.config.")) return 0;
        int n = 0;
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class) continue;
                try {
                    f.setAccessible(true);
                    n += retag(f.get(o), signal, from, to, seen);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // a field that cannot be read holds no send
                }
            }
        }
        return n;
    }

    /** Adds connections to a slot. */
    static Change add(TudeySceneModel scene, ConfigManager cfg, Slot slot, List<Target> targets) {
        Change change = new Change();
        TudeySceneModel.Entry from = slot.owner(scene);
        List<Target> ready = prepare(scene, cfg, slot, from, targets, change);
        List<Hop> hops = slot.hops(scene, cfg);
        for (Target t : ready) {
            boolean dup = false;
            for (Hop h : hops) if (h.same(t.hop())) dup = true;
            if (!dup) hops.add(t.hop());
        }
        slot.set(scene, cfg, hops, change);
        return change;
    }

    /** Takes one connection away from a slot. */
    static Change remove(TudeySceneModel scene, ConfigManager cfg, Slot slot, Link link) {
        Change change = new Change();
        List<Hop> hops = slot.hops(scene, cfg);
        for (int i = 0; i < hops.size(); i++) if (hops.get(i).same(link.hop)) {
            hops.remove(i);
            break;
        }
        slot.set(scene, cfg, hops, change);
        return change;
    }

    /** Changes one connection of a slot into another (a different thing, or a different signal). */
    static Change replace(TudeySceneModel scene, ConfigManager cfg, Slot slot, Link link, Target target) {
        Change change = new Change();
        Target ready = prepare(scene, cfg, slot, slot.owner(scene), java.util.Collections.singletonList(target), change).get(0);
        List<Hop> hops = slot.hops(scene, cfg);
        for (int i = 0; i < hops.size(); i++) if (hops.get(i).same(link.hop)) hops.set(i, ready.hop().withTimer(hops.get(i).delay, hops.get(i).variance));
        slot.set(scene, cfg, hops, change);
        return change;
    }

    /** Gives a connection a timer, changes its timer, or (0 and 0) takes it away: the signal is sent that long after, and by up to {@code variance} more. */
    static Change timer(TudeySceneModel scene, ConfigManager cfg, Slot slot, Link link, int delay, int variance) {
        Change change = new Change();
        List<Hop> hops = slot.hops(scene, cfg);
        for (int i = 0; i < hops.size(); i++) if (hops.get(i).same(link.hop)) {
            hops.set(i, hops.get(i).withTimer(delay, variance));
            break;
        }
        slot.set(scene, cfg, hops, change);
        Hop made = new Hop(link.hop.signal, link.hop.tag, delay, variance);
        change.notes.add("the signal " + link.hop.signal + " to " + link.hop.tag + (made.timed() ? " is sent " + made.timerText() : " has no timer now"));
        return change;
    }

    /** Writes the slot's connections again the shortest way (a relay that passes on a single signal becomes a direct connection, and goes). */
    static Change simplify(TudeySceneModel scene, ConfigManager cfg, Slot slot) {
        Change change = new Change();
        slot.set(scene, cfg, slot.hops(scene, cfg), change);
        return change;
    }
}
