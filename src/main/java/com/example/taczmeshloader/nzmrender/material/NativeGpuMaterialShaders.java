package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import java.io.IOException;

/** GPU skinning material shaders supporting both opaque weapon/character surfaces and translucent glass weapon slots. */
@EventBusSubscriber(modid = "taczmeshloader", bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class NativeGpuMaterialShaders {
    private static MaterialShader shader;
    private static MaterialShader characterShader;

    private NativeGpuMaterialShaders() {}

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) throws IOException {
        NativeGpuMesh.invalidateAll();
        com.example.taczmeshloader.nzmrender.NativeGunModel.requeueAllLoadedGpuPrewarm();
        NativeMaterialShaders.invalidateTextureParamCache();
        shader = null;
        characterShader = null;
        ResourceProvider remapped = key -> event.getResourceProvider().getResource(NativeMaterialShaders.remap(key));
        event.registerShader(new MaterialShader(remapped), s -> shader = (MaterialShader) s);
        event.registerShader(new MaterialShader(remapped, "character_gpu"), NativeGpuMaterialShaders::setCharacterShader);
    }

    private static void setCharacterShader(ShaderInstance s) {
        characterShader = (MaterialShader) s;
    }

    public static boolean ready() {
        return shader != null && NativeGpuMesh.available();
    }

    public static boolean characterReady() {
        return characterShader != null && NativeGpuMesh.available();
    }

    public static boolean accepts(NativeMaterial material) {
        if (material.character) {
            return !material.translucent() && characterShader != null;
        }
        return shader != null;
    }

    static ShaderInstance forDraw(NativeMaterial material, SourceBounds bounds, DrawState state, Matrix4f pose, Matrix3f normal) {
        MaterialShader s = material.character ? characterShader : shader;
        if (s == null || (material.character && material.translucent())) {
            throw new IllegalStateException("GPU material shader unavailable for " + material.id);
        }
        s.translucent = material.translucent();
        s.materialId = material.id;
        s.materialKind = material.kind;
        s.materialTime = (float) state.seconds();
        if (material.character) s.safeGetUniform("NzmDebug").set(0);
        s.safeGetUniform("NzmKind").set(material.kind);
        NativeMaterialShaders.applyParams(s, material.params);
        s.safeGetUniform("NzmTime").set((float) state.seconds());
        if (!material.character) {
            s.safeGetUniform("NzmRestMin").set(bounds.minX(), bounds.minY(), bounds.minZ());
            s.safeGetUniform("NzmRestSpan").set(bounds.spanX(), bounds.spanY(), bounds.spanZ());
        }
        int pattern = state.pattern() < 0 ? material.defaultPattern : state.pattern();
        s.safeGetUniform("NzmState").set(state.alpha(), Float.isNaN(state.changeRatio()) ? material.defaultRatio : state.changeRatio(),
                state.patternUniform(pattern), state.linearTarget() ? 1f : 0f);
        s.safeGetUniform("NzmLightUV").set(state.packedLight() & 65535, (state.packedLight() >>> 16) & 65535);
        s.safeGetUniform("NzmOverlayUV").set(state.packedOverlay() & 65535, (state.packedOverlay() >>> 16) & 65535);
        s.safeGetUniform("SubmissionPose").set(pose);
        s.safeGetUniform("SubmissionNormal").set(normal);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        var texMgr = Minecraft.getInstance().getTextureManager();
        int texCount = !material.character && material.textures.length > 8 ? 9 : 7;
        for (int i = 0; i < texCount; i++) {
            int texIdx = (i == 8 && state.dominantPattern(pattern) > 0 && material.textures.length > 9) ? 9 : i;
            var texture = texMgr.getTexture(material.textures[texIdx]);
            NativeMaterialShaders.bindConfiguredSampler(s, "Tex" + i, texture);
        }
        return s;
    }

    private static final class MaterialShader extends ShaderInstance {
        boolean translucent;
        String materialId;
        int materialKind;
        float materialTime;

        MaterialShader(ResourceProvider resources) throws IOException {
            this(resources, "dynamic_gpu");
        }

        MaterialShader(ResourceProvider resources, String name) throws IOException {
            super(resources, ResourceLocation.fromNamespaceAndPath("taczmeshloader", "nzm_native/" + name), NativeGpuMesh.FORMAT);
        }

        @Override
        public void apply() {
            super.apply();
            NativeFxDiagnostics.material(materialId, materialKind, materialTime);
            if (translucent) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
            } else {
                RenderSystem.disableBlend();
                RenderSystem.depthMask(true);
            }
        }
    }

    private static FilteredMaterialShader filteredShader;
    private static boolean filteredWarningLogged;

    @SubscribeEvent
    public static void registerFiltered(RegisterShadersEvent event) {
        filteredShader = null;
        FilteredMaterialShader pending = null;
        try {
            if (!NativeGpuMesh.filteredAvailable()) return;
            ResourceProvider remapped = key -> event.getResourceProvider().getResource(NativeMaterialShaders.remap(key));
            pending = new FilteredMaterialShader(remapped);
            if (GL20.glGetProgrami(pending.getId(), GL20.GL_LINK_STATUS) == 0) {
                throw new IOException("Optional FPP filtered shader link failed");
            }
            event.registerShader(pending, s -> filteredShader = (FilteredMaterialShader) s);
        } catch (IOException | RuntimeException failure) {
            filteredShader = null;
            if (pending != null) {
                try {
                    pending.close();
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (!filteredWarningLogged) {
                filteredWarningLogged = true;
                com.mojang.logging.LogUtils.getLogger().warn("Optional FPP filtered shader unavailable; original GPU material remains available", failure);
            }
        }
    }

    public static boolean filteredReady() {
        return filteredShader != null && NativeGpuMesh.filteredAvailable();
    }

    static ShaderInstance forFilteredDraw(NativeMaterial material, SourceBounds bounds, DrawState state, Matrix4f pose, Matrix3f normal) {
        if (filteredShader == null || material.character) {
            throw new IllegalStateException("GPU filtered material requires weapon shader");
        }
        FilteredMaterialShader s = filteredShader;
        s.translucent = material.translucent();
        s.materialId = material.id;
        s.materialKind = material.kind;
        s.materialTime = (float) state.seconds();
        s.safeGetUniform("NzmKind").set(material.kind);
        NativeMaterialShaders.applyParams(s, material.params);
        s.safeGetUniform("NzmTime").set((float) state.seconds());
        s.safeGetUniform("NzmRestMin").set(bounds.minX(), bounds.minY(), bounds.minZ());
        s.safeGetUniform("NzmRestSpan").set(bounds.spanX(), bounds.spanY(), bounds.spanZ());
        int pattern = state.pattern() < 0 ? material.defaultPattern : state.pattern();
        s.safeGetUniform("NzmState").set(state.alpha(), Float.isNaN(state.changeRatio()) ? material.defaultRatio : state.changeRatio(),
                state.patternUniform(pattern), state.linearTarget() ? 1f : 0f);
        s.safeGetUniform("NzmLightUV").set(state.packedLight() & 65535, (state.packedLight() >>> 16) & 65535);
        s.safeGetUniform("NzmOverlayUV").set(state.packedOverlay() & 65535, (state.packedOverlay() >>> 16) & 65535);
        s.safeGetUniform("SubmissionPose").set(pose);
        s.safeGetUniform("SubmissionNormal").set(normal);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        var texMgr = Minecraft.getInstance().getTextureManager();
        int texCount = material.textures.length > 8 ? 9 : 7;
        for (int i = 0; i < texCount; i++) {
            int texIdx = (i == 8 && state.dominantPattern(pattern) > 0 && material.textures.length > 9) ? 9 : i;
            var texture = texMgr.getTexture(material.textures[texIdx]);
            NativeMaterialShaders.bindConfiguredSampler(s, "Tex" + i, texture);
        }
        return s;
    }

    private static final class FilteredMaterialShader extends ShaderInstance {
        boolean translucent;
        String materialId;
        int materialKind;
        float materialTime;

        FilteredMaterialShader(ResourceProvider resources) throws IOException {
            super(resources, ResourceLocation.fromNamespaceAndPath("taczmeshloader", "nzm_native/dynamic_gpu_filter"), NativeGpuMesh.FORMAT);
        }

        @Override
        public void apply() {
            super.apply();
            NativeFxDiagnostics.material(materialId, materialKind, materialTime);
            if (translucent) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
            } else {
                RenderSystem.disableBlend();
                RenderSystem.depthMask(true);
            }
        }
    }
}
