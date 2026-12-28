package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.charm.CharmEditorSession;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.event.FirstPersonRenderGunEvent;
import com.tacz.guns.client.model.BedrockGunModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies free 360-degree orbit, pan, and zoom camera transforms on top of TaCZ's
 * first-person gun positioning while the 3D charm editor is in orbit mode.
 */
@Mixin(value = FirstPersonRenderGunEvent.class, remap = false)
public class CharmEditorCameraMixin {

    @Inject(
            method = "applyFirstPersonGunTransform(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/tacz/guns/client/model/BedrockGunModel;F)V",
            at = @At("RETURN"),
            require = 0
    )
    private static void tml$applyCharmEditorOrbit(
            LocalPlayer player,
            ItemStack gunItemStack,
            PoseStack poseStack,
            BedrockGunModel model,
            float partialTicks,
            CallbackInfo ci
    ) {
        if (CharmEditorSession.isOrbitMode()) {
            CharmEditorSession.applyFreeOrbitTransform(poseStack);
        }
    }
}
