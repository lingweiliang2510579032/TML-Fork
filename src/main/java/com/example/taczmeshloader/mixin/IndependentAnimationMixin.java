package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.render.FxIndependentAnimation;
import com.example.taczmeshloader.render.FxParticles;
import com.example.taczmeshloader.tacz.GunConfig;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces only the configured local tracks, before every mesh/capture pass. */
@Mixin(value = TaczPolyMeshGunModel.class, remap = false)
public abstract class IndependentAnimationMixin {
    @Shadow private static volatile TaczPolyMeshGunModel LAST_LOCAL_FP_MODEL;
    @Unique private FxIndependentAnimation tml$independentClip;
    @Unique private FxIndependentAnimation.Binding tml$independentBinding;

    @Inject(method = "applyGunConfig", at = @At("TAIL"))
    private void tml$configureIndependent(GunConfig config, CallbackInfo ci) {
        FxParticles.invalidateIndependentAnimation((TaczPolyMeshGunModel)(Object)this);
        tml$independentClip = config == null ? null : config.independentAnimation;
        tml$independentBinding = null;
    }

    @Inject(method = "render", at = @At(value = "FIELD",
            target = "Lcom/example/taczmeshloader/tacz/TaczPolyMeshGunModel;lastSkinStack:Lnet/minecraft/world/item/ItemStack;",
            opcode = 181, shift = At.Shift.AFTER))
    private void tml$applyIndependent(PoseStack pose, ItemStack stack, ItemDisplayContext context,
                                    RenderType type, int light, int overlay, CallbackInfo ci) {
        if (tml$independentClip == null || !context.firstPerson()) return;
        TaczPolyMeshGunModel model = (TaczPolyMeshGunModel)(Object)this;
        double time = FxParticles.independentAnimationTime(model);
        if (!Double.isFinite(time)) return;
        LAST_LOCAL_FP_MODEL = model;
        if (tml$independentBinding == null) tml$independentBinding = tml$independentClip.bind(model);
        tml$independentBinding.apply(time);
    }
}
