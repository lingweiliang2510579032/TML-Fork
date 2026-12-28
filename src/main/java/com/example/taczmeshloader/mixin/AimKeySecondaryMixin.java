package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.SecondaryFireClient;
import com.example.taczmeshloader.gunext.GunExtConfig;
import com.example.taczmeshloader.network.SecondaryFirePolicy;
import com.tacz.guns.client.input.AimKey;
import com.tacz.guns.util.InputExtraCheck;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.InputEvent;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=AimKey.class,remap=false,priority=1100)
public abstract class AimKeySecondaryMixin {
    @SuppressWarnings("target")
    @Inject(method="onAimPress(Lnet/minecraftforge/client/event/InputEvent$MouseButton$Post;)V",
            at=@At("HEAD"),cancellable=true,require=0)
    private static void tml$secondaryPressLegacy(InputEvent.MouseButton.Post event,CallbackInfo ci) {
        if(!InputExtraCheck.isInGame() || !AimKey.AIM_KEY.matchesMouse(event.getButton())) return;
        var player=Minecraft.getInstance().player;
        var stack = player.getMainHandItem();
        if(player==null || player.isSpectator() || !(SecondaryFirePolicy.disableAds(stack) || GunExtConfig.shouldDisableAds(stack))) return;
        if(event.getAction()==GLFW.GLFW_PRESS && SecondaryFirePolicy.count(stack)>0)
            SecondaryFireClient.press(player);
        ci.cancel();
    }

    @Inject(method="onAimPress()Z",
            at=@At("HEAD"),cancellable=true,require=0)
    private static void tml$secondaryPress(CallbackInfoReturnable<Boolean> cir) {
        if(!InputExtraCheck.isInGame()) return;
        var player=Minecraft.getInstance().player;
        var stack = player.getMainHandItem();
        if(player==null || player.isSpectator() || !(SecondaryFirePolicy.disableAds(stack) || GunExtConfig.shouldDisableAds(stack))) return;
        if(SecondaryFirePolicy.count(stack)>0)
            SecondaryFireClient.press(player);
        cir.setReturnValue(false);
    }
}
