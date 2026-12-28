package io.github.brooswitminecraft.dynamicfoliage.drag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class TurnQueueTest {
    private static final class Member {
        final int cost;
        int turns;
        int waited;
        int longestWait;
        boolean gone;

        Member(final int cost) {
            this.cost = cost;
        }
    }

    private static int turn(final Member member, final int left) {
        if (member.cost > left) {
            return TurnQueue.NOT_ENOUGH;
        }
        member.turns++;
        member.waited = 0;
        return member.cost;
    }

    @Test
    void neverSpendsMoreThanAllowedAndLeavesNobodyBehind() {
        final Random random = new Random(7);
        final TurnQueue<Member> queue = new TurnQueue<>();
        final Member[] members = new Member[500];
        long total = 0;
        for (int i = 0; i < members.length; i++) {
            members[i] = new Member(1 + random.nextInt(513));
            total += members[i].cost;
            queue.add(members[i]);
        }
        final int allowance = 2000;
        for (int tick = 0; tick < 2000; tick++) {
            for (final Member member : members) {
                member.longestWait = Math.max(member.longestWait, ++member.waited);
            }
            final int left = queue.round(allowance, member -> true, TurnQueueTest::turn);
            assertTrue(left >= 0, "spent more than allowed");
            assertTrue(queue.leftOut() > 0);
        }
        // Each tick uses all but at most one turn's worth, so one time round takes at most this many.
        final int round = (int) (total / (allowance - 513)) + 2;
        int most = 0, fewest = Integer.MAX_VALUE;
        for (final Member member : members) {
            assertTrue(member.longestWait <= round, member.longestWait + " ticks of at most " + round);
            most = Math.max(most, member.turns);
            fewest = Math.min(fewest, member.turns);
        }
        assertTrue(most - fewest <= 1, fewest + " to " + most + " turns");
    }

    @Test
    void oneRoundIsOneTurnEachAndTheGoneAreDropped() {
        final TurnQueue<Member> queue = new TurnQueue<>();
        final Member a = new Member(1), b = new Member(1), c = new Member(1);
        queue.add(a);
        queue.add(b);
        queue.add(c);
        b.gone = true;
        assertEquals(98, queue.round(100, member -> !member.gone, TurnQueueTest::turn));
        assertEquals(1, a.turns);
        assertEquals(0, b.turns);
        assertEquals(1, c.turns);
        assertEquals(2, queue.size());
        assertEquals(0, queue.leftOut());
    }
}
