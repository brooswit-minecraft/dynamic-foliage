package io.github.brooswitminecraft.dynamicfoliage.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brooswitminecraft.dynamicfoliage.sable.DragTotals;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FoliageMetricsTest {
    /** Same public methods and the same rules on names and units as Sickos Observability 0.1.0. */
    public static final class FakeApi {
        static final List<String> LOG = new ArrayList<>();
        static boolean on;
        static boolean broken;

        public static boolean enabled() {
            return on;
        }

        public static boolean registerHistogram(final String name, final String unit) {
            return register(name, unit);
        }

        public static boolean registerCounter(final String name, final String unit) {
            return register(name, unit);
        }

        private static boolean register(final String name, final String unit) {
            return name.matches("[a-z][a-z0-9_]{1,39}([.][a-z][a-z0-9_]{0,39}){1,4}")
                    && Set.of("ms", "s", "{event}", "{cell}", "{unit}", "{chunk}", "{source}", "1", "By").contains(unit);
        }

        public static void record(final String name, final double value) {
            if (broken) {
                throw new IllegalStateException();
            }
            LOG.add(name + "=" + value);
        }
    }

    /** An api with other methods. */
    public static final class OtherApi {
    }

    @BeforeEach
    void reset() {
        FakeApi.LOG.clear();
        FakeApi.on = true;
        FakeApi.broken = false;
    }

    private static DragTotals totals() {
        final DragTotals totals = new DragTotals();
        totals.bodies = 2;
        totals.contacts = 40;
        totals.skipped = 1;
        totals.scanNanos = 1_500_000;
        totals.forceNanos = 250_000;
        return totals;
    }

    @Test
    void handsOverOneTickInTwenty() {
        final FoliageMetrics metrics = FoliageMetrics.bind(FakeApi.class);
        for (int tick = 1; tick <= 20; tick++) {
            metrics.add(totals(), metrics.wantsTimes(tick));
        }
        assertEquals(List.of("dynamicfoliage.overlap.points=40.0", "dynamicfoliage.bodies.touching=2.0",
                "dynamicfoliage.scan.time=1.5", "dynamicfoliage.force.time=0.25",
                "dynamicfoliage.budget.truncated=20.0"), FakeApi.LOG);
    }

    @Test
    void saysNothingWhileSwitchedOffAndStartsFreshAfterwards() {
        FakeApi.on = false;
        final FoliageMetrics metrics = FoliageMetrics.bind(FakeApi.class);
        for (int tick = 1; tick <= 20; tick++) {
            final boolean timed = metrics.wantsTimes(tick);
            assertFalse(timed);
            metrics.add(totals(), timed);
        }
        assertTrue(FakeApi.LOG.isEmpty());
    }

    @Test
    void worksWithoutTheOtherMod() {
        for (final FoliageMetrics metrics : List.of(FoliageMetrics.discover(), FoliageMetrics.bind(OtherApi.class))) {
            assertFalse(metrics.wantsTimes(20));
            metrics.add(totals(), true);
            metrics.reset();
        }
        assertTrue(FakeApi.LOG.isEmpty());
    }

    @Test
    void stopsAfterAFailure() {
        final FoliageMetrics metrics = FoliageMetrics.bind(FakeApi.class);
        assertTrue(metrics.wantsTimes(20));
        FakeApi.broken = true;
        metrics.add(totals(), true);
        FakeApi.broken = false;
        assertFalse(metrics.wantsTimes(40));
    }
}
