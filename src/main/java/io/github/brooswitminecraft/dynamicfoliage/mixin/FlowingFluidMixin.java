package io.github.brooswitminecraft.dynamicfoliage.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brooswitminecraft.dynamicfoliage.FoliageState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Leaves still hold back water and lava. */
@Mixin(FlowingFluid.class)
public abstract class FlowingFluidMixin {
    @WrapOperation(method = "canPassThroughWall", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape dynamicfoliage$ownShape(final BlockState state, final BlockGetter level, final BlockPos pos,
                                                  final Operation<VoxelShape> original) {
        final FoliageState foliage = (FoliageState) state;
        return foliage.dynamicfoliage$isPassable()
                ? foliage.dynamicfoliage$ownCollisionShape(level, pos, CollisionContext.empty())
                : original.call(state, level, pos);
    }
}
