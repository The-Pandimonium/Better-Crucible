package dev.skmods.editor;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.UIDefaults;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.metal.OceanTheme;

/**
 * The Dark (Legacy) theme: the editor's Metal look (Ocean) in dark colours. The theme's own colours are the first six and the two ends (text and field
 * background); what the look keeps outside its theme (the colours of its gradients, a few fixed greys and blues) is changed when its table is made: every
 * light colour in it becomes a dark one of the same hue, every dark text colour a light one.
 */
final class DarkMetalTheme extends OceanTheme {
    private static final ColorUIResource PRIMARY1 = new ColorUIResource(0x7aa7de), PRIMARY2 = new ColorUIResource(0x40648f),
        PRIMARY3 = new ColorUIResource(0x2f4f78), SECONDARY1 = new ColorUIResource(0x868b91), SECONDARY2 = new ColorUIResource(0x6a6f75),
        SECONDARY3 = new ColorUIResource(0x3c3f41), BLACK = new ColorUIResource(0xf2f3f4), WHITE = new ColorUIResource(0x2b2d30);

    @Override
    public String getName() {
        return "Dark Ocean";
    }

    @Override
    protected ColorUIResource getPrimary1() {
        return PRIMARY1;
    }

    @Override
    protected ColorUIResource getPrimary2() {
        return PRIMARY2;
    }

    @Override
    protected ColorUIResource getPrimary3() {
        return PRIMARY3;
    }

    @Override
    protected ColorUIResource getSecondary1() {
        return SECONDARY1;
    }

    @Override
    protected ColorUIResource getSecondary2() {
        return SECONDARY2;
    }

    @Override
    protected ColorUIResource getSecondary3() {
        return SECONDARY3;
    }

    @Override
    protected ColorUIResource getBlack() {
        return BLACK;
    }

    @Override
    protected ColorUIResource getWhite() {
        return WHITE;
    }

    @Override
    public void addCustomEntriesToTable(UIDefaults table) {
        super.addCustomEntriesToTable(table);
        for (Map.Entry<Object, Object> en : new ArrayList<>(table.entrySet())) {
            Object k = en.getKey(), v = en.getValue();
            if (v instanceof Color) {
                table.put(k, tableColor(k, (Color) v));
            } else if (v instanceof List<?> && ((List<?>) v).stream().anyMatch(x -> x instanceof Color)) {
                List<Object> n = new ArrayList<>();
                for (Object x : (List<?>) v) n.add(x instanceof Color ? tableColor(k, (Color) x) : x);
                table.put(k, n);
            }
        }
    }

    /** A colour of the look's table in its dark form: lights become darks, dark texts become light, the rest stays. */
    private static Color tableColor(Object key, Color c) {
        String k = String.valueOf(key);
        boolean text = k.endsWith("oreground") || k.endsWith("Text") || k.endsWith("text") || k.endsWith("TextColor") || k.endsWith("Color") && k.contains("ext")
            || k.endsWith("itleColor"); // the titles of borders (the editors make new ones whenever an entry is added or moved)
        Color n = c;
        if (text) {
            if (DarkMode.lum(c) < 120) n = lighten(c);
        } else if (DarkMode.lum(c) > 140) {
            n = darken(c);
        }
        return n == c ? c : new ColorUIResource(n);
    }

    /** White becomes 43, the panel grey (238) about 56, the shades between keep their order (as DarkMode's for Dark (Legacy)). */
    private static Color darken(Color c) {
        int l = Math.max(1, DarkMode.lum(c));
        float k = Math.max(34f, 224f - 0.71f * l) / l;
        return new Color(Math.min(255, Math.round(c.getRed() * k)), Math.min(255, Math.round(c.getGreen() * k)), Math.min(255, Math.round(c.getBlue() * k)),
            c.getAlpha());
    }

    /** A dark text colour as a light one of the same hue (as DarkMode's for Dark (Legacy)). */
    private static Color lighten(Color c) {
        float[] hsb = Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
        float s = hsb[1] > 0.12f ? Math.min(0.9f, hsb[1]) : hsb[1];
        float b = hsb[1] <= 0.12f && DarkMode.lum(c) >= 60 ? 0.82f : 0.96f;
        Color n = Color.getHSBColor(hsb[0], s, b);
        while (DarkMode.lum(n) < 150 && s > 0.12f) {
            s -= 0.05f;
            n = Color.getHSBColor(hsb[0], s, b);
        }
        return new Color(n.getRed(), n.getGreen(), n.getBlue(), c.getAlpha());
    }
}
