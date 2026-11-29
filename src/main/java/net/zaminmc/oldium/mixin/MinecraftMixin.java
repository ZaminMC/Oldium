package net.zaminmc.oldium.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {

    // Smoke test for the mixin pipeline: runs once when the client loop returns.
    @Inject(method = "run()V", at = @At("TAIL"))
    private void oldium$onClientExit(CallbackInfo ci) {
    }
}
