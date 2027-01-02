package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.AddonGunDisplayRouter;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.client.resource.GunDisplayInstance;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

@Mixin(value = TimelessAPI.class, remap = false)
public abstract class TimelessApiAddonDisplayMixin {

    @Inject(
            method = "getGunDisplay(Lnet/minecraft/world/item/ItemStack;)Ljava/util/Optional;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tml$routeAddonSkinDisplay(ItemStack stack, CallbackInfoReturnable<Optional<GunDisplayInstance>> cir) {
        Optional<GunDisplayInstance> override = AddonGunDisplayRouter.resolveOverride(stack);
        if (override != null) {
            cir.setReturnValue(override);
        }
    }
}
