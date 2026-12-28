package io.github.brooswitminecraft.dynamicfoliage.sable;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import io.github.brooswitminecraft.dynamicfoliage.FoliageSettings;
import io.github.brooswitminecraft.dynamicfoliage.drag.DragSolver;
import io.github.brooswitminecraft.dynamicfoliage.drag.SectionLookup;
import io.github.brooswitminecraft.dynamicfoliage.drag.TurnQueue;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The drag in one dimension. Once a tick, after everything else has moved, it looks where every moving
 * body overlaps foliage and gives each body at most one impulse. Sable steps the bodies at the start of
 * the next tick.
 *
 * <p>All of its work has a limit for each tick: chunks matched to structures, blocks of structures read, and
 * points and chunk sections looked at for the bodies. What doesn't fit has its turn in the next tick.
 */
final class LevelDrag {
    /** Length of a tick, which is what one impulse stands for. */
    private static final double DT = 0.05;
    /** New chunks matched to their structure each tick, and how often it is tried for one chunk. */
    private static final int CHUNKS_PER_TICK = 64, CHUNK_TRIES = 100;

    private final ServerLevel level;
    private final TurnQueue<FoliageBody> bodies = new TurnQueue<>();
    private final Set<BoxPhysicsObject> boxes = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Object, StructureBody> structures = new IdentityHashMap<>();
    /** Which structure a chunk belongs to, by the chunk's place. */
    private final Map<Long, StructureBody> owners = new HashMap<>();
    private final Map<Long, NewChunk> newChunks = new LinkedHashMap<>();
    /** Structures with blocks to read. */
    private final TurnQueue<StructureBody> unread = new TurnQueue<>();

    private final SectionLookup<LevelChunkSection> foliage;
    private final DragSolver solver = new DragSolver();
    private final Vector3d velocity = new Vector3d();
    private final Vector3d spin = new Vector3d();
    private final Vector3d impulse = new Vector3d();
    private final Vector3d torque = new Vector3d();
    private final Quaterniond toBody = new Quaterniond();
    private final Matrix3d axes = new Matrix3d();
    private int pointLimit;

    final DragTotals totals = new DragTotals();

    private static final class NewChunk {
        /** Not held on to: Sable doesn't say so when a structure leaves before its turn here. */
        final WeakReference<LevelChunk> chunk;
        int tries;

        NewChunk(final LevelChunk chunk) {
            this.chunk = new WeakReference<>(chunk);
        }
    }

    LevelDrag(final ServerLevel level) {
        this.level = level;
        this.foliage = new SectionLookup<>(new FoliageSections(level));
    }

    void addBox(final BoxPhysicsObject box) {
        if (this.boxes.add(box)) {
            this.bodies.add(new BoxBody(box));
        }
    }

    /** A chunk of a structure was loaded. */
    void addChunk(final LevelChunk chunk) {
        this.newChunks.put(chunk.getPos().toLong(), new NewChunk(chunk));
    }

    /**
     * A chunk was unloaded. Another one may be at its place already, and stays. Sable 2.0.7 doesn't report the
     * chunks of a structure that leaves with its land: it removes the body, and {@link #keep} forgets all of it.
     */
    void removeChunk(final LevelChunk chunk) {
        final long place = chunk.getPos().toLong();
        final NewChunk waiting = this.newChunks.get(place);
        if (waiting != null && waiting.chunk.refersTo(chunk)) {
            this.newChunks.remove(place);
        }
        final StructureBody owner = this.owners.get(place);
        if (owner != null && owner.samples.remove(place, chunk)) {
            this.owners.remove(place);
            this.queue(owner);
        }
    }

    void blockChanged(final LevelChunk chunk, final int section) {
        final long place = chunk.getPos().toLong();
        final StructureBody owner = this.owners.get(place);
        if (owner != null && owner.samples.changed(place, chunk, section)) {
            this.queue(owner);
            return;
        }
        final NewChunk waiting = this.newChunks.get(place);
        if (waiting == null || !waiting.chunk.refersTo(chunk)) {
            this.addChunk(chunk);
        }
    }

    private void queue(final StructureBody structure) {
        if (!structure.queued) {
            structure.queued = true;
            this.unread.add(structure);
        }
    }

