package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.charm.CharmRenderer;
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
 * Renders equipped weapon charms and dolls on vanilla or third-party TaCZ
 * {@link BedrockGunModel} instances that do not extend {@link TaczPolyMeshGunModel}.
 *
 * <p>Uses a zero-allocation {@link ThreadLocal} recursion depth counter across both the
 * 6-arg and 11-arg {@code render} overloads so the charm renders exactly once on the
 * outermost return.</p>
 */
@Mixin(value = BedrockGunModel.class, remap = false)
public class BedrockGunModelCharmMixin {

    private static final ThreadLocal<int[]> TML$CHARM_RENDER_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    @Inject(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("HEAD"),
            require = 0
    )
    private void tml$charmEnter6(
            PoseStack poseStack,
            ItemStack gunItem,
            ItemDisplayContext transformType,
            RenderType renderType,
            int light,
            int overlay,
            CallbackInfo ci
    ) {
        if (!((Object) this instanceof TaczPolyMeshGunModel)) {
            TML$CHARM_RENDER_DEPTH.get()[0]++;
        }
    }

    @Inject(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("RETURN"),
            require = 0
    )
    private void tml$charmExit6(
            PoseStack poseStack,
            ItemStack gunItem,
            ItemDisplayContext transformType,
            RenderType renderType,
            int light,
            int overlay,
            CallbackInfo ci
    ) {
        if (!((Object) this instanceof TaczPolyMeshGunModel)) {
            int[] depth = TML$CHARM_RENDER_DEPTH.get();
            if (--depth[0] <= 0) {
                depth[0] = 0;
                if (!com.example.taczmeshloader.tacz.ClassicSniperScopeManager.shouldHideGunInClassicAds(gunItem, transformType)) {
                    CharmRenderer.renderForBedrock(
                            (BedrockGunModel) (Object) this,
                            gunItem,
                            poseStack,
                            null,
                            transformType,
                            light,
                            overlay
                    );
                }
            }
        }
    }

    @Inject(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"),
            require = 0
    )
    private void tml$charmEnter11(
            PoseStack poseStack,
            ItemStack gunItem,
            ItemDisplayContext transformType,
            RenderType renderType,
            int light,
            int overlay,
            float red,
            float green,
            float blue,
            float alpha,
            MultiBufferSource buffers,
            CallbackInfo ci
    ) {
        if (!((Object) this instanceof TaczPolyMeshGunModel)) {
            TML$CHARM_RENDER_DEPTH.get()[0]++;
        }
    }

    @Inject(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("RETURN"),
            require = 0
    )
    private void tml$charmExit11(
            PoseStack poseStack,
            ItemStack gunItem,
            ItemDisplayContext transformType,
            RenderType renderType,
            int light,
            int overlay,
            float red,
            float green,
            float blue,
            float alpha,
            MultiBufferSource buffers,
            CallbackInfo ci
    ) {
        if (!((Object) this instanceof TaczPolyMeshGunModel)) {
            int[] depth = TML$CHARM_RENDER_DEPTH.get();
            if (--depth[0] <= 0) {
                depth[0] = 0;
                if (!com.example.taczmeshloader.tacz.ClassicSniperScopeManager.shouldHideGunInClassicAds(gunItem, transformType)) {
                    CharmRenderer.renderForBedrock(
                            (BedrockGunModel) (Object) this,
                            gunItem,
                            poseStack,
                            buffers,
                            transformType,
                            light,
                            overlay
                    );
                }
            }
        }
    }
}
