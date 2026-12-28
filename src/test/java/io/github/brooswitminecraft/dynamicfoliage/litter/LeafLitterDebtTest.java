package io.github.brooswitminecraft.dynamicfoliage.litter;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class LeafLitterDebtTest {
    static final Class<?> TYPE;
    static final Method LOAD;
    static final Field QUEUE, QUARANTINE;
    static {
        try {
            TYPE = Class.forName("io.github.brooswitminecraft.dynamicfoliage.litter.LeafLitter$Debt");
            LOAD = TYPE.getDeclaredMethod("load", CompoundTag.class, HolderLookup.Provider.class);
            QUEUE = TYPE.getDeclaredField("queue");
            QUARANTINE = TYPE.getDeclaredField("quarantine");
            LOAD.setAccessible(true); QUEUE.setAccessible(true); QUARANTINE.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
    private static CompoundTag entry(UUID id) {
        CompoundTag p = new CompoundTag();
        p.putLong("Pos", new BlockPos(1, 64, 3).asLong());
        p.putString("Material", "dynamicterrain:layered_oak_leaf_litter");
        p.putInt("Count", 14);
        p.putUUID("Id", id);
        return p;
    }
    private static CompoundTag data(CompoundTag... rows) {
        CompoundTag root = new CompoundTag();
        root.putInt("Version", 1);
        ListTag list = new ListTag();
        for (CompoundTag row : rows) list.add(row);
        root.put("Pending", list);
        return root;
    }
    private static Object load(CompoundTag data) throws Exception { return LOAD.invoke(null, data, null); }
    private static void invalid(CompoundTag data) throws Exception {
        Object debt = load(data);
        assertEquals(data, QUARANTINE.get(debt));
        assertTrue(((ArrayDeque<?>) QUEUE.get(debt)).isEmpty());
    }
    @Test void exactTypedRowsAndUniqueIdentities() throws Exception {
        Object debt=load(data(entry(new UUID(1,2)),entry(new UUID(3,4))));
        assertNull(QUARANTINE.get(debt));
        assertEquals(2, ((ArrayDeque<?>) QUEUE.get(debt)).size());
    }
    @Test void duplicateAndMissingPositionCannotBecomeMaterial() throws Exception {
        var row=entry(new UUID(1,2));
        invalid(data(row,row.copy()));
        row.remove("Pos");
        invalid(data(row));
    }
    @Test void numericCoercionAndUnknownVersionAreQuarantined() throws Exception {
        var row=entry(new UUID(1,2));
        row.putLong("Count", 14L);
        invalid(data(row));
        var root=data(entry(new UUID(3,4)));
        root.putInt("Version", 2);
        invalid(root);
    }
    @Test void reentrantRefusedRetryCannotOverbookItsReservedSlot() throws Exception {
        var rows = new CompoundTag[4096];
        for (int i = 0; i < rows.length; i++) rows[i] = entry(new UUID(8, i));
        Object debt = load(data(rows));
        var canAdmit = TYPE.getDeclaredMethod("canAdmit");
        var retry = TYPE.getDeclaredMethod("retryFirst", Predicate.class);
        var inFlight = TYPE.getDeclaredField("inFlight");
        canAdmit.setAccessible(true); retry.setAccessible(true); inFlight.setAccessible(true);
        ArrayDeque<?> queue = (ArrayDeque<?>) QUEUE.get(debt);
        assertEquals(4096, queue.size());
        assertEquals(false, canAdmit.invoke(debt));
        Predicate<Object> refused = pending -> {
            try {
                assertEquals(4095, queue.size());
                assertEquals(1, inFlight.getInt(debt));
                assertEquals(false, canAdmit.invoke(debt)); // nested decay must defer before its roll
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            return false;
        };
        Object first = queue.getFirst();
        retry.invoke(debt, refused);
        assertEquals(4096, queue.size());
        assertSame(first, queue.getLast());
        assertEquals(0, inFlight.getInt(debt));
        assertEquals(false, canAdmit.invoke(debt));
        retry.invoke(debt, (Predicate<Object>) pending -> true);
        assertEquals(4095, queue.size());
        assertEquals(0, inFlight.getInt(debt));
        assertEquals(true, canAdmit.invoke(debt));
    }
    @Test void throwingRetryRestoresItsRowAndReservation() throws Exception {
        Object debt = load(data(entry(new UUID(9, 1))));
        var retry = TYPE.getDeclaredMethod("retryFirst", Predicate.class);
        var inFlight = TYPE.getDeclaredField("inFlight");
        retry.setAccessible(true); inFlight.setAccessible(true);
        ArrayDeque<?> queue = (ArrayDeque<?>) QUEUE.get(debt);
        Object first = queue.getFirst();
        assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> retry.invoke(debt, (Predicate<Object>) pending -> { throw new IllegalStateException("callback"); }));
        assertEquals(1, queue.size());
        assertSame(first, queue.getFirst());
        assertEquals(0, inFlight.getInt(debt));
    }
    @Test void capacityAndInvalidSourceAreQuarantined() throws Exception {
        var row=entry(new UUID(1,2));
        row.putLong("Pos",new BlockPos(30_000_000,64,3).asLong());
        invalid(data(row));
        var rows=new CompoundTag[4097];
        for(int i=0;i<rows.length;i++)rows[i]=entry(new UUID(1,i));
        invalid(data(rows));
    }
}
