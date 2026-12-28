package io.github.brooswitminecraft.dynamicfoliage.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brooswitminecraft.dynamicfoliage.litter.LeafLitter;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LeavesBlock.class)
abstract class LeavesBlockMixin {
    @WrapMethod(method = "randomTick")
    private void dynamicfoliage$admission(BlockState source, ServerLevel level, BlockPos pos, RandomSource random, Operation<Void> original) {
        if (level.getBlockState(pos) == source && !source.getValue(LeavesBlock.PERSISTENT) && source.getValue(LeavesBlock.DISTANCE) == 7)
            LeafLitter.withAdmission(level, pos, source, () -> original.call(source, level, pos, random));
        else original.call(source, level, pos, random);
    }

    @WrapOperation(method = "randomTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean dynamicfoliage$naturalDecay(ServerLevel level, BlockPos pos, boolean moving,
            Operation<Boolean> original, BlockState source, ServerLevel tickLevel, BlockPos tickPos, RandomSource random) {
        return LeafLitter.remove(level, pos, source, random, () -> original.call(level, pos, moving));
    }
}
