package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.example.taczmeshloader.gunext.GunExtNetwork;
import com.tacz.guns.client.gameplay.LocalPlayerFireSelect;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Routes TaCZ FireSelectKey (default {@code G}) to {@code GunExtNetwork} mode switching
 * when the held gun declares {@code tml_mode_switch}.
 */
@Mixin(value = LocalPlayerFireSelect.class, remap = false)
public abstract class GunExtFireSelectClientMixin {

    @Shadow @Final private LocalPlayer player;

    @Inject(method = "fireSelect", at = @At("HEAD"), cancellable = true)
    private void tml$routeModeSwitch(CallbackInfo ci) {
        if (player == null) return;
        GunExtConfig cfg = GunExtConfig.of(player.getMainHandItem());
        if (cfg != null && cfg.modeSwitch != null && cfg.modeSwitch.nextId != null) {
            GunExtNetwork.sendModeSwitchRequest();
            ci.cancel();
        }
    }
}
