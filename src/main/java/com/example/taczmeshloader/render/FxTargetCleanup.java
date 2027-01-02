package com.example.taczmeshloader.render;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** Bounded reuse of FX storage, never of another frame's pixels or ownership. */
@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class FxTargetCleanup {
    static final long IDLE_NANOS = 5_000_000_000L;
    private static Object world;
    private static int width, height;

    private FxTargetCleanup() {}

    @SubscribeEvent
    public static void onRenderTick(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getWidth(), h = mc.getWindow().getHeight();
        if (world != mc.level || width != w || height != h) {
            FxSceneCapture.release();
            FxHeldDepth.release();
            MeleeTranslucentHandPass.release();
            world = mc.level;
            width = w;
            height = h;
        }
        long now = System.nanoTime();
        FxSceneCapture.trimIdle(now);
        FxHeldDepth.trimIdle(now);
    }
}
