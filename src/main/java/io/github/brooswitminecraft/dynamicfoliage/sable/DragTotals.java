package io.github.brooswitminecraft.dynamicfoliage.sable;

/** What the drag did in one dimension in one tick, as plain totals. */
public final class DragTotals {
    /** Bodies that foliage slowed. */
    public int bodies;
    /** Points that were inside foliage. */
    public int contacts;
    /** Bodies and structures left for the next tick because a limit on the work was reached. */
    public int skipped;
    /** The work itself: points tested, chunk sections looked at, and blocks of structures read. */
    public int points;
    public int sections;
    public int blocksRead;
    /** Time to find the overlap and to hand over the forces. Only measured when asked for. */
    public long scanNanos;
    public long forceNanos;

    void reset() {
        this.bodies = this.contacts = this.skipped = this.points = this.sections = this.blocksRead = 0;
        this.scanNanos = this.forceNanos = 0L;
    }
}
