package com.example.taczmeshloader.render;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** Resource reload invalidates only this optional pass's own textures/programs/plans. */
@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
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
