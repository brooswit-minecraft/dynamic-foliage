package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import io.github.brooswitminecraft.dynamicfoliage.FoliageBlocks;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.Matrix3dc;
import org.joml.Vector3dc;

/** A moving structure made of blocks, which Sable keeps in chunks of their own far outside the world. */
final class StructureBody extends FoliageBody {
    /** Blocks looked at for one structure; one beyond this is tested by an even selection of what fits. */
    private static final int MAX_BLOCKS = 1 << 16;
    private static final int REBUILD_TICKS = 10;

    private final SubLevelAccess structure;
    private final Set<LevelChunk> chunks = new LinkedHashSet<>();
    /** Middles of the blocks, in the structure's own coordinates. */
    private final DoubleArrayList blocks = new DoubleArrayList();
    private boolean blocksChanged = true;
    private int wait;

    private double comX, comY, comZ;
    private int budget;

    StructureBody(final SubLevelAccess structure) {
        super((PhysicsPipelineBody) structure);
        this.structure = structure;
    }

    void addChunk(final LevelChunk chunk) {
        this.chunks.add(chunk);
        this.blocksChanged = true;
    }

    @Override
    boolean exists() {
        return !this.body().isRemoved();
    }

    @Override
    boolean update(final int budget) {
        final MassData massData = this.body().getMassTracker();
        final Vector3dc com = massData == null ? null : massData.getCenterOfMass();
        if (com == null || !(massData.getMass() > 0.0)) {
            return false;
        }

        boolean layOut = false;
        if (this.wait > 0) {
            this.wait--;
        }
        if (this.blocksChanged && this.wait == 0) {
            this.blocksChanged = false;
            this.wait = REBUILD_TICKS;
            this.collectBlocks();
            layOut = true;
        }
        if (layOut || this.budget != budget || this.comX != com.x() || this.comY != com.y() || this.comZ != com.z()) {
            this.budget = budget;
            this.comX = com.x();
            this.comY = com.y();
            this.comZ = com.z();
            this.layOut();
        }
        if (this.count == 0) {
            return false;
        }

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

    private void collectBlocks() {
        this.blocks.clear();
        for (final LevelChunk chunk : this.chunks) {
            final int x0 = chunk.getPos().getMinBlockX();
            final int z0 = chunk.getPos().getMinBlockZ();
            for (int i = 0; i < chunk.getSectionsCount(); i++) {
                final LevelChunkSection section = chunk.getSection(i);
                if (section.hasOnlyAir()) {
                    continue;
                }
                final int y0 = chunk.getSectionYFromSectionIndex(i) << 4;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            final BlockState state = section.getBlockState(x, y, z);
                            // Leaves on the structure itself push through other leaves without drag.
                            if (state.isAir() || FoliageBlocks.isPassable(state)) {
                                continue;
                            }
                            this.blocks.add(x0 + x + 0.5);
                            this.blocks.add(y0 + y + 0.5);
                            this.blocks.add(z0 + z + 0.5);
                            if (this.blocks.size() >= MAX_BLOCKS * 3) {
                                return;
                            }
                        }
                    }
                }
            }
        }
    }

    private void layOut() {
        final int size = this.blocks.size() / 3;
        // Eight points to a block, as in a box body, where that fits; else one, and else every n-th block.
        final boolean fine = size * 8L <= this.budget;
        final int step = fine ? 1 : Math.max(1, (size + this.budget - 1) / this.budget);
        final int used = size == 0 ? 0 : (size - 1) / step + 1;
        this.count = fine ? used * 8 : used;
        this.points = new double[this.count * 3];

        double x0 = 0.0, y0 = 0.0, z0 = 0.0, x1 = 0.0, y1 = 0.0, z1 = 0.0;
        int i = 0;
        for (int block = 0; block < size; block += step) {
            final double x = this.blocks.getDouble(block * 3) - this.comX;
            final double y = this.blocks.getDouble(block * 3 + 1) - this.comY;
            final double z = this.blocks.getDouble(block * 3 + 2) - this.comZ;
            for (int corner = 0; corner < (fine ? 8 : 1); corner++) {
                this.points[i++] = fine ? x + ((corner & 1) - 0.5) * 0.5 : x;
                this.points[i++] = fine ? y + ((corner >> 1 & 1) - 0.5) * 0.5 : y;
                this.points[i++] = fine ? z + ((corner >> 2) - 0.5) * 0.5 : z;
            }
            x0 = Math.min(x0, x - 0.5);
            y0 = Math.min(y0, y - 0.5);
            z0 = Math.min(z0, z - 0.5);
            x1 = Math.max(x1, x + 0.5);
            y1 = Math.max(y1, y + 0.5);
            z1 = Math.max(z1, z + 0.5);
        }
        this.setBounds(x0, y0, z0, x1, y1, z1);
    }
}
