package io.github.brooswitminecraft.dynamicfoliage.litter;

import io.github.brooswitminecraft.dynamicfoliage.DynamicFoliage;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.world.level.block.Block;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredHolder;

/** Natural decay entry point and bounded durable retry only if a parcel was refused. */
public final class LeafLitter {
    private static final int MAX_PENDING = 4096, SPAWN_PER_TICK = 64, LAND_PER_TICK = 64;
    private record Admission(ServerLevel level, BlockPos pos, BlockState source, Block material, Debt debt) {}
    private static final ThreadLocal<Admission> ADMISSION = new ThreadLocal<>();
    private static final WeakHashMap<ServerLevel, Work> WORK = new WeakHashMap<>();
    private static final class Work {
        long tick = Long.MIN_VALUE;
        int spawn, land;
    }

    private static Work work(ServerLevel level) {
        Work w = WORK.computeIfAbsent(level, ignored -> new Work());
        if (w.tick != level.getGameTime()) {
            w.tick = level.getGameTime();
            w.spawn = SPAWN_PER_TICK;
            w.land = LAND_PER_TICK;
        }
        return w;
    }

    static boolean takeLandingWork(ServerLevel level) {
        Work w = work(level);
        if (w.land == 0) return false;
        w.land--;
        return true;
    }

    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, DynamicFoliage.MOD_ID);
    public static final DeferredHolder<EntityType<?>, EntityType<LeafLitterParcel>> PARCEL = TYPES.register("leaf_litter_parcel",
            id -> EntityType.Builder.<LeafLitterParcel>of(LeafLitterParcel::new, MobCategory.MISC)
                    .sized(0.30F, 0.15F).fireImmune().noSummon().clientTrackingRange(4).updateInterval(3).build(id.toString()));

    public static void register(IEventBus mod, IEventBus game) {
        TYPES.register(mod);
        game.addListener(LeafLitter::retry);
    }

    /** Admission precedes vanilla drops and removal. Saturation defers this leaf's natural decay,
     * never makes it disappear without its expected litter or rolls a payload that cannot be held. */
    public static void withAdmission(ServerLevel level, BlockPos pos, BlockState source, Runnable original) {
        var material = LeafLitterBridge.lookup(source);
        if (material == null || BuiltInRegistries.BLOCK.getKey(material).toString().length() > 256) {
            original.run();
            return;
        }
        var debt = Debt.get(level);
        if (level.captureBlockSnapshots || !debt.canAdmit()) return;
        debt.inFlight++;
        Admission previous = ADMISSION.get();
        try {
            ADMISSION.set(new Admission(level, pos.immutable(), source, material, debt));
            original.run();
        } finally {
            debt.inFlight--;
            if (previous == null) ADMISSION.remove();
            else ADMISSION.set(previous);
        }
    }

    /** Scope the authoritative first palette write to the vanilla remove call, not its earlier
     * drop event or any later callback. Do not infer original removal from the outer return value. */
    public static boolean remove(ServerLevel level, BlockPos pos, BlockState source, RandomSource random, BooleanSupplier original) {
        Admission admission = ADMISSION.get();
        if (admission == null || admission.level != level || !admission.pos.equals(pos)
                || admission.source != source || level.getBlockState(pos) != source) return original.getAsBoolean();
        try (var receipt = LitterPaletteReceipt.begin(level, pos)) {
            try {
                return original.getAsBoolean();
            } finally {
                if (receipt.removed(source)) {
                    // The only roll, AFTER the actual direct natural leaf removal.
                    var payload = new Pending(pos.immutable(), BuiltInRegistries.BLOCK.getKey(admission.material).toString(),
                            1 + random.nextInt(16), UUID.randomUUID());
                    if (!spawn(level, payload)) {
                        admission.debt.queue.addLast(payload);
                        admission.debt.setDirty();
                    }
                }
            }
        }
    }

    private static boolean spawn(ServerLevel level, Pending payload) {
        if (!level.isPositionEntityTicking(payload.pos)
                || LeafLitterBridge.material(ResourceLocation.tryParse(payload.material)) == null) return false;
        Work w = work(level);
        if (w.spawn == 0) return false;
        w.spawn--;
        var existing = level.getEntity(payload.id);
        if (existing instanceof LeafLitterParcel parcel) return parcel.materialId().equals(payload.material) && parcel.remaining() <= payload.count;
        if (existing != null) return false;
        var parcel = new LeafLitterParcel(PARCEL.get(), level);
        parcel.setUUID(payload.id);
        parcel.payload(payload.material, payload.count);
        parcel.setPos(payload.pos.getX() + 0.5, payload.pos.getY() + 0.5, payload.pos.getZ() + 0.5);
        try {
            return level.addFreshEntity(parcel) || level.getEntity(payload.id) == parcel;
        } catch (RuntimeException failure) {
            // The reserved UUID reconciles a spawn which was inserted before a callback threw.
            DynamicFoliage.LOGGER.warn("Leaf litter parcel insertion interrupted; retrying its reserved UUID", failure);
            return level.getEntity(payload.id) == parcel;
        }
    }

    private static void retry(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 20 != 0 || !LeafLitterBridge.available()) return;
        var debt = Debt.get(level);
        if (debt.quarantine != null) return;
        int count = Math.min(16, debt.queue.size());
        while (count-- > 0) debt.retryFirst(payload -> spawn(level, payload));
    }

    private record Pending(BlockPos pos, String material, int count, UUID id) {}

    private static final class Debt extends SavedData {
        final ArrayDeque<Pending> queue = new ArrayDeque<>();
        CompoundTag quarantine, original;
        boolean dimensionValidated;
        int inFlight;

        boolean canAdmit() { return quarantine == null && queue.size() + inFlight < MAX_PENDING; }

        /** A retry still occupies its ledger slot during synchronous entity admission callbacks. */
        void retryFirst(Predicate<Pending> spawn) {
            Pending payload = queue.removeFirst();
            inFlight++;
            boolean accepted = false;
            try {
                accepted = spawn.test(payload);
                if (accepted) setDirty();
            } finally {
                try {
                    if (!accepted) queue.addLast(payload);
                } finally {
                    inFlight--;
                }
            }
        }

        static Debt get(ServerLevel level) {
            Debt debt = level.getDataStorage().computeIfAbsent(new Factory<>(Debt::new, Debt::load), "dynamicfoliage_leaf_litter");
            if (!debt.dimensionValidated) {
                debt.dimensionValidated = true;
                if (debt.queue.stream().anyMatch(p -> level.isOutsideBuildHeight(p.pos))) debt.quarantine(debt.original);
                debt.original = null;
            }
            return debt;
        }

        void quarantine(CompoundTag raw) {
            quarantine = raw.copy();
            queue.clear();
            DynamicFoliage.LOGGER.warn("Preserving malformed leaf litter retry ledger; natural litter decay deferred until repaired");
        }

        static Debt load(CompoundTag tag, HolderLookup.Provider lookup) {
            Debt debt = new Debt();
            debt.original = tag.copy();
            if (!tag.contains("Version", Tag.TAG_INT) || tag.getInt("Version") != 1
                    || !tag.contains("Pending", Tag.TAG_LIST) || !tag.getAllKeys().equals(Set.of("Version", "Pending"))) {
                debt.quarantine(tag);
                return debt;
            }
            ListTag list = (ListTag) tag.get("Pending");
            if (list.size() > MAX_PENDING || (!list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND)) {
                debt.quarantine(tag);
                return debt;
            }
            Set<UUID> ids = new HashSet<>();
            for (Tag entry : list) {
                CompoundTag p = (CompoundTag) entry;
                if (!p.getAllKeys().equals(Set.of("Pos", "Material", "Count", "Id")) || !p.contains("Pos", Tag.TAG_LONG)
                        || !p.contains("Material", Tag.TAG_STRING) || !p.contains("Count", Tag.TAG_INT) || !p.hasUUID("Id")) {
                    debt.quarantine(tag);
                    return debt;
                }
                int count = p.getInt("Count");
                String material = p.getString("Material");
                BlockPos pos = BlockPos.of(p.getLong("Pos"));
                UUID id = p.getUUID("Id");
                if (count < 1 || count > 16 || material.isEmpty() || ResourceLocation.tryParse(material) == null || material.length() > 256
                        || Math.abs((long) pos.getX()) >= 30_000_000 || Math.abs((long) pos.getZ()) >= 30_000_000 || !ids.add(id)) {
                    debt.quarantine(tag);
                    return debt;
                }
                debt.queue.addLast(new Pending(pos, material, count, id));
            }
            return debt;
        }
        @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
            if (quarantine != null) return quarantine.copy();
            tag.putInt("Version", 1);
            ListTag entries = new ListTag();
            for (Pending pending : queue) {
                CompoundTag p = new CompoundTag();
                p.putLong("Pos", pending.pos.asLong());
                p.putString("Material", pending.material);
                p.putInt("Count", pending.count);
                p.putUUID("Id", pending.id);
                entries.add(p);
            }
            tag.put("Pending", entries);
            return tag;
        }
    }
}
