package com.example.taczmeshloader.render;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.util.concurrent.atomic.AtomicLong;

/** Minimal per-frame ID tracker for nzmrender late passes (without porting the full Bloom pipeline). */
@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class BloomPostProcessor {
    private static final AtomicLong FRAME_ID = new AtomicLong(1L);

    private BloomPostProcessor() {}

    public static long currentFrameId() {
        return FRAME_ID.get();
    }

    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        FRAME_ID.incrementAndGet();
    }
}
