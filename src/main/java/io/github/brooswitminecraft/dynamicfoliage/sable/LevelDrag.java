package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import io.github.brooswitminecraft.dynamicfoliage.FoliageSettings;
import io.github.brooswitminecraft.dynamicfoliage.drag.DragSolver;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The drag in one dimension. Once a tick, after everything else has moved, it looks where every moving
 * body overlaps foliage and gives each body at most one impulse. Sable steps the bodies at the start of
 * the next tick.
 */
final class LevelDrag {
    /** Length of a tick, which is what one impulse stands for. */
    private static final double DT = 0.05;
    /** How long a new chunk may wait for its structure to show up. */
    private static final int CHUNK_WAIT_TICKS = 100;

    private final ServerLevel level;
    private final List<FoliageBody> bodies = new ArrayList<>();
    private final Map<Object, StructureBody> structures = new IdentityHashMap<>();
    private final ArrayDeque<NewChunk> newChunks = new ArrayDeque<>();

    private final FoliageMap map = new FoliageMap();
    private final DragSolver solver = new DragSolver();
    private final Vector3d velocity = new Vector3d();
    private final Vector3d spin = new Vector3d();
    private final Vector3d impulse = new Vector3d();
    private final Vector3d torque = new Vector3d();
    private final Quaterniond toBody = new Quaterniond();
    private final Matrix3d axes = new Matrix3d();
    private int first;

    final DragTotals totals = new DragTotals();

    private record NewChunk(LevelChunk chunk, long until) {
    }

    LevelDrag(final ServerLevel level) {
        this.level = level;
    }

    void addBox(final BoxPhysicsObject box) {
        for (final FoliageBody body : this.bodies) {
            if (body.body() == box) {
                return;
            }
        }
        this.bodies.add(new BoxBody(box));
    }

    /** A chunk of a structure appeared or changed. */
    void addChunk(final LevelChunk chunk) {
        for (final NewChunk waiting : this.newChunks) {
            if (waiting.chunk == chunk) {
                return;
            }
        }
        this.newChunks.add(new NewChunk(chunk, this.level.getGameTime() + CHUNK_WAIT_TICKS));
    }

    private void findStructures() {
        for (int i = this.newChunks.size(); i > 0; i--) {
            final NewChunk waiting = this.newChunks.poll();
            final Vec3 middle = Vec3.atCenterOf(waiting.chunk.getPos().getMiddleBlockPosition(0));
            final SubLevelAccess structure = SableCompanion.INSTANCE.getContaining(this.level, middle);
            if (structure instanceof final PhysicsPipelineBody body && !body.isRemoved()) {
                this.structures.computeIfAbsent(structure, key -> {
                    final StructureBody added = new StructureBody(structure);
                    this.bodies.add(added);
                    return added;
                }).addChunk(waiting.chunk);
            } else if (this.level.getGameTime() < waiting.until) {
                this.newChunks.add(waiting);
            }
        }
    }

    void tick(final FoliageSettings settings, final boolean timed) {
        this.totals.reset();
        if (!this.newChunks.isEmpty()) {
            this.findStructures();
        }
        this.bodies.removeIf(body -> {
            if (body.exists()) {
                return false;
            }
            if (body instanceof StructureBody) {
                this.structures.values().remove(body);
            }
            return true;
        });

        final int size = this.bodies.size();
        int budget = settings.pointsPerTick();
        for (int i = 0; i < size; i++) {
            final int index = (this.first + i) % size;
            final int used = this.drag(this.bodies.get(index), settings, budget, timed);
            if (used < 0) {
                // This one goes first next time, so that nobody is always the one left out.
                this.totals.skipped = size - i;
                this.first = index;
                break;
            }
            budget -= used;
        }
        this.map.clear();
    }

