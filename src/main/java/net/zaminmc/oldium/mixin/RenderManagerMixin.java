package net.zaminmc.oldium.mixin;

import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.zaminmc.oldium.culling.EntityOcclusion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RenderManager.class)
public abstract class RenderManagerMixin {

    @Inject(method = "renderEntitySimple", at = @At("HEAD"), cancellable = true)
    private void oldium$cullOccludedEntities(Entity entity, float partialTicks,
            CallbackInfoReturnable<Boolean> cir) {
        if (!EntityOcclusion.canRender(entity)) {
            cir.setReturnValue(false);
        }
    }
}
