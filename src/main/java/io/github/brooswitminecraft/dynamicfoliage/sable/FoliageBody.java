package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import net.minecraft.server.level.ServerLevel;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * One moving Sable body, seen as a set of points fixed to it. Points and bounds are measured along
 * the body's own axes, from a place that lies {@code offset} before the centre of mass.
 */
abstract class FoliageBody {
    private final PhysicsPipelineBody body;
    private RigidBodyHandle handle;

    double[] points = new double[0];
    int count;
    double minX, minY, minZ, maxX, maxY, maxZ;
    /** The centre of mass, in the coordinates of the points. */
    final Vector3d offset = new Vector3d();

    double mass;
    final double[] inverseInertia = new double[9];
    final Vector3d centre = new Vector3d();
    final Quaterniond rotation = new Quaterniond();

    FoliageBody(final PhysicsPipelineBody body) {
        this.body = body;
    }

    /** False once the body has left the world for good. */
    abstract boolean exists();

    /**
     * Brings the points, the mass and the place in the world up to date. {@code limit} is the most points.
     *
     * @return false if the body can't be read this tick
     */
    abstract boolean update(int limit);

    /** The body's handle, or null while the physics engine hasn't taken it in yet. */
    final RigidBodyHandle handle(final ServerLevel level) {
        if (this.body.getRuntimeId() == -1) {
            this.handle = null;
        } else if (this.handle == null || !this.handle.isValid()) {
            this.handle = RigidBodyHandle.of(level, this.body);
        }
        return this.handle;
    }

    final PhysicsPipelineBody body() {
        return this.body;
    }

    final void setBounds(final double x0, final double y0, final double z0, final double x1, final double y1, final double z1) {
        this.minX = x0;
        this.minY = y0;
        this.minZ = z0;
        this.maxX = x1;
        this.maxY = y1;
        this.maxZ = z1;
    }

    /** How far the farthest corner of the bounds is from the centre of mass. */
    final double reach() {
        final double x = Math.max(this.offset.x - this.minX, this.maxX - this.offset.x);
        final double y = Math.max(this.offset.y - this.minY, this.maxY - this.offset.y);
        final double z = Math.max(this.offset.z - this.minZ, this.maxZ - this.offset.z);
        return Math.sqrt(x * x + y * y + z * z);
    }
}
