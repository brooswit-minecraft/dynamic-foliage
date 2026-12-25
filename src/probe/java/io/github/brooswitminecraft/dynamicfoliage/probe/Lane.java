package io.github.brooswitminecraft.dynamicfoliage.probe;

import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.Locale;
import net.minecraft.server.level.ServerLevel;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** One box body and what became of it, tick by tick. */
final class Lane {
    final String name;
    final Vector3d start;
    final Vector3d velocity;
    final Vector3d spin;
    final double yaw;
    final Vector3d half;
    final double mass;
    private BoxPhysicsObject box;
    private RigidBodyHandle handle;
    private final StringBuilder trace = new StringBuilder();

    Lane(final String name, final Vector3d start, final Vector3d velocity, final Vector3d spin, final double yaw,
         final Vector3d half, final double mass) {
        this.name = name;
        this.start = start;
        this.velocity = velocity;
        this.spin = spin;
        this.yaw = yaw;
        this.half = half;
        this.mass = mass;
    }

    void add(final ServerLevel level) {
        this.box = new BoxPhysicsObject(new Pose3d(new Vector3d(this.start), new Quaterniond().rotationY(this.yaw),
                new Vector3d(), new Vector3d(1.0)), new Vector3d(this.half), this.mass);
        SubLevelContainer.getContainer(level).physicsSystem().addObject(this.box);
    }

    boolean ready() {
        return this.box.getRuntimeId() != -1;
    }

    void launch(final ServerLevel level) {
        this.handle = RigidBodyHandle.of(level, this.box);
        this.handle.addLinearAndAngularVelocity(new Vector3d(this.velocity), new Vector3d(this.spin));
        this.box.wakeUp();
    }

    Vector3d linear() {
        return this.handle.getLinearVelocity(new Vector3d());
    }

    Vector3d angular() {
        return this.handle.getAngularVelocity(new Vector3d());
    }

    void push(final Vector3d velocityChange) {
        this.handle.addLinearAndAngularVelocity(velocityChange, new Vector3d());
    }

    Vector3d position() {
        this.box.updatePose();
        return new Vector3d(this.box.getPose().position());
    }

    void record() {
        final Vector3d p = this.position().sub(this.start);
        final Vector3d v = this.linear();
        final Vector3d w = this.angular();
        final Vector3d ahead = new Quaterniond(this.box.getPose().orientation()).transform(new Vector3d(1.0, 0.0, 0.0));
        this.trace.append(this.trace.isEmpty() ? "" : ",").append(String.format(Locale.ROOT,
                "[%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f]",
                p.x, p.y, p.z, v.x, v.y, v.z, w.x, w.y, w.z, ahead.x, ahead.z));
    }

    void finish(final ServerLevel level) {
        FoliageProbe.result("lane." + this.name, "[" + this.trace + "]");
        this.remove(level);
    }

    void remove(final ServerLevel level) {
        SubLevelContainer.getContainer(level).physicsSystem().removeObject(this.box);
    }
}