    /** Finds out which structures the new chunks belong to. */
    private void matchChunks() {
        for (int i = Math.min(this.newChunks.size(), CHUNKS_PER_TICK); i > 0; i--) {
            final long place = this.newChunks.keySet().iterator().next();
            final NewChunk waiting = this.newChunks.remove(place);
            final LevelChunk chunk = waiting.chunk.get();
            if (chunk == null) {
                continue;
            }
            final Vec3 middle = Vec3.atCenterOf(chunk.getPos().getMiddleBlockPosition(0));
            final SubLevelAccess structure = SableCompanion.INSTANCE.getContaining(this.level, middle);
            if (structure instanceof final PhysicsPipelineBody body && !body.isRemoved()) {
                this.assign(place, chunk, structure);
            } else if (++waiting.tries < CHUNK_TRIES) {
                // Its structure may still be on its way in.
                this.newChunks.put(place, waiting);
            }
        }
    }

    private void assign(final long place, final LevelChunk chunk, final SubLevelAccess structure) {
        StructureBody owner = this.structures.get(structure);
        if (owner == null) {
            owner = new StructureBody(structure);
            owner.samples.limit(this.pointLimit);
            this.structures.put(structure, owner);
            this.bodies.add(owner);
        }
        final StructureBody before = this.owners.put(place, owner);
        if (before != null && before != owner) {
            before.samples.forget(place);
            this.queue(before);
        }
        owner.addChunk(chunk);
        this.queue(owner);
    }

    /** Whether a body is still there. One that isn't leaves nothing behind. */
    private boolean keep(final FoliageBody body) {
        if (body.exists()) {
            return true;
        }
        if (body instanceof final StructureBody structure) {
            this.structures.remove(structure.structure, structure);
            structure.samples.places().forEach(place -> this.owners.remove(place, structure));
            structure.samples.clear();
        } else {
            this.boxes.remove(body.body());
        }
        return false;
    }

    /** A tick without drag: only keeps track of what comes and goes, so that nothing that is gone is held on to. */
    void idle() {
        this.totals.reset(); // describe() is last-tick work, not the previous active tick.
        this.matchChunks();
        this.unread.round(1, structure -> structure.queued = structure.exists(), (structure, left) -> 0);
        this.bodies.round(1, this::keep, (body, left) -> 0);
    }

    void tick(final FoliageSettings settings, final boolean timed) {
        this.totals.reset();
        // Room for one body with every point in a section of its own, so that each one fits into an empty tick.
        final int limit = Math.min(settings.pointsPerBody(), (settings.pointsPerTick() - 1) / 2);
        if (this.pointLimit != limit) {
            this.pointLimit = limit;
            this.structures.values().forEach(structure -> {
                structure.samples.limit(limit);
                this.queue(structure);
            });
        }

        if (!this.newChunks.isEmpty() || this.unread.size() > 0) {
            final long start = timed ? System.nanoTime() : 0L;
            this.matchChunks();
            this.readStructures(settings.structureBlocksPerTick());
            if (timed) {
                this.totals.scanNanos += System.nanoTime() - start;
            }
        }

        this.bodies.round(settings.pointsPerTick(), this::keep, (body, left) -> this.drag(body, settings, left, timed));
        this.totals.skipped += this.bodies.leftOut();
        this.foliage.clear();
    }

    private void readStructures(final int allowance) {
        final long now = this.level.getGameTime();
        int left = allowance;
        int before;
        do {
            before = left;
            left = this.unread.round(left, structure -> structure.queued = structure.exists() && structure.samples.hasWork(),
                    (structure, rest) -> structure.read(now, rest));
        } while (left < before && this.unread.leftOut() == 0);
        this.totals.blocksRead = allowance - left;
        this.totals.skipped += this.unread.leftOut();
    }

    /** Slows one body. Returns what it took, in points and sections, or that there isn't enough left. */
    private int drag(final FoliageBody body, final FoliageSettings settings, final int left, final boolean timed) {
        final long start = timed ? System.nanoTime() : 0L;
        this.used = 1;
        final boolean slowed = this.findContacts(body, settings, left);
        final long found = timed ? System.nanoTime() : 0L;
        if (slowed) {
            this.impulse.set(this.solver.impulseX(), this.solver.impulseY(), this.solver.impulseZ());
            this.torque.set(this.solver.torqueX(), this.solver.torqueY(), this.solver.torqueZ());
            // Body frame, about the centre of mass. Never wakes a body: one that moves is awake.
            body.handle(this.level).applyLinearAndAngularImpulse(this.impulse, this.torque, false);
            this.totals.bodies++;
        }
        if (timed) {
            this.totals.scanNanos += found - start;
            this.totals.forceNanos += System.nanoTime() - found;
        }
        return this.used;
    }

