package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.TmlNativeImageIO;
import com.example.taczmeshloader.nzmrender.material.NativeMaterialShaders;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.InputStream;
import java.util.Locale;

/**
 * Enables JPEG decoding for {@link SimpleTexture} via LWJGL STBImage and invalidates the
 * native material sampler parameter cache whenever a texture finishes uploading.
 */
@Mixin(SimpleTexture.class)
public abstract class SimpleTextureQualityMixin {

    @Unique
    private static final Logger TML$JPEG_LOGGER = LoggerFactory.getLogger("TmlSimpleTexture");

    @Shadow
    @Final
    protected ResourceLocation location;

    @Shadow
    private void doLoad(NativeImage image, boolean blur, boolean clamp) {
        throw new AssertionError();
    }

    @Inject(method = "load", at = @At("HEAD"), cancellable = true)
    private void taczmeshloader$loadJpeg(ResourceManager resourceManager, CallbackInfo ci) {
        if (((Object) this).getClass() != SimpleTexture.class || this.location == null) {
            return;
        }
        String lower = this.location.getPath().toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".jpg") && !lower.endsWith(".jpeg")) {
            return;
        }
        var resOpt = resourceManager.getResource(this.location);
        if (resOpt.isEmpty()) {
            return;
        }
        try {
            var res = resOpt.get();
            TextureMetadataSection meta = null;
            try {
                meta = res.metadata().getSection(TextureMetadataSection.SERIALIZER).orElse(null);
            } catch (Throwable t) {
                TML$JPEG_LOGGER.debug("Failed to read texture metadata for {}: {}", this.location, t.toString());
            }
            boolean blur = meta != null && meta.isBlur();
            boolean clamp = meta != null && meta.isClamp();
            NativeImage image;
            try (InputStream stream = res.open()) {
                image = TmlNativeImageIO.read(stream);
            }
            if (!RenderSystem.isOnRenderThreadOrInit()) {
                RenderSystem.recordRenderCall(() -> this.doLoad(image, blur, clamp));
            } else {
                this.doLoad(image, blur, clamp);
            }
            ci.cancel();
        } catch (Throwable t) {
            TML$JPEG_LOGGER.warn("Failed to decode JPEG texture {}: {}", this.location, t.toString());
        }
    }

    @Inject(method = "doLoad", at = @At("RETURN"))
    private void taczmeshloader$invalidateNativeSamplerCache(NativeImage image, boolean blur, boolean clamp, CallbackInfo ci) {
        NativeMaterialShaders.invalidateTextureId(((SimpleTexture) (Object) this).getId());
    }
}
