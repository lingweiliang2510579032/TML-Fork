package com.example.taczmeshloader.mixin.dissolve;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.core.PolyMesh;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.render.dissolve.MeshDissolveConfig;
import com.example.taczmeshloader.render.dissolve.MeshDissolveContext;
import com.example.taczmeshloader.render.dissolve.MeshDissolveRenderer;
import com.example.taczmeshloader.render.dissolve.PolyMeshDissolveAccess;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Intercepts {@link PolyMeshModel} bone rendering paths (VBO, consumer, and per-bone texture
 * subsets) to apply configured GPU dissolve effects and depth pre-passes.
 */
@Mixin(value = PolyMeshModel.class, remap = false)
public abstract class PolyMeshModelDissolveMixin implements PolyMeshDissolveAccess {

    @Shadow(remap = false)
    public abstract Map<String, String> getBoneTextures(String skinId);

    @Shadow(remap = false)
    public abstract boolean isGlowBone(String boneName);

    @Shadow(remap = false)
    private int applyLightLimit(int packedLight) {
        throw new AssertionError();
    }

    @Unique
    private MeshDissolveConfig tml$dissolveConfig;

    @Unique
    private boolean tml$fpActive = false;

    @Unique
    private float tml$inspectSeconds = -1.0f;

    @Unique
    private String tml$skinId = "base";

    @Unique
    private boolean tml$hasActiveLayer = false;

    @Unique
    private ResourceLocation tml$cutoutTexture = null;

    @Unique
    private int tml$cutoutQuantizedLight = 0;

    @Unique
    private boolean tml$translucentPass = false;

    @Unique
    private final Deque<String> tml$boneStack = new ArrayDeque<>();

    @Unique
    private final Deque<Map<String, ResourceLocation>> tml$subsetTexStack = new ArrayDeque<>();

    @Unique
    private String tml$cachedBoneTexSkin = null;

    @Unique
    private Map<String, ResourceLocation> tml$cachedBoneTexMap = null;

    @Override
    public void tml$setDissolveConfig(MeshDissolveConfig config) {
        this.tml$dissolveConfig = config;
        this.tml$cachedBoneTexSkin = null;
        this.tml$cachedBoneTexMap = null;
    }

    @Override
    public MeshDissolveConfig tml$getDissolveConfig() {
        return this.tml$dissolveConfig;
    }

    @Override
    public void tml$beginFrame(boolean firstPersonActive, float inspectSeconds, String skinId) {
        boolean interrupted = MeshDissolveContext.isGloballyInterrupted();
        this.tml$fpActive = firstPersonActive && !interrupted;
        this.tml$inspectSeconds = interrupted ? -1.0f : inspectSeconds;
        this.tml$skinId = (skinId == null || skinId.isEmpty()) ? "base" : skinId;
        this.tml$hasActiveLayer = this.tml$dissolveConfig != null
                && this.tml$fpActive
                && !ScreenRenderTracker.isRenderingScreen()
                && !MeshDissolveContext.isShadowPass()
                && this.tml$dissolveConfig.hasActiveLayer(true, this.tml$inspectSeconds);
    }

    @Override
    public void tml$endFrame() {
        this.tml$fpActive = false;
        this.tml$inspectSeconds = -1.0f;
        this.tml$hasActiveLayer = false;
        this.tml$boneStack.clear();
        this.tml$subsetTexStack.clear();
    }

    @Override
    public boolean tml$isFirstPersonActive() {
        return this.tml$fpActive;
    }

    @Override
    public float tml$getInspectSeconds() {
        return this.tml$inspectSeconds;
    }

    @Override
    public String tml$getSkinId() {
        return this.tml$skinId;
    }

    @Override
    public boolean tml$hasActiveLayerThisFrame() {
        return this.tml$hasActiveLayer;
    }

    @Override
    public void tml$setCutoutFrame(ResourceLocation baseTexture, int quantizedLight) {
        this.tml$cutoutTexture = baseTexture;
        this.tml$cutoutQuantizedLight = quantizedLight;
    }