    private int used;

    private boolean findContacts(final FoliageBody body, final FoliageSettings settings, final int left) {
        if (left < 1) {
            this.used = TurnQueue.NOT_ENOUGH;
            return false;
        }
        final RigidBodyHandle handle = body.handle(this.level);
        if (handle == null || !body.update(this.pointLimit)) {
            return false;
        }
        handle.getLinearVelocity(this.velocity);
        handle.getAngularVelocity(this.spin);
        final double fastest = this.velocity.length() + this.spin.length() * body.reach();
        if (!(fastest >= settings.limits().minContactSpeed()) || !Double.isFinite(fastest)) {
            return false;
        }

        final Matrix3d m = this.axes.set(body.rotation);
        final Vector3d c = body.centre;
        final double ox = body.offset.x, oy = body.offset.y, oz = body.offset.z;
        final double midX = (body.minX + body.maxX) * 0.5 - ox, midY = (body.minY + body.maxY) * 0.5 - oy, midZ = (body.minZ + body.maxZ) * 0.5 - oz;
        final double halfX = (body.maxX - body.minX) * 0.5, halfY = (body.maxY - body.minY) * 0.5, halfZ = (body.maxZ - body.minZ) * 0.5;
        final double x = c.x + m.m00 * midX + m.m10 * midY + m.m20 * midZ;
        final double y = c.y + m.m01 * midX + m.m11 * midY + m.m21 * midZ;
        final double z = c.z + m.m02 * midX + m.m12 * midY + m.m22 * midZ;
        final double dx = Math.abs(m.m00) * halfX + Math.abs(m.m10) * halfY + Math.abs(m.m20) * halfZ;
        final double dy = Math.abs(m.m01) * halfX + Math.abs(m.m11) * halfY + Math.abs(m.m21) * halfZ;
        final double dz = Math.abs(m.m02) * halfX + Math.abs(m.m12) * halfY + Math.abs(m.m22) * halfZ;
        final int need = 1 + body.count + this.foliage.plan(x - dx, y - dy, z - dz, x + dx, y + dy, z + dz, body.count);
        if (need > left) {
            // More than a whole tick has: the limit was just lowered, and the points are about to be chosen again.
            this.used = need > settings.pointsPerTick() ? 1 : TurnQueue.NOT_ENOUGH;
            return false;
        }
        final boolean near = this.foliage.open();
        if (near) {
            this.testPoints(body, settings, m, c);
            this.totals.points += body.count;
            this.used += body.count;
        }
        this.totals.sections += this.foliage.lookups();
        this.used += this.foliage.lookups();
        this.totals.contacts += near ? this.solver.contacts() : 0;
        return near && this.solver.solve(body.inverseInertia);
    }

    private void testPoints(final FoliageBody body, final FoliageSettings settings, final Matrix3d m, final Vector3d c) {
        this.toBody.set(body.rotation).conjugate();
        this.toBody.transform(this.velocity);
        this.toBody.transform(this.spin);
        this.solver.begin(this.velocity.x, this.velocity.y, this.velocity.z, this.spin.x, this.spin.y, this.spin.z,
                body.mass, body.count, DT, settings.limits());
        final double[] points = body.points;
        final Vector3d from = body.offset;
        for (int i = 0; i < body.count * 3; i += 3) {
            final double px = points[i] - from.x, py = points[i + 1] - from.y, pz = points[i + 2] - from.z;
            if (this.foliage.hasDrag(c.x + m.m00 * px + m.m10 * py + m.m20 * pz,
                    c.y + m.m01 * px + m.m11 * py + m.m21 * pz,
                    c.z + m.m02 * px + m.m12 * py + m.m22 * pz)) {
                this.solver.addContact(px, py, pz);
            }
        }
    }

    Map<String, Integer> describe() {
        final Map<String, Integer> now = new LinkedHashMap<>();
        now.put("bodies", this.bodies.size());
        now.put("structures", this.structures.size());
        now.put("chunks", this.owners.size());
        now.put("blocks", this.structures.values().stream().mapToInt(structure -> structure.samples.blocks()).sum());
        now.put("waitingChunks", this.newChunks.size());
        now.put("unread", this.unread.size());
        now.put("slowed", this.totals.bodies);
        now.put("points", this.totals.points);
        now.put("sections", this.totals.sections);
        now.put("blocksRead", this.totals.blocksRead);
        now.put("skipped", this.totals.skipped);
        return now;
    }
}
