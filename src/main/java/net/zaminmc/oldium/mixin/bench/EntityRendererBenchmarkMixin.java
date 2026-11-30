package net.zaminmc.oldium.mixin.bench;

import net.minecraft.client.renderer.EntityRenderer;
import net.zaminmc.oldium.benchmark.BenchmarkController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class EntityRendererBenchmarkMixin {
    @Inject(method = "updateCameraAndRender", at = @At("HEAD"))
    private void oldium$onRenderStart(CallbackInfo ci) {
        BenchmarkController.get().onRenderStart();
    }

    @Inject(method = "updateCameraAndRender", at = @At("RETURN"))
    private void oldium$onRenderEnd(CallbackInfo ci) {
        BenchmarkController.get().onRenderEnd();
    }
}
