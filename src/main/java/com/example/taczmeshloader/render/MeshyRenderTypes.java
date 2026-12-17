package com.example.taczmeshloader.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.function.Function;

import static net.minecraft.Util.memoize;

/**
 * MeshyLoader が使用する RenderType 定義。
 *
 * translucentGlass: キャノピー・ガラス状の半透明メッシュ用。
 *   - Zテスト: LEQUAL（前後関係を尊重）
 *   - depthMask: 呼び出し元で false に設定（Z書き込みなし）
 *   - アルファブレンド: SRC_ALPHA / ONE_MINUS_SRC_ALPHA
 *   - 両面描画（カリングなし）
 */
@OnlyIn(Dist.CLIENT)
public final class MeshyRenderTypes extends RenderType {

    private MeshyRenderTypes(String name, VertexFormat format, VertexFormat.Mode mode,
                              int bufferSize, boolean affectsCrumbling, boolean sortOnUpload,
                              Runnable setup, Runnable clear) {
        super(name, format, mode, bufferSize, affectsCrumbling, sortOnUpload, setup, clear);
    }

    private static final Function<ResourceLocation, RenderType> TRANSLUCENT_GLASS =
            memoize(texture -> create(
                    "meshy_translucent_glass",
                    DefaultVertexFormat.NEW_ENTITY,
                    VertexFormat.Mode.QUADS,
                    256, false, true,
                    CompositeState.builder()
                            .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                            .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            .setCullState(NO_CULL)
                            .setLightmapState(LIGHTMAP)
                            .setOverlayState(OVERLAY)
                            .setDepthTestState(LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false)
            ));

    public static RenderType translucentGlass(ResourceLocation texture) {
        return TRANSLUCENT_GLASS.apply(texture);
    }

    public static RenderType emissive(ResourceLocation texture) {
        return RenderType.entityTranslucentEmissive(texture);
    }

    private static final java.util.Map<String, RenderType> FLOW_OPAQUE_CACHE = new java.util.HashMap<>();
    private static final java.util.Map<String, RenderType> GLOW_ADDITIVE_CACHE = new java.util.HashMap<>();
    private static final java.util.Map<String, RenderType> GLOW_TRANSLUCENT_CACHE = new java.util.HashMap<>();

    public static synchronized RenderType flowOpaque(ResourceLocation texture, float u, float v) {
        float qu = Math.round(u * 1024f) / 1024f;
        float qv = Math.round(v * 1024f) / 1024f;
        String key = texture + "|" + qu + "|" + qv;
        RenderType cached = FLOW_OPAQUE_CACHE.get(key);
        if (cached != null) return cached;
        if (FLOW_OPAQUE_CACHE.size() > 2048) FLOW_OPAQUE_CACHE.clear();
        RenderType rt = create(
                "meshy_flow_opaque",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                256, true, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTexturingState(new RenderStateShard.OffsetTexturingStateShard(qu, qv))
                        .setTransparencyState(NO_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setWriteMaskState(COLOR_DEPTH_WRITE)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setLightmapState(NO_LIGHTMAP)
                        .setOverlayState(NO_OVERLAY)
                        .createCompositeState(true));
        FLOW_OPAQUE_CACHE.put(key, rt);
        return rt;
    }

    public static synchronized RenderType glowAdditive(ResourceLocation texture, float u, float v) {
        float qu = Math.round(u * 1024f) / 1024f;
        float qv = Math.round(v * 1024f) / 1024f;
        String key = texture + "|" + qu + "|" + qv;
        RenderType cached = GLOW_ADDITIVE_CACHE.get(key);
        if (cached != null) return cached;
        if (GLOW_ADDITIVE_CACHE.size() > 2048) GLOW_ADDITIVE_CACHE.clear();
        RenderType rt = create(
                "meshy_glow_additive",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                256, false, true,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTexturingState(new RenderStateShard.OffsetTexturingStateShard(qu, qv))
                        .setTransparencyState(ADDITIVE_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setWriteMaskState(COLOR_WRITE)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setLightmapState(NO_LIGHTMAP)
                        .setOverlayState(NO_OVERLAY)
                        .createCompositeState(false));
        GLOW_ADDITIVE_CACHE.put(key, rt);
        return rt;
    }

    public static synchronized RenderType glowTranslucent(ResourceLocation texture, float u, float v) {
        float qu = Math.round(u * 1024f) / 1024f;
        float qv = Math.round(v * 1024f) / 1024f;
        String key = texture + "|" + qu + "|" + qv;
        RenderType cached = GLOW_TRANSLUCENT_CACHE.get(key);
        if (cached != null) return cached;
        if (GLOW_TRANSLUCENT_CACHE.size() > 2048) GLOW_TRANSLUCENT_CACHE.clear();
        boolean scrolling = qu != 0f || qv != 0f;
        CompositeState.CompositeStateBuilder state = CompositeState.builder()
                .setShaderState(scrolling ? RENDERTYPE_ENERGY_SWIRL_SHADER : RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setCullState(NO_CULL)
                .setWriteMaskState(COLOR_WRITE)
                .setDepthTestState(LEQUAL_DEPTH_TEST);
        if (scrolling) {
            state.setTexturingState(new RenderStateShard.OffsetTexturingStateShard(qu, qv))
                    .setLightmapState(NO_LIGHTMAP)
                    .setOverlayState(NO_OVERLAY);
        } else {
            state.setLightmapState(LIGHTMAP)
                    .setOverlayState(OVERLAY);
        }
        RenderType rt = create(
                "meshy_glow_translucent",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                256, false, true,
                state.createCompositeState(false));
        GLOW_TRANSLUCENT_CACHE.put(key, rt);
        return rt;
    }
}
