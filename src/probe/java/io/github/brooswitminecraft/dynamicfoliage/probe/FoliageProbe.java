package io.github.brooswitminecraft.dynamicfoliage.probe;

import com.mojang.brigadier.tree.CommandNode;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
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

    private Group group;
    private boolean done;

    public FoliageProbe() {
        final String name = System.getProperty("dynamicfoliage.probe", "");
        this.group = switch (name) {
            case "checks" -> new CheckGroup();
            case "load" -> new LoadGroup();
            default -> throw new IllegalArgumentException("Unknown group of checks: " + name);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, LevelTickEvent.Pre.class, event -> this.run(event.getLevel(), 0));
        // Everything Dynamic Foliage does to moving bodies lies between these two.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, LevelTickEvent.Post.class, event -> this.run(event.getLevel(), 1));
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, LevelTickEvent.Post.class, event -> this.run(event.getLevel(), 2));
    }

    private void run(final Level at, final int step) {
        if (this.done || !(at instanceof final ServerLevel level) || level.dimension() != Level.OVERWORLD) {
            return;
        }
        try {
            switch (step) {
                case 0 -> {
                    if (this.group.before(level)) {
                        this.done = true;
                        LOGGER.info("[PROBE] COMPLETE");
                    }
                }
                case 1 -> this.group.first(level);
                default -> this.group.last(level);
            }
        } catch (final Throwable failure) {
            this.done = true;
            LOGGER.error("[PROBE] FAILED", failure);
        }
    }

    static void result(final String name, final String json) {
        LOGGER.info("[PROBE] {} {}", name, json);
    }

    static void describeCommand(final ServerLevel level, final String name) {
        final CommandSourceStack source = level.getServer().createCommandSourceStack();
        final CommandNode<CommandSourceStack> node = level.getServer().getCommands().getDispatcher().getRoot().getChild(name);
        if (node != null) {
            for (final String usage : level.getServer().getCommands().getDispatcher().getAllUsage(node, source, false)) {
                LOGGER.info("[PROBE-NOTE] /{} {}", name, usage);
            }
        }
    }
}