    @Override
    public ResourceLocation tml$getCutoutTexture() {
        return this.tml$cutoutTexture;
    }

    @Override
    public int tml$getCutoutQuantizedLight() {
        return this.tml$cutoutQuantizedLight;
    }

    @Override
    public void tml$pushSubsetTextures(Map<String, ResourceLocation> textures) {
        this.tml$subsetTexStack.push(textures != null ? textures : Map.of());
    }

    @Override
    public void tml$popSubsetTextures() {
        if (!this.tml$subsetTexStack.isEmpty()) {
            this.tml$subsetTexStack.pop();
        }
    }

    @Override
    public ResourceLocation tml$getCurrentBoneTexture(String boneName) {
        if (!this.tml$subsetTexStack.isEmpty()) {
            ResourceLocation override = this.tml$subsetTexStack.peek().get(boneName);
            if (override != null) {
                return override;
            }
        }
        return this.tml$cutoutTexture;
    }

    @Override
    public void tml$pushBone(String boneName) {
        this.tml$boneStack.push(boneName);
    }

    @Override
    public void tml$popBone() {
        if (!this.tml$boneStack.isEmpty()) {
            this.tml$boneStack.pop();
        }
    }

    @Override
    public String tml$peekBone() {
        return this.tml$boneStack.isEmpty() ? null : this.tml$boneStack.peek();
    }

