package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.charm.CharmEditorSession;
import com.tacz.guns.client.animation.screen.RefitTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Forces TaCZ's refit viewport framing state while the interactive 3D charm editor is open
 * (1.0 in free-orbit inspection mode, 0.0 in first-person stance mode).
 */
@Mixin(value = RefitTransform.class, remap = false)
public class CharmEditorRefitMixin {

    @Inject(method = "getOpeningProgress()F", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tml$overrideCharmEditorOpeningProgress(CallbackInfoReturnable<Float> cir) {
        if (CharmEditorSession.isActive()) {
            cir.setReturnValue(CharmEditorSession.isOrbitMode() ? 1.0f : 0.0f);
        }
    }
}
