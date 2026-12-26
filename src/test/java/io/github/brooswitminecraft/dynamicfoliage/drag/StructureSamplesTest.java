package io.github.brooswitminecraft.dynamicfoliage.drag;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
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

    /** Works until nothing is left to do, with this much for each turn. Returns what all of it cost. */
    private static int finish(final StructureSamples samples, final int allowance) {
        int cost = 0, turns = 0;
        while (samples.hasWork()) {
            final int used = samples.turn(allowance);
            assertTrue(used > 0 && used <= allowance, "cost " + used + " of " + allowance);
            cost += used;
            samples.finished();
            assertTrue(++turns < 100_000, "never finishes");
        }
        return cost;
    }

    private static int finish(final StructureSamples samples) {
        return finish(samples, 2 * StructureSamples.SECTION_BLOCKS);
    }

    /** A chunk with one block at the bottom of every section. */
    private static Chunk tall() {
        final Chunk chunk = new Chunk();
        for (int section = 0; section < SECTIONS; section++) {
            chunk.set(0, section * 16, 0);
        }
        return chunk;
    }

    /** Whether any point lies in the chunk that starts at this x. */
    private static boolean pointsIn(final StructureSamples samples, final int x) {
        final double[] points = samples.points();
        for (int i = 0; i < samples.count(); i++) {
            if (points[i * 3] >= x && points[i * 3] < x + 16) {
                return true;
            }
        }
        return false;
    }

    @Test
    void smallStructuresGetEightPointsABlock() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        samples.put(1L, new Chunk().set(3, 40, 5), 160, -64, -32);
        finish(samples);
        assertEquals(1, samples.blocks());
        assertEquals(8, samples.count());
        double x = 0, y = 0, z = 0;
        final double[] points = samples.points();
        for (int i = 0; i < 24; i += 3) {
            x += points[i] / 8;
            y += points[i + 1] / 8;
            z += points[i + 2] / 8;
        }
        assertArrayEquals(new double[] {163.5, -23.5, -26.5}, new double[] {x, y, z}, 1.0E-9);
        assertArrayEquals(new double[] {163, -24, -27, 164, -23, -26},
                samples.bounds(), 1.0E-9);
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
            assertEquals(128, samples.count());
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
        assertEquals(8, samples.count());
        // Unloaded before it was ever read.
        samples.put(3L, other, 16, 0, 0);
        assertTrue(samples.remove(3L, other));
        assertTrue(samples.remove(1L, next));
        final int before = other.read;
        finish(samples);
        assertEquals(before, other.read);
        assertEquals(0, samples.blocks());
        assertEquals(0, samples.count());
        assertTrue(samples.places().isEmpty());
    }

    @Test
    void oneChangedBlockMeansOneSectionToRead() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        final Chunk chunk = tall();
        samples.put(1L, chunk, 0, 0, 0);
        // Every section read, then looked at once more for its eight points.
        assertEquals(SECTIONS * (StructureSamples.SECTION_BLOCKS + 1 + 8), finish(samples));
        chunk.read = 0;
        chunk.set(1, 33, 1);
        assertTrue(samples.changed(1L, chunk, 2));
        assertTrue(samples.changed(1L, chunk, 2));
        assertEquals(StructureSamples.SECTION_BLOCKS + SECTIONS + (SECTIONS + 1) * 8, finish(samples));
        assertEquals(StructureSamples.SECTION_BLOCKS, chunk.read);
        assertEquals(SECTIONS + 1, samples.blocks());
    }

    @Test
    void theOldPointsServeUntilANewSelectionIsComplete() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        final Chunk chunk = new Chunk().set(0, 0, 0);
        samples.put(1L, chunk, 0, 0, 0);
        finish(samples);
        final double[] points = samples.points();
        samples.put(2L, tall(), 16, 0, 0);
        int turns = 0;
        while (!samples.finished()) {
            assertSame(points, samples.points());
            assertEquals(8, samples.count());
            samples.turn(StructureSamples.SECTION_BLOCKS);
            // Something changes all the time, and still the pass ends.
            samples.changed(1L, chunk, 0);
            assertTrue(++turns < 200, "never finishes");
        }
        assertEquals(8 * (SECTIONS + 1), samples.count());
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
        assertTrue(samples.count() <= 256 && samples.count() > 200, "points: " + samples.count());
        final int[] perChunk = new int[40];
        final double[] points = samples.points();
        for (int i = 0; i < samples.count(); i++) {
            perChunk[(int) points[i * 3] >> 4]++;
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
            final Chunk chunk = tall();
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
                    final int used = samples.turn(rest);
                    samples.finished();
                    assertTrue(used <= rest);
                    return used;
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
        assertEquals(256, huge.count(), 60);
    }

    /** Far more sections than a tick may look at: choosing the points takes several ticks too, none of them over the limit. */
    @Test
    void choosingPointsInAHugeStructureIsSpreadOverTicksToo() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        final int chunks = 1000, allowance = StructureSamples.MAX_STEP;
        final Chunk empty = new Chunk(), one = new Chunk().set(3, 3, 3);
        for (int i = 0; i < chunks; i++) {
            final Chunk content = i % 10 == 0 ? one : empty;
            samples.put(i, new StructureSamples.Blocks() {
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
                    return content == empty || section != 0;
                }

                @Override
                public boolean solid(final int section, final int x, final int y, final int z) {
                    return content.solid(section, x, y, z);
                }
            }, i * 16, 0, 0);
        }
        finish(samples, allowance);
        assertEquals(chunks / 10, samples.blocks());
        assertEquals(chunks / 10, samples.count());

        // Nothing to read now, only to choose again: 24000 sections and 100 points, at most 4096 a turn.
        samples.limit(200);
        int turns = 0, cost = 0;
        while (!samples.finished()) {
            final int used = samples.turn(allowance);
            assertTrue(used > 0 && used <= allowance, "cost " + used);
            cost += used;
            turns++;
        }
        assertEquals(chunks * SECTIONS + chunks / 10, cost);
        assertEquals(6, turns);
        assertFalse(samples.hasWork());
        assertEquals(chunks / 10, samples.count());
    }

    @Test
    void aTurnWithoutEnoughLeftDoesNothing() {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        final Chunk chunk = new Chunk().set(0, 0, 0);
        samples.put(1L, chunk, 0, 0, 0);
        assertEquals(TurnQueue.NOT_ENOUGH, samples.turn(StructureSamples.SECTION_BLOCKS - 1));
        assertEquals(TurnQueue.NOT_ENOUGH, samples.turn(0));
        assertEquals(0, chunk.read);
        assertTrue(samples.turn(StructureSamples.SECTION_BLOCKS) == StructureSamples.SECTION_BLOCKS);
    }

    /** Chunks leave at every stage of the work. Their points are gone at once, and what is left is right in the end. */
    @Test
    void aChunkThatLeavesTakesItsPointsWithItWhateverIsGoingOn() {
        final Random random = new Random(5);
        for (int time = 0; time < 300; time++) {
            final StructureSamples samples = new StructureSamples();
            samples.limit(time % 2 == 0 ? 64 : 4096);
            final List<Chunk> chunks = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                final Chunk chunk = tall();
                chunks.add(chunk);
                samples.put(i, chunk, i * 16, 0, 0);
            }
            if (time % 3 > 0) {
                finish(samples);
            }
            if (time % 3 > 1) {
                samples.limit(time % 2 == 0 ? 63 : 4095);
            }
            final Set<Integer> gone = new HashSet<>();
            for (int i = 0; i < 6; i++) {
                for (int turns = random.nextInt(12); turns > 0; turns--) {
                    // Small turns, so that chunks also leave in the middle of a selection.
                    samples.turn(samples.blocks() < 12 * SECTIONS && gone.isEmpty() ? StructureSamples.MAX_STEP : random.nextInt(9, 60));
                    samples.finished();
                }
                final int leaves = random.nextInt(12);
                assertEquals(gone.add(leaves), samples.remove(leaves, chunks.get(leaves)));
                for (final int left : gone) {
                    assertFalse(pointsIn(samples, left * 16), "a point of chunk " + left + " is still there");
                }
            }
            finish(samples);
            assertEquals((12 - gone.size()) * SECTIONS, samples.blocks());
            for (int i = 0; i < 12; i++) {
                assertEquals(!gone.contains(i), pointsIn(samples, i * 16));
            }
            assertTrue(samples.count() <= (time % 2 == 0 ? 64 : 4096));
        }
    }

    /** Nobody works on it after that, as while the drag is switched off, and a lot was still waiting to be read. */
    @Test
    void aChunkThatLeavesIsNotHeldOnTo() throws InterruptedException {
        final StructureSamples samples = new StructureSamples();
        samples.limit(256);
        final List<WeakReference<Chunk>> left = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            Chunk chunk = tall();
            samples.put(i, chunk, i * 16, 0, 0);
            if (i == 100) {
                samples.turn(StructureSamples.MAX_STEP);
            }
            if (i % 2 == 0) {
                left.add(new WeakReference<>(chunk));
            }
        }
        for (int i = 0; i < 400; i += 2) {
            assertTrue(samples.remove(i, left.get(i / 2).get()));
        }
        assertEquals(200, samples.places().size());
        assertAllGone(left);
        assertTrue(samples.hasWork());
        finish(samples);
        assertEquals(200 * SECTIONS, samples.blocks());

        samples.clear();
        assertEquals(0, samples.blocks());
        assertEquals(0, samples.count());
        finish(samples);
        assertEquals(0, samples.count());
    }

    private static void assertAllGone(final List<WeakReference<Chunk>> chunks) throws InterruptedException {
        for (int i = 0; i < 100 && chunks.stream().anyMatch(chunk -> chunk.get() != null); i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertEquals(0, chunks.stream().filter(chunk -> chunk.get() != null).count(), "chunks still held on to");
    }
}
