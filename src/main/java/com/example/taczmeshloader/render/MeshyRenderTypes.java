package com.example.taczmeshloader.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.HashMap;
import java.util.Map;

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

    private static final Map<ResourceLocation, RenderType> TRANSLUCENT_GLASS_CACHE = new HashMap<>();

    public static synchronized RenderType translucentGlass(ResourceLocation texture) {
        RenderType cached = TRANSLUCENT_GLASS_CACHE.get(texture);
        if (cached != null) return cached;
        if (TRANSLUCENT_GLASS_CACHE.size() > 1024) TRANSLUCENT_GLASS_CACHE.clear();
        RenderType rt = create(
                "meshy_translucent_glass",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                8192, false, true,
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
        );
        TRANSLUCENT_GLASS_CACHE.put(texture, rt);
        return rt;
    }

    // =========================================================================
    // flow-opaque（发光件本体：自己的贴图 + UV 滚动，不透光；使用 TextureMat 滚动）
    // =========================================================================

    private static final Map<String, RenderType> FLOW_OPAQUE_CACHE = new HashMap<>();
    private static final Map<String, RenderType> GLOW_ADDITIVE_CACHE = new HashMap<>();
    private static final Map<String, RenderType> GLOW_TRANSLUCENT_CACHE = new HashMap<>();

    private static volatile float flowScrollU = 0f, flowScrollV = 0f;
    private static final org.joml.Matrix4f FLOW_TEX_MAT = new org.joml.Matrix4f();
    private static final org.joml.Matrix4f STARFLOW_TEX_MAT = new org.joml.Matrix4f();

    private static final RenderStateShard.TexturingStateShard FLOW_SCROLL_TEXTURING =
            new RenderStateShard.TexturingStateShard("meshy_flow_scroll_uv",
                    () -> com.mojang.blaze3d.systems.RenderSystem.setTextureMatrix(
                            FLOW_TEX_MAT.translation(flowScrollU, flowScrollV, 0f)),
                    com.mojang.blaze3d.systems.RenderSystem::resetTextureMatrix);

    /**
     * Opaque scrolling glow material using dynamic TextureMat so each texture allocates ONE RenderType permanently.
     */
    public static synchronized RenderType flowOpaque(ResourceLocation texture, float u, float v) {
        flowScrollU = u;
        flowScrollV = v;
        String key = texture.toString();
        RenderType cached = FLOW_OPAQUE_CACHE.get(key);
        if (cached != null) return cached;
        if (FLOW_OPAQUE_CACHE.size() > 1024) FLOW_OPAQUE_CACHE.clear();
        RenderType rt = create(
                "meshy_flow_opaque",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                8192, true, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTexturingState(FLOW_SCROLL_TEXTURING)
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

    /** Additive fullbright bone-glow material with dynamic TextureMat scroll (1 RenderType per texture). */
    public static synchronized RenderType glowAdditive(ResourceLocation texture, float u, float v) {
        flowScrollU = u;
        flowScrollV = v;
        String key = texture.toString();
        RenderType cached = GLOW_ADDITIVE_CACHE.get(key);
        if (cached != null) return cached;
        if (GLOW_ADDITIVE_CACHE.size() > 1024) GLOW_ADDITIVE_CACHE.clear();
        RenderType rt = create(
                "meshy_glow_additive",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                16384, false, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTexturingState(FLOW_SCROLL_TEXTURING)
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

    /** Alpha-blended bone-glow material with dynamic TextureMat scroll (at most 2 RenderTypes per texture). */
    public static synchronized RenderType glowTranslucent(ResourceLocation texture, float u, float v) {
        flowScrollU = u;
        flowScrollV = v;
        boolean scrolling = u != 0f || v != 0f;
        String key = texture + (scrolling ? "|s" : "|n");
        RenderType cached = GLOW_TRANSLUCENT_CACHE.get(key);
        if (cached != null) return cached;
        if (GLOW_TRANSLUCENT_CACHE.size() > 1024) GLOW_TRANSLUCENT_CACHE.clear();
        CompositeState.CompositeStateBuilder state = CompositeState.builder()
                .setShaderState(scrolling ? RENDERTYPE_ENERGY_SWIRL_SHADER : RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setCullState(NO_CULL)
                .setWriteMaskState(COLOR_WRITE)
                .setDepthTestState(LEQUAL_DEPTH_TEST);
        if (scrolling) {
            state.setTexturingState(FLOW_SCROLL_TEXTURING)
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
                8192, false, true,
                state.createCompositeState(false));
        GLOW_TRANSLUCENT_CACHE.put(key, rt);
        return rt;
    }

    // =========================================================================
    // star-flow overlay（皮肤"星空流动"：滚动/缩放 UV + additive + 不吃光照）
    // =========================================================================

    /**
     * 同一张贴图只建一次 RenderType；UV 滚动偏移与缩放由 TextureMat 承担，不进 key。
     */
    private static final Map<String, RenderType> STARFLOW_CACHE = new HashMap<>();
    private static final Map<String, RenderType> EMISSIVE_CACHE = new HashMap<>();

    private static volatile float starflowU = 0f, starflowV = 0f;
    private static volatile float starflowScaleU = 1f, starflowScaleV = 1f;

    public static void setStarflowOffset(float u, float v) {
        starflowU = u;
        starflowV = v;
    }

    public static void setStarflowScale(float scaleU, float scaleV) {
        starflowScaleU = (Float.isFinite(scaleU) && scaleU != 0f) ? scaleU : 1f;
        starflowScaleV = (Float.isFinite(scaleV) && scaleV != 0f) ? scaleV : 1f;
    }

    public static void setStarflowTransform(float u, float v, float scaleU, float scaleV) {
        starflowU = u;
        starflowV = v;
        setStarflowScale(scaleU, scaleV);
    }

    private static final RenderStateShard.TexturingStateShard STARFLOW_TEXTURING =
            new RenderStateShard.TexturingStateShard("meshy_starflow_uv",
                    () -> com.mojang.blaze3d.systems.RenderSystem.setTextureMatrix(
                            STARFLOW_TEX_MAT.translation(starflowU, starflowV, 0f)
                                    .scale(starflowScaleU, starflowScaleV, 1f)),
                    com.mojang.blaze3d.systems.RenderSystem::resetTextureMatrix);

    private static final RenderStateShard.TexturingStateShard IDENTITY_TEXTURING =
            new RenderStateShard.TexturingStateShard("meshy_identity_uv",
                    com.mojang.blaze3d.systems.RenderSystem::resetTextureMatrix,
                    com.mojang.blaze3d.systems.RenderSystem::resetTextureMatrix);

    private static RenderType buildStarflow(ResourceLocation texture) {
        return create(
                "meshy_starflow",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                16384, false, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTexturingState(STARFLOW_TEXTURING)
                        .setTransparencyState(ADDITIVE_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setWriteMaskState(COLOR_WRITE)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setLightmapState(NO_LIGHTMAP)
                        .setOverlayState(NO_OVERLAY)
                        .createCompositeState(false));
    }

    /**
     * 星流叠加材质。{@code u}/{@code v} = UV 偏移（随时间递增 ⇒ 纹理滚动）。
     * 用原版 energy swirl 着色器：反向滚动 + additive 发光，且不受世界光照影响。
     */
    public static synchronized RenderType starflow(ResourceLocation texture) {
        // 只按贴图缓存：偏移走纹理矩阵（见 setStarflowOffset），所以**不再进 key**。
        String key = texture.toString();
        RenderType cached = STARFLOW_CACHE.get(key);
        if (cached != null) return cached;
        RenderType rt = buildStarflow(texture);
        STARFLOW_CACHE.put(key, rt);
        return rt;
    }

    /** 兼容旧调用（偏移由渲染方 setStarflowOffset 设定，参数忽略）。 */
    public static RenderType starflow(ResourceLocation texture, float u, float v) {
        return starflow(texture);
    }

    /** Dedicated unlit additive emissive overlay (identity UV, decoupled from starflow state). */
    public static synchronized RenderType emissive(ResourceLocation texture) {
        String key = texture.toString();
        RenderType cached = EMISSIVE_CACHE.get(key);
        if (cached != null) return cached;
        if (EMISSIVE_CACHE.size() > 1024) EMISSIVE_CACHE.clear();
        RenderType rt = create(
                "meshy_emissive",
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                16384, false, false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTexturingState(IDENTITY_TEXTURING)
                        .setTransparencyState(ADDITIVE_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setWriteMaskState(COLOR_WRITE)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setLightmapState(NO_LIGHTMAP)
                        .setOverlayState(NO_OVERLAY)
                        .createCompositeState(false));
        EMISSIVE_CACHE.put(key, rt);
        return rt;
    }

    // =========================================================================
    // fx sprite（UE 粒子移植：带贴图的公告板四边面）
    // =========================================================================

    /**
     * 粒子四边面：{@code POSITION_COLOR_TEX_LIGHTMAP} 顶点格式（顶点自带 RGBA 与光照），
     * 顶点光照写全亮、不写深度、可选加法混合 —— 与 UE 里 SpriteEmitter 的
     * Unlit + Additive 观感对齐。贴图 + 混合模式各缓存一份，避免逐帧 new。
     */
    private static final java.util.Map<String, RenderType> FX_SPRITE_CACHE = new java.util.HashMap<>();
    private static final java.util.Map<String, RenderType> FX_SOURCE_MESH_CACHE = new java.util.HashMap<>();

    // Alpha-weighted additive blend so un-premultiplied transparent borders stay invisible and alphaCurve fades smoothly.
    private static final RenderStateShard.TransparencyStateShard FX_SPRITE_ADDITIVE_TRANSPARENCY =
            new RenderStateShard.TransparencyStateShard("meshy_fx_sprite_additive", () -> {
                com.mojang.blaze3d.systems.RenderSystem.enableBlend();
                com.mojang.blaze3d.systems.RenderSystem.blendFuncSeparate(
                        com.mojang.blaze3d.platform.GlStateManager.SourceFactor.SRC_ALPHA,
                        com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE,
                        com.mojang.blaze3d.platform.GlStateManager.SourceFactor.ONE,
                        com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            }, () -> {
                com.mojang.blaze3d.systems.RenderSystem.disableBlend();
                com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
            });

    private static RenderType buildFxSprite(ResourceLocation texture, boolean additive) {
        return create(
                additive ? "meshy_fx_additive" : "meshy_fx_alpha",
                DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                VertexFormat.Mode.QUADS,
                16384, false, !additive,
                CompositeState.builder()
                        .setShaderState(POSITION_COLOR_TEX_LIGHTMAP_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(additive ? FX_SPRITE_ADDITIVE_TRANSPARENCY : TRANSLUCENT_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setLightmapState(LIGHTMAP)
                        .setWriteMaskState(COLOR_WRITE)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .createCompositeState(false));
    }

    /** 粒子公告板材质（{@code additive=true} → ADDITIVE_TRANSPARENCY，否则普通半透明）。 */
    public static RenderType fxSprite(ResourceLocation texture, boolean additive) {
        String key = texture + (additive ? "|a" : "|t");
        RenderType rt = FX_SPRITE_CACHE.get(key);
        if (rt == null) {
            if (FX_SPRITE_CACHE.size() > 512) FX_SPRITE_CACHE.clear();
            rt = buildFxSprite(texture, additive);
            FX_SPRITE_CACHE.put(key, rt);
        }
        return rt;
    }

    public static RenderType fxSource(ResourceLocation texture, boolean additive, String operation, float scale, float power, boolean srgb) {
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

    private static final java.util.Map<String, RenderType> FX_CASCADE_CACHE = new java.util.HashMap<>();
    private static final RenderStateShard.TransparencyStateShard FX_CASCADE_ADDITIVE = cascadeTransparency(true);
    private static final RenderStateShard.TransparencyStateShard FX_CASCADE_ALPHA = cascadeTransparency(false);

    private static RenderStateShard.TransparencyStateShard cascadeTransparency(boolean additive) {
        return new RenderStateShard.TransparencyStateShard("meshy_fx_cascade_blend", () ->
                FxShaderInstance.applyBlend(FxCascadeShader.isDistortionPass() ? FxShaderInstance.Blend.DISTORTION
                        : additive ? FxShaderInstance.Blend.ADDITIVE : FxShaderInstance.Blend.ALPHA), () -> {
                    com.mojang.blaze3d.systems.RenderSystem.disableBlend();
                    com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
                });
    }

    /** Both setup and ShaderInstance.apply agree on the active source pass's blend contract. */
    public static RenderType fxCascade(ResourceLocation texture, ResourceLocation texture2, int operation, boolean additive, float sourceUnit) {
        return fxCascade(texture, texture2, texture, texture, texture, operation, additive, sourceUnit);
    }

    public static RenderType fxCascade(ResourceLocation texture, ResourceLocation texture2,
                                        ResourceLocation texture3, ResourceLocation texture4, ResourceLocation texture5,
                                        int operation, boolean additive, float sourceUnit) {
        String key = texture + "|" + texture2 + "|" + texture3 + "|" + texture4 + "|" + texture5
                + "|" + operation + "|" + additive + "|" + sourceUnit;
        RenderType cached = FX_CASCADE_CACHE.get(key);
        if (cached != null) return cached;
        if (FX_CASCADE_CACHE.size() > 512) FX_CASCADE_CACHE.clear();
        RenderType result = create("meshy_fx_cascade", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS,
                // Additive particles only write color: their triangles need no distance sort.
                // Bind all 6 logical texture slots (Sampler0..Sampler5) so Sampler5 never inherits a deleted GL ID.
                16384, false, !additive, CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(() -> FxCascadeShader.get(additive, operation, sourceUnit)))
                .setTextureState(RenderStateShard.MultiTextureStateShard.builder()
                        .add(texture, true, false).add(texture2, true, false)
                        .add(texture3, true, false).add(texture4, true, false)
                        .add(texture5, true, false).add(texture, true, false).build())
                .setTransparencyState(additive ? FX_CASCADE_ADDITIVE : FX_CASCADE_ALPHA)
                .setCullState(NO_CULL).setLightmapState(NO_LIGHTMAP).setOverlayState(NO_OVERLAY)
                .setWriteMaskState(COLOR_WRITE).setDepthTestState(LEQUAL_DEPTH_TEST)
                .createCompositeState(false));
        FX_CASCADE_CACHE.put(key, result);
        return result;
    }

    /** Original ReleaseOfMagic graph: linear smoke/light/scanline textures, selected source blend. */
    public static RenderType fxSourceMesh(ResourceLocation smoke, ResourceLocation light, ResourceLocation scanline,
                                          boolean additive) {
        String key = smoke + "|" + light + "|" + scanline + "|" + additive;
        RenderType cached = FX_SOURCE_MESH_CACHE.get(key);
        if (cached != null) return cached;
        if (FX_SOURCE_MESH_CACHE.size() > 512) FX_SOURCE_MESH_CACHE.clear();
        RenderType result = create("meshy_fx_source_mesh", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS,
                1536, false, true, CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(() ->
                        FxSourceShader.get(additive, FxSourceShader.RELEASE_OF_MAGIC, 1f, 1f, false)))
                .setTextureState(RenderStateShard.MultiTextureStateShard.builder()
                        .add(smoke, true, false).add(light, true, false).add(scanline, true, false).build())
                .setTransparencyState(additive ? ADDITIVE_TRANSPARENCY : TRANSLUCENT_TRANSPARENCY)
                .setCullState(NO_CULL).setLightmapState(NO_LIGHTMAP).setOverlayState(NO_OVERLAY)
                .setWriteMaskState(COLOR_WRITE).setDepthTestState(LEQUAL_DEPTH_TEST)
                .createCompositeState(false));
        FX_SOURCE_MESH_CACHE.put(key, result);
        return result;
    }

    /** Translucent Line014897 strip shader binding DissolveTex, BaseTex, AlphaMask_B, AlphaMask_A. */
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

    /** Clears all cached RenderType instances on resource reload so stale GL IDs never linger. */
    public static synchronized void clearCaches() {
        TRANSLUCENT_GLASS_CACHE.clear();
        FLOW_OPAQUE_CACHE.clear();
        GLOW_ADDITIVE_CACHE.clear();
        GLOW_TRANSLUCENT_CACHE.clear();
        STARFLOW_CACHE.clear();
        EMISSIVE_CACHE.clear();
        FX_SPRITE_CACHE.clear();
        FX_SOURCE_MESH_CACHE.clear();
        FX_CASCADE_CACHE.clear();
        FxSceneSnapshot.release();
        starflowU = 0f;
        starflowV = 0f;
        starflowScaleU = 1f;
        starflowScaleV = 1f;
        flowScrollU = 0f;
        flowScrollV = 0f;
    }
}
