package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.TmlAsyncTexturePreloader;
import com.example.taczmeshloader.client.TmlNativeImageIO;
import com.example.taczmeshloader.client.TmlPackOwnership;
import com.example.taczmeshloader.client.TmlTextureQuality;
import com.example.taczmeshloader.nzmrender.material.NativeMaterialShaders;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.InputStream;
import java.util.Locale;

/**
 * Intercepts SimpleTexture loading to serve asynchronously pre-decoded images and apply
 * graphics-mode precision scaling without changing SimpleTexture's concrete class identity.
 */
@Mixin(SimpleTexture.class)
public abstract class SimpleTextureQualityMixin {

    @Shadow
    @Final
    protected ResourceLocation location;

    @Shadow
    private void doLoad(NativeImage image, boolean blur, boolean clamp) {
        throw new AssertionError();
    }

    @Inject(method = "load", at = @At("HEAD"), cancellable = true)
    private void taczmeshloader$servePredecoded(ResourceManager resourceManager, CallbackInfo ci) {
        if (((Object) this).getClass() != SimpleTexture.class || !TmlPackOwnership.isOwnedTexture(this.location)) {
            return;
        }
        TmlAsyncTexturePreloader.DecodedImage preloaded = TmlAsyncTexturePreloader.pollDecoded(this.location);
        if (preloaded != null) {
            TextureMetadataSection meta = preloaded.metadata();
            boolean blur = meta != null && meta.isBlur();
            boolean clamp = meta != null && meta.isClamp();
            NativeImage image = preloaded.image();
            if (!RenderSystem.isOnRenderThreadOrInit()) {
                RenderSystem.recordRenderCall(() -> this.doLoad(image, blur, clamp));
            } else {
                this.doLoad(image, blur, clamp);
            }
            ci.cancel();
            return;
        }
        if (this.location != null) {
            String lower = this.location.getPath().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
                var resOpt = resourceManager.getResource(this.location);
                if (resOpt.isPresent()) {
                    try {
                        var res = resOpt.get();
                        TextureMetadataSection meta = null;
                        try {
                            meta = res.metadata().getSection(TextureMetadataSection.SERIALIZER).orElse(null);
                        } catch (Throwable ignored) {}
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
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    @ModifyVariable(method = "doLoad", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private NativeImage taczmeshloader$applyQualityScale(NativeImage raw) {
        if (((Object) this).getClass() != SimpleTexture.class
                || !TmlPackOwnership.isOwnedTexture(this.location)
                || !TmlTextureQuality.shouldScale(this.location)) {
            return raw;
        }
        return TmlTextureQuality.scaleIfNeeded(this.location, raw);
    }

    @Inject(method = "doLoad", at = @At("RETURN"))
    private void taczmeshloader$invalidateNativeSamplerCache(NativeImage image, boolean blur, boolean clamp, CallbackInfo ci) {
        if (TmlPackOwnership.isOwnedTexture(this.location)) {
            NativeMaterialShaders.invalidateTextureParamCache();
        }
    }
}
