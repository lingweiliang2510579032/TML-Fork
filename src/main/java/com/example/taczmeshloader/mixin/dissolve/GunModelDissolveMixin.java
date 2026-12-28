package com.example.taczmeshloader.mixin.dissolve;

import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.render.dissolve.GunConfigDissolveAccess;
import com.example.taczmeshloader.render.dissolve.MeshDissolveConfig;
import com.example.taczmeshloader.render.dissolve.MeshDissolveContext;
import com.example.taczmeshloader.render.dissolve.PolyMeshDissolveAccess;
import com.example.taczmeshloader.tacz.GunConfig;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Binds {@link MeshDissolveConfig} onto gun models and drives per-frame dissolve context. */
@Mixin(value = TaczPolyMeshGunModel.class, remap = false)
public abstract class GunModelDissolveMixin {

    @Shadow(remap = false)
    private PolyMeshModel polyMeshModel;

    @Shadow(remap = false)
    private String activeSkinId(ItemStack stack) {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    public abstract float getInspectProgressSeconds(ItemStack stack);

    @Unique
    private boolean tml$pushedFpContext = false;

    @Inject(method = "applyGunConfig(Lcom/example/taczmeshloader/tacz/GunConfig;)V", at = @At("RETURN"), remap = false)
    private void tml$bindDissolveConfig(GunConfig config, CallbackInfo ci) {
        if (this.polyMeshModel != null) {
            MeshDissolveConfig cfg = config != null
                    ? ((GunConfigDissolveAccess) (Object) config).tml$getDissolveConfig()
                    : null;
            ((PolyMeshDissolveAccess) (Object) this.polyMeshModel).tml$setDissolveConfig(cfg);
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V", at = @At("HEAD"), remap = false)
    private void tml$beginGunDissolve(
            PoseStack poseStack,
            ItemStack stack,
            ItemDisplayContext displayContext,
            RenderType renderType,
            int packedLight,
            int packedOverlay,
            CallbackInfo ci
    ) {
        boolean fp = displayContext != null
                && displayContext.firstPerson()
                && !ScreenRenderTracker.isRenderingScreen();
        String skin = (stack != null && !stack.isEmpty()) ? activeSkinId(stack) : "base";
        boolean interrupted = !fp || MeshDissolveContext.isInspectInterrupted(stack);
        float inspectSec = interrupted ? -1.0f : getInspectProgressSeconds(stack);
        if (inspectSec < 0.0f && (MeshDissolveContext.getActiveDissolveProgress() > 0.0f || interrupted)) {
            MeshDissolveContext.clearActiveDissolve();
        }

        if (fp && !MeshDissolveContext.isGloballyInterrupted()) {
            MeshDissolveContext.pushFpGun(stack, inspectSec, skin);
            this.tml$pushedFpContext = true;
        } else {
            this.tml$pushedFpContext = false;
        }

        if (this.polyMeshModel != null) {
            ((PolyMeshDissolveAccess) (Object) this.polyMeshModel).tml$beginFrame(
                    fp && !MeshDissolveContext.isGloballyInterrupted(),
                    inspectSec,
                    skin
            );
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V", at = @At("RETURN"), remap = false)
    private void tml$endGunDissolve(
            PoseStack poseStack,
            ItemStack stack,
            ItemDisplayContext displayContext,
            RenderType renderType,
            int packedLight,
            int packedOverlay,
            CallbackInfo ci
    ) {
        if (this.polyMeshModel != null) {
            ((PolyMeshDissolveAccess) (Object) this.polyMeshModel).tml$endFrame();
        }
        if (this.tml$pushedFpContext) {
            this.tml$pushedFpContext = false;
            MeshDissolveContext.popFpGunIfActive();
        }
    }
}
