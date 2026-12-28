package com.example.taczmeshloader.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicLong;

/** Minimal per-frame ID tracker for nzmrender/FX late passes (without porting the full Bloom pipeline). */
@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class BloomPostProcessor {
    private static final AtomicLong FRAME_ID = new AtomicLong(1L);

    private BloomPostProcessor() {}

    public static long currentFrameId() {
        return FRAME_ID.get();
    }

    public static void invalidateDepthFormatCache() {
    }

    public static @Nullable RenderTarget beginEmissivePass(int width, int height, int depthSourceFbo) {
        return null;
    }

    public static void endEmissivePass(int restoreDrawFbo, int width, int height, float intensity) {
    }

    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        FRAME_ID.incrementAndGet();
    }
}
