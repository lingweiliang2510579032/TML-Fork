package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.tacz.guns.client.gui.overlay.GunHudOverlay;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hides TaCZ's default magazine/reserve HUD while holding a data-driven charge weapon so
 * {@code ChargeWeaponHudOverlay} can render a clean active-arrow readout.
 */
@Mixin(value = GunHudOverlay.class, remap = false)
public abstract class ChargeGunHudMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void tml$hideMagazineHudForChargeWeapon(GuiGraphics guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (ChargeWeaponClient.isActive()) {
            ci.cancel();
        }
    }
}
