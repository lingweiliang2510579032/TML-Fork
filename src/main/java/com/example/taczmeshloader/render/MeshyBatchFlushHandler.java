package com.example.taczmeshloader.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashSet;
import java.util.Set;

/**
 * フレームの終わりに translucent バッファをまとめてフラッシュするハンドラ。
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class MeshyBatchFlushHandler {

    private static final Set<ResourceLocation> pendingTranslucentTextures = new HashSet<>();
    private static final Set<ResourceLocation> pendingSmoothCutoutTextures = new HashSet<>();
    private static final Set<ResourceLocation> pendingSmoothTranslucentTextures = new HashSet<>();

    /**
     * TaczPolyMeshGunModel.render() から呼ばれる。
     * endBatch() は呼ばず、テクスチャを記録だけする。
     */
    public static void markTranslucentPending(ResourceLocation texture) {
        if (texture != null) {
            pendingTranslucentTextures.add(texture);
        }
    }

    public static void markSmoothCutoutPending(ResourceLocation texture) {
        if (texture != null) {
            pendingSmoothCutoutTextures.add(texture);
        }
    }

    public static void markSmoothTranslucentPending(ResourceLocation texture) {
        if (texture != null) {
            pendingSmoothTranslucentTextures.add(texture);
        }
    }

    public static void clearPending() {
        pendingTranslucentTextures.clear();
        pendingSmoothCutoutTextures.clear();
        pendingSmoothTranslucentTextures.clear();
    }

    /**
     * RenderLevelStage.AFTER_ENTITIES の後に translucent / smooth バッファをまとめてフラッシュ。
     * これにより N 個のアイテムの translucent を 1 回のドローコールで描画できる。
     */
    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        if (pendingTranslucentTextures.isEmpty()
                && pendingSmoothCutoutTextures.isEmpty()
                && pendingSmoothTranslucentTextures.isEmpty()) {
            return;
        }

        MultiBufferSource.BufferSource bufferSource =
                Minecraft.getInstance().renderBuffers().bufferSource();

        final boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (restoreAr) {
            com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        }
        try {
            for (ResourceLocation texture : pendingSmoothCutoutTextures) {
                if (SmoothMeshRenderTypes.hasCutout(texture)) {
                    bufferSource.endBatch(SmoothMeshRenderTypes.cutout(texture));
                }
            }
            for (ResourceLocation texture : pendingTranslucentTextures) {
                bufferSource.endBatch(RenderType.entityTranslucentCull(texture));
                if (SmoothMeshRenderTypes.hasTranslucent(texture)) {
                    bufferSource.endBatch(SmoothMeshRenderTypes.translucent(texture));
                }
            }
            for (ResourceLocation texture : pendingSmoothTranslucentTextures) {
                if (SmoothMeshRenderTypes.hasTranslucent(texture)) {
                    bufferSource.endBatch(SmoothMeshRenderTypes.translucent(texture));
                }
            }
        } finally {
            clearPending();
            if (restoreAr) {
                com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }
}
