package io.github.brooswitminecraft.dynamicfoliage.probe;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Platforms of planks that Sable's own command turns into moving structures. They drop through leaves,
 * through air, with leaves under one half only, and onto logs, and two of them stand on stone.
 */
final class StructureGroup implements FoliageProbe.Group {
    private static final int X = 128, START_Y = 140, BOTTOM = 100, RECORD_TICKS = 40;
    private static final String[] NAMES = {"dropAir", "dropLeaves", "dropHalf", "dropLogs", "restAir", "restLeaves"};

    private static final class Part {
        final String name;
        final int z;
        PhysicsPipelineBody body;
        RigidBodyHandle handle;
        SubLevelAccess structure;
        Vector3d from;
        final StringBuilder trace = new StringBuilder();

        Part(final String name, final int z) {
            this.name = name;
            this.z = z;
        }

        Vector3d centre() {
            final Vector3d at = new Vector3d(this.body.getMassTracker().getCenterOfMass());
            this.structure.logicalPose().transformPosition(at);
            return at;
        }

        void record() {
            final Pose3dc pose = this.structure.logicalPose();
            final Vector3d p = this.centre();
            if (this.from == null) {
                this.from = new Vector3d(p);
            }
            p.sub(this.from);
            final Vector3d v = this.handle.getLinearVelocity(new Vector3d());
            final Vector3d w = this.handle.getAngularVelocity(new Vector3d());
            final Vector3d up = new Quaterniond(pose.orientation()).transform(new Vector3d(0.0, 1.0, 0.0));
            this.trace.append(this.trace.isEmpty() ? "" : ",").append(String.format(Locale.ROOT,
                    "[%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f]",
                    p.x, p.y, p.z, v.x, v.y, v.z, w.x, w.y, w.z, up.x, up.z));
        }
    }

    private final List<Part> parts = new ArrayList<>();
    private final Set<LevelChunk> plots = new LinkedHashSet<>();
    private int phase;
    private int ticks;

    @Override
    public boolean before(final ServerLevel level) {
        this.ticks++;
        switch (this.phase) {
            case 0 -> {
                NeoForge.EVENT_BUS.addListener(ChunkEvent.Load.class, event -> {
                    if (event.getLevel() == level && event.getChunk() instanceof final LevelChunk chunk) {
                        this.plots.add(chunk);
                    }
                });
                Ground.keepLoaded(level, X - 16, -16, X + 31, NAMES.length * 16 + 15);
                this.next();
            }
            case 1 -> {
                if (Ground.loaded(level, X - 16, -16, X + 31, NAMES.length * 16 + 15)) {
                    this.build(level);
                    this.next();
                } else if (this.ticks > 1200) {
                    throw new IllegalStateException("The test land never loaded");
                }
            }
            case 2 -> {
                if (this.ticks > 40) {
                    this.plots.clear();
                    for (final Part part : this.parts) {
                        final int y = this.height(part);
                        final CommandSourceStack source = level.getServer().createCommandSourceStack()
                                .withPosition(new Vec3(X, y, part.z)).withLevel(level);
                        level.getServer().getCommands().performPrefixedCommand(source, String.format(Locale.ROOT,
                                "sable assemble area %d %d %d %d %d %d", X, y, part.z, X + 4, y, part.z + 2));
                    }
                    this.next();
                }
            }
            case 3 -> {
                this.find(level);
                if (this.parts.stream().allMatch(part -> part.body != null)) {
                    this.next();
                } else if (this.ticks > 100) {
                    throw new IllegalStateException("Only these became structures: " + this.parts.stream()
                            .filter(part -> part.body != null).map(part -> part.name).toList() + ", new chunks: " + this.plots.size());
                }
            }
            case 4 -> {
                this.parts.forEach(Part::record);
                if (this.ticks >= RECORD_TICKS) {
                    for (final Part part : this.parts) {
                        FoliageProbe.result("structure." + part.name, "[" + part.trace + "]");
                    }
                    return true;
                }
            }
            default -> throw new IllegalStateException();
        }
        return false;
    }

    private void next() {
        this.phase++;
        this.ticks = 0;
    }

    private int height(final Part part) {
        return part.name.startsWith("rest") ? BOTTOM : START_Y;
    }

    private void find(final ServerLevel level) {
        for (final LevelChunk chunk : List.copyOf(this.plots)) {
            final SubLevelAccess found = SableCompanion.INSTANCE.getContaining(level, Vec3.atCenterOf(chunk.getPos().getMiddleBlockPosition(0)));
            if (!(found instanceof final PhysicsPipelineBody body) || body.getMassTracker() == null
                    || body.getMassTracker().getCenterOfMass() == null) {
                continue;
            }
            final RigidBodyHandle handle = RigidBodyHandle.of(level, body);
            if (handle == null) {
                continue;
            }
            for (final Part part : this.parts) {
                if (part.body == null) {
                    part.body = body;
                    part.structure = found;
                    final Vector3d at = part.centre();
                    if (Math.abs(at.z - part.z - 1.5) < 4.0 && this.parts.stream().noneMatch(other -> other != part && other.body == body)) {
                        part.handle = handle;
                        break;
                    }
                    part.body = null;
                }
            }
        }
    }

    private void build(final ServerLevel level) {
        for (int i = 0; i < NAMES.length; i++) {
            final Part part = new Part(NAMES[i], i * 16);
            this.parts.add(part);
            final int y = this.height(part), z = part.z;
            Ground.fill(level, X, y, z, X + 4, y, z + 2, Blocks.OAK_PLANKS.defaultBlockState());
            switch (part.name) {
                case "dropLeaves" -> Ground.fill(level, X - 3, BOTTOM, z - 3, X + 7, START_Y - 2, z + 5, Ground.LEAVES);
                // Under the half with the lower x only, so that it tips over to the other side.
                case "dropHalf" -> Ground.fill(level, X - 3, BOTTOM, z - 3, X + 1, START_Y - 2, z + 5, Ground.LEAVES);
                case "dropLogs" -> Ground.fill(level, X - 3, START_Y - 6, z - 3, X + 7, START_Y - 5, z + 5, Ground.LOG);
                case "restAir" -> Ground.fill(level, X - 3, BOTTOM - 1, z - 3, X + 7, BOTTOM - 1, z + 5, Ground.STONE);
                case "restLeaves" -> {
                    Ground.fill(level, X - 3, BOTTOM - 1, z - 3, X + 7, BOTTOM - 1, z + 5, Ground.STONE);
                    Ground.fill(level, X - 3, BOTTOM + 1, z - 3, X + 7, BOTTOM + 3, z + 5, Ground.LEAVES);
                    Ground.fill(level, X - 3, BOTTOM, z - 3, X - 1, BOTTOM, z + 5, Ground.LEAVES);
                }
                default -> {
                }
            }
        }
    }
}
