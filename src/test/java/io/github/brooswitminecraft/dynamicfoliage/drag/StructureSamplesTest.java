package io.github.brooswitminecraft.dynamicfoliage.drag;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StructureSamplesTest {
    private static final int SECTIONS = 24;

    /** A chunk of which every test can set single blocks. */
    private static final class Chunk implements StructureSamples.Blocks {
        final Set<Integer> blocks = new HashSet<>();
        int read;

        Chunk set(final int x, final int y, final int z) {
            this.blocks.add(y << 8 | z << 4 | x);
            return this;
        }

        @Override
        public Object identity() {
            return this;
        }

        @Override
        public int sections() {
            return SECTIONS;
        }

        @Override
        public boolean empty(final int section) {
            return this.blocks.stream().noneMatch(block -> block >> 12 == section);
        }

        @Override
        public boolean solid(final int section, final int x, final int y, final int z) {
            this.read++;
            return this.blocks.contains((section << 4 | y) << 8 | z << 4 | x);
        }
    }

    private static int finish(final StructureSamples samples) {
        int steps = 0;
        while (samples.hasWork()) {
            assertTrue(samples.nextCost() > 0);
            samples.step();
            assertTrue(++steps < 100_000, "never finishes");
        }
        return steps;
    }

    @Test
    void smallStructuresGetEightPointsABlock() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        samples.put(1L, new Chunk().set(3, 40, 5), 160, -64, -32);
        finish(samples);
        assertEquals(1, samples.blocks());
        assertEquals(8, samples.count);
        double x = 0, y = 0, z = 0;
        for (int i = 0; i < 24; i += 3) {
            x += samples.points[i] / 8;
            y += samples.points[i + 1] / 8;
            z += samples.points[i + 2] / 8;
        }
        assertArrayEquals(new double[] {163.5, -23.5, -26.5}, new double[] {x, y, z}, 1.0E-9);
        assertArrayEquals(new double[] {163, -24, -27, 164, -23, -26},
                new double[] {samples.minX, samples.minY, samples.minZ, samples.maxX, samples.maxY, samples.maxZ}, 1.0E-9);
    }

    @Test
    void aChunkLoadedAgainTakesThePlaceOfItsOlderSelf() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(4096);
        for (int time = 0; time < 50; time++) {
            final Chunk chunk = new Chunk();
            for (int x = 0; x < 16; x++) {
                chunk.set(x, 0, 0);
            }
            samples.put(5L, chunk, 0, 0, 0);
            finish(samples);
            assertEquals(16, samples.blocks());
            assertEquals(128, samples.count);
            assertEquals(1, samples.places().size());
        }
    }

    @Test
    void unloadingForgetsOnlyThatChunk() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(4096);
        final Chunk old = new Chunk().set(0, 0, 0), other = new Chunk().set(0, 0, 0).set(1, 0, 0), next = new Chunk().set(9, 9, 9);
        samples.put(1L, old, 0, 0, 0);
        samples.put(2L, other, 16, 0, 0);
        finish(samples);
        assertEquals(3, samples.blocks());
        // The new one is loaded before the old one says goodbye.
        samples.put(1L, next, 0, 0, 0);
        assertFalse(samples.remove(1L, old));
        assertFalse(samples.changed(1L, old, 0));
        finish(samples);
        assertEquals(3, samples.blocks());
        assertTrue(samples.remove(2L, other));
        finish(samples);
        assertEquals(1, samples.blocks());
        assertEquals(8, samples.count);
        // Unloaded before it was ever read.
        samples.put(3L, other, 16, 0, 0);
        assertTrue(samples.remove(3L, other));
        assertTrue(samples.remove(1L, next));
        final int before = other.read;
        finish(samples);
        assertEquals(before, other.read);
        assertEquals(0, samples.blocks());
        assertEquals(0, samples.count);
        assertTrue(samples.places().isEmpty());
    }

    @Test
    void oneChangedBlockMeansOneSectionToRead() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        final Chunk chunk = new Chunk();
        for (int section = 0; section < SECTIONS; section++) {
            chunk.set(0, section * 16, 0);
        }
        samples.put(1L, chunk, 0, 0, 0);
        assertEquals(SECTIONS + 1, finish(samples));
        chunk.read = 0;
        chunk.set(1, 33, 1);
        assertTrue(samples.changed(1L, chunk, 2));
        assertTrue(samples.changed(1L, chunk, 2));
        assertEquals(2, finish(samples));
        assertEquals(StructureSamples.SECTION_BLOCKS, chunk.read);
        assertEquals(SECTIONS + 1, samples.blocks());
    }

    @Test
    void theOldPointsServeUntilAPassIsComplete() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        final Chunk chunk = new Chunk().set(0, 0, 0);
        samples.put(1L, chunk, 0, 0, 0);
        finish(samples);
        final double[] points = samples.points;
        samples.put(2L, new Chunk().set(0, 0, 0).set(0, 17, 0), 16, 0, 0);
        for (int i = 0; i < SECTIONS; i++) {
            assertFalse(samples.step());
            // Something changes all the time, and still the pass ends.
            samples.changed(1L, chunk, 0);
            assertEquals(points, samples.points);
        }
        assertTrue(samples.step());
        assertEquals(24, samples.count);
        assertTrue(samples.hasWork());
    }

    @Test
    void bigStructuresAreSampledEvenly() {
        final Random random = new Random(11);
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        int blocks = 0;
        for (int i = 0; i < 40; i++) {
            final Chunk chunk = new Chunk();
            for (int j = 0; j < 100; j++) {
                chunk.set(random.nextInt(16), random.nextInt(SECTIONS * 16), random.nextInt(16));
            }
            blocks += chunk.blocks.size();
            samples.put(i, chunk, i * 16, 0, 0);
        }
        finish(samples);
        assertEquals(blocks, samples.blocks());
        assertTrue(samples.count <= 256 && samples.count > 200, "points: " + samples.count);
        final int[] perChunk = new int[40];
        for (int i = 0; i < samples.count; i++) {
            perChunk[(int) samples.points[i * 3] >> 4]++;
        }
        assertTrue(Arrays.stream(perChunk).allMatch(n -> n >= 5 && n <= 8), Arrays.toString(perChunk));
    }

    /** Two huge structures and a small one share the reading: the small one is done long before them. */
    @Test
    void readingIsBoundedAndASmallStructureDoesNotWaitForAHugeOne() {
        final StructureSamples huge = new StructureSamples(), huge2 = new StructureSamples(), small = new StructureSamples();
        for (final StructureSamples samples : List.of(huge, huge2, small)) {
            samples.limit(256);
        }
        for (int i = 0; i < 100; i++) {
            final Chunk chunk = new Chunk();
            for (int section = 0; section < SECTIONS; section++) {
                chunk.set(i & 15, section * 16, 0);
            }
            huge.put(i, chunk, i * 16, 0, 0);
            huge2.put(i, chunk, i * 16, 0, 0);
        }
        small.put(0, new Chunk().set(0, 0, 0), 0, 0, 0);

        final TurnQueue<StructureSamples> queue = new TurnQueue<>();
        queue.add(huge);
        queue.add(huge2);
        queue.add(small);
        final int allowance = 32768;
        int ticks = 0, smallDone = 0;
        while (queue.size() > 0) {
            ticks++;
            int left = allowance, before;
            do {
                before = left;
                left = queue.round(left, StructureSamples::hasWork, (samples, rest) -> {
                    final int cost = Math.min(samples.nextCost(), allowance);
                    if (cost > rest) {
                        return TurnQueue.NOT_ENOUGH;
                    }
                    samples.step();
                    return cost;
                });
                assertTrue(left >= 0);
            } while (left < before && queue.leftOut() == 0);
            if (smallDone == 0 && !small.hasWork()) {
                smallDone = ticks;
            }
            assertTrue(ticks < 1000, "never finishes");
        }
        assertTrue(smallDone <= 10, "small one done after " + smallDone + " ticks");
        // 4800 sections, at most eight a tick.
        assertTrue(ticks >= 600 && ticks <= 700, ticks + " ticks");
        assertEquals(256, huge.count, 60);
    }
}
