package io.github.brooswitminecraft.dynamicfoliage.drag;

/**
 * How strongly foliage may slow a body.
 *
 * @param ratePerSecond          share of its speed a body fully inside foliage loses per second [1/s]
 * @param maxDeceleration        most the body's centre of mass may be slowed [m/s^2]
 * @param maxAngularAcceleration most the contacts may change the body's turning [rad/s^2]
 * @param minContactSpeed        a contact slower than this gives no drag at all [m/s]
 */
public record DragLimits(double ratePerSecond, double maxDeceleration, double maxAngularAcceleration,
                         double minContactSpeed) {
}
