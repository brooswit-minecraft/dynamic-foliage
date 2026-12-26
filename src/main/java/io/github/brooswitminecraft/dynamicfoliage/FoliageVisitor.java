package io.github.brooswitminecraft.dynamicfoliage;

/** Remembers the last tick in which foliage slowed an entity, so that several blocks count once. */
public interface FoliageVisitor {
    int dynamicfoliage$lastSlowed();

    void dynamicfoliage$setLastSlowed(int tick);
}
