package com.example.taczmeshloader.render;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Resource reload invalidates only this optional pass's own textures/programs/plans. */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class GunSurfaceReload {
    private GunSurfaceReload() {}

    @SubscribeEvent
    public static void shadersReloaded(RegisterShadersEvent event) {
        invalidate();
    }

    public static void invalidate() {
        GunSurfacePass.invalidate();
        GunSurfacePlan.invalidateAll();
    }
}
