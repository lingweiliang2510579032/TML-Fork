package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.TmlPackOwnership;
import com.example.taczmeshloader.client.TmlTextureQuality;
import com.example.taczmeshloader.tacz.ClassicSniperScopeManager;
import com.example.taczmeshloader.tacz.TaczPolyMeshAttachmentModel;
import com.tacz.guns.resource.pojo.AttachmentIndexPOJO;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tacz.guns.client.model.BedrockAttachmentModel;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.index.ClientAttachmentIndex;
import com.tacz.guns.client.resource.pojo.display.attachment.AttachmentDisplay;
import com.tacz.guns.client.resource.pojo.display.attachment.AttachmentLod;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

@Mixin(value = ClientAttachmentIndex.class, remap = false)
public class ClientAttachmentIndexMixin {

    @Shadow
    private AttachmentDisplay display;

    @Shadow
    private ResourceLocation modelTexture;

    @Shadow
    private float[] viewsFov;

    @Inject(method = "checkDisplay(Lcom/tacz/guns/resource/pojo/AttachmentIndexPOJO;Lcom/tacz/guns/client/resource/index/ClientAttachmentIndex;)Lcom/tacz/guns/client/resource/pojo/display/attachment/AttachmentDisplay;", at = @At("RETURN"), require = 0)
    private static void tml$afterCheckDisplay(AttachmentIndexPOJO pojo, ClientAttachmentIndex index,
                                              CallbackInfoReturnable<AttachmentDisplay> cir) {
        ClassicSniperScopeManager.onCheckDisplay(pojo, index);
    }

