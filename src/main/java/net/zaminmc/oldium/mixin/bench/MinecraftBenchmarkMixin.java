package net.zaminmc.oldium.mixin.bench;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.WorldClient;
import net.zaminmc.oldium.benchmark.BenchmarkController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftBenchmarkMixin {
    @Shadow
    public WorldClient theWorld;

    @Shadow
    public EntityPlayerSP thePlayer;

    @Shadow
    public GuiScreen currentScreen;

    @Inject(method = "runTick", at = @At("HEAD"))
    private void oldium$onTickStart(CallbackInfo ci) {
        BenchmarkController.get().onTickStart(
                (Minecraft) (Object) this, this.theWorld, this.thePlayer, this.currentScreen);
    }

    @Inject(method = "runTick", at = @At("RETURN"))
    private void oldium$onTickEnd(CallbackInfo ci) {
        BenchmarkController.get().onTickEnd();
    }
}
