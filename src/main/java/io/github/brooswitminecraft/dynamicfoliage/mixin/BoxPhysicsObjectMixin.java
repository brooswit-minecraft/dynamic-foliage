package io.github.brooswitminecraft.dynamicfoliage.mixin;

import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import io.github.brooswitminecraft.dynamicfoliage.sable.FoliageDrag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sable hands out no list of the box bodies in a world, so each one is noted as it is added. */
@Mixin(value = BoxPhysicsObject.class, remap = false)
public abstract class BoxPhysicsObjectMixin {
    @Inject(method = "onAddition", at = @At("RETURN"))
    private void dynamicfoliage$added(final SubLevelPhysicsSystem system, final CallbackInfo ci) {
        FoliageDrag.boxAdded((BoxPhysicsObject) (Object) this, system);
    }
}
