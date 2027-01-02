package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.BedrockGunModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Bridges TaCZ 1.2.0 11-arg render to TaczPolyMeshGunModel and injects before scope stencil clear
 * across both TaCZ 1.1.x (6-arg render) and TaCZ 1.2.0+ (11-arg render).
 */
@Mixin(value = BedrockGunModel.class, remap = false)
public class BedrockGunModelStencilMixin {

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$bridgeToPolyGunRender(PoseStack poseStack, ItemStack stack,
                                            ItemDisplayContext context, RenderType renderType,
                                            int light, int overlay,
                                            float r, float g, float b, float a,
                                            MultiBufferSource bufferSource, CallbackInfo ci) {
        com.example.taczmeshloader.tacz.ClassicSniperScopeManager.pushLocalFirstPersonGunContext(stack, context);
        if ((Object) this instanceof TaczPolyMeshGunModel mesh && MeshyBuffers.enterGunBridgeIfRoot()) {
            try {
                mesh.render(poseStack, stack, context, renderType, light, overlay);
            } finally {
                MeshyBuffers.popGunBridge();
                com.example.taczmeshloader.tacz.ClassicSniperScopeManager.popLocalFirstPersonGunContext(stack, context);
            }
            ci.cancel();
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("RETURN"), require = 0)
    private void tml$popClassicGunCtx11(PoseStack poseStack, ItemStack stack,
                                        ItemDisplayContext context, RenderType renderType,
                                        int light, int overlay,
                                        float r, float g, float b, float a,
                                        MultiBufferSource bufferSource, CallbackInfo ci) {
        com.example.taczmeshloader.tacz.ClassicSniperScopeManager.popLocalFirstPersonGunContext(stack, context);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At(value = "INVOKE",
                    target = "Lcom/tacz/guns/client/model/BedrockAnimatedModel;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V"),
            cancellable = true,
            require = 0)
    private void tml$hideGunBodyInClassicScopeAds11(PoseStack poseStack, ItemStack stack,
                                                    ItemDisplayContext context, RenderType renderType,
                                                    int light, int overlay,
                                                    float r, float g, float b, float a,
                                                    MultiBufferSource bufferSource, CallbackInfo ci) {
        if (com.example.taczmeshloader.tacz.ClassicSniperScopeManager.shouldHideGunInClassicAds(stack, context)) {
            com.mojang.blaze3d.systems.RenderSystem.stencilFunc(org.lwjgl.opengl.GL11.GL_ALWAYS, 0, 0xFF);
            com.tacz.guns.util.RenderHelper.disableItemEntityStencilTest();
            com.mojang.blaze3d.systems.RenderSystem.clearStencil(0);
            com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_STENCIL_BUFFER_BIT, net.minecraft.client.Minecraft.ON_OSX);
            ci.cancel();
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("HEAD"), require = 0)
    private void tml$markBaseGunRenderEnter(PoseStack poseStack, ItemStack stack,
                                            ItemDisplayContext context, RenderType renderType,
                                            int light, int overlay, CallbackInfo ci) {
        com.example.taczmeshloader.tacz.ClassicSniperScopeManager.pushLocalFirstPersonGunContext(stack, context);
        if ((Object) this instanceof TaczPolyMeshGunModel) {
            MeshyBuffers.pushGunBridge();
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("RETURN"), require = 0)
    private void tml$markBaseGunRenderExit(PoseStack poseStack, ItemStack stack,
                                           ItemDisplayContext context, RenderType renderType,
                                           int light, int overlay, CallbackInfo ci) {
        com.example.taczmeshloader.tacz.ClassicSniperScopeManager.popLocalFirstPersonGunContext(stack, context);
        if ((Object) this instanceof TaczPolyMeshGunModel) {
            com.example.taczmeshloader.render.FramebufferCompatLayer.syncIrisDepthFormatIfMainStencilChanged();
            MeshyBuffers.popGunBridge();
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At(value = "INVOKE",
                    target = "Lcom/tacz/guns/util/RenderHelper;disableItemEntityStencilTest()V",
                    shift = At.Shift.BEFORE),
            require = 0)
    private void tml$renderMeshBeforeScopeStencilClearLegacy(PoseStack poseStack, ItemStack stack,
                                                            ItemDisplayContext context, RenderType renderType,
                                                            int light, int overlay, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshGunModel mesh) {
            com.example.taczmeshloader.render.FramebufferCompatLayer.syncIrisDepthFormatIfMainStencilChanged();
            mesh.renderMeshBeforeStencilClear(poseStack, stack, context, light, overlay);
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At(value = "INVOKE",
                    target = "Lcom/tacz/guns/util/RenderHelper;disableItemEntityStencilTest()V",
                    shift = At.Shift.BEFORE),
            require = 0)
    private void tml$renderMeshBeforeScopeStencilClear(PoseStack poseStack, ItemStack stack,
                                                      ItemDisplayContext context, RenderType renderType,
                                                      int light, int overlay,
                                                      float r, float g, float b, float a,
                                                      MultiBufferSource bufferSource, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshGunModel mesh) {
            com.example.taczmeshloader.render.FramebufferCompatLayer.syncIrisDepthFormatIfMainStencilChanged();
            mesh.renderMeshBeforeStencilClear(poseStack, stack, context, light, overlay);
        }
    }
}
