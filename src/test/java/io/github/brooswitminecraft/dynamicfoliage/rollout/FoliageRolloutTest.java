package io.github.brooswitminecraft.dynamicfoliage.rollout;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class FoliageRolloutTest {
    @Test void absentProviderDiscoveryIsOff() { assertFalse(FoliageRollout.discover("0.1.0").active()); }
    @Test void noAdapterPreservesDragWithoutClock() {
        var work=new AtomicInteger();
        var rollout=new FoliageRollout(null,()->{throw new AssertionError("clock read while off");});
        assertFalse(rollout.active());rollout.run(work::incrementAndGet,()->fail("idle selected"));
        assertEquals(1,work.get());
    }
    @Test void eachActualSelectedBranchMeasuredOnce() {
        for(boolean drag:new boolean[]{true,false}){
            var measured=new AtomicInteger();var work=new AtomicInteger();var clock=new AtomicLong(100);
            var rollout=new FoliageRollout(new FoliageRollout.Port(){
                public FoliageRollout.Choice sample(){return new FoliageRollout.Choice(drag,ms->{
                    assertEquals(3.0,ms);measured.incrementAndGet();return true;
                });}
                public void close(){}
            },clock::get);
            Runnable selected=()->{work.incrementAndGet();clock.addAndGet(3_000_000);};
            Runnable unselected=()->fail("wrong branch");
            rollout.run(drag?selected:unselected,drag?unselected:selected);
            assertEquals(1,measured.get());assertEquals(1,work.get());
        }
    }
    @Test void adapterFailureAndLocalClosePreserveDrag() {
        var closed=new AtomicInteger();
        var rollout=new FoliageRollout(new FoliageRollout.Port(){
            public FoliageRollout.Choice sample() throws ReflectiveOperationException{throw new ReflectiveOperationException();}
            public void close(){closed.incrementAndGet();}
        },()->{throw new AssertionError("clock read on fallback");});
        var work=new AtomicInteger();
        rollout.run(work::incrementAndGet,()->fail("idle selected"));
        assertFalse(rollout.active());assertEquals(1,work.get());assertEquals(0,closed.get());
        rollout.close();assertEquals(1,closed.get());rollout.run(work::incrementAndGet,()->fail("idle selected"));
        assertEquals(2,work.get());
    }
}
