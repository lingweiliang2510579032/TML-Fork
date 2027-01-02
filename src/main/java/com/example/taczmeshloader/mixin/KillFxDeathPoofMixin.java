package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.killfx.KillFxWorldRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses vanilla death {@code POOF} particles on the client for entities covered by a
 * KillFX instance with {@code victim_effect.suppress_vanilla_corpse == true}.
 */
@Mixin(LivingEntity.class)
public abstract class KillFxDeathPoofMixin {

    @Inject(method = "makePoofParticles", at = @At("HEAD"), cancellable = true)
    private void taczmeshloader$suppressKillFxDeathPoof(CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!self.level().isClientSide()) {
            return;
        }
        if (KillFxWorldRenderer.INSTANCE.shouldSuppressVanillaDeathPoof(self.getId())) {
            ci.cancel();
        }
    }
}
