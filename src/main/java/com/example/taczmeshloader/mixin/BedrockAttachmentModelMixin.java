package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.tacz.TaczPolyMeshAttachmentModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.client.model.BedrockAttachmentModel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;

/**
 * Bridges TaCZ 1.2.0 BedrockAttachmentModel 9-arg render, 8-arg renderTempPart,
 * and captureLensBounds to TaczPolyMeshAttachmentModel.
 */
@Mixin(value = BedrockAttachmentModel.class, priority = 900, remap = false)
public class BedrockAttachmentModelMixin {

    private static Field polyMeshField;
    private static Field ocularBonesField;
    private static boolean reflectionFailed;

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$bridgeToPolyAttachmentRender(ItemStack attachmentItem, ItemStack currentGunItem,
                                                  PoseStack poseStack, ItemDisplayContext transformType,
                                                  RenderType renderType, int light, int overlay,
                                                  float limbSwing, MultiBufferSource bufferSource, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshAttachmentModel poly && MeshyBuffers.enterAttachmentBridgeIfRoot()) {
            try {
                poly.renderWithContext(attachmentItem, currentGunItem, poseStack, transformType, renderType, light, overlay, limbSwing, bufferSource);
            } finally {
                MeshyBuffers.popAttachmentBridge();
            }
            ci.cancel();
        }
    }

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("HEAD"), require = 0)
    private void tml$markBaseAttachmentRenderEnter(ItemStack attachmentItem, ItemStack currentGunItem,
                                                  PoseStack poseStack, ItemDisplayContext transformType,
                                                  RenderType renderType, int light, int overlay, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshAttachmentModel) {
            MeshyBuffers.pushAttachmentBridge();
        }
    }

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("RETURN"), require = 0)
    private void tml$markBaseAttachmentRenderExit(ItemStack attachmentItem, ItemStack currentGunItem,
                                                 PoseStack poseStack, ItemDisplayContext transformType,
                                                 RenderType renderType, int light, int overlay, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshAttachmentModel) {
            MeshyBuffers.popAttachmentBridge();
        }
    }

    @SuppressWarnings("target")
    @Inject(method = "renderTempPart(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IILjava/util/List;)V",
            at = @At("HEAD"), require = 0)
    private void meshyloader$renderOcularMeshLegacy(PoseStack poseStack, ItemDisplayContext transformType,
                                                    RenderType renderType, int light, int overlay,
                                                    List<BedrockPart> parts, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshAttachmentModel poly) {
            poly.renderStencilPartMesh(poseStack, transformType, parts, light, overlay);
        }
    }

    @Inject(method = "renderTempPart(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IILjava/util/List;FLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("TAIL"), require = 0)
    private void meshyloader$renderOcularMesh(PoseStack poseStack, ItemDisplayContext transformType,
                                              RenderType renderType, int light, int overlay,
                                              List<BedrockPart> parts, float scale,
                                              MultiBufferSource bufferSource, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshAttachmentModel poly) {
            poly.renderStencilPartMesh(poseStack, transformType, parts, light, overlay);
        }
    }

    @Inject(method = "captureLensBounds(Lcom/mojang/blaze3d/vertex/PoseStack;Ljava/util/List;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V",
            at = @At("TAIL"), require = 0)
    @SuppressWarnings("unchecked")
    private void tml$capturePolyOcularLensBounds(PoseStack poseStack, List<BedrockPart> path,
                                                 VertexConsumer consumer, CallbackInfo ci) {
        if (path == null || path.isEmpty() || !((Object) this instanceof TaczPolyMeshAttachmentModel poly)) {
            return;
        }
        String leafName = path.get(path.size() - 1).name;
        if (leafName == null || leafName.isEmpty() || reflectionFailed) {
            return;
        }
        try {
            if (polyMeshField == null) {
                Field pm = TaczPolyMeshAttachmentModel.class.getDeclaredField("polyMeshModel");
                pm.setAccessible(true);
                Field ob = TaczPolyMeshAttachmentModel.class.getDeclaredField("ocularPolyMeshBoneNames");
                ob.setAccessible(true);
                polyMeshField = pm;
                ocularBonesField = ob;
            }
            PolyMeshModel polyMesh = (PolyMeshModel) polyMeshField.get(poly);
            Set<String> ocularNames = (Set<String>) ocularBonesField.get(poly);
            if (polyMesh != null && ocularNames != null && ocularNames.contains(leafName)) {
                polyMesh.renderSubtreeForStencil(leafName, poseStack, consumer, 0, 0);
            }
        } catch (ReflectiveOperationException e) {
            reflectionFailed = true;
        }
    }
}
