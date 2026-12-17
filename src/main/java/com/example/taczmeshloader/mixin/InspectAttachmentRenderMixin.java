package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.tacz.InspectAttachmentPolicy;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.model.BedrockGunModel;
import com.tacz.guns.client.model.functional.AttachmentRender;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AttachmentRender.class, remap = false)
public abstract class InspectAttachmentRenderMixin {

    @Shadow
    private BedrockGunModel bedrockGunModel;

    @Shadow
    private AttachmentType type;

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/item/ItemDisplayContext;II)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$hideInspectAttachment(PoseStack poseStack, VertexConsumer consumer,
                                           ItemDisplayContext transformType, int light, int overlay, CallbackInfo ci) {
        if (InspectAttachmentPolicy.hide(this.bedrockGunModel, this.type, transformType)) {
            ci.cancel();
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/item/ItemDisplayContext;IILnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$hideInspectAttachmentBuffered(PoseStack poseStack, VertexConsumer consumer,
                                                   ItemDisplayContext transformType, int light, int overlay,
                                                   MultiBufferSource bufferSource, CallbackInfo ci) {
        if (InspectAttachmentPolicy.hide(this.bedrockGunModel, this.type, transformType)) {
            ci.cancel();
        }
    }
}
