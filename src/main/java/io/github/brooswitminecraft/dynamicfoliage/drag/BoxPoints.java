package io.github.brooswitminecraft.dynamicfoliage.drag;

/**
 * Spreads points evenly through a box: the centres of equal cells no longer than half a block, so a
 * leaf block can't slip between them. A box too big for the budget gets bigger cells.
 */
public final class BoxPoints {
    private static final double CELL = 0.5;

    private BoxPoints() {
    }

    /** Fills {@code counts} with the number of cells along each side and returns their product. */
    public static int counts(final double hx, final double hy, final double hz, final int budget, final int[] counts) {
        double cell = CELL;
        while (true) {
            counts[0] = cells(hx, cell);
            counts[1] = cells(hy, cell);
            counts[2] = cells(hz, cell);
            final long total = (long) counts[0] * counts[1] * counts[2];
            if (total <= Math.max(1, budget)) {
                return (int) total;
            }
            cell *= 1.25;
        }
    }

    private static int cells(final double half, final double cell) {
        // The small allowance keeps a box of exactly one block at two cells whatever the rounding.
        return (int) Math.min(4096.0, Math.max(1.0, Math.ceil(2.0 * half / cell - 1.0E-6)));
    }

    /** Where the centre of cell {@code index} of {@code count} lies along a side of half length {@code half}. */
    public static double at(final int index, final int count, final double half) {
        return ((index + 0.5) * 2.0 / count - 1.0) * half;
    }

    /** Inverse inertia of a solid box, 3x3 row by row, as the physics engine works it out for a box body. */
    public static void inverseInertia(final double mass, final double hx, final double hy, final double hz, final double[] out) {
        java.util.Arrays.fill(out, 0.0);
        out[0] = 3.0 / (mass * (hy * hy + hz * hz));
        out[4] = 3.0 / (mass * (hx * hx + hz * hz));
        out[8] = 3.0 / (mass * (hx * hx + hy * hy));
    }
}
