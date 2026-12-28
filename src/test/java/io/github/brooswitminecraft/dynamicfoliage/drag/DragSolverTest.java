package io.github.brooswitminecraft.dynamicfoliage.drag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import java.util.function.Predicate;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class DragSolverTest {
    private static final double DT = 1.0 / 40.0;
    private static final DragLimits NORMAL = new DragLimits(0.15, 1.5, 1.5, 0.05);
    private static final Predicate<Vector3d> EVERYWHERE = p -> true;

    /** A solid box moving freely, dragged the way the mod does it: local frame, one impulse a step. */
    private static final class Body {
        final Vector3d position = new Vector3d();
        final Quaterniond rotation = new Quaterniond();
        final Vector3d velocity = new Vector3d();
        final Vector3d spin = new Vector3d();
        final Vector3d half;
        final double mass;
        final double[] inverseInertia = new double[9];
        final DragSolver solver = new DragSolver();
        final Vector3d impulse = new Vector3d();
        final Vector3d torque = new Vector3d();

        Body(final double hx, final double hy, final double hz, final double mass) {
            this.half = new Vector3d(hx, hy, hz);
            this.mass = mass;
            BoxPoints.inverseInertia(mass, hx, hy, hz, this.inverseInertia);
        }

        boolean drag(final Predicate<Vector3d> foliage, final DragLimits limits, final double dt) {
            final int[] n = new int[3];
            final int points = BoxPoints.counts(this.half.x, this.half.y, this.half.z, 256, n);
            final Vector3d v = this.rotation.transformInverse(this.velocity, new Vector3d());
            final Vector3d w = this.rotation.transformInverse(this.spin, new Vector3d());
            this.solver.begin(v.x, v.y, v.z, w.x, w.y, w.z, this.mass, points, dt, limits);
            for (int x = 0; x < n[0]; x++) {
                for (int y = 0; y < n[1]; y++) {
                    for (int z = 0; z < n[2]; z++) {
                        final Vector3d r = new Vector3d(BoxPoints.at(x, n[0], this.half.x),
                                BoxPoints.at(y, n[1], this.half.y), BoxPoints.at(z, n[2], this.half.z));
                        if (foliage.test(this.rotation.transform(r, new Vector3d()).add(this.position))) {
                            this.solver.addContact(r.x, r.y, r.z);
                        }
                    }
                }
            }
            final boolean any = this.solver.solve(this.inverseInertia);
            this.impulse.set(this.solver.impulseX(), this.solver.impulseY(), this.solver.impulseZ());
            this.torque.set(this.solver.torqueX(), this.solver.torqueY(), this.solver.torqueZ());
            if (!any) {
                this.impulse.zero();
                this.torque.zero();
            }
            this.velocity.add(this.rotation.transform(this.impulse, new Vector3d()).div(this.mass));
            this.spin.add(this.rotation.transform(new Vector3d(this.torque.x * this.inverseInertia[0],
                    this.torque.y * this.inverseInertia[4], this.torque.z * this.inverseInertia[8])));
            return any;
        }

        void move(final double dt) {
            this.position.fma(dt, this.velocity);
            if (this.spin.length() > 0.0) {
                this.rotation.premul(new Quaterniond().fromAxisAngleRad(new Vector3d(this.spin).normalize(), this.spin.length() * dt));
                this.rotation.normalize();
            }
        }

        double energy() {
            final Vector3d w = this.rotation.transformInverse(this.spin, new Vector3d());
            return 0.5 * this.mass * this.velocity.lengthSquared()
                    + 0.5 * (w.x * w.x / this.inverseInertia[0] + w.y * w.y / this.inverseInertia[4] + w.z * w.z / this.inverseInertia[8]);
        }
    }

    @Test
    void nothingInClearAir() {
        final Body body = new Body(1, 1, 2, 1500);
        body.velocity.set(20, 0, 0);
        body.spin.set(0, 2, 0);
        assertFalse(body.drag(p -> false, NORMAL, DT));
        assertEquals(new Vector3d(20, 0, 0), body.velocity);
        assertEquals(new Vector3d(0, 2, 0), body.spin);
    }

    @Test
    void nothingWhenStill() {
        final Body body = new Body(1, 1, 2, 1500);
        assertFalse(body.drag(EVERYWHERE, NORMAL, DT));
        body.velocity.set(0.03, -0.02, 0);
        assertFalse(body.drag(EVERYWHERE, NORMAL, DT), "solver jitter of a parked body is no contact");
        assertEquals(new Vector3d(0.03, -0.02, 0), body.velocity);
    }

    @Test
    void opposesTheMotionAndLosesTheSetShareOfSpeed() {
        final Body body = new Body(1, 1, 2, 1500);
        body.velocity.set(6, 0, 0);
        for (int i = 0; i < 40; i++) {
            body.drag(EVERYWHERE, NORMAL, DT);
        }
        assertEquals(6 * Math.exp(-0.15), body.velocity.x, 0.01);
        assertEquals(0, body.velocity.y, 1.0E-12);
        assertEquals(0, body.spin.length(), 1.0E-12);
    }

    @Test
    void stepLengthDoesNotChangeTheResult() {
        final double[] left = new double[3];
        final int[] steps = {1, 2, 8};
        for (int k = 0; k < steps.length; k++) {
            final Body body = new Body(1, 1, 2, 40);
            body.velocity.set(6, 0, 0);
            for (int i = 0; i < 20 * steps[k]; i++) {
                body.drag(EVERYWHERE, NORMAL, 1.0 / 20 / steps[k]);
            }
            left[k] = body.velocity.x;
        }
        assertEquals(left[0], left[1], 0.02);
        assertEquals(left[0], left[2], 0.02);
    }

    @Test
    void massDoesNotChangeTheSlowing() {
        final Body light = new Body(0.5, 0.5, 0.5, 1);
        final Body heavy = new Body(0.5, 0.5, 0.5, 20000);
        light.velocity.set(5, 0, 1);
        heavy.velocity.set(5, 0, 1);
        light.drag(EVERYWHERE, NORMAL, DT);
        heavy.drag(EVERYWHERE, NORMAL, DT);
        assertEquals(light.velocity.x, heavy.velocity.x, 1.0E-9);
    }

    @Test
    void foliageOnTheLeftTurnsTheBodyLeft() {
        // Driving along +z, +x is to the left (y up): leaves there must swing the nose to +x.
        final Body body = new Body(1, 1, 2, 1500);
        body.velocity.set(0, 0, 8);
        body.drag(p -> p.x > 0, NORMAL, DT);
        assertTrue(body.spin.y > 0, "turns towards the side that is held back");
        assertEquals(0, body.spin.x, 1.0E-9);
        assertTrue(body.velocity.z < 8 && body.velocity.z > 7.9);
        final Body mirror = new Body(1, 1, 2, 1500);
        mirror.velocity.set(0, 0, 8);
        mirror.drag(p -> p.x < 0, NORMAL, DT);
        assertEquals(-body.spin.y, mirror.spin.y, 1.0E-12);
    }

    @Test
    void turningOnTheSpotIsSlowedAtTheContactPoints() {
        final Body body = new Body(1, 1, 2, 1500);
        body.spin.set(0, 3, 0);
        body.drag(EVERYWHERE, NORMAL, DT);
        assertTrue(body.spin.y < 3 && body.spin.y > 0);
        assertEquals(0, body.velocity.length(), 1.0E-9);

        // Only the nose in the leaves: the nose sweeps sideways, so the body is also pushed sideways.
        final Body nose = new Body(1, 1, 2, 1500);
        nose.spin.set(0, 3, 0);
        nose.drag(p -> p.z > 1, NORMAL, DT);
        assertTrue(nose.velocity.x < 0, "the nose moves to +x, so the push is to -x");
    }

    @Test
    void rotatedBodyFeelsTheSameInWorldTerms() {
        final Body straight = new Body(1, 1, 1, 100);
        straight.velocity.set(4, 0, 0);
        straight.drag(EVERYWHERE, NORMAL, DT);
        final Body turned = new Body(1, 1, 1, 100);
        turned.rotation.rotationXYZ(0.4, 1.1, -0.7);
        turned.velocity.set(4, 0, 0);
        turned.drag(EVERYWHERE, NORMAL, DT);
        assertEquals(straight.velocity.x, turned.velocity.x, 1.0E-9);
        assertEquals(0, turned.velocity.y, 1.0E-9);
        assertEquals(0, turned.velocity.z, 1.0E-9);
    }

    @Test
    void neverAboveTheLimits() {
        final Random random = new Random(7);
        final DragLimits absurd = new DragLimits(1.0E6, 1.5, 1.5, 0.05);
        for (int i = 0; i < 20000; i++) {
            final Body body = new Body(0.1 + random.nextDouble() * 3, 0.1 + random.nextDouble() * 2, 0.1 + random.nextDouble() * 5, 0.5 + random.nextDouble() * 9000);
            body.rotation.rotationXYZ(random.nextDouble() * 6, random.nextDouble() * 6, random.nextDouble() * 6);
            body.velocity.set(random.nextGaussian() * 30, random.nextGaussian() * 30, random.nextGaussian() * 30);
            body.spin.set(random.nextGaussian() * 5, random.nextGaussian() * 5, random.nextGaussian() * 5);
            final Vector3d v = new Vector3d(body.velocity);
            final Vector3d w = new Vector3d(body.spin);
            final Vector3d side = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
            body.drag(p -> p.dot(side) > 0, random.nextBoolean() ? absurd : NORMAL, DT);
            assertTrue(v.distance(body.velocity) <= 1.5 * DT * 1.000001);
            assertTrue(w.distance(body.spin) <= 1.5 * DT * 1.000001);
        }
    }

    @Test
    void onlyEverTakesEnergyAndNeverReverses() {
        final Random random = new Random(11);
        final DragLimits brutal = new DragLimits(1.0E6, 1.0E9, 1.0E9, 0.0);
        for (int i = 0; i < 20000; i++) {
            final Body body = new Body(0.1 + random.nextDouble() * 3, 0.1 + random.nextDouble() * 2, 0.1 + random.nextDouble() * 5, 0.5 + random.nextDouble() * 9000);
            body.velocity.set(random.nextGaussian() * 20, random.nextGaussian() * 20, random.nextGaussian() * 20);
            body.spin.set(random.nextGaussian() * 4, random.nextGaussian() * 4, random.nextGaussian() * 4);
            final Vector3d side = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
            final double before = body.energy();
            body.drag(p -> p.dot(side) > 0, brutal, DT);
            assertTrue(body.energy() <= before * (1 + 1.0E-9));
        }
        final Body straight = new Body(1, 1, 2, 1500);
        straight.velocity.set(10, 0, 0);
        straight.drag(EVERYWHERE, brutal, DT);
        assertEquals(0, straight.velocity.length(), 1.0E-6, "stops at most, never comes back");
    }

    @Test
    void enteringAndLeavingACanopyHasNoSpike() {
        final Body body = new Body(1, 0.75, 2.2, 1500);
        body.rotation.rotationY(0.3);
        body.position.set(0, 0, -6);
        body.velocity.set(0, 0, 12);
        double last = 0;
        double biggestJump = 0;
        for (int i = 0; i < 60; i++) {
            body.drag(p -> p.z > 0 && p.z < 5, NORMAL, DT);
            final double slowing = body.impulse.length() / body.mass / DT;
            biggestJump = Math.max(biggestJump, Math.abs(slowing - last));
            last = slowing;
            body.move(DT);
        }
        assertTrue(biggestJump <= 1.5, "no step changes the slowing by more than the limit itself: " + biggestJump);
        assertEquals(0, last, 0.0, "nothing once it is out again");
        assertTrue(body.velocity.z < 12);
    }

    @Test
    void aBodySplitInTwoIsNotDraggedTwice() {
        final Body whole = new Body(1, 0.5, 2, 1500);
        whole.velocity.set(0, 0, 6);
        whole.drag(EVERYWHERE, NORMAL, DT);
        final Body front = new Body(1, 0.5, 1, 900);
        front.velocity.set(0, 0, 6);
        front.drag(EVERYWHERE, NORMAL, DT);
        final Body rear = new Body(1, 0.5, 1, 600);
        rear.velocity.set(0, 0, 6);
        rear.drag(EVERYWHERE, NORMAL, DT);
        assertEquals(whole.impulse.z, front.impulse.z + rear.impulse.z, 1.0E-9);
    }

    @Test
    void pointsFillTheBoxAndKeepToTheBudget() {
        final int[] n = new int[3];
        assertEquals(8, BoxPoints.counts(0.5, 0.5, 0.5, 256, n));
        assertEquals(1, BoxPoints.counts(0.1, 0.1, 0.1, 256, n));
        assertTrue(BoxPoints.counts(30, 10, 60, 256, n) <= 256);
        assertTrue(n[2] > n[1]);
        assertEquals(-0.25, BoxPoints.at(0, 2, 0.5), 1.0E-12);
        assertEquals(0.25, BoxPoints.at(1, 2, 0.5), 1.0E-12);
    }

    @Test
    void brokenNumbersGiveNoForce() {
        final DragSolver solver = new DragSolver();
        final double[] inertia = new double[9];
        BoxPoints.inverseInertia(10, 1, 1, 1, inertia);
        solver.begin(Double.NaN, 0, 0, 0, 0, 0, 10, 1, DT, NORMAL);
        solver.addContact(0, 0, 0);
        assertFalse(solver.solve(inertia));
        solver.begin(5, 0, 0, 0, 0, 0, 0, 1, DT, NORMAL);
        solver.addContact(0, 0, 0);
        assertFalse(solver.solve(inertia));
        assertEquals(0, solver.impulseX());
    }
}
