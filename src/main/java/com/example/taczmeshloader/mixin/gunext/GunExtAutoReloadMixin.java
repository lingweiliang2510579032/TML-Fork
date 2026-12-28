package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.tacz.guns.client.input.ReloadKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents TaCZ client AUTO_RELOAD from automatically consuming reserve ammo on
 * {@code tml_auto_recharge} weapons configured with {@code disable_auto_reload: true},
 * while preserving manual R-key reloads when {@code disable_manual_reload: false}.
 */
@Mixin(value = ReloadKey.class, remap = false)
public abstract class GunExtAutoReloadMixin {

    @Inject(method = "autoReload", at = @At("HEAD"), cancellable = true)
    private static void tml$blockAutoReloadWhenConfigured(PlayerTickEvent.Pre event, CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        ItemStack stack = player.getMainHandItem();
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg != null && cfg.autoRecharge != null && cfg.autoRecharge.disableAutoReload) {
            ci.cancel();
        }
    }
}
