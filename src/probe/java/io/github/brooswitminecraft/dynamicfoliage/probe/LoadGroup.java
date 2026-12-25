package io.github.brooswitminecraft.dynamicfoliage.probe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.server.level.ServerLevel;
import org.joml.Vector3d;

/** What many moving bodies cost: first none, then all in the open, then all inside leaves. */
final class LoadGroup implements FoliageProbe.Group {
    /** Sixteen vehicles of four boxes each. */
    private static final int BODIES = 64;
    private static final int WARM_UP = 400, MEASURED = 1200;
    private static final int SIZE = 175;
    private static final double SPEED = 6.0;

    private final List<Lane> lanes = new ArrayList<>();
    private final String[] parts = {"none", "open", "leaves"};
    private final long[] handler = new long[MEASURED];
    private final long[] tick = new long[MEASURED];
    private int phase, part, ticks;
    private long handlerStart, tickStart;

    @Override
    public boolean before(final ServerLevel level) {
        this.ticks++;
        switch (this.phase) {
            case 0 -> {
                Ground.keepLoaded(level, 0, 0, SIZE, SIZE);
                this.next();
            }
            case 1 -> {
                if (Ground.loaded(level, 0, 0, SIZE, SIZE)) {
                    // The upper floor is open air, the lower one a wood without gaps.
                    Ground.fill(level, 0, 96, 0, SIZE, 104, SIZE, Ground.LEAVES);
                    this.next();
                }
            }
            case 2 -> {
                if (this.ticks == 60) {
                    this.start(level);
                    this.phase++;
                    this.ticks = 0;
                }
            }
            default -> {
                if (this.lanes.stream().allMatch(Lane::ready)) {
                    if (this.ticks <= 1 || this.launch) {
                        this.lanes.forEach(lane -> lane.launch(level));
                        this.launch = false;
                    }
                    this.lanes.forEach(this::keepMoving);
                } else {
                    this.ticks = 0;
                    this.launch = true;
                }
                if (this.ticks == WARM_UP + MEASURED) {
                    this.report();
                    this.lanes.forEach(lane -> lane.remove(level));
                    this.lanes.clear();
                    if (++this.part == this.parts.length) {
                        return true;
                    }
                    this.start(level);
                    this.ticks = 0;
                    this.launch = true;
                }
            }
        }
        this.tickStart = System.nanoTime();
        return false;
    }

    private boolean launch = true;

    private void next() {
        this.phase++;
        this.ticks = 0;
    }

    private void start(final ServerLevel level) {
        if (this.part == 0) {
            return;
        }
        for (int i = 0; i < BODIES; i++) {
            this.lanes.add(new Lane("load", new Vector3d(20.0 + (i % 8) * 18.0, this.part == 1 ? 160.0 : 100.0, 20.0 + (i / 8) * 18.0),
                    new Vector3d(), new Vector3d(), 0.0, new Vector3d(1.0, 0.6, 1.2), 500.0));
            this.lanes.getLast().add(level);
        }
    }

    /** Holds the body at its height and drives it round in a circle, whatever slows it. */
    private void keepMoving(final Lane lane) {
        final double angle = this.ticks * 0.05;
        final Vector3d wanted = new Vector3d(Math.cos(angle) * SPEED, (lane.start.y - lane.position().y) * 2.0 + 0.4, Math.sin(angle) * SPEED);
        lane.push(wanted.sub(lane.linear()));
    }

    @Override
    public void first(final ServerLevel level) {
        this.handlerStart = System.nanoTime();
    }

    @Override
    public void last(final ServerLevel level) {
        final long now = System.nanoTime();
        final int i = this.ticks - WARM_UP;
        if (this.phase >= 3 && i >= 0 && i < MEASURED) {
            this.handler[i] = now - this.handlerStart;
            this.tick[i] = now - this.tickStart;
        }
    }

    private void report() {
        FoliageProbe.result("load." + this.parts[this.part], "{\"bodies\":" + this.lanes.size()
                + ",\"handler\":" + summary(this.handler) + ",\"levelTick\":" + summary(this.tick) + "}");
    }

    private static String summary(final long[] nanos) {
        final long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        return String.format(Locale.ROOT, "{\"meanMs\":%.4f,\"medianMs\":%.4f,\"p95Ms\":%.4f,\"p99Ms\":%.4f,\"maxMs\":%.4f}",
                Arrays.stream(sorted).average().orElse(0.0) / 1.0E6, sorted[sorted.length / 2] / 1.0E6,
                sorted[(int) (sorted.length * 0.95)] / 1.0E6, sorted[(int) (sorted.length * 0.99)] / 1.0E6,
                sorted[sorted.length - 1] / 1.0E6);
    }
}
