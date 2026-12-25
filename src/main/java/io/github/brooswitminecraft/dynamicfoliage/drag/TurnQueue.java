package io.github.brooswitminecraft.dynamicfoliage.drag;

import java.util.ArrayDeque;
import java.util.function.Predicate;

/**
 * Shares a limited amount of work out fairly. Whoever has had a turn goes to the back; whoever doesn't fit
 * into what is left stays in front and is the first one next time. So nobody waits longer than it takes
 * everybody else to have one turn.
 */
public final class TurnQueue<T> {
    /** Answer of a turn that would need more than there is left. It must not have done anything. */
    public static final int NOT_ENOUGH = -1;

    /** One turn: returns the work it took, which is never more than {@code left}. */
    @FunctionalInterface
    public interface Turn<T> {
        int take(T member, int left);
    }

    private final ArrayDeque<T> members = new ArrayDeque<>();
    private int leftOut;

    public void add(final T member) {
        this.members.add(member);
    }

    public int size() {
        return this.members.size();
    }

    /** How many had no turn in the last round because the work ran out. */
    public int leftOut() {
        return this.leftOut;
    }

    /** Gives everybody one turn at most, and drops those that aren't to be kept. Returns the work left over. */
    public int round(final int allowance, final Predicate<T> keep, final Turn<T> turn) {
        int left = allowance;
        this.leftOut = 0;
        for (int i = this.members.size(); i > 0; i--) {
            final T member = this.members.peek();
            if (!keep.test(member)) {
                this.members.remove();
                continue;
            }
            final int used = turn.take(member, left);
            if (used == NOT_ENOUGH) {
                this.leftOut = i;
                break;
            }
            left -= used;
            this.members.add(this.members.remove());
        }
        return left;
    }
}
