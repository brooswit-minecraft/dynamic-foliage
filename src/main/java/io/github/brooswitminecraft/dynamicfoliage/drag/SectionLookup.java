package io.github.brooswitminecraft.dynamicfoliage.drag;

/**
 * Finds foliage at the points of one body while looking at as few chunk sections as possible, and never at
 * more sections than the body has points. A body that spans few sections has all of them looked up first, so
 * that one in the open is done at once. A big or sparse one spans far more sections than it has points; there
 * only the sections that its points really lie in are looked up.
 *
 * @param <S> a chunk section
 */
public final class SectionLookup<S> {
    /** The world, by section coordinates. */
    public interface World<S> {
        /** The section if it is loaded and may hold foliage, else null. */
        S foliageSection(int x, int y, int z);

        boolean hasDrag(S section, int blockX, int blockY, int blockZ);
    }

    private final World<S> world;
    private Object[] grid = new Object[0];
    private int x0, y0, z0, sizeX, sizeY, sizeZ;
    private boolean whole;
    private int lookups;

    private S last;
    private int lastX, lastY, lastZ;
    private boolean hasLast;

    public SectionLookup(final World<S> world) {
        this.world = world;
    }

    /** Sets the corners a body lies between, and returns the most sections that will be looked up for it. */
    public int plan(final double minX, final double minY, final double minZ, final double maxX, final double maxY, final double maxZ,
                    final int points) {
        this.lookups = 0;
        this.hasLast = false;
        this.last = null;
        this.x0 = section(minX);
        this.y0 = section(minY);
        this.z0 = section(minZ);
        this.sizeX = section(maxX) - this.x0 + 1;
        this.sizeY = section(maxY) - this.y0 + 1;
        this.sizeZ = section(maxZ) - this.z0 + 1;
        // As floating point, because the sides of a runaway body could overflow anything else.
        final double size = (double) this.sizeX * this.sizeY * this.sizeZ;
        this.whole = this.sizeX > 0 && this.sizeY > 0 && this.sizeZ > 0 && size <= points;
        return this.whole ? (int) size : points;
    }

    /** Looks up what is worth looking up beforehand. Returns false if there is certainly no foliage. */
    @SuppressWarnings("unchecked")
    public boolean open() {
        if (!this.whole) {
            return true;
        }
        final int size = this.sizeX * this.sizeY * this.sizeZ;
        if (this.grid.length < size) {
            this.grid = new Object[size];
        }
        boolean any = false;
        int i = 0;
        for (int x = 0; x < this.sizeX; x++) {
            for (int z = 0; z < this.sizeZ; z++) {
                for (int y = 0; y < this.sizeY; y++) {
                    final S section = this.look(this.x0 + x, this.y0 + y, this.z0 + z);
                    any |= section != null;
                    this.grid[i++] = section;
                }
            }
        }
        return any;
    }

    /** Whether the block at this place, which lies between the two corners, slows bodies. */
    @SuppressWarnings("unchecked")
    public boolean hasDrag(final double x, final double y, final double z) {
        final int bx = floor(x), by = floor(y), bz = floor(z);
        final int sx = bx >> 4, sy = by >> 4, sz = bz >> 4;
        final S section;
        if (this.whole) {
            final int gx = sx - this.x0, gy = sy - this.y0, gz = sz - this.z0;
            if (gx < 0 || gy < 0 || gz < 0 || gx >= this.sizeX || gy >= this.sizeY || gz >= this.sizeZ) {
                return false;
            }
            section = (S) this.grid[(gx * this.sizeZ + gz) * this.sizeY + gy];
        } else {
            if (!this.hasLast || sx != this.lastX || sy != this.lastY || sz != this.lastZ) {
                this.last = this.look(sx, sy, sz);
                this.lastX = sx;
                this.lastY = sy;
                this.lastZ = sz;
                this.hasLast = true;
            }
            section = this.last;
        }
        return section != null && this.world.hasDrag(section, bx, by, bz);
    }

    private S look(final int x, final int y, final int z) {
        this.lookups++;
        return this.world.foliageSection(x, y, z);
    }

    /** Sections looked up for this body so far. */
    public int lookups() {
        return this.lookups;
    }

    /** Lets go of the chunks. */
    public void clear() {
        java.util.Arrays.fill(this.grid, null);
        this.last = null;
        this.hasLast = false;
    }

    private static int section(final double at) {
        return floor(at) >> 4;
    }

    private static int floor(final double at) {
        return (int) Math.floor(at);
    }
}
