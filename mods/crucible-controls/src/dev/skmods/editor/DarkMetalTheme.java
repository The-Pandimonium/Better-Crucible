package dev.skmods.editor;

import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.metal.DefaultMetalTheme;

/** Swing's Metal look in dark colours, for the Dark (Legacy) theme: the same controls, borders and fonts as the light one, dark greys and light text. */
final class DarkMetalTheme extends DefaultMetalTheme {
    private static ColorUIResource c(int rgb) {
        return new ColorUIResource(rgb);
    }

    private static final ColorUIResource PRIMARY1 = c(0x7a9cc0), PRIMARY2 = c(0x4b6a8c), PRIMARY3 = c(0x3d5a78);
    private static final ColorUIResource SECONDARY1 = c(0x6e7275), SECONDARY2 = c(0x4a4d50), SECONDARY3 = c(0x3c3f41);
    private static final ColorUIResource TEXT = c(0xdcdcdc), FIELD = c(0x2b2d30), RAISED = c(0x57595c), DIM = c(0x8c8f93);

    @Override
    public String getName() {
        return "Dark";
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

    /** Metal's text (its "black"). */
    @Override
    protected ColorUIResource getBlack() {
        return TEXT;
    }

    /** Metal's field and list background (its "white"). */
    @Override
    protected ColorUIResource getWhite() {
        return FIELD;
    }

    @Override
    public ColorUIResource getControlHighlight() {
        return RAISED;
    }

    @Override
    public ColorUIResource getPrimaryControlHighlight() {
        return RAISED;
    }

    @Override
    public ColorUIResource getInactiveControlTextColor() {
        return DIM;
    }

    @Override
    public ColorUIResource getInactiveSystemTextColor() {
        return DIM;
    }

    @Override
    public ColorUIResource getMenuDisabledForeground() {
        return DIM;
    }

    @Override
    public ColorUIResource getHighlightedTextColor() {
        return TEXT;
    }

    @Override
    public ColorUIResource getMenuSelectedForeground() {
        return TEXT;
    }
}
