package io.github.brooswitminecraft.dynamicfoliage.drag;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Where the blocks of a moving structure are, and an even selection of points in them. The structure's chunks
 * are known by their place, so one that is loaded again takes the place of its older self. Only sections that
 * are new or changed are read, one at a time, so that the reading can be spread over many ticks; until a pass
 * is complete the points of the one before stay in use.
 */
public final class StructureSamples {
    /** Blocks in a section, and what reading one costs. */
    public static final int SECTION_BLOCKS = 16 * 16 * 16;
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

    private static final class Column {
        final Blocks blocks;
        final int x, y, z;
        final short[][] solid;
        final boolean[] waiting;
        boolean gone;

        Column(final Blocks blocks, final int x, final int y, final int z) {
            this.blocks = blocks;
            this.x = x;
            this.y = y;
            this.z = z;
            this.solid = new short[blocks.sections()][];
            Arrays.fill(this.solid, NONE);
            this.waiting = new boolean[blocks.sections()];
        }
    }

    private record Unread(Column column, int section) {
    }

    private final Map<Long, Column> columns = new LinkedHashMap<>();
    private final ArrayDeque<Unread> unread = new ArrayDeque<>();
    private final short[] found = new short[SECTION_BLOCKS];
    /** Sections still to be read in this pass. What changes meanwhile belongs to the next one. */
    private int pass;
    private boolean passDone;
    private boolean selectionDue;
    private int limit = 1;
    private int blockCount;
    private int sectionCount;

    /** The selected points, in the structure's own coordinates, and the corners of the selected blocks. */
    public double[] points = new double[0];
    public int count;
    public double minX, minY, minZ, maxX, maxY, maxZ;

    /** The most points to select. */
    public void limit(final int points) {
        if (this.limit != Math.max(1, points)) {
            this.limit = Math.max(1, points);
            this.selectionDue = true;
        }
    }

    /** Takes in a chunk whose lowest corner is at these block coordinates, in place of any other at the same place. */
    public void put(final long place, final Blocks blocks, final int x, final int y, final int z) {
        Column column = this.columns.get(place);
        if (column == null || column.blocks.identity() != blocks.identity()) {
            if (column != null) {
                this.drop(column);
            }
            column = new Column(blocks, x, y, z);
            this.columns.put(place, column);
            this.sectionCount += column.solid.length;
        }
        for (int i = 0; i < column.solid.length; i++) {
            this.unread(column, i);
        }
    }

    /** Forgets a chunk, unless another one has taken its place already. */
    public boolean remove(final long place, final Object identity) {
        final Column column = this.columns.get(place);
        if (column == null || column.blocks.identity() != identity) {
            return false;
        }
        this.columns.remove(place);
        this.drop(column);
        return true;
    }

    /** Forgets whatever chunk is at this place, which now belongs to another structure. */
    public void forget(final long place) {
        final Column column = this.columns.remove(place);
        if (column != null) {
            this.drop(column);
        }
    }

    /** A block changed. Returns false if this chunk isn't known here. */
    public boolean changed(final long place, final Object identity, final int section) {
        final Column column = this.columns.get(place);
        if (column == null || column.blocks.identity() != identity) {
            return false;
        }
        if (section >= 0 && section < column.solid.length) {
            this.unread(column, section);
        }
        return true;
    }

    private void unread(final Column column, final int section) {
        if (!column.waiting[section]) {
            column.waiting[section] = true;
            this.unread.add(new Unread(column, section));
        }
    }

    private void drop(final Column column) {
        column.gone = true;
        for (final short[] solid : column.solid) {
            this.blockCount -= solid.length;
        }
        this.sectionCount -= column.solid.length;
        this.selectionDue = true;
    }

    public Set<Long> places() {
        return this.columns.keySet();
    }

    /** Blocks that can touch foliage, as far as they have been read. */
    public int blocks() {
        return this.blockCount;
    }

    public boolean hasWork() {
        return this.selectionDue || !this.unread.isEmpty();
    }

    /** What the next step costs, counted in blocks read. */
    public int nextCost() {
        if (this.pass == 0 && !this.passDone) {
            this.pass = this.unread.size();
        }
        if (this.pass > 0) {
            final Unread next = this.unread.element();
            return next.column.gone || next.column.blocks.empty(next.section) ? 1 : SECTION_BLOCKS;
        }
        return 1 + Math.min(this.blockCount, this.limit) + this.sectionCount;
    }

    /** Reads one section, or selects the points once a pass is complete. Returns true after a selection. */
    public boolean step() {
        this.nextCost();
        if (this.pass > 0) {
            this.read(this.unread.remove());
            if (--this.pass == 0) {
                this.passDone = true;
                this.selectionDue = true;
            }
            return false;
        }
        this.passDone = false;
        this.selectionDue = false;
        this.select();
        return true;
    }

    private void read(final Unread next) {
        final Column column = next.column;
        column.waiting[next.section] = false;
        if (column.gone) {
            return;
        }
        int size = 0;
        if (!column.blocks.empty(next.section)) {
            for (int i = 0; i < SECTION_BLOCKS; i++) {
                if (column.blocks.solid(next.section, i & 15, i >> 8, i >> 4 & 15)) {
                    this.found[size++] = (short) i;
                }
            }
        }
        this.blockCount += size - column.solid[next.section].length;
        column.solid[next.section] = size == 0 ? NONE : Arrays.copyOf(this.found, size);
    }

    private void select() {
        final int size = this.blockCount;
        // Eight points to a block, as in a box body, where that fits; else one, and else every n-th block.
        final boolean fine = size * 8L <= this.limit;
        final int step = fine ? 1 : Math.max(1, (int) ((size + this.limit - 1L) / this.limit));
        final int used = size == 0 ? 0 : (size - 1) / step + 1;
        this.count = fine ? used * 8 : used;
        this.points = new double[this.count * 3];
        this.minX = this.minY = this.minZ = Double.POSITIVE_INFINITY;
        this.maxX = this.maxY = this.maxZ = Double.NEGATIVE_INFINITY;

        int out = 0;
        int skip = 0;
        for (final Column column : this.columns.values()) {
            for (int section = 0; section < column.solid.length; section++) {
                final short[] solid = column.solid[section];
                int i = skip;
                for (; i < solid.length; i += step) {
                    final double x = column.x + (solid[i] & 15) + 0.5;
                    final double y = column.y + section * 16 + (solid[i] >> 8) + 0.5;
                    final double z = column.z + (solid[i] >> 4 & 15) + 0.5;
                    for (int corner = 0; corner < (fine ? 8 : 1); corner++) {
                        this.points[out++] = fine ? x + ((corner & 1) - 0.5) * 0.5 : x;
                        this.points[out++] = fine ? y + ((corner >> 1 & 1) - 0.5) * 0.5 : y;
                        this.points[out++] = fine ? z + ((corner >> 2) - 0.5) * 0.5 : z;
                    }
                    this.minX = Math.min(this.minX, x - 0.5);
                    this.minY = Math.min(this.minY, y - 0.5);
                    this.minZ = Math.min(this.minZ, z - 0.5);
                    this.maxX = Math.max(this.maxX, x + 0.5);
                    this.maxY = Math.max(this.maxY, y + 0.5);
                    this.maxZ = Math.max(this.maxZ, z + 0.5);
                }
                skip = i - solid.length;
            }
        }
    }
}
