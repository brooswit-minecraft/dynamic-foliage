package io.github.brooswitminecraft.dynamicfoliage.drag;

/**
 * Adds up what foliage does to one rigid body in one physics step.
 *
 * <p>Everything is in the body's own frame, about its centre of mass, because that is the frame the
 * impulse is handed over in. The body is a set of points that each stand for an equal share of it. A
 * point that is inside foliage pushes back against the velocity <em>of that point</em>, turning
 * included: {@code v + w x r}. The pushes are added up and applied once, so a point counts once
 * however many leaf blocks are around it.
 *
 * <p>The total is then held back by one common factor, so its direction and its point of action stay
 * those of the real contacts, until all of these are true: the drag only takes energy away and never
 * pushes the body backwards, the slowing is at most {@link DragLimits#maxDeceleration} and the change
 * in turning at most {@link DragLimits#maxAngularAcceleration}.
 *
 * <p>Not thread safe; reused between bodies so that a step makes no garbage.
 */
public final class DragSolver {
    private double vx, vy, vz, wx, wy, wz;
    private double minSpeedSquared;
    private double massShareRateDt;
    private double mass, dt;
    private DragLimits limits;

    private double jx, jy, jz, lx, ly, lz, power;
    private double scale;
    private int contacts;

    /**
     * Starts a body.
     *
     * @param dt     length of the physics step [s]
     * @param mass   the body's mass
     * @param points how many points stand for the whole body
     */
    public void begin(final double vx, final double vy, final double vz,
                      final double wx, final double wy, final double wz,
                      final double mass, final int points, final double dt, final DragLimits limits) {
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
        this.wx = wx;
        this.wy = wy;
        this.wz = wz;
        this.mass = mass;
        this.dt = dt;
        this.limits = limits;
        this.minSpeedSquared = limits.minContactSpeed() * limits.minContactSpeed();
        this.massShareRateDt = points <= 0 ? 0.0 : mass / points * limits.ratePerSecond() * dt;
        this.jx = this.jy = this.jz = this.lx = this.ly = this.lz = this.power = 0.0;
        this.scale = 0.0;
        this.contacts = 0;
    }

    /** Adds the point at {@code r} from the centre of mass, which is inside foliage. */
    public void addContact(final double rx, final double ry, final double rz) {
        final double px = this.vx + this.wy * rz - this.wz * ry;
        final double py = this.vy + this.wz * rx - this.wx * rz;
        final double pz = this.vz + this.wx * ry - this.wy * rx;
        final double speedSquared = px * px + py * py + pz * pz;
        // Written this way round so that a NaN is left out as well.
        if (!(speedSquared >= this.minSpeedSquared) || speedSquared == 0.0) {
            return;
        }

        final double ix = -this.massShareRateDt * px;
        final double iy = -this.massShareRateDt * py;
        final double iz = -this.massShareRateDt * pz;
        this.jx += ix;
        this.jy += iy;
        this.jz += iz;
        this.lx += ry * iz - rz * iy;
        this.ly += rz * ix - rx * iz;
        this.lz += rx * iy - ry * ix;
        this.power += this.massShareRateDt * speedSquared;
        this.contacts++;
    }

    /**
     * Settles the impulse.
     *
     * @param inverseInertia the body's inverse inertia about its centre of mass, 3x3, row by row
     * @return whether there is anything to apply
     */
    public boolean solve(final double[] inverseInertia) {
        this.scale = 0.0;
        if (this.contacts == 0 || !(this.mass > 0.0) || !(this.dt > 0.0)) {
            return false;
        }

        final double ax = inverseInertia[0] * this.lx + inverseInertia[1] * this.ly + inverseInertia[2] * this.lz;
        final double ay = inverseInertia[3] * this.lx + inverseInertia[4] * this.ly + inverseInertia[5] * this.lz;
        final double az = inverseInertia[6] * this.lx + inverseInertia[7] * this.ly + inverseInertia[8] * this.lz;
        final double linearSquared = this.jx * this.jx + this.jy * this.jy + this.jz * this.jz;

        // Energy change for a factor s is -s * power + s^2 / 2 * stiffness. It is lowest at
        // power / stiffness; past that the drag would start pushing the body the other way.
        final double stiffness = linearSquared / this.mass + this.lx * ax + this.ly * ay + this.lz * az;
        double s = 1.0;
        if (stiffness > 0.0) {
            s = Math.min(s, this.power / stiffness);
        }

        final double slowing = Math.sqrt(linearSquared) / (this.mass * this.dt);
        if (slowing * s > this.limits.maxDeceleration()) {
            s = this.limits.maxDeceleration() / slowing;
        }
        final double turning = Math.sqrt(ax * ax + ay * ay + az * az) / this.dt;
        if (turning * s > this.limits.maxAngularAcceleration()) {
            s = this.limits.maxAngularAcceleration() / turning;
        }

        if (!(s > 0.0) || !Double.isFinite(s)) {
            return false;
        }
        this.scale = s;
        return true;
    }

    public double impulseX() {
        return this.jx * this.scale;
    }

    public double impulseY() {
        return this.jy * this.scale;
    }

    public double impulseZ() {
        return this.jz * this.scale;
    }

    public double torqueX() {
        return this.lx * this.scale;
    }

    public double torqueY() {
        return this.ly * this.scale;
    }

    public double torqueZ() {
        return this.lz * this.scale;
    }

    /** How many moving points were inside foliage. */
    public int contacts() {
        return this.contacts;
    }
}
