package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.lrtactical.LrPolyMeshModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.BedrockAnimatedModel;
import me.xjqsh.lrtactical.client.resource.display.ThrowableDisplayInstance;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.client.renderer.item.ThrowableItemRendererWrapper", remap = false)
public class LrThrowableSkinMixin {
    @Inject(method = "getModel(Lnet/minecraft/world/item/ItemStack;)Lcom/tacz/guns/client/model/BedrockAnimatedModel;",
            at = @At("RETURN"), require = 1)
    private void tml$bindFirstPerson(ItemStack stack, CallbackInfoReturnable<BedrockAnimatedModel> cir) {
        if (cir.getReturnValue() instanceof LrPolyMeshModel model) model.setSkinStack(stack);
    }

    @Inject(method = "lambda$renderByItem$1", at = @At("HEAD"), require = 1)
    private void tml$bindItem(ItemDisplayContext context, PoseStack poses, MultiBufferSource buffers,
                              int light, int overlay, ItemStack stack, ThrowableDisplayInstance display, CallbackInfo ci) {
        if (display.getModel() instanceof LrPolyMeshModel model) model.setSkinStack(stack);
    }
}
