package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import io.github.brooswitminecraft.dynamicfoliage.FoliageSettings;
import io.github.brooswitminecraft.dynamicfoliage.observability.FoliageMetrics;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Finds the moving bodies and runs the drag. Server thread only: clients see the result as movement. */
public final class FoliageDrag {
    private static final Map<ServerLevel, LevelDrag> LEVELS = new IdentityHashMap<>();
    /** Boxes that were added since the last tick, with the physics they were added to. */
    private static final List<NewBox> NEW_BOXES = new ArrayList<>();
    private static final FoliageMetrics METRICS = FoliageMetrics.discover();

    private record NewBox(WeakReference<BoxPhysicsObject> box, WeakReference<SubLevelPhysicsSystem> system) {
    }

    private FoliageDrag() {
    }

    public static void register(final IEventBus bus) {
        bus.addListener(LevelTickEvent.Post.class, event -> {
            if (event.getLevel() instanceof final ServerLevel level) {
                tick(level);
            }
        });
        bus.addListener(ChunkEvent.Load.class, event -> {
            if (event.getChunk() instanceof final LevelChunk chunk) {
                blockChanged(chunk);
            }
        });
        bus.addListener(LevelEvent.Unload.class, event -> LEVELS.remove(event.getLevel()));
        bus.addListener(ServerStoppedEvent.class, event -> {
            LEVELS.clear();
            NEW_BOXES.clear();
            METRICS.reset();
        });
    }

    /** Sable took in a box. Its level is worked out later, because Sable may still be setting up. */
    public static void boxAdded(final BoxPhysicsObject box, final SubLevelPhysicsSystem system) {
        NEW_BOXES.add(new NewBox(new WeakReference<>(box), new WeakReference<>(system)));
    }

    /** A chunk appeared or one of its blocks changed. Only chunks that hold a moving structure matter. */
    public static void blockChanged(final LevelChunk chunk) {
        if (chunk.getLevel() instanceof final ServerLevel level && level.getServer().isSameThread()
                && SableCompanion.INSTANCE.isInPlotGrid(level, Vec3.atCenterOf(chunk.getPos().getMiddleBlockPosition(0)))) {
            LEVELS.computeIfAbsent(level, LevelDrag::new).addChunk(chunk);
        }
    }

    private static void tick(final ServerLevel level) {
        final SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return;
        }
        if (!NEW_BOXES.isEmpty()) {
            final Object system = SubLevelContainer.getContainer(level).physicsSystem();
            NEW_BOXES.removeIf(added -> {
                final BoxPhysicsObject box = added.box.get();
                if (box != null && added.system.get() == system) {
                    LEVELS.computeIfAbsent(level, LevelDrag::new).addBox(box);
                    return true;
                }
                return box == null || added.system.get() == null;
            });
        }

        final LevelDrag drag = LEVELS.get(level);
        final FoliageSettings settings = FoliageSettings.current();
        // Sable stands still when the game does, and impulses would pile up meanwhile.
        if (drag == null || !settings.dragEnabled() || !level.tickRateManager().runsNormally()) {
            return;
        }
        final boolean timed = METRICS.wantsTimes(level.getGameTime());
        drag.tick(settings, timed);
        METRICS.add(drag.totals, timed);
    }
}