    @Inject(method = "getViewsFov()[F", at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$overrideClassicViewsFov(CallbackInfoReturnable<float[]> cir) {
        float[] override = ClassicSniperScopeManager.overrideViewsFov((ClientAttachmentIndex) (Object) this, this.viewsFov);
        if (override != null) {
            cir.setReturnValue(override);
        }
    }

    @Inject(method = "getAttachmentModel()Lcom/tacz/guns/client/model/BedrockAttachmentModel;", at = @At("RETURN"), cancellable = true, require = 0)
    private void tml$overrideClassicAttachmentModel(CallbackInfoReturnable<BedrockAttachmentModel> cir) {
        BedrockAttachmentModel base = cir.getReturnValue();
        BedrockAttachmentModel swapped = ClassicSniperScopeManager.resolveAttachmentModel(
                (ClientAttachmentIndex) (Object) this, base, this.display, this.modelTexture);
        if (swapped != base) {
            cir.setReturnValue(swapped);
        }
    }

    @Inject(method = "getModelTexture()Lnet/minecraft/resources/ResourceLocation;", at = @At("RETURN"), cancellable = true, require = 0)
    private void tml$overrideClassicModelTexture(CallbackInfoReturnable<ResourceLocation> cir) {
        ResourceLocation base = cir.getReturnValue();
        ResourceLocation swapped = ClassicSniperScopeManager.resolveModelTexture(
                (ClientAttachmentIndex) (Object) this, base, this.display);
        if (swapped != base) {
            cir.setReturnValue(swapped);
        }
    }

    private static boolean scopeLensProbed = false;
    private static java.lang.reflect.Method getScopeLensMethod = null;
    private static java.lang.reflect.Method setScopeLensMethod = null;

    private static void applyScopeLensIfAvailable(TaczPolyMeshAttachmentModel polyModel, AttachmentDisplay display) {
        if (!scopeLensProbed) {
            scopeLensProbed = true;
            try {
                java.lang.reflect.Method g = AttachmentDisplay.class.getMethod("getScopeLens");
                java.lang.reflect.Method s = BedrockAttachmentModel.class.getMethod("setScopeLens", g.getReturnType());
                getScopeLensMethod = g;
                setScopeLensMethod = s;
            } catch (Throwable ignored) {
                getScopeLensMethod = null;
                setScopeLensMethod = null;
            }
        }
        if (getScopeLensMethod != null && setScopeLensMethod != null) {
            try {
                setScopeLensMethod.invoke(polyModel, getScopeLensMethod.invoke(display));
            } catch (Throwable ignored) {
            }
        }
    }

    // -----------------------------------------------------------------------
    // 通常モデル（既存）
    // -----------------------------------------------------------------------

    @org.spongepowered.asm.mixin.Unique
    private static volatile Field meshyloader$modelTextureField;

    @org.spongepowered.asm.mixin.Unique
    private static ResourceLocation meshyloader$readModelTexture(ClientAttachmentIndex index) {
        if (index == null) return null;
        try {
            Field f = meshyloader$modelTextureField;
            if (f == null) {
                f = ClientAttachmentIndex.class.getDeclaredField("modelTexture");
                f.setAccessible(true);
                meshyloader$modelTextureField = f;
            }
            return (ResourceLocation) f.get(index);
        } catch (Throwable t) {
            return null;
        }
    }

    @Inject(method = "checkTextureAndModel", at = @At("TAIL"))
    private static void meshyloader$afterCheckTextureAndModel(
            AttachmentDisplay display, ClientAttachmentIndex index, CallbackInfo ci) {

        if (display != null && (display.isScope() || display.isSight())) {
            // 不能调 index.getModelTexture()：TaCZ 1.2.0 中它会 ensureModelsLoaded() ->
            // loadModelsIfNecessary() -> checkTextureAndModel() -> 本回调，形成无限递归，
            // 导致进入世界时卡死在“加入世界中”。这里直接读字段，不触发懒加载。
            ResourceLocation tex = meshyloader$readModelTexture(index);
            if (tex != null && TmlPackOwnership.isOwnedTexture(tex)) {
                TmlTextureQuality.protectTexture(tex);
            }
            if (display.getSlotTextureLocation() != null
                    && TmlPackOwnership.isOwnedTexture(display.getSlotTextureLocation())) {
                TmlTextureQuality.protectTexture(display.getSlotTextureLocation());
            }
        }
        ClassicSniperScopeManager.onCheckTextureAndModel(display, index, meshyloader$readModelTexture(index));

        ResourceLocation modelId = display != null ? display.getModel() : null;
        if (modelId == null) return;

        ResourceLocation geoPath = new ResourceLocation(
                modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json");

        if (!com.example.taczmeshloader.tacz.GeoMeshProbe.containsPolyMesh(geoPath)) return;

        BedrockModelPOJO modelPOJO = ClientAssetsManager.INSTANCE.getBedrockModelPOJO(modelId);
        if (modelPOJO == null) return;

        BedrockVersion version = BedrockVersion.isLegacyVersion(modelPOJO)
                ? BedrockVersion.LEGACY : BedrockVersion.NEW;

        TaczPolyMeshAttachmentModel polyModel = new TaczPolyMeshAttachmentModel(modelPOJO, version);
        polyModel.setIsScope(display.isScope());
        polyModel.setIsSight(display.isSight());
        polyModel.loadPolyMesh(geoPath);
        if (!polyModel.hasPolyMesh()) return;
        applyScopeLensIfAvailable(polyModel, display);

        try {
            Field field = ClientAttachmentIndex.class.getDeclaredField("attachmentModel");
            field.setAccessible(true);
            field.set(index, polyModel);
        } catch (Exception e) {
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader")
                    .error("[MeshyLoader] Failed to inject PolyMesh for attachment: {}", modelId, e);
        }
    }

    // -----------------------------------------------------------------------
    // LODモデル（新規）
    // -----------------------------------------------------------------------

    /**
     * checkLod() の末尾に介入し、アタッチメントのLODモデルにも poly_mesh を適用する。
     *
     * <p>LOD用 geo.json のパス規則：<br>
     * display JSON の {@code lod.model} に対し {@code geo_models/<path>.json} を探す（通常モデルと同じパス変換）。<br>
     * 例: {@code "lod": {"model": "mypack:attachment/scope"}}
     * → {@code assets/mypack/geo_models/attachment/lod/scope.json}</p>
     */
    @Inject(method = "checkLod", at = @At("TAIL"))
    private static void meshyloader$afterCheckLod(
            AttachmentDisplay display, ClientAttachmentIndex index, CallbackInfo ci) {

        // lodModel が生成されていなければスキップ
        Pair<BedrockAttachmentModel, ResourceLocation> currentLod;
        try {
            Field lodField = ClientAttachmentIndex.class.getDeclaredField("lodModel");
            lodField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Pair<BedrockAttachmentModel, ResourceLocation> lod =
                    (Pair<BedrockAttachmentModel, ResourceLocation>) lodField.get(index);
            currentLod = lod;
        } catch (Exception e) {
            return;
        }
        if (currentLod == null) return;
        if (display != null && (display.isScope() || display.isSight())
                && currentLod.getRight() != null
                && TmlPackOwnership.isOwnedTexture(currentLod.getRight())) {
            TmlTextureQuality.protectTexture(currentLod.getRight());
        }

        AttachmentLod attachmentLod = display.getAttachmentLod();
        if (attachmentLod == null || attachmentLod.getModelLocation() == null) return;

        ResourceLocation lodModelId = attachmentLod.getModelLocation();

        // LOD用 geo.json: geo_models/<path>.json（通常モデルと同じルール）
        ResourceLocation geoPath = new ResourceLocation(
                lodModelId.getNamespace(),
                "geo_models/" + lodModelId.getPath() + ".json");

        if (!com.example.taczmeshloader.tacz.GeoMeshProbe.containsPolyMesh(geoPath)) return;

        BedrockModelPOJO modelPOJO = ClientAssetsManager.INSTANCE.getBedrockModelPOJO(lodModelId);
        if (modelPOJO == null) return;

        BedrockVersion version = BedrockVersion.isLegacyVersion(modelPOJO)
                ? BedrockVersion.LEGACY : BedrockVersion.NEW;

        TaczPolyMeshAttachmentModel polyLodModel = new TaczPolyMeshAttachmentModel(modelPOJO, version);
        polyLodModel.setIsScope(display.isScope());
        polyLodModel.setIsSight(display.isSight());
        polyLodModel.loadPolyMesh(geoPath);
        if (!polyLodModel.hasPolyMesh()) return;
        applyScopeLensIfAvailable(polyLodModel, display);

        try {
            Field lodField = ClientAttachmentIndex.class.getDeclaredField("lodModel");
            lodField.setAccessible(true);
            lodField.set(index, Pair.of(polyLodModel, currentLod.getRight()));
        } catch (Exception e) {
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader")
                    .error("[MeshyLoader] Failed to inject LOD PolyMesh for attachment: {}", lodModelId, e);
        }
    }
}
