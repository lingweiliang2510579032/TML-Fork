package com.example.taczmeshloader.mixin.draw;

import com.example.taczmeshloader.draw.client.DrawProfileClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tacz.guns.client.animation.statemachine.ItemAnimationStateContext;
import com.tacz.guns.client.renderer.item.AnimateGeoItemRenderer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AnimateGeoItemRenderer.class, remap = false)
public abstract class DrawInitGateMixin {
    @Inject(method = "tryInit", at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$gate(ItemStack s, Player p, float t, CallbackInfo ci) {
        if (!DrawProfileClient.init((AnimateGeoItemRenderer<?, ?>) (Object) this, s, p)) ci.cancel();
    }

    @WrapOperation(
            method = "tryInit",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/tacz/guns/client/renderer/item/AnimateGeoItemRenderer;initContext(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/player/Player;F)Lcom/tacz/guns/client/animation/statemachine/ItemAnimationStateContext;"
            ),
            require = 0
    )
    private ItemAnimationStateContext tml$bind(AnimateGeoItemRenderer<?, ?> r, ItemStack s, Player p, float t,
                                               Operation<ItemAnimationStateContext> original) {
        var c = original.call(r, s, p, t);
        DrawProfileClient.context(c, s, p, r);
        return c;
    }
}
