package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import io.github.brooswitminecraft.dynamicfoliage.FoliageSettings;
import io.github.brooswitminecraft.dynamicfoliage.observability.FoliageMetrics;
import io.github.brooswitminecraft.dynamicfoliage.rollout.FoliageRollout;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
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
    private static FoliageRollout rollout = FoliageRollout.offline();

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
                chunkLoaded(chunk);
            }
        });
        bus.addListener(ChunkEvent.Unload.class, event -> {
            if (event.getChunk() instanceof final LevelChunk chunk) {
                chunkUnloaded(chunk);
            }
        });
        bus.addListener(LevelEvent.Unload.class, event -> LEVELS.remove(event.getLevel()));
        bus.addListener(ServerStartedEvent.class, event -> {
            if (FMLEnvironment.dist == Dist.DEDICATED_SERVER) {
                rollout.close();
                rollout = ModList.get().getModContainerById("dynamicfoliage")
                        .map(container -> FoliageRollout.discover(container.getModInfo().getVersion().toString()))
                        .orElseGet(FoliageRollout::offline);
            }
        });
        bus.addListener(ServerStoppedEvent.class, event -> {
            rollout.close();
            rollout = FoliageRollout.offline();
            LEVELS.clear();
            NEW_BOXES.clear();
            METRICS.reset();
        });
    }

    /** Sable took in a box. Its level is worked out later, because Sable may still be setting up. */
    public static void boxAdded(final BoxPhysicsObject box, final SubLevelPhysicsSystem system) {
        if (!FoliageSettings.current().enabled()) {
            return;
        }
        NEW_BOXES.add(new NewBox(new WeakReference<>(box), new WeakReference<>(system)));
    }

    private static void chunkLoaded(final LevelChunk chunk) {
        if (holdsStructure(chunk)) {
            LEVELS.computeIfAbsent((ServerLevel) chunk.getLevel(), LevelDrag::new).addChunk(chunk);
        }
    }

    /** A chunk is gone, and all that is known about it with it. */
    public static void chunkUnloaded(final LevelChunk chunk) {
        if (chunk.getLevel() instanceof final ServerLevel level && level.getServer().isSameThread()
                && LEVELS.get(level) instanceof final LevelDrag drag) {
            drag.removeChunk(chunk);
        }
    }

    /** A block of a chunk changed. Only chunks that hold a moving structure matter. */
    public static void blockChanged(final LevelChunk chunk, final int y) {
        if (holdsStructure(chunk)) {
            LEVELS.computeIfAbsent((ServerLevel) chunk.getLevel(), LevelDrag::new).blockChanged(chunk, chunk.getSectionIndex(y));
        }
    }

    private static boolean holdsStructure(final LevelChunk chunk) {
        return FoliageSettings.current().enabled() && chunk.getLevel() instanceof final ServerLevel level && level.getServer().isSameThread()
                && SableCompanion.INSTANCE.isInPlotGrid(level, Vec3.atCenterOf(chunk.getPos().getMiddleBlockPosition(0)));
    }

    /** What is known about one dimension and the work of its last tick, as plain numbers. For the in-game checks. */
    public static Map<String, Integer> describe(final ServerLevel level) {
        final LevelDrag drag = LEVELS.get(level);
        return drag == null ? Map.of() : drag.describe();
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
        if (drag == null) {
            return;
        }
        // Sable stands still when the game does, and impulses would pile up meanwhile.
        if (!settings.dragEnabled() || !level.tickRateManager().runsNormally()) {
            drag.idle();
            return;
        }
        // Local configuration and normal tick status always win. OFF/absent
        // preserves the exact previous work path and the observer remains independent.
        if (!rollout.active()) {
            runDrag(level, drag, settings);
            return;
        }
        rollout.run(() -> runDrag(level, drag, settings), drag::idle);
    }

    private static void runDrag(final ServerLevel level, final LevelDrag drag, final FoliageSettings settings) {
        final boolean timed = METRICS.wantsTimes(level.getGameTime());
        drag.tick(settings, timed);
        METRICS.add(drag.totals, timed);
    }
}
