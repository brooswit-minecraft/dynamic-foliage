package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import io.github.brooswitminecraft.dynamicfoliage.FoliageBlocks;
import io.github.brooswitminecraft.dynamicfoliage.drag.StructureSamples;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Matrix3dc;
import org.joml.Vector3dc;

/** A moving structure made of blocks, which Sable keeps in chunks of their own far outside the world. */
final class StructureBody extends FoliageBody {
    /** How long a structure rests between two readings, so that one that changes all the time isn't read all the time. */
    private static final int REST_TICKS = 10;

    final SubLevelAccess structure;
    final StructureSamples samples = new StructureSamples();
    /** Whether it is in line to have its blocks read. */
    boolean queued;
    private long restUntil = Long.MIN_VALUE;

    /** One chunk, as the samples see it. */
    private record ChunkBlocks(LevelChunk chunk) implements StructureSamples.Blocks {
        @Override
        public Object identity() {
            return this.chunk;
        }

        @Override
        public int sections() {
            return this.chunk.getSectionsCount();
        }

        @Override
        public boolean empty(final int section) {
            return this.chunk.getSection(section).hasOnlyAir();
        }

        @Override
        public boolean solid(final int section, final int x, final int y, final int z) {
            final BlockState state = this.chunk.getSection(section).getBlockState(x, y, z);
            // Leaves on the structure itself push through other leaves without drag.
            return !state.isAir() && !FoliageBlocks.isPassable(state);
        }
    }

    StructureBody(final SubLevelAccess structure) {
        super((PhysicsPipelineBody) structure);
        this.structure = structure;
    }

    void addChunk(final LevelChunk chunk) {
        this.samples.put(chunk.getPos().toLong(), new ChunkBlocks(chunk), chunk.getPos().getMinBlockX(), chunk.getMinBuildHeight(),
                chunk.getPos().getMinBlockZ());
    }

    /** False once Sable has let go of it, or once none of its chunks is loaded any more. */
    @Override
    boolean exists() {
        return !this.body().isRemoved() && !this.samples.places().isEmpty();
    }

    /** Reads some of its blocks if any are due. Returns the blocks read, or -1 if the next step needs more than is left. */
    int read(final long now, final int left, final int allowance) {
        if (now < this.restUntil) {
            return 0;
        }
        // Even the biggest selection fits into a tick of its own.
        final int cost = Math.min(this.samples.nextCost(), allowance);
        if (cost > left) {
            return -1;
        }
        if (this.samples.step()) {
            this.points = this.samples.points;
            this.count = this.samples.count;
            this.setBounds(this.samples.minX, this.samples.minY, this.samples.minZ, this.samples.maxX, this.samples.maxY, this.samples.maxZ);
            this.restUntil = now + REST_TICKS;
        }
        return cost;
    }

    @Override
    boolean update(final int limit) {
        final MassData massData = this.body().getMassTracker();
        final Vector3dc com = massData == null ? null : massData.getCenterOfMass();
        if (com == null || this.count == 0 || !(massData.getMass() > 0.0)) {
            return false;
        }

        this.offset.set(com);
        this.mass = massData.getMass();
        final Matrix3dc inverse = massData.getInverseInertiaTensor();
        this.inverseInertia[0] = inverse.m00();
        this.inverseInertia[1] = inverse.m10();
        this.inverseInertia[2] = inverse.m20();
        this.inverseInertia[3] = inverse.m01();
        this.inverseInertia[4] = inverse.m11();
        this.inverseInertia[5] = inverse.m21();
        this.inverseInertia[6] = inverse.m02();
        this.inverseInertia[7] = inverse.m12();
        this.inverseInertia[8] = inverse.m22();

        final Pose3dc pose = this.structure.logicalPose();
        this.centre.set(com);
        pose.transformPosition(this.centre);
        this.rotation.set(pose.orientation());
        return true;
    }
}
