package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.AddonGunDisplayRouter;
import com.example.taczmeshloader.client.TmlSkinAddonRegistry;
import com.tacz.guns.client.renderer.item.AnimateGeoItemRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Objects;

/**
 * Lets SimpleBedrockModel's {@code FirstPersonRenderHandler} detect when an external
 * {@code tml_skin_addons} {@code "display"} override changes on an item stack (including
 * in-place {@code MeshSkin} updates), cleanly running the native {@code tryExit -> tryInit}
 * state machine transition without getter side effects.
 */
@Mixin(value = AnimateGeoItemRenderer.class, remap = false)
public abstract class AnimateGeoItemRendererAddonMixin {

    @Inject(method = "isSameItem", at = @At("RETURN"), cancellable = true)
    private void taczmeshloader$differentiateAddonDisplay(
            ItemStack left,
            ItemStack right,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!cir.getReturnValueZ() || !TmlSkinAddonRegistry.hasDisplayOverrides()) {
            return;
        }
        ResourceLocation dispL = AddonGunDisplayRouter.resolveOverrideId(left);
        ResourceLocation dispR = AddonGunDisplayRouter.resolveOverrideId(right);
        if (!Objects.equals(dispL, dispR)) {
            cir.setReturnValue(Boolean.FALSE);
        }
    }
}
