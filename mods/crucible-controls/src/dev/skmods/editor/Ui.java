package dev.skmods.editor;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.SwingConstants;
import javax.swing.UIManager;

/**
 * The look the mod's tools share: cards with a coloured edge, small coloured labels ("chips") for signals, tags and how serious a problem is, drawn
 * icons, flat buttons, section headings and a word for an empty list. Every colour is chosen when it is painted, from whether Dark Mode is on, so a
 * panel made in one look is right in the other too (nothing here sets a colour that {@link DarkMode} would have to change).
 */
final class Ui {
    private Ui() {
    }

    // ---- colours ----

    static boolean dark() {
        return DarkMode.on();
    }

    /** The panel's own colour, as the look paints it. */
    static Color panel() {
        Color c = UIManager.getColor("Panel.background");
        return c != null ? c : dark() ? new Color(0x3c3f41) : new Color(0xeeeeee);
    }

    static Color card() {
        return dark() ? new Color(0x45484b) : new Color(0xfbfbfc);
    }

    static Color cardHover() {
        return dark() ? new Color(0x4c5054) : new Color(0xf2f4f7);
    }

    static Color line() {
        return dark() ? new Color(0x5a5e62) : new Color(0xd5d8dc);
    }

    static Color text() {
        return dark() ? new Color(0xdfe1e5) : new Color(0x1f2328);
    }

    static Color muted() {
        return dark() ? new Color(0xa0a5ab) : new Color(0x656d76);
    }

    /** The colours that mean something: a problem, a warning, a note, all is well, and the accent of what can be clicked. */
    enum Tone {
        ERROR(0xf47067, 0xcf222e), WARNING(0xdaaa3f, 0x9a6700), NOTE(0x6cb6ff, 0x0969da), OK(0x6bc46d, 0x1a7f37), ACCENT(0x6cb6ff, 0x0969da),
        SIGNAL(0xf0a050, 0xbc4c00), TAG(0xc297ff, 0x8250df), TIMER(0x56d4dd, 0x1b7c83), NEUTRAL(0xa0a5ab, 0x656d76), PINK(0xfc8dc7, 0xbf3989);

        private final int darkRgb, lightRgb;

        Tone(int darkRgb, int lightRgb) {
            this.darkRgb = darkRgb;
            this.lightRgb = lightRgb;
        }

        Color color() {
            return new Color(dark() ? darkRgb : lightRgb);
        }

        /** The colour, faint, for a background. */
        Color faint() {
            Color c = color();
            return new Color(c.getRed(), c.getGreen(), c.getBlue(), dark() ? 46 : 30);
        }
    }

    /** A tool's own colour (its outlines in the scene) as a colour for its panel. */
    static Color of(float[] rgb) {
        Color c = new Color(rgb[0], rgb[1], rgb[2]);
        if (dark()) return c;
        float[] hsb = Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
        return Color.getHSBColor(hsb[0], Math.min(1f, hsb[1] * 1.1f), Math.min(hsb[2], 0.62f)); // dark enough to read on white
    }

    // ---- fonts ----

    private static Font base;

    static Font font() {
        if (base == null) {
            Font f = new Font("Segoe UI", Font.PLAIN, 12);
            if (!"Segoe UI".equals(f.getFamily())) {
                Font l = UIManager.getFont("Label.font");
                f = (l != null ? l : new Font(Font.SANS_SERIF, Font.PLAIN, 12)).deriveFont(Font.PLAIN, 12f);
            }
            base = f;
        }
        return base;
    }

    static Font font(int style, float size) {
        return font().deriveFont(style, size);
    }

    static void smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    // ---- text ----

    enum Role {
        TITLE, HEADING, BODY, MUTED, SMALL, MONO
    }

    /** A label whose colour and font follow its role (and the look, when it changes). HTML text wraps at {@code width} when that is above 0. */
    static final class Text extends JLabel {
        private final Role role;
        private Color tone;

        Text(String text, Role role) {
            super(text);
            this.role = role;
            setFont(switch (role) {
                case TITLE -> font(Font.BOLD, 14f);
                case HEADING -> font(Font.BOLD, 11f);
                case BODY -> font();
                case MUTED -> font();
                case SMALL -> font(Font.PLAIN, 11f);
                case MONO -> new Font(Font.MONOSPACED, Font.PLAIN, 12);
            });
            setAlignmentX(LEFT_ALIGNMENT);
        }

