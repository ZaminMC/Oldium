package net.zaminmc.oldium;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

@Mod(modid = Oldium.MOD_ID, name = Oldium.NAME, version = Oldium.VERSION,
        clientSideOnly = true, acceptedMinecraftVersions = "[1.8.9]")
public final class Oldium {
    public static final String MOD_ID = "oldium";
    public static final String NAME = "Oldium";
    public static final String VERSION = "0.1.0";

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        event.getModLog().info("Oldium {} initialized", VERSION);
    }
}
