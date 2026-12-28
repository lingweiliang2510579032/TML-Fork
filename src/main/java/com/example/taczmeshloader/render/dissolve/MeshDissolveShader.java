package com.example.taczmeshloader.render.dissolve;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Registers and holds the shared {@code taczmeshloader:mesh_dissolve} core shader and a 1x1 white
 * fallback texture for unused optional sampler slots.
 */
@EventBusSubscriber(modid = "taczmeshloader", bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class MeshDissolveShader {
    private static final Logger LOGGER = LogManager.getLogger("MeshyLoaderDissolve");
    private static volatile ShaderInstance dissolveShader;
    private static volatile boolean fallbackAttempted = false;
    private static volatile boolean fallbackLoaded = false;
    private static int whiteTexId = -1;
    private static DynamicTexture whiteTex;

    private MeshDissolveShader() {}

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        fallbackAttempted = false;
        fallbackLoaded = false;
        dissolveShader = null;
        registerFromProvider(event.getResourceProvider(), instance -> dissolveShader = instance, event);
    }

    public static void invalidateCache() {
        fallbackAttempted = false;
        if (fallbackLoaded && dissolveShader != null) {
            try {
                dissolveShader.close();
            } catch (Throwable ignored) {
            }
            dissolveShader = null;
        }
        fallbackLoaded = false;
        if (whiteTex != null) {
            try {
                whiteTex.close();
            } catch (Throwable ignored) {
            }
            whiteTex = null;
        }
        whiteTexId = -1;
    }

    private static void registerFromProvider(
            ResourceProvider provider,
            java.util.function.Consumer<ShaderInstance> target,
            RegisterShadersEvent event
    ) {
        try {
            ShaderInstance shader = new ShaderInstance(
                    provider,
                    ResourceLocation.fromNamespaceAndPath("taczmeshloader", "mesh_dissolve"),
                    DefaultVertexFormat.NEW_ENTITY
            );
            if (event != null) {
                event.registerShader(shader, s -> {
                    dissolveShader = s;
                    fallbackLoaded = false;
                    LOGGER.info("[MeshDissolve] Registered core shader taczmeshloader:mesh_dissolve");
                });
            } else {
                fallbackLoaded = true;
                target.accept(shader);
                LOGGER.info("[MeshDissolve] Loaded fallback core shader taczmeshloader:mesh_dissolve");
            }
        } catch (Throwable t) {
            LOGGER.error("[MeshDissolve] Failed to load taczmeshloader:mesh_dissolve shader", t);
        }
    }

    public static ShaderInstance get() {
        if (dissolveShader == null && !fallbackAttempted) {
            fallbackAttempted = true;
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                registerFromProvider(mc.getResourceManager(), s -> dissolveShader = s, null);
            }
        }
        return dissolveShader;
    }

    public static int resolveTextureId(ResourceLocation loc) {
        if (loc == null) {
            return getWhiteTexId();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) {
            return getWhiteTexId();
        }
        AbstractTexture tex = mc.getTextureManager().getTexture(loc);
        return tex != null ? tex.getId() : getWhiteTexId();
    }

    public static int getWhiteTexId() {
        if (whiteTexId > 0) {
            return whiteTexId;
        }
        NativeImage img = new NativeImage(1, 1, false);
        img.setPixelRGBA(0, 0, 0xFFFFFFFF);
        whiteTex = new DynamicTexture(img);
        whiteTex.upload();
        whiteTexId = whiteTex.getId();
        return whiteTexId;
    }
}
