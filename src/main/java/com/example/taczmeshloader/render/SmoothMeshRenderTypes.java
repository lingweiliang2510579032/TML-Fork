package com.example.taczmeshloader.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.HashMap;
import java.util.Map;

/** Opt-in lit triangle batches; legacy mesh and FX render types stay unchanged. */
@OnlyIn(Dist.CLIENT)
public final class SmoothMeshRenderTypes extends RenderType {
    private SmoothMeshRenderTypes(String name, VertexFormat format, VertexFormat.Mode mode,
                                  int size, boolean crumbling, boolean sort,
                                  Runnable setup, Runnable clear) {
        super(name, format, mode, size, crumbling, sort, setup, clear);
    }

    private static final Map<ResourceLocation, RenderType> CUTOUT_CACHE = new HashMap<>();
    private static final Map<ResourceLocation, RenderType> TRANSLUCENT_CACHE = new HashMap<>();
    private static final Map<ResourceLocation, RenderType> TRANSLUCENT_NO_CULL_CACHE = new HashMap<>();
    private static final Map<ResourceLocation, RenderType> EMISSIVE_CACHE = new HashMap<>();

    private static final RenderStateShard.TransparencyStateShard SMOOTH_EMISSIVE_TRANSPARENCY =
            new RenderStateShard.TransparencyStateShard("meshy_smooth_emissive_blend", () -> {
                RenderSystem.enableBlend();
                RenderSystem.blendFuncSeparate(
                        GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE,
                        GlStateManager.SourceFactor.ONE,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            }, () -> {
                RenderSystem.disableBlend();
                RenderSystem.defaultBlendFunc();
            });

    public static synchronized RenderType cutout(ResourceLocation texture) {
        RenderType cached = CUTOUT_CACHE.get(texture);
        if (cached != null) return cached;
        if (CUTOUT_CACHE.size() > 1024) CUTOUT_CACHE.clear();
        RenderType rt = create(
                "meshy_smooth_cutout", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.TRIANGLES,
                256, true, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENTITY_CUTOUT_NO_CULL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(NO_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setLightmapState(LIGHTMAP)
                        .setOverlayState(OVERLAY)
                        .createCompositeState(true));
        CUTOUT_CACHE.put(texture, rt);
        return rt;
    }

    // Vanilla's sort-on-upload assumes groups of four. Triangle batches must not use it.
    public static synchronized RenderType translucent(ResourceLocation texture) {
        RenderType cached = TRANSLUCENT_CACHE.get(texture);
        if (cached != null) return cached;
        if (TRANSLUCENT_CACHE.size() > 1024) TRANSLUCENT_CACHE.clear();
        RenderType rt = create(
                "meshy_smooth_translucent", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.TRIANGLES,
                256, true, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_CULL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setLightmapState(LIGHTMAP)
                        .setOverlayState(OVERLAY)
                        .createCompositeState(true));
        TRANSLUCENT_CACHE.put(texture, rt);
        return rt;
    }

    /** Unculled translucent pass for smooth triangle meshes (used by double-sided charm glass/holograms). */
    public static synchronized RenderType translucentNoCull(ResourceLocation texture) {
        RenderType cached = TRANSLUCENT_NO_CULL_CACHE.get(texture);
        if (cached != null) return cached;
        if (TRANSLUCENT_NO_CULL_CACHE.size() > 1024) TRANSLUCENT_NO_CULL_CACHE.clear();
        RenderType rt = create(
                "meshy_smooth_translucent_nocull", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.TRIANGLES,
                256, true, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setLightmapState(LIGHTMAP)
                        .setOverlayState(OVERLAY)
                        .createCompositeState(true));
        TRANSLUCENT_NO_CULL_CACHE.put(texture, rt);
        return rt;
    }

    /** Additive unlit emissive pass for smooth triangle meshes (alpha-weighted so dark regions never overwrite). */
    public static synchronized RenderType emissive(ResourceLocation texture) {
        RenderType cached = EMISSIVE_CACHE.get(texture);
        if (cached != null) return cached;
        if (EMISSIVE_CACHE.size() > 1024) EMISSIVE_CACHE.clear();
        RenderType rt = create(
                "meshy_smooth_emissive", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.TRIANGLES,
                256, false, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(SMOOTH_EMISSIVE_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setWriteMaskState(COLOR_WRITE)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setLightmapState(NO_LIGHTMAP)
                        .setOverlayState(NO_OVERLAY)
                        .createCompositeState(false));
        EMISSIVE_CACHE.put(texture, rt);
        return rt;
    }

    public static synchronized boolean hasCutout(ResourceLocation texture) {
        return CUTOUT_CACHE.containsKey(texture);
    }

    public static synchronized boolean hasTranslucent(ResourceLocation texture) {
        return TRANSLUCENT_CACHE.containsKey(texture);
    }

    public static synchronized boolean hasTranslucentNoCull(ResourceLocation texture) {
        return TRANSLUCENT_NO_CULL_CACHE.containsKey(texture);
    }

    public static synchronized boolean hasEmissive(ResourceLocation texture) {
        return EMISSIVE_CACHE.containsKey(texture);
    }

    /** Call only for models with smooth meshes when the caller has not flushed all batches. */
    public static void endBatch(MultiBufferSource.BufferSource buffers, ResourceLocation texture) {
        if (hasCutout(texture)) {
            buffers.endBatch(cutout(texture));
        }
        if (hasTranslucent(texture)) {
            buffers.endBatch(translucent(texture));
        }
        if (hasTranslucentNoCull(texture)) {
            buffers.endBatch(translucentNoCull(texture));
        }
        if (hasEmissive(texture)) {
            buffers.endBatch(emissive(texture));
        }
    }

    /** Clears cached smooth RenderTypes on resource reload. */
    public static synchronized void clearCaches() {
        CUTOUT_CACHE.clear();
        TRANSLUCENT_CACHE.clear();
        TRANSLUCENT_NO_CULL_CACHE.clear();
        EMISSIVE_CACHE.clear();
    }
}
