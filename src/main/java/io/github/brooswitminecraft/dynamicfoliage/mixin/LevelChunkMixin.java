package io.github.brooswitminecraft.dynamicfoliage.mixin;

import io.github.brooswitminecraft.dynamicfoliage.sable.FoliageDrag;
import io.github.brooswitminecraft.dynamicfoliage.litter.LitterPaletteReceipt;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Tells the drag when the blocks of a moving structure change. */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {
    @WrapOperation(method = "setBlockState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState dynamicfoliage$litterReceipt(LevelChunkSection section, int x, int y, int z,
            BlockState next, Operation<BlockState> original, BlockPos pos, BlockState state, boolean moving) {
        BlockState prior = original.call(section, x, y, z, next);
        LitterPaletteReceipt.capture((LevelChunk)(Object)this, pos, prior, next);
        return prior;
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void dynamicfoliage$blockChanged(final BlockPos pos, final BlockState state, final boolean moving,
                                             final CallbackInfoReturnable<BlockState> cir) {
        if (cir.getReturnValue() != null) {
            FoliageDrag.blockChanged((LevelChunk) (Object) this, pos.getY());
        }
    }
}
