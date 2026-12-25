package io.github.brooswitminecraft.dynamicfoliage.sable;

/** What the drag did in one dimension in one tick, as plain totals. */
public final class DragTotals {
    /** Bodies that foliage slowed. */
    public int bodies;
    /** Points that were inside foliage. */
    public int contacts;
    /** Bodies left for the next tick because the limit on points was reached. */
    public int skipped;
    /** Time to find the overlap and to hand over the forces. Only measured when asked for. */
    public long scanNanos;
    public long forceNanos;

    void reset() {
        this.bodies = this.contacts = this.skipped = 0;
        this.scanNanos = this.forceNanos = 0L;
    }
}
