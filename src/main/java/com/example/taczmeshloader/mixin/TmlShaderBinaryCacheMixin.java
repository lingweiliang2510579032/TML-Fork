package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.render.TmlShaderBinaryCache;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.shaders.Shader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts ProgramManager.linkShader strictly for taczmeshloader:* shaders (priority 900 so
 * TML's own cache runs cleanly ahead of any external priority-1000 shader cache without
 * interfering with vanilla or third-party shaders).
 */
@Mixin(value = ProgramManager.class, priority = 900)
public abstract class TmlShaderBinaryCacheMixin {

    @Inject(method = "linkShader", at = @At("HEAD"), cancellable = true)
    private static void tml$tryCachedLink(Shader shader, CallbackInfo ci) {
        if (!TmlShaderBinaryCache.isOwnShader(shader)) {
            return;
        }
        if (TmlShaderBinaryCache.tryLinkCached(shader)) {
            ci.cancel();
            return;
        }
        TmlShaderBinaryCache.prepareForLink(shader);
    }

    @Inject(method = "linkShader", at = @At("RETURN"))
    private static void tml$saveSlowLinked(Shader shader, CallbackInfo ci) {
        if (!TmlShaderBinaryCache.isOwnShader(shader)) {
            return;
        }
        TmlShaderBinaryCache.saveLinkedIfSlow(shader);
    }
}
