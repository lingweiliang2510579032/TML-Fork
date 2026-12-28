package com.example.taczmeshloader.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.lwjgl.opengl.GL11;

import java.io.IOException;

/** Minimal self-contained FX source shader registry for MC 1.21.1. */
@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class FxSourceShader {
    public static final int RELEASE_OF_MAGIC = 4;
    public static final int LINE_TRANSLUCENT = 6;
    public static final int HAND_DEPTH_PREPASS = 7;
    public static final int SCREEN_REFRACT = 8;

    private static final ResourceLocation WHITE_LOC =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "textures/fx/procedural_white.png");
    private static FxShaderInstance baseShader;
    private static ShaderInstance maskedShader;
    private static ShaderInstance lineTranslucentShader;
    private static int ldrOutputOverride = 1;

    private FxSourceShader() {}

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath("taczmeshloader", "fx_source"),
                DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.ADDITIVE), s -> baseShader = (FxShaderInstance) s);
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath("taczmeshloader", "fx_source_masked"),
                DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.MASKED), s -> maskedShader = s);
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath("taczmeshloader", "fx_line_translucent"),
                DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.ALPHA), s -> lineTranslucentShader = s);
    }

    public static void setLdrOutput(boolean ldr) {
        ldrOutputOverride = ldr ? 1 : 0;
    }

    public static boolean isLdrOutput() {
        return ldrOutputOverride != 0;
    }

    private static int fallbackWhiteTextureId() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getTextureManager() == null) return 0;
            AbstractTexture tex = mc.getTextureManager().getTexture(WHITE_LOC);
            int id = tex == null ? 0 : tex.getId();
            return (id > 0 && GL11.glIsTexture(id)) ? id : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static ShaderInstance get(boolean additive, int operation, float scale, float power, boolean srgb) {
        ShaderInstance shader;
        if (operation == LINE_TRANSLUCENT) {
            shader = lineTranslucentShader;
        } else if (operation == 5) {
            shader = maskedShader;
        } else {
            if (baseShader != null) {
                baseShader.setBlend(additive ? FxShaderInstance.Blend.ADDITIVE : FxShaderInstance.Blend.ALPHA);
            }
            shader = baseShader;
        }
        if (shader != null) {
            shader.safeGetUniform("MaterialOperation").set(operation);
            shader.safeGetUniform("TextureScale").set(scale);
            shader.safeGetUniform("TexturePower").set(power);
            shader.safeGetUniform("TextureSrgb").set(srgb ? 1 : 0);
            shader.safeGetUniform("LdrOutput").set(ldrOutputOverride);
            if (operation != LINE_TRANSLUCENT && operation != 5) {
                int sceneDepth = FxSceneCapture.depthTexture();
                int fallbackDepth = (sceneDepth > 0 && GL11.glIsTexture(sceneDepth)) ? sceneDepth : fallbackWhiteTextureId();
                FxHeldDepth.uniforms(shader, fallbackDepth);
            }
            if (operation == SCREEN_REFRACT) {
                int snapId = FxSceneSnapshot.captureCurrentColor();
                int whiteId = fallbackWhiteTextureId();
                int s1 = (snapId > 0 && GL11.glIsTexture(snapId)) ? snapId : whiteId;
                if (s1 > 0) {
                    RenderSystem.setShaderTexture(1, s1);
                    shader.setSampler("Sampler1", s1);
                }
                if (whiteId > 0) {
                    int s2 = RenderSystem.getShaderTexture(2);
                    if (s2 <= 0 || !GL11.glIsTexture(s2)) {
                        RenderSystem.setShaderTexture(2, whiteId);
                    }
                    shader.setSampler("Sampler2", RenderSystem.getShaderTexture(2));
                }
            } else if (operation != RELEASE_OF_MAGIC && operation != LINE_TRANSLUCENT && operation != 5) {
                int whiteId = fallbackWhiteTextureId();
                if (whiteId > 0) {
                    int s1 = RenderSystem.getShaderTexture(1);
                    if (s1 <= 0 || !GL11.glIsTexture(s1)) RenderSystem.setShaderTexture(1, whiteId);
                    int s2 = RenderSystem.getShaderTexture(2);
                    if (s2 <= 0 || !GL11.glIsTexture(s2)) RenderSystem.setShaderTexture(2, whiteId);
                    shader.setSampler("Sampler1", RenderSystem.getShaderTexture(1));
                    shader.setSampler("Sampler2", RenderSystem.getShaderTexture(2));
                }
            }
        }
        return shader;
    }
}
