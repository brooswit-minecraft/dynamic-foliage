package io.github.brooswitminecraft.dynamicfoliage.probe;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.slf4j.Logger;

/**
 * Runs one group of checks on a test server and writes what it measured to the log, one line a figure:
 * {@code [PROBE] <name> <json>}. It judges nothing itself; tools/ci/check_probe.py does, because some
 * answers only mean something beside a run without the mod.
 */
@Mod("dynamicfoliageprobe")
public final class FoliageProbe {
    static final Logger LOGGER = LogUtils.getLogger();

    /** One group of checks. */
    interface Group {
        /** Before the level's own tick. Returns true when it is finished. */
        boolean before(ServerLevel level);

        default void first(final ServerLevel level) {
        }

        default void last(final ServerLevel level) {
        }
    }

    private final ArrayDeque<Group> groups = new ArrayDeque<>();
    private boolean done;

    public FoliageProbe() {
        if (FMLEnvironment.dist.isClient()) {
            PlayersClient.start();
            return;
        }
        final String name = System.getProperty("dynamicfoliage.probe", "");
        switch (name) {
            case "checks" -> this.groups.addAll(List.of(new CheckGroup(), new ReloadGroup(), new StructureGroup()));
            case "load" -> this.groups.add(new LoadGroup());
            case "snow-made" -> this.groups.add(new SnowGroup(SnowGroup.Start.MADE));
            case "snow-converted" -> this.groups.add(new SnowGroup(SnowGroup.Start.CONVERTED));
            case "snow-changed" -> this.groups.add(new SnowGroup(SnowGroup.Start.CHANGED));
            case "snow-restarted" -> this.groups.add(new SnowGroup(SnowGroup.Start.RESTARTED));
            case "rollout" -> {
                try {
                    this.groups.add((Group) Class.forName("io.github.brooswitminecraft.dynamicfoliage.probe.RolloutGroup")
                            .getDeclaredConstructor().newInstance());
                } catch (ReflectiveOperationException absent) {
                    throw new IllegalStateException("Build the optional rolloutProbeJar with verified test dependencies", absent);
                }
            }
            case "players" -> this.groups.add(new PlayersGroup());
            default -> throw new IllegalArgumentException("Unknown group of checks: " + name);
        }
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, LevelTickEvent.Pre.class, event -> this.run(event.getLevel(), 0));
        // Everything Dynamic Foliage does to moving bodies lies between these two.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, LevelTickEvent.Post.class, event -> this.run(event.getLevel(), 1));
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, LevelTickEvent.Post.class, event -> this.run(event.getLevel(), 2));
    }

    private void run(final Level at, final int step) {
        if (this.done || this.groups.isEmpty() || !(at instanceof final ServerLevel level) || level.dimension() != Level.OVERWORLD) {
            return;
        }
        try {
            switch (step) {
                case 0 -> {
                    if (this.groups.getFirst().before(level)) {
                        this.groups.removeFirst();
                        this.done = this.groups.isEmpty();
                        if (this.done) {
                            LOGGER.info("[PROBE] COMPLETE");
                        }
                    }
                }
                case 1 -> this.groups.getFirst().first(level);
                default -> this.groups.getFirst().last(level);
            }
        } catch (final Throwable failure) {
            this.done = true;
            LOGGER.error("[PROBE] FAILED", failure);
        }
    }

    static void result(final String name, final String json) {
        LOGGER.info("[PROBE] {} {}", name, json);
    }
}
