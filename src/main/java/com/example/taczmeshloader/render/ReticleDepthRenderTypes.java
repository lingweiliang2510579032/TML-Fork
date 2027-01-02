package com.example.taczmeshloader.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.tacz.guns.compat.iris.IrisCompat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 瞄具分划板（division）专用渲染状态与 RenderType 工厂（NeoForge 1.21.1）。
 * <p>
 * 光影开启时使用 {@code enableDepthTest() + depthFunc(GL_ALWAYS) + depthMask(true)}（{@code COLOR_DEPTH_WRITE}），
 * 配合 Iris/Oculus 对 {@code RENDERTYPE_ENTITY_TRANSLUCENT_SHADER} 的 {@code AlphaTests.NON_ZERO_ALPHA (> 1e-4)} 丢弃空白背景像素，
 * 使真实准星线条像素写入手部压缩深度（约 0.50），彻底压过远处水体（0.95~0.999）防止准星融水，并在退出时严格恢复 {@code GL_LEQUAL}。
 */
public final class ReticleDepthRenderTypes extends RenderType {

    private static final RenderStateShard.DepthTestStateShard ALWAYS_DEPTH_TEST =
            new RenderStateShard.DepthTestStateShard("always", GL11.GL_ALWAYS);

    private static final Map<ResourceLocation, RenderType> VANILLA_CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, RenderType> SHADER_CACHE = new ConcurrentHashMap<>();
    private static final ThreadLocal<ResourceLocation> CURRENT_ATTACHMENT_TEXTURE = new ThreadLocal<>();

    private ReticleDepthRenderTypes(String name, VertexFormat fmt, VertexFormat.Mode mode, int bufSize,
                                    boolean affectsCrumbling, boolean sortOnUpload, Runnable setup, Runnable clear) {
        super(name, fmt, mode, bufSize, affectsCrumbling, sortOnUpload, setup, clear);
    }

    public static boolean isUsingShaderPack() {
        try {
            return IrisCompat.isUsingRenderPack();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setCurrentAttachmentTexture(@Nullable ResourceLocation texture) {
        if (texture == null) {
            CURRENT_ATTACHMENT_TEXTURE.remove();
        } else {
            CURRENT_ATTACHMENT_TEXTURE.set(texture);
        }
    }

    @Nullable
    public static ResourceLocation currentAttachmentTexture() {
        return CURRENT_ATTACHMENT_TEXTURE.get();
    }

    public static void applyShaderDivisionDepthState() {
        if (isUsingShaderPack()) {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_ALWAYS);
            GL11.glDepthFunc(GL11.GL_ALWAYS);
            RenderSystem.depthMask(true);
        } else {
            RenderSystem.disableDepthTest();
        }
    }

    public static void restorePostDivisionDepthState() {
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
    }

    public static RenderType divisionRenderType(ResourceLocation texture) {
        boolean shaders = isUsingShaderPack();
        Map<ResourceLocation, RenderType> cache = shaders ? SHADER_CACHE : VANILLA_CACHE;
        return cache.computeIfAbsent(texture, tex -> {
            CompositeState state = CompositeState.builder()
                    .setShaderState(shaders ? RENDERTYPE_ENTITY_TRANSLUCENT_SHADER : RENDERTYPE_ENTITY_NO_OUTLINE_SHADER)
                    .setTextureState(new RenderStateShard.TextureStateShard(tex, true, false))
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL)
                    .setLightmapState(LIGHTMAP)
                    .setOverlayState(OVERLAY)
                    .setDepthTestState(shaders ? ALWAYS_DEPTH_TEST : NO_DEPTH_TEST)
                    .setWriteMaskState(shaders ? COLOR_DEPTH_WRITE : COLOR_WRITE)
                    .createCompositeState(false);
            RenderType base = create(
                    shaders ? "tml_scope_division_shader_depth" : "tml_scope_division_vanilla",
                    DefaultVertexFormat.NEW_ENTITY,
                    VertexFormat.Mode.QUADS,
                    256,
                    false,
                    false,
                    state
            );
            if (!shaders) {
                return base;
            }
            return new ReticleDepthRenderTypes(
                    "tml_scope_division_shader_depth_guarded",
                    DefaultVertexFormat.NEW_ENTITY,
                    VertexFormat.Mode.QUADS,
                    256,
                    false,
                    false,
                    () -> {
                        base.setupRenderState();
                        RenderSystem.enableDepthTest();
                        RenderSystem.depthFunc(GL11.GL_ALWAYS);
                        GL11.glDepthFunc(GL11.GL_ALWAYS);
                        RenderSystem.depthMask(true);
                    },
                    () -> {
                        try {
                            base.clearRenderState();
                        } finally {
                            restorePostDivisionDepthState();
                        }
                    }
            );
        });
    }
}