    @Inject(method = "isInspectHidden(Ljava/lang/String;)Z", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$checkDissolveInspectHidden(String boneName, CallbackInfoReturnable<Boolean> cir) {
        if (this.tml$dissolveConfig == null || boneName == null) {
            return;
        }
        MeshDissolveConfig.Layer layer = this.tml$dissolveConfig.layerForBone(boneName);
        if (layer == null) {
            return;
        }
        boolean fpActive = this.tml$fpActive
                && !MeshDissolveContext.isGloballyInterrupted()
                && !ScreenRenderTracker.isRenderingScreen()
                && !MeshDissolveContext.isShadowPass();
        float inspectSec = fpActive ? this.tml$inspectSeconds : -1.0f;

        if (layer.hideOutsideFpInspect) {
            if (!fpActive || !layer.isShaderActive(true, inspectSec)) {
                cir.setReturnValue(true);
                return;
            }
            float c = layer.evalControl(inspectSec);
            if (layer.isCulled(true, inspectSec, c)) {
                cir.setReturnValue(true);
                return;
            }
        }
        if (fpActive && layer.replacesInspectHide && layer.isShaderActive(true, inspectSec)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "renderCutoutOnly(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;IIZ)V", at = @At("HEAD"), remap = false)
    private void tml$enterCutout(PoseStack poseStack, MultiBufferSource buffers, ResourceLocation texture, int packedLight, int packedOverlay, boolean allowVbo, CallbackInfo ci) {
        this.tml$cutoutTexture = texture;
        this.tml$cutoutQuantizedLight = MeshDissolveRenderer.quantizeLight(applyLightLimit(packedLight));
    }

    @Inject(method = "renderCutoutOnly(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;IIZ)V", at = @At("RETURN"), remap = false)
    private void tml$exitCutout(PoseStack poseStack, MultiBufferSource buffers, ResourceLocation texture, int packedLight, int packedOverlay, boolean allowVbo, CallbackInfo ci) {
        this.tml$cutoutTexture = null;
    }

    @Inject(method = "renderSubtree(Ljava/lang/String;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;IIZ)V", at = @At("HEAD"), remap = false, require = 0)
    private void tml$enterSubtree(String subtreeRoot, PoseStack poseStack, MultiBufferSource buffers, ResourceLocation texture, int packedLight, int packedOverlay, boolean allowVbo, CallbackInfo ci) {
        this.tml$cutoutTexture = texture;
        this.tml$cutoutQuantizedLight = MeshDissolveRenderer.quantizeLight(applyLightLimit(packedLight));
    }

    @Inject(method = "renderSubtree(Ljava/lang/String;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;IIZ)V", at = @At("RETURN"), remap = false, require = 0)
    private void tml$exitSubtree(String subtreeRoot, PoseStack poseStack, MultiBufferSource buffers, ResourceLocation texture, int packedLight, int packedOverlay, boolean allowVbo, CallbackInfo ci) {
        this.tml$cutoutTexture = null;
    }

    @Inject(method = "renderBonesVBO(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;IZ)V", at = @At("HEAD"), remap = false)
    private void tml$pushBoneVbo(IPolyMeshBone bone, PoseStack poseStack, int packedLight, boolean translucent, CallbackInfo ci) {
        this.tml$translucentPass = translucent;
        tml$pushBone(bone != null ? bone.getName() : null);
    }

    @Inject(method = "renderBonesVBO(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;IZ)V", at = @At("RETURN"), remap = false)
    private void tml$popBoneVbo(IPolyMeshBone bone, PoseStack poseStack, int packedLight, boolean translucent, CallbackInfo ci) {
        tml$popBone();
    }

    @Redirect(method = "renderBonesVBO(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;IZ)V", at = @At(value = "INVOKE", target = "Lcom/example/taczmeshloader/core/PolyMesh;drawVBO(Lorg/joml/Matrix4f;I)V"), remap = false)
    private void tml$redirectDrawVbo(PolyMesh mesh, Matrix4f poseMat, int boneLight) {
        String boneName = tml$peekBone();
        boolean glow = boneName != null && isGlowBone(boneName);
        if (!MeshDissolveRenderer.handleBoneMeshDraw(
                (PolyMeshModel) (Object) this, boneName, mesh, poseMat, boneLight,
                this.tml$cutoutTexture, this.tml$translucentPass, glow)) {
            mesh.drawVBO(poseMat, boneLight);
        }
    }

    @Inject(method = "renderBonesConsumer(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFFZLnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;)V", at = @At("HEAD"), remap = false)
    private void tml$pushBoneConsumer(IPolyMeshBone bone, PoseStack poseStack, VertexConsumer vc, int light, int overlay, float r, float g, float b, float a, boolean translucent, MultiBufferSource mbs, ResourceLocation tex, CallbackInfo ci) {
        this.tml$translucentPass = translucent;
        if (tex != null) {
            this.tml$cutoutTexture = tex;
        }
        tml$pushBone(bone != null ? bone.getName() : null);
    }

    @Inject(method = "renderBonesConsumer(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFFZLnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;)V", at = @At("RETURN"), remap = false)
    private void tml$popBoneConsumer(IPolyMeshBone bone, PoseStack poseStack, VertexConsumer vc, int light, int overlay, float r, float g, float b, float a, boolean translucent, MultiBufferSource mbs, ResourceLocation tex, CallbackInfo ci) {
        tml$popBone();
    }

    @Redirect(method = "renderBonesConsumer(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFFZLnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;)V", at = @At(value = "INVOKE", target = "Lcom/example/taczmeshloader/core/PolyMesh;compileTrianglesConsumer(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V"), remap = false)
    private void tml$redirectConsumerTriangles(PolyMesh mesh, PoseStack.Pose pose, VertexConsumer vc, int light, int overlay, float r, float g, float b, float a) {
        String boneName = tml$peekBone();
        boolean glow = boneName != null && isGlowBone(boneName);
        if (!MeshDissolveRenderer.handleBoneMeshDraw(
                (PolyMeshModel) (Object) this, boneName, mesh, pose.pose(), light,
                this.tml$cutoutTexture, this.tml$translucentPass, glow)) {
            mesh.compileTrianglesConsumer(pose, vc, light, overlay, r, g, b, a);
        }
    }

    @Redirect(method = "renderBonesConsumer(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFFZLnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;)V", at = @At(value = "INVOKE", target = "Lcom/example/taczmeshloader/core/PolyMesh;compileConsumer(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V"), remap = false)
    private void tml$redirectConsumerQuads(PolyMesh mesh, PoseStack.Pose pose, VertexConsumer vc, int light, int overlay, float r, float g, float b, float a) {
        String boneName = tml$peekBone();
        boolean glow = boneName != null && isGlowBone(boneName);
        if (!MeshDissolveRenderer.handleBoneMeshDraw(
                (PolyMeshModel) (Object) this, boneName, mesh, pose.pose(), light,
                this.tml$cutoutTexture, this.tml$translucentPass, glow)) {
            mesh.compileConsumer(pose, vc, light, overlay, r, g, b, a);
        }
    }

    @Inject(method = "renderBonesSubset(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;Ljava/util/Set;IIFFFF)V", at = @At("HEAD"), remap = false)
    private void tml$enterSubset(PoseStack poseStack, MultiBufferSource buffers, RenderType renderType, Set<String> subset, int packedLight, int overlay, float r, float g, float b, float a, CallbackInfo ci) {
        if (this.tml$cachedBoneTexMap == null || !this.tml$skinId.equals(this.tml$cachedBoneTexSkin)) {
            Map<String, String> raw = getBoneTextures(this.tml$skinId);
            Map<String, ResourceLocation> resolved = new HashMap<>();
            if (raw != null) {
                for (Map.Entry<String, String> e : raw.entrySet()) {
                    ResourceLocation rl = MeshDissolveConfig.resolveTexture(e.getValue());
                    if (rl != null) {
                        resolved.put(e.getKey(), rl);
                    }
                }
            }
            this.tml$cachedBoneTexMap = resolved;
            this.tml$cachedBoneTexSkin = this.tml$skinId;
        }
        tml$pushSubsetTextures(this.tml$cachedBoneTexMap);
    }

    @Inject(method = "renderBonesSubset(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;Ljava/util/Set;IIFFFF)V", at = @At("RETURN"), remap = false)
    private void tml$exitSubset(PoseStack poseStack, MultiBufferSource buffers, RenderType renderType, Set<String> subset, int packedLight, int overlay, float r, float g, float b, float a, CallbackInfo ci) {
        tml$popSubsetTextures();
    }

    @Inject(method = "renderSubsetRec(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/Set;IIFFFF)V", at = @At("HEAD"), remap = false)
    private void tml$pushSubsetBone(IPolyMeshBone bone, PoseStack poseStack, VertexConsumer vc, Set<String> subset, int light, int overlay, float r, float g, float b, float a, CallbackInfo ci) {
        tml$pushBone(bone != null ? bone.getName() : null);
    }

    @Inject(method = "renderSubsetRec(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/Set;IIFFFF)V", at = @At("RETURN"), remap = false)
    private void tml$popSubsetBone(IPolyMeshBone bone, PoseStack poseStack, VertexConsumer vc, Set<String> subset, int light, int overlay, float r, float g, float b, float a, CallbackInfo ci) {
        tml$popBone();
    }

    @Redirect(method = "renderSubsetRec(Lcom/example/taczmeshloader/api/IPolyMeshBone;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/Set;IIFFFF)V", at = @At(value = "INVOKE", target = "Lcom/example/taczmeshloader/core/PolyMesh;compileConsumer(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V"), remap = false)
    private void tml$redirectSubsetConsumer(PolyMesh mesh, PoseStack.Pose pose, VertexConsumer vc, int light, int overlay, float r, float g, float b, float a) {
        String boneName = tml$peekBone();
        boolean glow = boneName != null && isGlowBone(boneName);
        ResourceLocation tex = tml$getCurrentBoneTexture(boneName);
        if (!MeshDissolveRenderer.handleBoneMeshDraw(
                (PolyMeshModel) (Object) this, boneName, mesh, pose.pose(), light,
                tex, false, glow)) {
            mesh.compileConsumer(pose, vc, light, overlay, r, g, b, a);
        }
    }
}
