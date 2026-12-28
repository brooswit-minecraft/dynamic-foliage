package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import io.github.brooswitminecraft.dynamicfoliage.drag.BoxPoints;
import org.joml.Vector3dc;

/** A single box, such as the ones Dynamic Immersive Vehicles builds its vehicles from. */
final class BoxBody extends FoliageBody {
    private final BoxPhysicsObject box;
    private final int[] cells = new int[3];
    private double hx, hy, hz;
    private int limit;
    private boolean seenActive;
    private int waited;

    BoxBody(final BoxPhysicsObject box) {
        super(box);
        this.box = box;
    }

    @Override
    boolean exists() {
        if (this.box.isActive()) {
            this.seenActive = true;
            return true;
        }
        // A new box may still be on its way in.
        return !this.seenActive && ++this.waited < 100;
    }

    @Override
    boolean update(final int limit) {
        if (this.box.getRuntimeId() == -1) {
            return false;
        }
        final double mass = this.box.getMassTracker().getMass();
        final Vector3dc half = this.box.getHalfExtents();
        final boolean resized = this.hx != half.x() || this.hy != half.y() || this.hz != half.z();
        if (resized || this.limit != limit) {
            this.limit = limit;
            this.hx = half.x();
            this.hy = half.y();
            this.hz = half.z();
            this.layOut();
        }
        if (resized || this.mass != mass) {
            this.mass = mass;
            // A box body reports the same inertia for every axis, but the engine moves it as a solid box.
            BoxPoints.inverseInertia(mass, this.hx, this.hy, this.hz, this.inverseInertia);
        }
        this.box.updatePose();
        this.centre.set(this.box.getPose().position());
        this.rotation.set(this.box.getPose().orientation());
        return true;
    }

    private void layOut() {
        this.count = BoxPoints.counts(this.hx, this.hy, this.hz, this.limit, this.cells);
        this.points = new double[this.count * 3];
        int i = 0;
        for (int x = 0; x < this.cells[0]; x++) {
            for (int y = 0; y < this.cells[1]; y++) {
                for (int z = 0; z < this.cells[2]; z++) {
                    this.points[i++] = BoxPoints.at(x, this.cells[0], this.hx);
                    this.points[i++] = BoxPoints.at(y, this.cells[1], this.hy);
                    this.points[i++] = BoxPoints.at(z, this.cells[2], this.hz);
                }
            }
        }
        this.setBounds(-this.hx, -this.hy, -this.hz, this.hx, this.hy, this.hz);
    }
}
