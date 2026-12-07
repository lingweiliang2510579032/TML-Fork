package com.example.taczmeshloader.mixin.dissolve;

import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.render.dissolve.MeshDissolveConfig;
import com.example.taczmeshloader.render.dissolve.MeshDissolveContext;
import com.example.taczmeshloader.render.dissolve.PolyMeshDissolveAccess;
import com.example.taczmeshloader.tacz.TaczPolyMeshAttachmentModel;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Loads {@code extras.dissolve} for attachment models and syncs them with parent gun inspect progress. */
@Mixin(value = TaczPolyMeshAttachmentModel.class, remap = false)
public class AttachmentModelDissolveMixin {

    @Shadow(remap = false)
    private PolyMeshModel polyMeshModel;

    @Shadow(remap = false)
    private boolean adsCompositing;

    @Shadow(remap = false)
    private String curSkinId;

    @Inject(method = "loadPolyMesh(Lnet/minecraft/resources/ResourceLocation;)V", at = @At("RETURN"), remap = false)
    private void tml$loadAttachmentDissolve(ResourceLocation geoLoc, CallbackInfo ci) {
        if (this.polyMeshModel == null || geoLoc == null) {
            return;
        }
        MeshDissolveConfig cfg = null;
        try {
            Optional<Resource> resOpt = Minecraft.getInstance().getResourceManager().getResource(geoLoc);
            if (resOpt.isPresent()) {
                try (InputStreamReader reader = new InputStreamReader(resOpt.get().open(), StandardCharsets.UTF_8)) {
                    JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                    cfg = MeshDissolveConfig.fromGeo(root);
                }
            }
        } catch (Throwable ignored) {
        }
        ((PolyMeshDissolveAccess) (Object) this.polyMeshModel).tml$setDissolveConfig(cfg);
    }

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V", at = @At("HEAD"), remap = false)
    private void tml$beginAttachmentDissolve(
            ItemStack attachmentStack,
            ItemStack gunStack,
            PoseStack poseStack,
            ItemDisplayContext displayContext,
            RenderType renderType,
            int packedLight,
            int packedOverlay,
            CallbackInfo ci
    ) {
        if (this.polyMeshModel == null) {
            return;
        }
        boolean fp = displayContext != null
                && displayContext.firstPerson()
                && !this.adsCompositing
                && !ScreenRenderTracker.isRenderingScreen()
                && !MeshDissolveContext.isGloballyInterrupted()
                && MeshDissolveContext.hasActiveFpGun();
        float inspectSec = fp ? MeshDissolveContext.getInspectSeconds() : -1.0f;
        String skin = (this.curSkinId != null && !this.curSkinId.isEmpty())
                ? this.curSkinId
                : MeshDissolveContext.getSkinId();
        ((PolyMeshDissolveAccess) (Object) this.polyMeshModel).tml$beginFrame(fp, inspectSec, skin);
    }

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V", at = @At("RETURN"), remap = false)
    private void tml$endAttachmentDissolve(
            ItemStack attachmentStack,
            ItemStack gunStack,
            PoseStack poseStack,
            ItemDisplayContext displayContext,
            RenderType renderType,
            int packedLight,
            int packedOverlay,
            CallbackInfo ci
    ) {
        if (this.polyMeshModel != null) {
            ((PolyMeshDissolveAccess) (Object) this.polyMeshModel).tml$endFrame();
        }
    }
}
