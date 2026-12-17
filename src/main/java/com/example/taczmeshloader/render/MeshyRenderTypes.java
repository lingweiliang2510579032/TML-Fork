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

    private static final java.util.Map<String, RenderType> FX_SPRITE_CACHE = new java.util.HashMap<>();
    private static final java.util.Map<String, RenderType> FX_SOURCE_MESH_CACHE = new java.util.HashMap<>();

    public static RenderType fxSource(ResourceLocation texture, boolean additive, String operation,
                                      float scale, float power, boolean srgb) {
        String key = "source|" + texture + '|' + additive + '|' + operation + '|' + scale + '|' + power + '|' + srgb;
        return FX_SPRITE_CACHE.computeIfAbsent(key, ignored -> {
            int mode = "red_opacity".equals(operation) ? 1 : "power_subuv".equals(operation) ? 2
                    : "raw_opaque_alpha".equals(operation) ? 3 : "ui_card_masked".equals(operation) ? 5
                    : "screen_refract".equals(operation) ? FxSourceShader.SCREEN_REFRACT : 0;
            if (mode == FxSourceShader.SCREEN_REFRACT) {
                return create("meshy_fx_screen_refract", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS,
                        16384, false, false, CompositeState.builder()
                        .setShaderState(new RenderStateShard.ShaderStateShard(() ->
                                FxSourceShader.get(false, FxSourceShader.SCREEN_REFRACT, scale, power, srgb)))
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, true, false))
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).setDepthTestState(LEQUAL_DEPTH_TEST)
                        .createCompositeState(false));
            }
            return create("meshy_fx_source", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS,
                    16384, false, mode != 5 && !additive, CompositeState.builder()
                    .setShaderState(new RenderStateShard.ShaderStateShard(() -> FxSourceShader.get(additive, mode, scale, power, srgb)))
                    .setTextureState(RenderStateShard.MultiTextureStateShard.builder()
                            .add(texture, true, false).add(texture, true, false).add(texture, true, false).build())
                    .setTransparencyState(mode == 5 ? NO_TRANSPARENCY : additive ? ADDITIVE_TRANSPARENCY : TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL).setWriteMaskState(mode == 5 ? COLOR_DEPTH_WRITE : COLOR_WRITE).setDepthTestState(LEQUAL_DEPTH_TEST)
                    .createCompositeState(false));
        });
    }

    public static RenderType fxLineTranslucent(ResourceLocation dissolve, ResourceLocation base,
                                                 ResourceLocation maskB, ResourceLocation maskA) {
        String key = "line|" + dissolve + "|" + base + "|" + maskB + "|" + maskA;
        RenderType cached = FX_SOURCE_MESH_CACHE.get(key);
        if (cached != null) return cached;
        if (FX_SOURCE_MESH_CACHE.size() > 512) FX_SOURCE_MESH_CACHE.clear();
        RenderType result = create("meshy_fx_line_translucent", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS,
                1536, false, true, CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(() ->
                        FxSourceShader.get(false, FxSourceShader.LINE_TRANSLUCENT, 1f, 1f, false)))
                .setTextureState(RenderStateShard.MultiTextureStateShard.builder()
                        .add(dissolve, true, false).add(base, true, false)
                        .add(maskB, true, false).add(maskA, true, false).build())
                .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setCullState(NO_CULL).setLightmapState(NO_LIGHTMAP).setOverlayState(NO_OVERLAY)
                .setWriteMaskState(COLOR_WRITE).setDepthTestState(LEQUAL_DEPTH_TEST)
                .createCompositeState(false));
        FX_SOURCE_MESH_CACHE.put(key, result);
        return result;
    }
}
