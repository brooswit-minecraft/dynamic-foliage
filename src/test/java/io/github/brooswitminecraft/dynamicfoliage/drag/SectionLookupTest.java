package io.github.brooswitminecraft.dynamicfoliage.drag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class SectionLookupTest {
    /** Foliage wherever the sum of a block's coordinates can be divided by three, in every other section. */
    private static final class World implements SectionLookup.World<int[]> {
        int asked;
        final boolean bare;

        World(final boolean bare) {
            this.bare = bare;
        }

        static boolean section(final int x, final int y, final int z) {
            return (x + y + z & 1) == 0;
        }

        static boolean block(final int x, final int y, final int z) {
            return section(x >> 4, y >> 4, z >> 4) && Math.floorMod(x + y + z, 3) == 0;
        }

        @Override
        public int[] foliageSection(final int x, final int y, final int z) {
            this.asked++;
            return !this.bare && section(x, y, z) ? new int[] {x, y, z} : null;
        }

        @Override
        public boolean hasDrag(final int[] section, final int x, final int y, final int z) {
            assertEquals(section[0], x >> 4);
            assertEquals(section[1], y >> 4);
            assertEquals(section[2], z >> 4);
            return block(x, y, z);
        }
    }

    @Test
    void answersAreRightAndTheWorkStaysWithinThePlan() {
        final Random random = new Random(3);
        for (final double size : new double[] {1.0, 8.0, 40.0, 300.0, 5000.0}) {
            final World world = new World(false);
            final SectionLookup<int[]> lookup = new SectionLookup<>(world);
            for (int run = 0; run < 50; run++) {
                final double x = random.nextDouble() * 200 - 100, y = random.nextDouble() * 200 - 100, z = random.nextDouble() * 200 - 100;
                final int points = 200;
                world.asked = 0;
                final int plan = lookup.plan(x, y, z, x + size, y + size, z + size, points);
                assertTrue(plan <= points, plan + " sections for " + points + " points");
                final boolean open = lookup.open();
                for (int i = 0; i < points; i++) {
                    final double px = x + random.nextDouble() * size, py = y + random.nextDouble() * size, pz = z + random.nextDouble() * size;
                    final boolean foliage = World.block((int) Math.floor(px), (int) Math.floor(py), (int) Math.floor(pz));
                    // Not open means that there is no foliage at all, and nobody asks any further.
                    assertEquals(foliage, open && lookup.hasDrag(px, py, pz));
                }
                assertTrue(world.asked <= plan, world.asked + " of " + plan);
                assertEquals(world.asked, lookup.lookups());
                lookup.clear();
            }
        }
    }

    @Test
    void aSmallBodyInTheOpenIsDoneAtOnce() {
        final World world = new World(true);
        final SectionLookup<int[]> lookup = new SectionLookup<>(world);
        assertEquals(8, lookup.plan(15.0, 15.0, 15.0, 17.0, 17.0, 17.0, 60));
        assertFalse(lookup.open());
        assertEquals(8, world.asked);
    }

    /** What the review pointed at: a wide, thin body used to have every section of its bounds looked up. */
    @Test
    void aWideSparseBodyInTheOpenCostsNoMoreThanItsPoints() {
        final World world = new World(true);
        final SectionLookup<int[]> lookup = new SectionLookup<>(world);
        assertEquals(256, lookup.plan(0.0, 0.0, 0.0, 511.0, 511.0, 511.0, 256));
        assertTrue(lookup.open());
        assertEquals(0, world.asked);
        for (int i = 0; i < 256; i++) {
            assertFalse(lookup.hasDrag(i * 2.0, i * 2.0, i * 2.0));
        }
        assertEquals(32, world.asked);
    }

    @Test
    void aBodyThatHasFlownOffIsNoTrouble() {
        final SectionLookup<int[]> lookup = new SectionLookup<>(new World(true));
        assertEquals(100, lookup.plan(-1.0E300, -1.0E300, -1.0E300, 1.0E300, 1.0E300, 1.0E300, 100));
        assertTrue(lookup.plan(Double.NaN, 0.0, 0.0, Double.NaN, 1.0, 1.0, 100) <= 100);
    }
}
