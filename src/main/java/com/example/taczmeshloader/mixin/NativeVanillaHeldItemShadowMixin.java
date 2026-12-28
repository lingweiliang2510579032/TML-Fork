package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.nzmrender.material.NativeShadowGpuRoute;
import com.example.taczmeshloader.render.OculusStateGuard;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Opens NativeShadowGpuRoute source scope for vanilla player models during Oculus shadow pass. */
@OnlyIn(Dist.CLIENT)
@Mixin(ItemInHandLayer.class)
public abstract class NativeVanillaHeldItemShadowMixin {
    @WrapOperation(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/LivingEntity;FFFFFF)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/layers/ItemInHandLayer;renderArmWithItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"
            )
    )
    private void tml$openShadowGpuSource(ItemInHandLayer<?, ?> instance, LivingEntity entity, ItemStack stack,
                                         ItemDisplayContext context, HumanoidArm arm, PoseStack pose,
                                         MultiBufferSource buffers, int light, Operation<Void> original) {
        if (entity instanceof Player player && OculusStateGuard.isShadowPass()) {
            try (NativeShadowGpuRoute.Source shadowSource = NativeShadowGpuRoute.source(buffers, player)) {
                original.call(instance, entity, stack, context, arm, pose, buffers, light);
            }
            return;
        }
        original.call(instance, entity, stack, context, arm, pose, buffers, light);
    }
}
