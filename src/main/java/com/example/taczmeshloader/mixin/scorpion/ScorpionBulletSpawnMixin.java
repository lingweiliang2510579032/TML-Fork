package com.example.taczmeshloader.mixin.scorpion;

import com.example.taczmeshloader.scorpion.NativeProjectileOrigin;
import com.example.taczmeshloader.scorpion.NativeProjectileOrigins;
import com.tacz.guns.entity.EntityKineticBullet;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import com.example.taczmeshloader.scorpion.NativeProjectileOriginAccess;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Protocol 6: every TaCZ projectile has an explicit presence byte, independent of current gun eligibility. */
@Mixin(value = EntityKineticBullet.class, remap = false)
public abstract class ScorpionBulletSpawnMixin implements NativeProjectileOriginAccess {
    @Unique private NativeProjectileOrigin tml$projectileOrigin;
    @Override public NativeProjectileOrigin tml$getProjectileOrigin() { return tml$projectileOrigin; }
    @Override public void tml$setProjectileOrigin(NativeProjectileOrigin origin) { tml$projectileOrigin = origin; }
    @Inject(method = "writeSpawnData", at = @At("TAIL"))
    private void tml$writeSide(RegistryFriendlyByteBuf buffer, CallbackInfo ci) {
        NativeProjectileOrigin.write(NativeProjectileOrigins.get((EntityKineticBullet) (Object) this), buffer);
    }
    @Inject(method = "readSpawnData", at = @At("TAIL"))
    private void tml$readSide(RegistryFriendlyByteBuf buffer, CallbackInfo ci) {
        NativeProjectileOrigins.set((EntityKineticBullet) (Object) this, NativeProjectileOrigin.read(buffer));
    }
}
