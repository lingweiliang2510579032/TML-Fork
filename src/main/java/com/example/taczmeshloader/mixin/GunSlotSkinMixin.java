package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.renderer.item.GunItemRendererWrapper;
import com.tacz.guns.client.resource.GunDisplayInstance;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Switches gun GUI slot icons dynamically when a skin declares {@code extras.skins[].slot}.
 */
@Mixin(value = GunItemRendererWrapper.class, remap = false)
public abstract class GunSlotSkinMixin {

    @Inject(method = "lambda$renderByItem$6", at = @At("HEAD"), require = 0)
    private static void tml$captureGunSlotStack(
            ItemDisplayContext transformType,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int packedLight,
            int packedOverlay,
            ItemStack stack,
            GunDisplayInstance display,
            CallbackInfo ci,
            @Share("tml$gunSlotStack") LocalRef<ItemStack> stackRef
    ) {
        stackRef.set(stack);
    }

    @WrapOperation(
            method = "lambda$renderByItem$6",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/tacz/guns/client/resource/GunDisplayInstance;getSlotTexture()Lnet/minecraft/resources/ResourceLocation;"
            ),
            require = 0
    )
    private static ResourceLocation tml$overrideGunSlotTexture(
            GunDisplayInstance instance,
            Operation<ResourceLocation> original,
            @Share("tml$gunSlotStack") LocalRef<ItemStack> stackRef
    ) {
        ResourceLocation override = GunSkinCatalog.skinSlotForStack(stackRef.get());
        if (override != null && GunSkinCatalog.clientResourceExists(override)) {
            return override;
        }
        return original.call(instance);
    }
}
