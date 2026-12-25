package io.github.brooswitminecraft.dynamicfoliage.probe;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;

/** The chunks in which Sable keeps structures, as the game reports them coming and going. Uses nothing of Dynamic Foliage. */
final class Plots {
    final Map<Long, LevelChunk> loaded = new LinkedHashMap<>();
    private final Set<LevelChunk> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    int loads, unloads, seenAgain, unknownUnloads;

    Plots(final ServerLevel level) {
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Load.class, event -> {
            if (event.getLevel() == level && event.getChunk() instanceof final LevelChunk chunk && isPlot(level, chunk)) {
                this.loads++;
                this.seenAgain += this.seen.add(chunk) ? 0 : 1;
                this.loaded.put(chunk.getPos().toLong(), chunk);
            }
        });
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Unload.class, event -> {
            if (event.getLevel() == level && event.getChunk() instanceof final LevelChunk chunk && isPlot(level, chunk)) {
                this.unloads++;
                this.unknownUnloads += this.loaded.remove(chunk.getPos().toLong(), chunk) ? 0 : 1;
            }
        });
    }

    private static boolean isPlot(final ServerLevel level, final LevelChunk chunk) {
        return SableCompanion.INSTANCE.isInPlotGrid(level, Vec3.atCenterOf(chunk.getPos().getMiddleBlockPosition(0)));
    }

    static SubLevelAccess structure(final ServerLevel level, final LevelChunk chunk) {
        final SubLevelAccess found = SableCompanion.INSTANCE.getContaining(level, Vec3.atCenterOf(chunk.getPos().getMiddleBlockPosition(0)));
        return found instanceof final PhysicsPipelineBody body && body.getMassTracker() != null
                && body.getMassTracker().getCenterOfMass() != null ? found : null;
    }

    /** The only structure there is, or null. */
    SubLevelAccess only(final ServerLevel level) {
        for (final LevelChunk chunk : this.loaded.values()) {
            final SubLevelAccess found = structure(level, chunk);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
