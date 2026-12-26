package io.github.brooswitminecraft.dynamicfoliage.mixin;

import io.github.brooswitminecraft.dynamicfoliage.sable.FoliageDrag;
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
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void dynamicfoliage$blockChanged(final BlockPos pos, final BlockState state, final boolean moving,
                                             final CallbackInfoReturnable<BlockState> cir) {
        if (cir.getReturnValue() != null) {
            FoliageDrag.blockChanged((LevelChunk) (Object) this, pos.getY());
        }
    }
}
