package net.zaminmc.oldium.mixin.bench;

import net.minecraft.client.renderer.chunk.RenderChunk;
import net.zaminmc.oldium.benchmark.BenchmarkController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderChunk.class)
public abstract class RenderChunkBenchmarkMixin {
    private static final long START_UNSET = 0L;
    private static final ThreadLocal<Long> start = ThreadLocal.withInitial(() -> START_UNSET);

    @Inject(method = "rebuildChunk", at = @At("HEAD"))
    private void oldium$onRebuildStart(CallbackInfo ci) {
        start.set(System.nanoTime());
    }

    @Inject(method = "rebuildChunk", at = @At("RETURN"))
    private void oldium$onRebuildEnd(CallbackInfo ci) {
        long startNanos = start.get();
        if (startNanos != START_UNSET) {
            start.set(START_UNSET);
            BenchmarkController.recordRebuild(System.nanoTime() - startNanos);
        }
    }
}
