package io.github.brooswitminecraft.dynamicfoliage.mixin;

import io.github.brooswitminecraft.dynamicfoliage.FoliageCreatures;
import io.github.brooswitminecraft.dynamicfoliage.FoliageState;
import io.github.brooswitminecraft.dynamicfoliage.LeafWalker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Foliage has no collision shape. Its outline, support, light and everything else stay as they are. */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateBaseMixin implements FoliageState {
    @Unique
    private boolean dynamicfoliage$passable;
    @Unique
    private boolean dynamicfoliage$drag;

    @Shadow
    public abstract Block getBlock();

    @Shadow
    protected abstract BlockState asState();

    @Override
    public void dynamicfoliage$mark(final boolean passable, final boolean drag) {
        this.dynamicfoliage$passable = passable;
        this.dynamicfoliage$drag = drag;
    }

    @Override
    public boolean dynamicfoliage$isPassable() {
        return this.dynamicfoliage$passable;
    }

    @Override
    public boolean dynamicfoliage$hasDrag() {
        return this.dynamicfoliage$drag;
    }

    @Override
    public VoxelShape dynamicfoliage$ownCollisionShape(final BlockGetter level, final BlockPos pos, final CollisionContext context) {
        return ((BlockBehaviourInvoker) this.getBlock()).dynamicfoliage$collisionShape(this.asState(), level, pos, context);
    }

    // The game works out once what a state's shape means for spawning, path finding and light. That has
    // to see the block's own shape. The marks are set again right after the tags are.
    @Inject(method = "initCache", at = @At("HEAD"))
    private void dynamicfoliage$cacheOwnShape(final CallbackInfo ci) {
        this.dynamicfoliage$mark(false, false);
    }

    @Inject(method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            at = @At("HEAD"), cancellable = true)
    private void dynamicfoliage$noCollision(final BlockGetter level, final BlockPos pos, final CallbackInfoReturnable<VoxelShape> cir) {
        if (this.dynamicfoliage$passable) {
            cir.setReturnValue(Shapes.empty());
        }
    }

    @Inject(method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            at = @At("HEAD"), cancellable = true)
    private void dynamicfoliage$noCollision(final BlockGetter level, final BlockPos pos, final CollisionContext context,
                                            final CallbackInfoReturnable<VoxelShape> cir) {
        if (this.dynamicfoliage$passable && !LeafWalker.standsOn(pos, context)) {
            cir.setReturnValue(Shapes.empty());
        }
    }

    // What the camera behind a player or vehicle stops at. Inside a canopy it would sit in their neck.
    @Inject(method = "getVisualShape", at = @At("HEAD"), cancellable = true)
    private void dynamicfoliage$cameraPasses(final BlockGetter level, final BlockPos pos, final CollisionContext context,
                                             final CallbackInfoReturnable<VoxelShape> cir) {
        if (this.dynamicfoliage$passable) {
            cir.setReturnValue(Shapes.empty());
        }
    }

    @Inject(method = "entityInside", at = @At("HEAD"))
    private void dynamicfoliage$slowCreature(final Level level, final BlockPos pos, final Entity entity, final CallbackInfo ci) {
        if (this.dynamicfoliage$passable) {
            FoliageCreatures.inside(entity);
        }
    }
}