        Text tone(Color c) {
            tone = c;
            repaint();
            return this;
        }

        @Override
        public Color getForeground() {
            if (tone != null) return tone;
            if (role == null) return super.getForeground(); // (asked while it is being made)
            return role == Role.MUTED || role == Role.SMALL || role == Role.HEADING ? muted() : text();
        }
    }

    static Text text(String s, Role role) {
        return new Text(s, role);
    }

    /** Text that wraps at the width (HTML, escaped here). */
    static Text wrap(String s, Role role, int width) {
        return new Text("<html><body style='width:" + width + "px'>" + escape(s) + "</body></html>", role);
    }

    /** HTML that wraps at the width (the caller escapes what needs it). */
    static Text html(String html, Role role, int width) {
        return new Text("<html><body style='width:" + width + "px'>" + html + "</body></html>", role);
    }

    /** A colour as html writes it. */
    static String css(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** A small heading over a part of a panel: its name in capitals, and a count when there is one. */
    static JComponent section(String title, String count) {
        JPanel p = clear(new JPanel(new BorderLayout(6, 0)));
        JPanel left = clear(new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0)));
        left.add(text(title.toUpperCase(), Role.HEADING));
        if (count != null) left.add(chip(count, Tone.NEUTRAL));
        p.add(left, BorderLayout.WEST);
        p.add(new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(line());
                g.fillRect(0, getHeight() / 2, getWidth(), 1);
            }
        }, BorderLayout.CENTER);
        p.setBorder(BorderFactory.createEmptyBorder(8, 0, 2, 2));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    // ---- chips ----

    /** A small rounded label in a colour: a signal, a tag, how serious something is. */
    static final class Chip extends JLabel {
        private final Tone tone;

        Chip(String text, Tone tone, Icon icon) {
            super(text, icon, SwingConstants.LEFT);
            this.tone = tone;
            setFont(font(Font.BOLD, 11f));
            setBorder(BorderFactory.createEmptyBorder(1, 7, 1, 7));
            setIconTextGap(3);
            setOpaque(false);
            setAlignmentX(LEFT_ALIGNMENT);
        }

        @Override
        public Color getForeground() {
            return tone == null ? super.getForeground() : tone.color();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            if (tone == null) { g.dispose(); super.paintComponent(g0); return; }
            g.setColor(tone.faint());
            g.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight()));
            g.setColor(new Color(tone.color().getRed(), tone.color().getGreen(), tone.color().getBlue(), 90));
            g.draw(new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 2, getHeight() - 2, getHeight(), getHeight()));
            g.dispose();
            super.paintComponent(g0);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }
    }

    static Chip chip(String text, Tone tone) {
        return new Chip(text, tone, null);
    }

    static Chip chip(String text, Tone tone, Glyph glyph) {
        return new Chip(text, tone, glyph == null ? null : glyph.icon(11, tone));
    }

    /** Chips and text in a line, wrapping to the next when the panel is narrow. */
    static JPanel flow(Component... parts) {
        JPanel p = clear(new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 2)));
        for (Component c : parts) if (c != null) p.add(c);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    // ---- cards ----

    /** A rounded panel a little lighter than the one it is on, with a coloured edge at its left when it has a tone. */
    static class Card extends JPanel {
        private Color edge;
        private boolean hover;

        Card(Color edge) {
            super(new BorderLayout(8, 2));
            this.edge = edge;
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(7, edge != null ? 12 : 9, 7, 7));
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        void edge(Color c) {
            edge = c;
            repaint();
        }

        /** Lighter under the mouse (for cards that do something when clicked). */
        Card hoverable(Runnable click) {
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseEntered(java.awt.event.MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(java.awt.event.MouseEvent e) {
                    hover = false;
                    repaint();
                }

                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (click != null && javax.swing.SwingUtilities.isLeftMouseButton(e)) click.run();
                }
            });
            return this;
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            float w = getWidth() - 1, h = getHeight() - 1;
            RoundRectangle2D.Float r = new RoundRectangle2D.Float(0, 0, w, h, 10, 10);
            g.setColor(hover ? cardHover() : card());
            g.fill(r);
            if (edge != null) {
                java.awt.Shape clip = g.getClip();
                g.clip(r);
                g.setColor(edge);
                g.fillRect(0, 0, 4, getHeight());
                g.setClip(clip);
            }
            g.setColor(line());
            g.draw(r);
            g.dispose();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    static Card card(Color edge) {
        return new Card(edge);
    }

    /**
     * A card of the usual kind: an icon at the left, a title and lines under it, and buttons at the right.
     *
     * @param lines the parts under the title (text, chips, anything), in order
     */
    static Card item(Glyph glyph, Tone tone, String title, JComponent[] lines, JComponent... actions) {
        Card c = card(tone == null ? null : tone.color());
        if (glyph != null) {
            JLabel icon = new JLabel(glyph.icon(16, tone));
            icon.setVerticalAlignment(SwingConstants.TOP);
            icon.setBorder(BorderFactory.createEmptyBorder(1, 0, 0, 0));
            c.add(icon, BorderLayout.WEST);
        }
        JPanel body = stack(2);
        if (title != null) body.add(html("<b>" + escape(title) + "</b>", Role.BODY, 230));
        if (lines != null) for (JComponent l : lines) if (l != null) body.add(l);
        c.add(body, BorderLayout.CENTER);
        if (actions.length > 0) c.add(actionsTop(actions), BorderLayout.EAST);
        return c;
    }

    /** Buttons side by side, at the top. */
    static JComponent actionsTop(JComponent... buttons) {
        JPanel row = clear(new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0)));
        for (JComponent b : buttons) if (b != null) row.add(b);
        JPanel wrap = clear(new JPanel(new BorderLayout()));
        wrap.add(row, BorderLayout.NORTH);
        return wrap;
    }

    /** Buttons side by side, centred on the height of the row they end (a row of one or two lines: a connection, a sender). */
    static JComponent actions(JComponent... buttons) {
        JPanel row = clear(new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0)));
        for (JComponent b : buttons) if (b != null) row.add(b);
        JPanel wrap = clear(new JPanel(new java.awt.GridBagLayout()));
        wrap.add(row);
        return wrap;
    }

    // ---- layout ----

    /** A column of parts with a gap between them, each as wide as the column. */
    static JPanel stack(int gap) {
        JPanel p = new JPanel() {
            @Override
            public Component add(Component c) {
                if (getComponentCount() > 0 && gap > 0) super.add(Box.createVerticalStrut(gap));
                if (c instanceof JComponent) ((JComponent) c).setAlignmentX(Component.LEFT_ALIGNMENT);
                return super.add(c);
            }
        };
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setOpaque(false);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    static <T extends JComponent> T clear(T c) {
        c.setOpaque(false);
        return c;
    }

    /** A list in a scroll pane with no border of its own, its top part at the top. */
    static JScrollPane scroll(JComponent list) {
        JPanel wrap = new Tracking();
        wrap.setOpaque(false);
        wrap.add(list, BorderLayout.NORTH);
        JScrollPane s = new JScrollPane(wrap, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        s.setBorder(BorderFactory.createEmptyBorder());
        s.setOpaque(false);
        s.getViewport().setOpaque(false);
        s.getVerticalScrollBar().setUnitIncrement(16);
        return s;
    }

    /** A panel as wide as the scroll pane it is in (so what is in it wraps instead of running off the side). */
    static final class Tracking extends JPanel implements javax.swing.Scrollable {
        Tracking() {
            super(new BorderLayout());
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle r, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle r, int orientation, int direction) {
            return Math.max(16, r.height - 32);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    /** What a list says when it has nothing in it: a big faint icon, a line, and what to do. */
    static JComponent empty(Glyph glyph, Tone tone, String headline, String detail) {
        JPanel p = stack(4);
        p.setBorder(BorderFactory.createEmptyBorder(18, 8, 18, 8));
        JLabel icon = new JLabel(glyph.icon(28, tone));
        icon.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(icon);
        p.add(text(headline, Role.BODY));
        if (detail != null) p.add(wrap(detail, Role.MUTED, 300));
        return p;
    }

    // ---- buttons ----

    /** A flat button: no frame until the mouse is over it; a filled one for the main action of a panel. */
    static final class Flat extends JButton {
        private final boolean primary;
        private boolean danger;

        Flat(String text, Glyph glyph, boolean primary) {
            super(text);
            this.primary = primary;
            if (glyph != null) setIcon(glyph.icon(13, primary ? null : Tone.ACCENT));
            setFont(font(primary ? Font.BOLD : Font.PLAIN, 12f));
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setMargin(new Insets(2, text == null || text.isEmpty() ? 4 : 8, 2, text == null || text.isEmpty() ? 4 : 8));
            setBorder(BorderFactory.createEmptyBorder(3, text == null || text.isEmpty() ? 5 : 9, 3, text == null || text.isEmpty() ? 5 : 9));
            setIconTextGap(5);
        }

        /** Every button with text is as tall as the others (with an icon or without), and one with only an icon is a square: icon and text sit in the middle. */
        @Override
        public java.awt.Dimension getPreferredSize() {
            java.awt.Dimension d = super.getPreferredSize();
            if (getText() == null || getText().isEmpty()) {
                int s = Math.max(24, Math.max(d.width, d.height));
                return new java.awt.Dimension(s, s);
            }
            return new java.awt.Dimension(d.width, Math.max(d.height, 26));
        }

        @Override
        public java.awt.Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public java.awt.Dimension getMaximumSize() {
            return getPreferredSize();
        }

        /** Red text and icon: a button that removes things. */
        Flat danger() {
            danger = true;
            if (getIcon() instanceof GlyphIcon) setIcon(((GlyphIcon) getIcon()).glyph.icon(13, Tone.ERROR));
            return this;
        }

        @Override
        public Color getForeground() {
            if (primary) return Color.WHITE;
            if (danger && isEnabled()) return Tone.ERROR.color();
            return isEnabled() ? text() : muted();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            RoundRectangle2D.Float r = new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
            boolean over = getModel().isRollover() && isEnabled(), down = getModel().isPressed();
            if (primary) {
                Color a = Tone.ACCENT.color();
                if (!dark()) a = new Color(0x1f6feb);
                else a = new Color(0x316dca);
                if (!isEnabled()) a = new Color(a.getRed(), a.getGreen(), a.getBlue(), 110);
                else if (down) a = a.darker();
                else if (over) a = a.brighter();
                g.setColor(a);
                g.fill(r);
            } else {
                if (over || down) {
                    g.setColor(down ? line() : cardHover());
                    g.fill(r);
                }
                g.setColor(over ? line() : new Color(line().getRed(), line().getGreen(), line().getBlue(), 150));
                g.draw(r);
            }
            g.dispose();
            super.paintComponent(g0);
        }
    }

    static Flat button(String text, Glyph glyph, Runnable action, String tip) {
        Flat b = new Flat(text, glyph, false);
        b.setToolTipText(tip);
        if (action != null) b.addActionListener(ev -> action.run());
        return b;
    }

    static Flat primary(String text, Glyph glyph, Runnable action, String tip) {
        Flat b = new Flat(text, glyph, true);
        b.setToolTipText(tip);
        if (action != null) b.addActionListener(ev -> action.run());
        return b;
    }

    /** A button that is only an icon (what it does is in its tip). */
    static Flat icon(Glyph glyph, Runnable action, String tip) {
        Flat b = new Flat("", glyph, false);
        b.setToolTipText(tip);
        if (action != null) b.addActionListener(ev -> action.run());
        return b;
    }

    /** A pill that is on or off, with a count: a filter of a list. */
    static final class Toggle extends JToggleButton {
        private final Tone tone;

        Toggle(String text, Tone tone, boolean on) {
            super(text, on);
            this.tone = tone;
            setFont(font(Font.BOLD, 11f));
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        }

        @Override
        public Color getForeground() {
            if (tone == null) return super.getForeground(); // (asked while it is being made)
            return isSelected() ? tone.color() : muted();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            RoundRectangle2D.Float r = new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
            if (isSelected()) {
                g.setColor(tone.faint());
                g.fill(r);
                g.setColor(tone.color());
            } else {
                g.setColor(line());
            }
            g.draw(r);
            g.dispose();
            super.paintComponent(g0);
        }
    }

    static Toggle toggle(String text, Tone tone, boolean on, Runnable changed) {
        Toggle t = new Toggle(text, tone, on);
        if (changed != null) t.addActionListener(ev -> changed.run());
        return t;
    }

    /** The top of a tool's panel: its name, a line on what it is for, and its main buttons at the right. */
    static JComponent header(Glyph glyph, Color color, String title, String subtitle, JComponent... actions) {
        JPanel p = clear(new JPanel(new BorderLayout(8, 0)));
        p.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));
        if (glyph != null) {
            JLabel icon = new JLabel(glyph.icon(22, color));
            icon.setVerticalAlignment(SwingConstants.TOP);
            p.add(icon, BorderLayout.WEST);
        }
        JPanel t = stack(1);
        t.add(text(title, Role.TITLE));
        if (subtitle != null) t.add(wrap(subtitle, Role.MUTED, actions.length > 0 ? 205 : 300));
        p.add(t, BorderLayout.CENTER);
        if (actions.length > 0) p.add(actions(actions), BorderLayout.EAST);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    /** A line of status under a panel, in the colour of what it says. */
    static final class Status extends JLabel {
        private Tone tone = Tone.NEUTRAL;

        Status() {
            super(" ");
            setFont(font(Font.PLAIN, 11.5f));
            setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
        }

        void say(String text, Tone t) {
            tone = t == null ? Tone.NEUTRAL : t;
            setIcon(t == Tone.ERROR ? Glyph.ERROR.icon(12, t) : t == Tone.OK ? Glyph.CHECK.icon(12, t) : t == Tone.WARNING ? Glyph.WARNING.icon(12, t) : null);
            // a status is a sentence: it starts with a capital (the notes of a change are written to be joined, in lower case)
            if (text != null && !text.isEmpty() && Character.isLowerCase(text.charAt(0))) text = Character.toUpperCase(text.charAt(0)) + text.substring(1);
            setText("<html><body style='width:330px'>" + escape(text) + "</body></html>");
        }

        @Override
        public Color getForeground() {
            return tone == null || tone == Tone.NEUTRAL ? muted() : tone.color();
        }
    }

    // ---- icons ----

    /** Small icons drawn with lines (no image files), in the colour of a tone or of the component they are on. */
    enum Glyph {
        ERROR, WARNING, NOTE, CHECK, GO, SELECT, EYE, TAG, LINK, PLUS, TRASH, EDIT, TIMER, SIGNAL, ARROW, REFRESH, SEARCH, CHEVRON_RIGHT, CHEVRON_DOWN,
        LAYERS, BOLT, FLAG, CHART, PIN, RULER, SWAP, NOTE_PAD, WIRE, IN, OUT, MARKER, SPAWN, HEART, SWORD, AREA, DICE, VARIABLE, PLAY, STOP, FILTER, STEPS;

        /** The icon in the tone's colour (or the component's text colour when the tone is null). */
        Icon icon(int size, Tone tone) {
            return new GlyphIcon(this, size, tone, null);
        }

        Icon icon(int size, Color color) {
            return new GlyphIcon(this, size, null, color);
        }
    }

    private static final class GlyphIcon implements Icon {
        private final Glyph glyph;
        private final int size;
        private final Tone tone;
        private final Color color;

        GlyphIcon(Glyph glyph, int size, Tone tone, Color color) {
            this.glyph = glyph;
            this.size = size;
            this.tone = tone;
            this.color = color;
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            g.translate(x, y);
            float s = size / 16f;
            g.scale(s, s);
            Color col = color != null ? color : tone != null ? tone.color() : c != null ? c.getForeground() : text();
            if (c instanceof javax.swing.AbstractButton && !c.isEnabled()) col = muted();
            g.setColor(col);
            g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            draw(g, glyph, col);
            g.dispose();
        }
    }

    private static void draw(Graphics2D g, Glyph glyph, Color col) {
        switch (glyph) {
            case ERROR -> {
                g.fillOval(1, 1, 14, 14);
                g.setColor(contrast(col));
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(8, 4, 8, 9);
                g.fillOval(7, 11, 2, 2);
            }
            case WARNING -> {
                Path2D p = new Path2D.Float();
                p.moveTo(8, 1.2);
                p.lineTo(15, 14.5);
                p.lineTo(1, 14.5);
                p.closePath();
                g.fill(p);
                g.setColor(contrast(col));
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(8, 6, 8, 10);
                g.fillOval(7, 11, 2, 2);
            }
            case NOTE -> {
                g.fillOval(1, 1, 14, 14);
                g.setColor(contrast(col));
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(8, 7, 8, 12);
                g.fillOval(7, 3, 2, 2);
            }
            case CHECK -> {
                g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawPolyline(new int[] {3, 7, 13}, new int[] {8, 12, 4}, 3);
            }
            case GO -> {
                g.drawOval(3, 3, 10, 10);
                g.drawLine(8, 0, 8, 4);
                g.drawLine(8, 12, 8, 16);
                g.drawLine(0, 8, 4, 8);
                g.drawLine(12, 8, 16, 8);
                g.fillOval(6, 6, 4, 4);
            }
            case SELECT -> {
                Path2D p = new Path2D.Float();
                p.moveTo(3, 2);
                p.lineTo(3, 14);
                p.lineTo(6.5, 10.5);
                p.lineTo(9, 15);
                p.lineTo(11, 14);
                p.lineTo(8.5, 9.5);
                p.lineTo(13, 9.5);
                p.closePath();
                g.draw(p);
            }
            case EYE -> {
                Path2D p = new Path2D.Float();
                p.moveTo(1, 8);
                p.quadTo(8, 0, 15, 8);
                p.quadTo(8, 16, 1, 8);
                g.draw(p);
                g.fillOval(6, 6, 4, 4);
            }
            case TAG -> {
                Path2D p = new Path2D.Float();
                p.moveTo(2, 2);
                p.lineTo(8, 2);
                p.lineTo(14.5, 8.5);
                p.lineTo(8.5, 14.5);
                p.lineTo(2, 8);
                p.closePath();
                g.draw(p);
                g.fillOval(4, 4, 3, 3);
            }
            case LINK -> {
                g.drawRoundRect(1, 6, 8, 5, 5, 5);
                g.drawRoundRect(7, 5, 8, 5, 5, 5);
            }
            case PLUS -> {
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(8, 3, 8, 13);
                g.drawLine(3, 8, 13, 8);
            }
            case TRASH -> {
                g.drawLine(2, 4, 14, 4);
                g.drawLine(6, 4, 6, 2);
                g.drawLine(6, 2, 10, 2);
                g.drawLine(10, 2, 10, 4);
                g.drawPolyline(new int[] {3, 4, 12, 13}, new int[] {4, 14, 14, 4}, 4);
                g.drawLine(7, 7, 7, 11);
                g.drawLine(9, 7, 9, 11);
            }
            case EDIT -> {
                Path2D p = new Path2D.Float();
                p.moveTo(2, 14);
                p.lineTo(3, 10);
                p.lineTo(11, 2);
                p.lineTo(14, 5);
                p.lineTo(6, 13);
                p.closePath();
                g.draw(p);
            }
            case TIMER -> {
                g.drawOval(2, 3, 12, 12);
                g.drawLine(8, 9, 8, 6);
                g.drawLine(8, 9, 10, 11);
                g.drawLine(6, 1, 10, 1);
            }
            case SIGNAL, BOLT -> {
                Path2D p = new Path2D.Float();
                p.moveTo(9, 1);
                p.lineTo(3, 9);
                p.lineTo(8, 9);
                p.lineTo(7, 15);
                p.lineTo(13, 7);
                p.lineTo(8, 7);
                p.closePath();
                g.fill(p);
            }
            case ARROW -> {
                g.drawLine(2, 8, 14, 8);
                g.drawPolyline(new int[] {9, 14, 9}, new int[] {3, 8, 13}, 3);
            }
            case REFRESH -> {
                g.drawArc(2, 2, 12, 12, 40, 280);
                g.drawPolyline(new int[] {14, 13, 10}, new int[] {2, 6, 5}, 3);
            }
            case SEARCH -> {
                g.drawOval(2, 2, 9, 9);
                g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(10, 10, 14, 14);
            }
            case CHEVRON_RIGHT -> g.drawPolyline(new int[] {6, 11, 6}, new int[] {3, 8, 13}, 3);
            case CHEVRON_DOWN -> g.drawPolyline(new int[] {3, 8, 13}, new int[] {6, 11, 6}, 3);
            case LAYERS -> {
                g.drawPolygon(new int[] {8, 15, 8, 1}, new int[] {2, 6, 10, 6}, 4);
                g.drawPolyline(new int[] {1, 8, 15}, new int[] {10, 14, 10}, 3);
            }
            case FLAG -> {
                g.drawLine(3, 15, 3, 1);
                g.fillPolygon(new int[] {3, 13, 10, 13, 3}, new int[] {2, 2, 5, 9, 9}, 5);
            }
            case CHART -> {
                g.fillRect(2, 9, 3, 6);
                g.fillRect(7, 5, 3, 10);
                g.fillRect(12, 2, 3, 13);
            }
            case PIN -> {
                g.drawOval(4, 1, 8, 8);
                g.drawLine(8, 9, 8, 15);
                g.fillOval(6, 3, 4, 4);
            }
            case RULER -> {
                g.drawRect(1, 5, 14, 6);
                for (int i = 4; i < 14; i += 3) g.drawLine(i, 5, i, i % 2 == 0 ? 8 : 7);
            }
            case SWAP -> {
                g.drawLine(2, 5, 13, 5);
                g.drawPolyline(new int[] {10, 13, 10}, new int[] {2, 5, 8}, 3);
                g.drawLine(14, 11, 3, 11);
                g.drawPolyline(new int[] {6, 3, 6}, new int[] {8, 11, 14}, 3);
            }
            case NOTE_PAD -> {
                g.drawRoundRect(3, 1, 10, 14, 3, 3);
                g.drawLine(5, 5, 11, 5);
                g.drawLine(5, 8, 11, 8);
                g.drawLine(5, 11, 9, 11);
            }
            case WIRE -> {
                g.draw(new java.awt.geom.CubicCurve2D.Float(3, 12, 3, 4, 13, 12, 13, 4));
                g.fillOval(1, 11, 4, 4);
                g.fillOval(11, 1, 4, 4);
            }
            case IN -> {
                g.drawLine(1, 8, 10, 8);
                g.drawPolyline(new int[] {6, 10, 6}, new int[] {4, 8, 12}, 3);
                g.drawLine(14, 2, 14, 14);
            }
            case OUT -> {
                g.drawLine(2, 2, 2, 14);
                g.drawLine(5, 8, 14, 8);
                g.drawPolyline(new int[] {10, 14, 10}, new int[] {4, 8, 12}, 3);
            }
            case MARKER -> {
                g.drawPolygon(new int[] {8, 14, 8, 2}, new int[] {1, 8, 15, 8}, 4);
                g.fillOval(6, 6, 4, 4);
            }
            case SPAWN -> {
                g.drawOval(5, 1, 6, 6);
                g.drawArc(2, 8, 12, 12, 0, 180);
                g.drawLine(13, 1, 13, 5);
                g.drawLine(11, 3, 15, 3);
            }
            case HEART -> {
                Path2D p = new Path2D.Float();
                p.moveTo(8, 14);
                p.curveTo(-2, 7, 3, -1, 8, 4.5);
                p.curveTo(13, -1, 18, 7, 8, 14);
                g.fill(p);
            }
            case SWORD -> {
                g.drawLine(3, 13, 13, 3);
                g.drawLine(13, 3, 14, 2);
                g.drawLine(2, 10, 6, 14);
                g.drawLine(1, 15, 3, 13);
            }
            case AREA -> {
                float[] dash = {2f, 2f};
                g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, dash, 0f));
                g.drawRect(2, 2, 12, 12);
            }
            case DICE -> {
                g.drawRoundRect(2, 2, 12, 12, 4, 4);
                g.fillOval(4, 4, 3, 3);
                g.fillOval(9, 9, 3, 3);
                g.fillOval(6, 6, 3, 3);
            }
            case VARIABLE -> {
                g.setFont(font(Font.BOLD, 11f));
                g.drawString("x", 3, 12);
                g.drawLine(10, 5, 14, 5);
                g.drawLine(10, 9, 14, 9);
            }
            case PLAY -> g.fillPolygon(new int[] {4, 13, 4}, new int[] {2, 8, 14}, 3);
            case STOP -> g.fillRoundRect(3, 3, 10, 10, 2, 2);
            case FILTER -> g.drawPolygon(new int[] {1, 15, 10, 10, 6, 6}, new int[] {2, 2, 8, 14, 12, 8}, 6);
            case STEPS -> {
                g.drawPolyline(new int[] {1, 5, 5, 10, 10, 15}, new int[] {14, 14, 9, 9, 4, 4}, 6);
            }
        }
    }

    /** White or black, whichever reads on the colour (the mark inside a filled icon). */
    private static Color contrast(Color c) {
        return DarkMode.lum(c) > 150 ? new Color(0x1f2328) : Color.WHITE;
    }

    // ---- a flow layout that wraps inside a column ----

    /** A FlowLayout whose preferred height is the height of all its rows at the width it is given (a plain FlowLayout asks for one long row). */
    static final class WrapLayout extends FlowLayout {
        WrapLayout(int align, int hgap, int vgap) {
            super(align, hgap, vgap);
        }

        private static final String ASKED = "skmods.wrap.asked";

        @Override
        public Dimension preferredLayoutSize(java.awt.Container target) {
            return size(target, true);
        }

        /**
         * Laid out at its real width: when that gives another height than it has, or the panel it is in has less room than it needs now (the
         * panels around it were sized before its width was known: one row, when the buttons need two), it asks again, and they make room.
         */
        @Override
        public void layoutContainer(java.awt.Container target) {
            super.layoutContainer(target);
            if (target.getWidth() <= 0 || !(target instanceof JComponent)) return;
            JComponent j = (JComponent) target;
            int h = size(target, true).height;
            java.awt.Container up = target.getParent();
            boolean cramped = up != null && up.getHeight() > 0 && up.getHeight() < up.getPreferredSize().height;
            if ((h != target.getHeight() || cramped) && !Integer.valueOf(h).equals(j.getClientProperty(ASKED))) {
                j.putClientProperty(ASKED, h); // asked once for this height (no asking again and again)
                javax.swing.SwingUtilities.invokeLater(j::revalidate);
            }
        }

        @Override
        public Dimension minimumLayoutSize(java.awt.Container target) {
            Dimension d = size(target, false);
            d.width -= getHgap() + 1;
            return d;
        }

        private Dimension size(java.awt.Container target, boolean preferred) {
            synchronized (target.getTreeLock()) {
                int width = target.getSize().width;
                java.awt.Container c = target;
                while (width == 0 && c.getParent() != null) {
                    c = c.getParent();
                    width = c.getSize().width;
                }
                if (width == 0) width = 330;
                Insets in = target.getInsets();
                int max = width - (in.left + in.right + getHgap() * 2);
                Dimension d = new Dimension(0, 0);
                int rowW = 0, rowH = 0;
                for (Component m : target.getComponents()) {
                    if (!m.isVisible()) continue;
                    Dimension s = preferred ? m.getPreferredSize() : m.getMinimumSize();
                    if (rowW + s.width > max && rowW > 0) {
                        d.width = Math.max(d.width, rowW);
                        d.height += rowH + getVgap();
                        rowW = 0;
                        rowH = 0;
                    }
                    if (rowW > 0) rowW += getHgap();
                    rowW += s.width;
                    rowH = Math.max(rowH, s.height);
                }
                d.width = Math.max(d.width, rowW);
                d.height += rowH;
                d.width += in.left + in.right + getHgap() * 2;
                d.height += in.top + in.bottom + getVgap() * 2;
                return d;
            }
        }
    }

    /** How wide the text of a font is (to size things that draw it). */
    static int width(String s, Font f, Component c) {
        FontMetrics m = c.getFontMetrics(f);
        return m.stringWidth(s);
    }
}
