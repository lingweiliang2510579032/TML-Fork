package com.example.taczmeshloader.mixin.scorpion;

import com.example.taczmeshloader.nzmfx.NzmScorpionFx;
import com.example.taczmeshloader.scorpion.NativeProjectileOrigin;
import com.example.taczmeshloader.scorpion.NativeProjectileOrigins;
import com.tacz.guns.entity.EntityKineticBullet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/** Client-only dual-color tracer override for dual-wield Scorpion bullets, cached once per bullet entity. */
@Mixin(value = EntityKineticBullet.class, remap = false)
public abstract class ScorpionBulletTracerColorMixin {
    @Unique
    private Optional<float[]> tml$cachedDualTracerColor;

    @Inject(method = "getTracerColorOverride", at = @At("HEAD"), cancellable = true)
    private void tml$dualTracerColorOverride(CallbackInfoReturnable<Optional<float[]>> cir) {
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!self.level().isClientSide) return;
        if (tml$cachedDualTracerColor == null) {
            NativeProjectileOrigin origin = NativeProjectileOrigins.get(self);
            Optional<float[]> resolved = NzmScorpionFx.resolveTracerColor(origin);
            tml$cachedDualTracerColor = resolved != null ? resolved : Optional.empty();
        }
        if (tml$cachedDualTracerColor.isPresent()) {
            cir.setReturnValue(tml$cachedDualTracerColor);
        }
    }
}
