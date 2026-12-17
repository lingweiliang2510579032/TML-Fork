package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.SecondaryFireClient;
import com.example.taczmeshloader.network.SecondaryFirePolicy;
import com.tacz.guns.client.input.AimKey;
import com.tacz.guns.util.InputExtraCheck;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = AimKey.class, remap = false, priority = 1100)
public abstract class AimKeySecondaryMixin {
    @Inject(method = "onAimPress()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tml$secondaryPress(CallbackInfoReturnable<Boolean> cir) {
        if (!InputExtraCheck.isInGame()) return;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || player.isSpectator()) return;
        ItemStack stack = player.getMainHandItem();
        if (!SecondaryFirePolicy.disableAds(stack)) return;
        if (SecondaryFirePolicy.count(stack) > 0) {
            SecondaryFireClient.press(player);
        }
        cir.setReturnValue(false);
    }
}
