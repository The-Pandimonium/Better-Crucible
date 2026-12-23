package dev.skmods.editor;

import com.samskivert.util.Randoms;
import com.threerings.opengl.gui.e.Rectangle;
import com.threerings.tudey.util.Coord;
import com.threerings.tudey.util.CoordSet;

/**
 * Quick versions of the two searches the Ground and Wall brushes make while they fill an area (the game's TilePainter calls these in place of
 * {@link CoordSet#getLargestRegion} and {@link CoordSet#pickRandom(int, int, Coord)}; see the mod's patches). The painter lays one tile at a time and
 * searches the cells still to fill again for each: the game's searches look at a whole rectangle from every cell, so a 48x48 brush took about four
 * seconds and a 96x96 one over a minute. These read the cells into a grid once a search and give the same answers (the largest rectangle of cells to
 * fill; a place, at random, among all those where a tile of that size fits), in a few milliseconds.
 */
public final class FastPaint {
    /** Below this many cells the game's own search is quick enough (and is kept as it is). */
    private static final int SMALL = 48;
    /** A set spread so wide that a grid of it would be too big: the game's own search. */
    private static final long MAX_GRID = 4_000_000L;

    private FastPaint() {
    }

    /** The cells of a set as a grid: {@code cell[(y - y0) * w + (x - x0)]}. */
    private static final class Grid {
        int x0, y0, w, h;
        boolean[] cell;

        static Grid of(CoordSet set) {
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
            for (Coord c : set) {
                if (c.x < minX) minX = c.x;
                if (c.y < minY) minY = c.y;
                if (c.x > maxX) maxX = c.x;
                if (c.y > maxY) maxY = c.y;
            }
            long area = (long) (maxX - minX + 1) * (maxY - minY + 1);
            if (area > MAX_GRID) return null;
            Grid g = new Grid();
            g.x0 = minX;
            g.y0 = minY;
            g.w = maxX - minX + 1;
            g.h = maxY - minY + 1;
            g.cell = new boolean[(int) area];
            for (Coord c : set) g.cell[(c.y - minY) * g.w + (c.x - minX)] = true;
            return g;
        }
    }

    /** The largest rectangle all of whose cells are in the set (as {@link CoordSet#getLargestRegion}; all zeros when the set is empty). */
    public static Rectangle largestRegion(CoordSet set, Rectangle r) {
        if (set.size() < SMALL) return set.getLargestRegion(r);
        Grid g = Grid.of(set);
        if (g == null) return set.getLargestRegion(r);
        r.set(0, 0, 0, 0);
        int best = 0;
        int[] up = new int[g.w]; // how many cells of the set in a column, from this row down (towards lower y), unbroken
        int[] stack = new int[g.w + 1];
        for (int row = 0; row < g.h; row++) {
            int base = row * g.w;
            for (int x = 0; x < g.w; x++) up[x] = g.cell[base + x] ? up[x] + 1 : 0;
            // the largest rectangle under the histogram of this row
            int top = 0;
            for (int x = 0; x <= g.w; x++) {
                int height = x == g.w ? 0 : up[x];
                while (top > 0 && up[stack[top - 1]] >= height) {
                    int hgt = up[stack[--top]];
                    int left = top == 0 ? 0 : stack[top - 1] + 1;
                    int width = x - left;
                    if (hgt * width > best) {
                        best = hgt * width;
                        r.set(g.x0 + left, g.y0 + row - hgt + 1, width, hgt);
                    }
                }
                stack[top++] = x;
            }
        }
        return r;
    }

    /** A place, at random, among all those where a block of {@code w} by {@code h} cells is wholly in the set (as {@link CoordSet#pickRandom(int, int, Coord)}). */
    public static Coord pickRandom(CoordSet set, int w, int h, Coord c) {
        if (set.size() < SMALL || w < 1 || h < 1) return set.pickRandom(w, h, c);
        Grid g = Grid.of(set);
        if (g == null) return set.pickRandom(w, h, c);
        if (w == 1 && h == 1) {
            int k = Randoms.threadLocal().getInt(set.size());
            for (int i = 0; i < g.cell.length; i++) if (g.cell[i] && k-- == 0) return c.set(g.x0 + i % g.w, g.y0 + i / g.w);
            return set.pickRandom(w, h, c);
        }
        // sums of the cells below and to the left of each corner, to count a block's cells at once
        int sw = g.w + 1;
        int[] sum = new int[sw * (g.h + 1)];
        for (int y = 0; y < g.h; y++) {
            int run = 0;
            for (int x = 0; x < g.w; x++) {
                if (g.cell[y * g.w + x]) run++;
                sum[(y + 1) * sw + x + 1] = sum[y * sw + x + 1] + run;
            }
        }
        int need = w * h, n = 0;
        int[] fits = new int[Math.max(0, (g.w - w + 1) * (g.h - h + 1))];
        for (int y = 0; y + h <= g.h; y++) {
            for (int x = 0; x + w <= g.w; x++) {
                int s = sum[(y + h) * sw + x + w] - sum[y * sw + x + w] - sum[(y + h) * sw + x] + sum[y * sw + x];
                if (s == need) fits[n++] = y * g.w + x;
            }
        }
        if (n == 0) return set.pickRandom(w, h, c); // (as the game: nothing fits)
        int i = fits[Randoms.threadLocal().getInt(n)];
        return c.set(g.x0 + i % g.w, g.y0 + i / g.w);
    }
}
