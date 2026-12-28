package io.github.brooswitminecraft.dynamicfoliage.litter;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Exactly one natural decay's fixed payload, including whatever has not landed yet. */
public final class LeafLitterParcel extends Entity {
    private static final EntityDataAccessor<BlockState> LOOK =
            SynchedEntityData.defineId(LeafLitterParcel.class, EntityDataSerializers.BLOCK_STATE);
    private static final EntityDataAccessor<Boolean> LANDED =
            SynchedEntityData.defineId(LeafLitterParcel.class, EntityDataSerializers.BOOLEAN);
    private String materialId = "";
    private int remaining;
    private long nextAttempt;
    private boolean voidParked;
    private BlockPos landing;
    private boolean ambiguous;

    public LeafLitterParcel(EntityType<? extends LeafLitterParcel> type, Level level) {
        super(type, level);
        blocksBuilding = false;
    }

    void payload(String id, int count) {
        materialId = id;
        remaining = count;
        refreshLook();
    }

    public int remaining() { return remaining; }
    public String materialId() { return materialId; }
    public BlockState look() { return entityData.get(LOOK); }

    private void refreshLook() {
        var block = LeafLitterBridge.material(ResourceLocation.tryParse(materialId));
        entityData.set(LOOK, block == null ? Blocks.AIR.defaultBlockState() : block.defaultBlockState());
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(LOOK, Blocks.AIR.defaultBlockState());
        builder.define(LANDED, false);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putString("Material", materialId);
        tag.putInt("Remaining", remaining);
        if (landing != null) tag.putLong("Landing", landing.asLong());
        if (ambiguous) tag.putBoolean("Ambiguous", true);
        if (voidParked) tag.putBoolean("VoidParked", true);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        payload(tag.getString("Material"), tag.getInt("Remaining"));
        ambiguous = tag.getBoolean("Ambiguous");
        voidParked = tag.getBoolean("VoidParked");
        if (voidParked) entityData.set(LANDED, true);
        if (tag.contains("Landing", net.minecraft.nbt.Tag.TAG_LONG)) {
            landing = BlockPos.of(tag.getLong("Landing"));
            entityData.set(LANDED, true);
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) { return false; }

    @Override
    protected void onBelowWorld() {
        setPos(getX(), level().getMinBuildHeight(), getZ());
        setDeltaMovement(Vec3.ZERO);
        voidParked = true;
        entityData.set(LANDED, true);
    }

    @Override
    public void tick() {
        if (level().isClientSide) {
            if (!entityData.get(LANDED)) fall();
            return;
        }
        ServerLevel level = (ServerLevel) level();
        // Invalid saved payload stays parked; absent/older optional core never loses a valid load.
        if (ambiguous || voidParked) return;
        if (remaining < 1 || remaining > 16) {
            if (remaining == 0) discard();
            return;
        }
        var material = LeafLitterBridge.knownMaterial(ResourceLocation.tryParse(materialId));
        if (material == null) return;
        if (look().isAir()) refreshLook();
        if (!level.isPositionEntityTicking(blockPosition())) return;
        if (landing == null) {
            fall();
            if (getY() < level.getMinBuildHeight()) onBelowWorld();
            if (voidParked || !onGround()) return;
            // Landing against a partial pile uses its own cell; a full-height floor uses the air just above.
            landing = BlockPos.containing(getX(), getY() + 1e-4, getZ()).immutable();
            entityData.set(LANDED, true);
            setDeltaMovement(Vec3.ZERO);
        }
        if (level.getGameTime() < nextAttempt) return;
        nextAttempt = level.getGameTime() + 1;
        // Preserve the first landing cell across a refused remainder spawn and restart; do not displace
        // the load into a new layer cell merely because its successful grants raised the pile.
        BlockPos target = landing;
        if (!level.isLoaded(target) || LeafLitterBridge.material(ResourceLocation.tryParse(materialId)) != material) return;
        int attempts = 4;
        while (remaining > 0) {
            if (attempts-- == 0 || !LeafLitter.takeLandingWork(level)) return;
            var grant = LeafLitterBridge.grant(level, target, material);
            if (grant == LeafLitterBridge.Grant.COMMITTED) { remaining--; continue; }
            if (grant == LeafLitterBridge.Grant.AMBIGUOUS) {
                parkAmbiguous(target);
                return;
            }
            break;
        }
        if (remaining > 0) {
            if (!LeafLitter.takeLandingWork(level)) return;
            int count = Math.min(remaining, material.asItem().getDefaultInstance().getMaxStackSize());
            ItemEntity remainder = new ItemEntity(level, getX(), Math.max(getY() + 0.1, target.getY() + 1.0), getZ(), new ItemStack(material.asItem(), count));
            remainder.setDefaultPickUpDelay();
            try {
                if (level.addFreshEntity(remainder) || level.getEntity(remainder.getUUID()) == remainder) remaining -= count;
                else nextAttempt = level.getGameTime() + 20;
            } catch (RuntimeException failure) {
                parkAmbiguous(target);
                return;
            }
        }
        if (remaining == 0) discard();
    }

    private void parkAmbiguous(BlockPos target) {
        ambiguous = true;
        io.github.brooswitminecraft.dynamicfoliage.DynamicFoliage.LOGGER.warn(
                "Parked ambiguous litter receipt {} at {} with {} unresolved layers", getUUID(), target, remaining);
    }

    private void fall() {
        if (!isNoGravity()) setDeltaMovement(getDeltaMovement().add(0, -0.025, 0));
        move(MoverType.SELF, getDeltaMovement());
        setDeltaMovement(onGround() ? Vec3.ZERO : getDeltaMovement().scale(0.98));
    }
}
