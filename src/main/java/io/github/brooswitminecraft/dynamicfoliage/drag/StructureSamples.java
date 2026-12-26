package io.github.brooswitminecraft.dynamicfoliage.drag;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Where the blocks of a moving structure are, and an even selection of points in them. The structure's chunks
 * are known by their place, so one that is loaded again takes the place of its older self. Only sections that
 * are new or changed are read.
 *
 * <p>All of it happens in small steps that can be spread over many ticks, the selection as well as the reading,
 * and no step takes more than {@link #MAX_STEP}. Until a new selection is complete the older one stays in use.
 * A chunk that leaves is let go at once, wherever the work stands, and its points with it.
 */
public final class StructureSamples {
    /** Blocks in a section, and what reading one costs. */
    public static final int SECTION_BLOCKS = 16 * 16 * 16;
    /** The most a single step costs. A tick has to allow at least this much. */
    public static final int MAX_STEP = SECTION_BLOCKS;
    private static final short[] NONE = new short[0];

    /** The blocks of one chunk. */
    public interface Blocks {
        /** Tells this chunk from another one at the same place. */
        Object identity();

        int sections();

        boolean empty(int section);

        /** Whether this block can touch foliage. Coordinates within the section. */
        boolean solid(int section, int x, int y, int z);
    }

    /** A chunk. Once it is dropped it holds nothing of the game any more, only that it is gone. */
    private static final class Column {
        final int x, y, z;
        Blocks blocks;
        short[][] solid;
        /** Sections to read, from {@link #next} on in this pass, and before it in the next one. */
        final BitSet waiting = new BitSet();
        int next;
        /** The line it stands in, or null if there is nothing to read. */
        LinkedHashSet<Column> line;
        Column before, after;

        Column(final Blocks blocks, final int x, final int y, final int z) {
            this.blocks = blocks;
            this.x = x;
            this.y = y;
            this.z = z;
            this.solid = new short[blocks.sections()][];
            Arrays.fill(this.solid, NONE);
        }

        boolean gone() {
            return this.blocks == null;
        }
    }

    /** Points under way or in use, each with the chunk it lies in. */
    private static final class Selection {
        final double[] points;
        final Column[] columns;
        int count;
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX, maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;

        Selection(final int most) {
            this.points = new double[most * 3];
            this.columns = new Column[most];
        }

        void add(final Column column, final double x, final double y, final double z) {
            this.columns[this.count] = column;
            this.points[this.count * 3] = x;
            this.points[this.count * 3 + 1] = y;
            this.points[this.count * 3 + 2] = z;
            this.count++;
        }

        void grow(final double x, final double y, final double z) {
            this.minX = Math.min(this.minX, x - 0.5);
            this.minY = Math.min(this.minY, y - 0.5);
            this.minZ = Math.min(this.minZ, z - 0.5);
            this.maxX = Math.max(this.maxX, x + 0.5);
            this.maxY = Math.max(this.maxY, y + 0.5);
            this.maxZ = Math.max(this.maxZ, z + 0.5);
        }

        boolean full() {
            return this.count == this.columns.length;
        }

        /** Takes out the points of chunks that are gone. The bounds may stay too wide, which does no harm. */
        void prune() {
            int kept = 0;
            for (int i = 0; i < this.count; i++) {
                if (!this.columns[i].gone()) {
                    this.columns[kept] = this.columns[i];
                    System.arraycopy(this.points, i * 3, this.points, kept * 3, 3);
                    kept++;
                }
            }
            Arrays.fill(this.columns, kept, this.count, null);
            this.count = kept;
        }
    }

    private enum Stage { IDLE, READING, SELECTING }

    private final Map<Long, Column> columns = new HashMap<>();
    /** The chunks in the order they came, which the selection walks along. */
    private Column first, last;
    /** Chunks with sections to read in this pass, and in the one after it. What changes meanwhile never holds up a pass. */
    private LinkedHashSet<Column> thisPass = new LinkedHashSet<>(), nextPass = new LinkedHashSet<>();
    private final short[] found = new short[SECTION_BLOCKS];
    private Stage stage = Stage.IDLE;
    private boolean selectionDue;
    private boolean finished;
    private int limit = 1;
    private int blockCount;

    private Selection inUse = new Selection(0);
    private boolean pruneDue;

    /** The selection under way: every {@code stride}-th block, and where it has got to. */
    private Selection building;
    private boolean fine;
    private int stride;
    private Column column;
    private int section, block;

    /** The most points to select. */
    public void limit(final int points) {
        if (this.limit != Math.max(1, points)) {
            this.limit = Math.max(1, points);
            this.selectionDue = true;
            if (this.stage == Stage.SELECTING) {
                this.endSelection();
            }
        }
    }

    /** Takes in a chunk whose lowest corner is at these block coordinates, in place of any other at the same place. */
    public void put(final long place, final Blocks blocks, final int x, final int y, final int z) {
        Column column = this.columns.get(place);
        if (column == null || column.blocks.identity() != blocks.identity()) {
            this.forget(place);
            column = new Column(blocks, x, y, z);
            this.columns.put(place, column);
            column.before = this.last;
            if (this.last == null) {
                this.first = column;
            } else {
                this.last.after = column;
            }
            this.last = column;
        }
        column.waiting.set(0, column.solid.length);
        this.lineUp(column);
    }

    /** Forgets a chunk, unless another one has taken its place already. */
    public boolean remove(final long place, final Object identity) {
        final Column column = this.columns.get(place);
        if (column == null || column.blocks.identity() != identity) {
            return false;
        }
        this.forget(place);
        return true;
    }

    /** Forgets whatever chunk is at this place. */
    public void forget(final long place) {
        final Column column = this.columns.remove(place);
        if (column != null) {
            this.drop(column);
        }
    }

    /** Forgets everything. */
    public void clear() {
        for (Column column = this.first; column != null; column = this.first) {
            this.drop(column);
        }
        this.columns.clear();
        if (this.stage == Stage.SELECTING) {
            this.endSelection();
        }
        this.inUse = new Selection(0);
    }

    /** A block changed. Returns false if this chunk isn't known here. */
    public boolean changed(final long place, final Object identity, final int section) {
        final Column column = this.columns.get(place);
        if (column == null || column.blocks.identity() != identity) {
            return false;
        }
        if (section >= 0 && section < column.solid.length) {
            column.waiting.set(section);
            this.lineUp(column);
        }
        return true;
    }

    private void lineUp(final Column column) {
        if (column.line == null) {
            column.next = 0;
            column.line = this.nextPass;
            this.nextPass.add(column);
        }
    }

    /** Takes a chunk out of everything there is, so that nothing leads to it any more. */
    private void drop(final Column column) {
        if (column.line != null) {
            column.line.remove(column);
            column.line = null;
        }
        if (this.column == column) {
            this.column = column.after;
            this.section = 0;
            this.block %= this.stride;
        }
        if (column.before == null) {
            this.first = column.after;
        } else {
            column.before.after = column.after;
        }
        if (column.after == null) {
            this.last = column.before;
        } else {
            column.after.before = column.before;
        }
        column.before = column.after = null;
        for (final short[] solid : column.solid) {
            this.blockCount -= solid.length;
        }
        column.blocks = null;
        column.solid = null;
        this.selectionDue = true;
        this.pruneDue = true;
    }

    public Set<Long> places() {
        return this.columns.keySet();
    }

    /** Blocks that can touch foliage, as far as they have been read. */
    public int blocks() {
        return this.blockCount;
    }

    public boolean hasWork() {
        return this.stage != Stage.IDLE || this.selectionDue || !this.nextPass.isEmpty();
    }

    /** The selected points, in the structure's own coordinates. Only the first {@link #count} count. */
    public double[] points() {
        this.prune();
        return this.inUse.points;
    }

    public int count() {
        this.prune();
        return this.inUse.count;
    }

    /** Lowest and highest corner of the selected blocks. */
    public double[] bounds() {
        final Selection s = this.inUse;
        return new double[] {s.minX, s.minY, s.minZ, s.maxX, s.maxY, s.maxZ};
    }

    private void prune() {
        if (this.pruneDue) {
            this.pruneDue = false;
            this.inUse.prune();
        }
    }

    /** Whether a selection was completed since this was last asked. */
    public boolean finished() {
        final boolean was = this.finished;
        this.finished = false;
        return was;
    }

    /**
     * Does about a section's worth of work, or less if that completes a selection. Returns what it cost, counted in
     * blocks read, sections passed over and points selected; never more than {@code left}. If not even the
     * next step fits, it does nothing and returns {@link TurnQueue#NOT_ENOUGH}.
     */
    public int turn(final int left) {
        int used = 0;
        while (used < SECTION_BLOCKS && this.hasWork() && !this.finished) {
            final int cost = this.step(left - used);
            if (cost == TurnQueue.NOT_ENOUGH) {
                return used == 0 ? TurnQueue.NOT_ENOUGH : used;
            }
            used += cost;
        }
        return used;
    }

    /** One step, which costs at most {@link #MAX_STEP}. */
    private int step(final int left) {
        if (left < 1) {
            return TurnQueue.NOT_ENOUGH;
        }
        if (this.stage == Stage.IDLE) {
            final LinkedHashSet<Column> empty = this.thisPass;
            this.thisPass = this.nextPass;
            this.nextPass = empty;
            this.stage = Stage.READING;
        }
        if (this.stage == Stage.READING) {
            if (!this.thisPass.isEmpty()) {
                return this.readOne(this.thisPass.iterator().next(), left);
            }
            this.beginSelection();
        }
        if (left < 8) {
            return TurnQueue.NOT_ENOUGH;
        }
        return this.select(Math.min(left, MAX_STEP));
    }

    private int readOne(final Column column, final int left) {
        final int section = column.waiting.nextSetBit(column.next);
        int cost = 1;
        if (section >= 0) {
            final boolean empty = column.blocks.empty(section);
            cost = empty ? 1 : SECTION_BLOCKS;
            if (cost > left) {
                return TurnQueue.NOT_ENOUGH;
            }
            column.waiting.clear(section);
            column.next = section + 1;
            this.read(column, section, empty);
        }
        if (column.waiting.nextSetBit(column.next) < 0) {
            this.thisPass.remove(column);
            column.line = null;
            if (!column.waiting.isEmpty()) {
                this.lineUp(column);
            }
        }
        return cost;
    }

    private void read(final Column column, final int section, final boolean empty) {
        int size = 0;
        if (!empty) {
            for (int i = 0; i < SECTION_BLOCKS; i++) {
                if (column.blocks.solid(section, i & 15, i >> 8, i >> 4 & 15)) {
                    this.found[size++] = (short) i;
                }
            }
        }
        this.blockCount += size - column.solid[section].length;
        column.solid[section] = size == 0 ? NONE : Arrays.copyOf(this.found, size);
    }

    private void beginSelection() {
        this.stage = Stage.SELECTING;
        this.selectionDue = false;
        final int size = this.blockCount;
        // Eight points to a block, as in a box body, where that fits; else one, and else every n-th block.
        this.fine = size * 8L <= this.limit;
        this.stride = this.fine ? 1 : Math.max(1, (int) ((size + this.limit - 1L) / this.limit));
        final int used = size == 0 ? 0 : (size - 1) / this.stride + 1;
        this.building = new Selection(this.fine ? used * 8 : used);
        this.column = this.first;
        this.section = 0;
        this.block = 0;
    }

    private void endSelection() {
        this.stage = Stage.IDLE;
        this.building = null;
        this.column = null;
    }

    /**
     * Goes on with the selection until this much is used up or it is complete. A section costs one, and so does a
     * point; the eight points of one block stay together.
     */
    private int select(final int left) {
        final int corners = this.fine ? 8 : 1;
        int used = 0;
        while (this.column != null) {
            final short[] solid = this.column.solid[this.section];
            for (; this.block < solid.length; this.block += this.stride) {
                if (used + corners > left) {
                    return used;
                }
                this.take(this.column, this.section, solid[this.block]);
                used += corners;
            }
            if (used >= left) {
                return used;
            }
            used++;
            this.block -= solid.length;
            if (++this.section == this.column.solid.length) {
                this.column = this.column.after;
                this.section = 0;
            }
        }
        // Chunks that left on the way took their blocks with them.
        this.building.prune();
        this.inUse = this.building;
        this.pruneDue = false;
        this.finished = true;
        this.endSelection();
        return Math.max(1, used);
    }

    private void take(final Column column, final int section, final short at) {
        if (this.building.full()) {
            // A chunk that left on the way can shift the steps by a block. Another selection is due then anyway.
            return;
        }
        final double x = column.x + (at & 15) + 0.5;
        final double y = column.y + section * 16 + (at >> 8) + 0.5;
        final double z = column.z + (at >> 4 & 15) + 0.5;
        if (this.fine) {
            for (int corner = 0; corner < 8; corner++) {
                this.building.add(column, x + ((corner & 1) - 0.5) * 0.5, y + ((corner >> 1 & 1) - 0.5) * 0.5, z + ((corner >> 2) - 0.5) * 0.5);
            }
        } else {
            this.building.add(column, x, y, z);
        }
        this.building.grow(x, y, z);
    }
}
