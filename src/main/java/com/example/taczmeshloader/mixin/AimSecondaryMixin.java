package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.example.taczmeshloader.network.SecondaryFirePolicy;
import com.tacz.guns.client.gameplay.LocalPlayerAim;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.ClientMessagePlayerAim;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=LocalPlayerAim.class,remap=false)
public abstract class AimSecondaryMixin {
    @Shadow @Final private LocalPlayerDataHolder data;
    @Shadow @Final private LocalPlayer player;
    @Inject(method={"aim","tickAimingProgress"},at=@At("HEAD"),cancellable=true,require=1)
    private void tml$disableAds(CallbackInfo ci) {
        var stack = player.getMainHandItem();
        if(!(SecondaryFirePolicy.disableAds(stack) || GunExtConfig.shouldDisableAds(stack))) return;
        boolean old=data.clientIsAiming;
        data.clientIsAiming=false; data.clientAimingProgress=0;
        LocalPlayerDataHolder.oldAimingProgress=0;
        if(old) NetworkHandler.CHANNEL.sendToServer(new ClientMessagePlayerAim(false));
        ci.cancel();
    }
}