    /** Slows one body. Returns the points it took, or -1 if there weren't enough left. */
    private int drag(final FoliageBody body, final FoliageSettings settings, final int budget, final boolean timed) {
        final long start = timed ? System.nanoTime() : 0L;
        if (!this.findContacts(body, settings, budget)) {
            if (timed) {
                this.totals.scanNanos += System.nanoTime() - start;
            }
            return this.scanned;
        }
        final long found = timed ? System.nanoTime() : 0L;

        this.impulse.set(this.solver.impulseX(), this.solver.impulseY(), this.solver.impulseZ());
        this.torque.set(this.solver.torqueX(), this.solver.torqueY(), this.solver.torqueZ());
        // Body frame, about the centre of mass. Never wakes a body: one that moves is awake.
        body.handle(this.level).applyLinearAndAngularImpulse(this.impulse, this.torque, false);
        this.totals.bodies++;
        if (timed) {
            this.totals.scanNanos += found - start;
            this.totals.forceNanos += System.nanoTime() - found;
        }
        return this.scanned;
    }

    private int scanned;

    private boolean findContacts(final FoliageBody body, final FoliageSettings settings, final int budget) {
        this.scanned = 0;
        final RigidBodyHandle handle = body.handle(this.level);
        if (handle == null || !body.update(Math.min(settings.pointsPerBody(), settings.pointsPerTick()))) {
            return false;
        }
        handle.getLinearVelocity(this.velocity);
        handle.getAngularVelocity(this.spin);
        final double fastest = this.velocity.length() + this.spin.length() * body.reach;
        if (!(fastest >= settings.limits().minContactSpeed()) || !Double.isFinite(fastest)) {
            return false;
        }

        final Matrix3d m = this.axes.set(body.rotation);
        final Vector3d c = body.centre;
        final double midX = (body.minX + body.maxX) * 0.5, midY = (body.minY + body.maxY) * 0.5, midZ = (body.minZ + body.maxZ) * 0.5;
        final double halfX = (body.maxX - body.minX) * 0.5, halfY = (body.maxY - body.minY) * 0.5, halfZ = (body.maxZ - body.minZ) * 0.5;
        final double x = c.x + m.m00 * midX + m.m10 * midY + m.m20 * midZ;
        final double y = c.y + m.m01 * midX + m.m11 * midY + m.m21 * midZ;
        final double z = c.z + m.m02 * midX + m.m12 * midY + m.m22 * midZ;
        final double dx = Math.abs(m.m00) * halfX + Math.abs(m.m10) * halfY + Math.abs(m.m20) * halfZ;
        final double dy = Math.abs(m.m01) * halfX + Math.abs(m.m11) * halfY + Math.abs(m.m21) * halfZ;
        final double dz = Math.abs(m.m02) * halfX + Math.abs(m.m12) * halfY + Math.abs(m.m22) * halfZ;
        if (!this.map.load(this.level, x - dx, y - dy, z - dz, x + dx, y + dy, z + dz)) {
            return false;
        }
        if (body.count > budget) {
            this.scanned = -1;
            return false;
        }

        this.toBody.set(body.rotation).conjugate();
        this.toBody.transform(this.velocity);
        this.toBody.transform(this.spin);
        this.solver.begin(this.velocity.x, this.velocity.y, this.velocity.z, this.spin.x, this.spin.y, this.spin.z,
                body.mass, body.count, DT, settings.limits());
        final double[] points = body.points;
        for (int i = 0; i < body.count * 3; i += 3) {
            final double px = points[i], py = points[i + 1], pz = points[i + 2];
            if (this.map.hasDrag(c.x + m.m00 * px + m.m10 * py + m.m20 * pz,
                    c.y + m.m01 * px + m.m11 * py + m.m21 * pz,
                    c.z + m.m02 * px + m.m12 * py + m.m22 * pz)) {
                this.solver.addContact(px, py, pz);
            }
        }
        this.scanned = body.count;
        this.totals.contacts += this.solver.contacts();
        return this.solver.solve(body.inverseInertia);
    }
}
