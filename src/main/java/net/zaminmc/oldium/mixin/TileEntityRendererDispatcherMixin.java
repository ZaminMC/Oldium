package net.zaminmc.oldium.mixin;

import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.zaminmc.oldium.culling.TileEntityOcclusion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TileEntityRendererDispatcher.class)
public abstract class TileEntityRendererDispatcherMixin {

    @Inject(method = "renderTileEntity", at = @At("HEAD"), cancellable = true)
    private void oldium$cullOccludedTileEntities(TileEntity tileEntity, float partialTicks,
            int destroyStage, CallbackInfo ci) {
        if (!TileEntityOcclusion.canRender(tileEntity)) {
            ci.cancel();
        }
    }
}
