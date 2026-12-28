package com.example.taczmeshloader.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.io.IOException;

/** Source Cascade materials. Scene depth must be a separate, completed snapshot. */
@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class FxCascadeShader {
    private static FxShaderInstance cascadeShader;
    private static int sceneDepth, width = 1, height = 1, pass;
    private static float time;
    private FxCascadeShader() {}

    @SubscribeEvent public static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath("taczmeshloader", "fx_cascade"), DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.ADDITIVE), s -> cascadeShader = (FxShaderInstance) s);
    }

    /** Unknown materials fail closed instead of silently using an unrelated graph. */
    public static int operation(String material) {
        if (material == null) return -1;
        int aliased = FxMaterialAliasRegistry.operation(material);
        if (aliased >= 0) return aliased;
        if (material.startsWith("source_")) {
            try {
                int value = Integer.parseInt(material.substring(7));
                if ((value >= 100 && value <= 132)
                        || (value >= 200 && value <= 218)
                        || (value >= 300 && value <= 314)
                        || (value >= 500 && value <= 514)
                        || (value >= 520 && value <= 524)) {
                    return value;
                }
                return -1;
            } catch (NumberFormatException invalid) { return -1; }
        }
        return switch (material) {
            case "spark_center" -> 0;
            case "red_smoke" -> 1;
            case "spark_streak" -> 2;
            case "directional_spark" -> 3;
            case "magnetic_field" -> 4;
            case "radial_glow" -> 5;
            case "boost_out" -> 6;
            case "boost_core" -> 7;
            case "boost_center" -> 8;
            default -> -1;
        };
    }

    public static RenderType type(ResourceLocation texture, ResourceLocation texture2, String material, boolean additive, float sourceUnit) {
        int operation = operation(material);
        if (operation < 0) throw new IllegalArgumentException("Unsupported source particle material: " + material);
        if (!(sourceUnit > 0) || !Float.isFinite(sourceUnit)) throw new IllegalArgumentException("Invalid source model unit");
        return MeshyRenderTypes.fxCascade(texture, texture2 == null ? texture : texture2, operation, additive, sourceUnit);
    }

    public static RenderType type(ResourceLocation texture, ResourceLocation texture2, ResourceLocation texture3,
            ResourceLocation texture4, ResourceLocation texture5, String material, boolean additive, float sourceUnit) {
        int operation = operation(material);
        if (operation < 0) throw new IllegalArgumentException("Unsupported source particle material: " + material);
        if (!(sourceUnit > 0) || !Float.isFinite(sourceUnit)) throw new IllegalArgumentException("Invalid source model unit");
        return MeshyRenderTypes.fxCascade(texture, texture2 == null ? texture : texture2,
                texture3 == null ? texture : texture3, texture4 == null ? texture : texture4,
                texture5 == null ? texture : texture5, operation, additive, sourceUnit);
    }

    public static boolean isDistortionOperation(int operation) {
        return operation == 4 || (operation >= 6 && operation <= 8) || operation == 100 || operation == 101
                || operation == 201 || operation == 300
                || FxMaterialAliasRegistry.isDistortionOperation(operation);
    }
    public static boolean isReady() {
        return cascadeShader != null;
    }

    public static void prepare(int depthTexture, int targetWidth, int targetHeight, float timeSeconds) {
        if (depthTexture <= 0 || targetWidth <= 0 || targetHeight <= 0 || !Float.isFinite(timeSeconds))
            throw new IllegalArgumentException("Source particle materials require a valid scene depth snapshot");
        sceneDepth = depthTexture;
        width = targetWidth;
        height = targetHeight;
        time = timeSeconds;
    }

    /** Flush all source buffers before changing pass. Pass 1 accumulates (+x,+y,-x,-y). */
    public static void setPass(int value) {
        if (value != 0 && value != 1) throw new IllegalArgumentException("Unknown source material pass");
        pass = value;
    }

    static boolean isDistortionPass() {
        return pass == 1;
    }

    public static boolean requiresSourceCoordinates(int operation) {
        return operation == 514 || FxMaterialAliasRegistry.requiresSourceCoordinates(operation);
    }

    public static ShaderInstance get(boolean additive, int operation, float sourceUnit) {
        FxShaderInstance shader = cascadeShader;
        if (shader != null) {
            shader.setBlend(pass == 1 ? FxShaderInstance.Blend.DISTORTION
                    : additive ? FxShaderInstance.Blend.ADDITIVE : FxShaderInstance.Blend.ALPHA);
            shader.setSampler("FxSceneDepth", sceneDepth);
            FxHeldDepth.uniforms(shader, sceneDepth);
            shader.safeGetUniform("FxViewport").set((float) width, (float) height);
            shader.safeGetUniform("FxTime").set(time);
            shader.safeGetUniform("MaterialOperation").set(operation);
            shader.safeGetUniform("MaterialPass").set(pass);
            shader.safeGetUniform("SourceUnit").set(sourceUnit);
            FxSourceCoordinates.uniforms(shader);
            var df = shader.getUniform("u_DepthFadeDistance");
            if (df != null) df.set(0f);
            var sb = shader.getUniform("u_SubUVBlend");
            if (sb != null) sb.set(1f);
        }
        return shader;
    }

    /** Dedicated opt-in masked material. Original get/register/operation remain intact. */
    public static ShaderInstance getLit(int operation,float sourceUnit,int mode,float clip) {
        if(pass==1)return get(false,operation,sourceUnit);
        ShaderInstance shader=FxSourceLitRenderTypes.shader();
        if(shader!=null){
            shader.setSampler("FxSceneDepth",sceneDepth);FxHeldDepth.uniforms(shader,sceneDepth);
            shader.safeGetUniform("FxViewport").set((float)width,(float)height);
            shader.safeGetUniform("FxTime").set(time);shader.safeGetUniform("MaterialOperation").set(operation);
            shader.safeGetUniform("MaterialPass").set(pass);shader.safeGetUniform("SourceUnit").set(sourceUnit);
            FxSourceCoordinates.uniforms(shader);shader.safeGetUniform("FxSourceLitMode").set(mode);
            shader.safeGetUniform("FxSourceMaskClip").set(clip);
            var df = shader.getUniform("u_DepthFadeDistance");
            if (df != null) df.set(0f);
            var sb = shader.getUniform("u_SubUVBlend");
            if (sb != null) sb.set(1f);
            com.mojang.blaze3d.systems.RenderSystem.setupShaderLights(shader);
        }return shader;
    }
}
