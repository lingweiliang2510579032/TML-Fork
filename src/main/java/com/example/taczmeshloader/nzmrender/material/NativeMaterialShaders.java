package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.io.IOException;

@EventBusSubscriber(modid = "taczmeshloader", bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class NativeMaterialShaders {
    private static MaterialShader shader;
    private static MaterialShader characterShader;
    private static final IntOpenHashSet CONFIGURED_LINEAR_REPEAT = new IntOpenHashSet(256);

    private NativeMaterialShaders() {}

    public static void invalidateTextureParamCache() {
        CONFIGURED_LINEAR_REPEAT.clear();
    }

    public static void invalidateTextureId(int id) {
        if (id > 0) {
            CONFIGURED_LINEAR_REPEAT.remove(id);
        }
    }

    static void bindConfiguredSampler(ShaderInstance s, String samplerName, AbstractTexture texture) {
        int id = texture.getId();
        if (id > 0 && CONFIGURED_LINEAR_REPEAT.add(id)) {
            texture.bind();
            texture.setFilter(true, false);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        }
        s.setSampler(samplerName, texture);
    }

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) throws IOException {
        invalidateTextureParamCache();
        // ShaderInstance asks for shaders/core/<name>; our only resources are in the authorized new subtree.
        ResourceProvider remapped = key -> event.getResourceProvider().getResource(remap(key));
        event.registerShader(new MaterialShader(remapped), s -> shader = (MaterialShader) s);
        event.registerShader(new MaterialShader(remapped, "character"), s -> characterShader = (MaterialShader) s);
    }

    public static ResourceLocation remap(ResourceLocation key) {
        String prefix = "shaders/core/nzm_native/";
        return key.getNamespace().equals("taczmeshloader") && key.getPath().startsWith(prefix)
                ? ResourceLocation.fromNamespaceAndPath("taczmeshloader", "shaders/nzm_native/" + key.getPath().substring(prefix.length())) : key;
    }

    static void requireReady() {
        requireReady(false);
    }

    static void requireReady(boolean character) {
        if ((character ? characterShader : shader) == null) {
            throw new IllegalStateException("NZM material family shader not registered/reloaded");
        }
    }

    static ShaderInstance forDraw(NativeMaterial material, SourceBounds bounds, DrawState state) {
        requireReady(material.character);
        MaterialShader s = material.character ? characterShader : shader;
        s.translucent = material.translucent();
        s.materialId = material.id;
        s.materialKind = material.kind;
        s.materialTime = (float) state.seconds();
        if (material.character) s.safeGetUniform("NzmDebug").set(0);
        s.safeGetUniform("NzmKind").set(material.kind);
        applyParams(s, material.params);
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
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        var texMgr = Minecraft.getInstance().getTextureManager();
        int texCount = !material.character && material.textures.length > 8 ? 9 : 7;
        for (int i = 0; i < texCount; i++) {
            int texIdx = (i == 8 && state.dominantPattern(pattern) > 0 && material.textures.length > 9) ? 9 : i;
            var texture = texMgr.getTexture(material.textures[texIdx]);
            bindConfiguredSampler(s, "Tex" + i, texture);
        }
        return s;
    }

    static void applyParams(ShaderInstance s, float[] values) {
        for (int i = 0; i < 12; i++) {
            int q = i * 4;
            s.safeGetUniform("NzmP" + i).set(values[q], values[q + 1], values[q + 2], values[q + 3]);
        }
    }

    private static final class MaterialShader extends ShaderInstance {
        boolean translucent;
        String materialId;
        int materialKind;
        float materialTime;

        MaterialShader(ResourceProvider resources) throws IOException {
            this(resources, "dynamic");
        }

        MaterialShader(ResourceProvider resources, String name) throws IOException {
            super(resources, ResourceLocation.fromNamespaceAndPath("taczmeshloader", "nzm_native/" + name), DefaultVertexFormat.NEW_ENTITY);
        }

        @Override
        public void apply() {
            super.apply();
            NativeFxDiagnostics.material(materialId, materialKind, materialTime);
            // JSON BlendMode caches across draws; RenderType changed GL state in between.
            if (translucent) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
            } else {
                RenderSystem.disableBlend();
            }
            RenderSystem.depthMask(!translucent);
        }
    }
}
