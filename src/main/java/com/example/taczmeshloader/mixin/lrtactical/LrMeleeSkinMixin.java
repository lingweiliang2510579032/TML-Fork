package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.lrtactical.LrPolyMeshModel;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.PoseStack;
import me.xjqsh.lrtactical.client.renderer.model.CustomBedrockModel;
import me.xjqsh.lrtactical.client.resource.display.MeleeDisplayInstance;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Binds the actual rendered melee stack (including previews, drops, and per-skin slot icons).
 */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.client.renderer.item.MeleeItemRenderer", remap = false)
public class LrMeleeSkinMixin {

    @Inject(method = "getModel(Lnet/minecraft/world/item/ItemStack;)Lme/xjqsh/lrtactical/client/renderer/model/CustomBedrockModel;",
            at = @At("RETURN"), require = 0)
    private void tml$bindFirstPerson(ItemStack stack, CallbackInfoReturnable<CustomBedrockModel> cir) {
        if (cir.getReturnValue() instanceof LrPolyMeshModel model) {
            model.setSkinStack(stack);
        }
    }

    @Inject(method = "lambda$renderByItem$2", at = @At("HEAD"), require = 0)
    private void tml$bindItem(ItemDisplayContext context, PoseStack poses, MultiBufferSource buffers,
                              int light, int overlay, ItemStack stack, MeleeDisplayInstance display, CallbackInfo ci,
                              @Share("tml$meleeSlotStack") LocalRef<ItemStack> stackRef) {
        stackRef.set(stack);
        if (display.getModel() instanceof LrPolyMeshModel model) {
            model.setSkinStack(stack);
        }
    }

    @WrapOperation(
            method = "lambda$renderByItem$2",
            at = @At(
                    value = "INVOKE",
                    target = "Lme/xjqsh/lrtactical/client/resource/display/MeleeDisplayInstance;getSlotTexture()Lnet/minecraft/resources/ResourceLocation;"
            ),
            require = 0
    )
    private ResourceLocation tml$overrideMeleeSlotTexture(
            MeleeDisplayInstance instance,
            Operation<ResourceLocation> original,
            @Share("tml$meleeSlotStack") LocalRef<ItemStack> stackRef
    ) {
        ResourceLocation override = GunSkinCatalog.skinSlotForStack(stackRef.get());
        if (override != null && GunSkinCatalog.clientResourceExists(override)) {
            return override;
        }
        return original.call(instance);
    }
}
