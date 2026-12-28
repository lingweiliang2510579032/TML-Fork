package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.network.SecondaryFirePolicy;
import com.tacz.guns.client.gameplay.LocalPlayerAim;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.network.message.ClientMessagePlayerAim;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LocalPlayerAim.class, remap = false)
public abstract class AimSecondaryMixin {
    @Shadow @Final private LocalPlayerDataHolder data;
    @Shadow @Final private LocalPlayer player;

    @Inject(method = {"aim", "tickAimingProgress"}, at = @At("HEAD"), cancellable = true, require = 1)
    private void tml$disableAds(CallbackInfo ci) {
        ItemStack stack = player.getMainHandItem();
        if (!SecondaryFirePolicy.disableAds(stack)) return;
        boolean old = data.clientIsAiming;
        data.clientIsAiming = false;
        data.clientAimingProgress = 0;
        LocalPlayerDataHolder.oldAimingProgress = 0;
        if (old) {
            PacketDistributor.sendToServer(new ClientMessagePlayerAim(false));
        }
        ci.cancel();
    }
}
