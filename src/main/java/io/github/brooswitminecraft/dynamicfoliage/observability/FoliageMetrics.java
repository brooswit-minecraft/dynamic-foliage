package io.github.brooswitminecraft.dynamicfoliage.observability;

import io.github.brooswitminecraft.dynamicfoliage.sable.DragTotals;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Hands plain totals to Sickos Observability if that mod is there and switched on. Nothing here links
 * against it, opens a connection or logs. The totals say how much, never which vehicle, player or place.
 */
public final class FoliageMetrics {
    /** One tick in this many is measured and handed over. */
    public static final int EVERY_TICKS = 20;

    static final String CONTACTS = "dynamicfoliage.overlap.points";
    static final String BODIES = "dynamicfoliage.bodies.touching";
    static final String SCAN_TIME = "dynamicfoliage.scan.time";
    static final String FORCE_TIME = "dynamicfoliage.force.time";
    static final String TRUNCATED = "dynamicfoliage.budget.truncated";
    private static final String API = "io.github.brooswitminecraft.observability.ObservabilityApi";

    interface Port {
        boolean enabled();

        void record(String metric, double value);
    }

    private Port port;
    private long truncated;

    FoliageMetrics(final Port port) {
        this.port = port;
    }

    public static FoliageMetrics discover() {
        try {
            return bind(Class.forName(API, false, FoliageMetrics.class.getClassLoader()));
        } catch (final ClassNotFoundException | LinkageError | SecurityException absent) {
            return new FoliageMetrics(null);
        }
    }

    static FoliageMetrics bind(final Class<?> api) {
        try {
            final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            final MethodType declaration = MethodType.methodType(boolean.class, String.class, String.class);
            final MethodHandle histogram = lookup.findStatic(api, "registerHistogram", declaration);
            final MethodHandle counter = lookup.findStatic(api, "registerCounter", declaration);
            final MethodHandle enabled = lookup.findStatic(api, "enabled", MethodType.methodType(boolean.class));
            final MethodHandle record = lookup.findStatic(api, "record", MethodType.methodType(void.class, String.class, double.class));
            final boolean accepted = (boolean) histogram.invokeExact(CONTACTS, "{cell}")
                    && (boolean) histogram.invokeExact(BODIES, "{unit}")
                    && (boolean) histogram.invokeExact(SCAN_TIME, "ms")
                    && (boolean) histogram.invokeExact(FORCE_TIME, "ms")
                    && (boolean) counter.invokeExact(TRUNCATED, "{event}");
            return new FoliageMetrics(accepted ? new HandlePort(enabled, record) : null);
        } catch (final Throwable incompatible) {
            rethrowFatal(incompatible);
            return new FoliageMetrics(null);
        }
    }

    /** Whether this tick is one to measure. With the mod absent or off the clock is never read. */
    public boolean wantsTimes(final long gameTime) {
        if (this.port == null || gameTime % EVERY_TICKS != 0) {
            return false;
        }
        try {
            if (this.port.enabled()) {
                return true;
            }
            this.truncated = 0;
        } catch (final RuntimeException | LinkageError incompatible) {
            this.port = null;
        }
        return false;
    }

    /** Takes in one tick of one dimension. Only a measured tick with something to tell is handed over. */
    public void add(final DragTotals totals, final boolean measured) {
        if (this.port == null) {
            return;
        }
        this.truncated += totals.skipped;
        if (!measured) {
            return;
        }
        try {
            this.port.record(CONTACTS, totals.contacts);
            this.port.record(BODIES, totals.bodies);
            this.port.record(SCAN_TIME, totals.scanNanos / 1.0E6);
            this.port.record(FORCE_TIME, totals.forceNanos / 1.0E6);
            if (this.truncated > 0) {
                this.port.record(TRUNCATED, this.truncated);
            }
        } catch (final RuntimeException | LinkageError incompatible) {
            this.port = null;
        }
        this.truncated = 0;
    }

    public void reset() {
        this.truncated = 0;
    }

    private record HandlePort(MethodHandle enabledHandle, MethodHandle recordHandle) implements Port {
        @Override
        public boolean enabled() {
            try {
                return (boolean) this.enabledHandle.invokeExact();
            } catch (final Throwable failure) {
                rethrowFatal(failure);
                throw new IllegalStateException("Metrics unavailable");
            }
        }

        @Override
        public void record(final String metric, final double value) {
            try {
                this.recordHandle.invokeExact(metric, value);
            } catch (final Throwable failure) {
                rethrowFatal(failure);
                throw new IllegalStateException("Metrics unavailable");
            }
        }
    }

    private static void rethrowFatal(final Throwable failure) {
        if (failure instanceof final VirtualMachineError fatal) {
            throw fatal;
        }
    }
}
