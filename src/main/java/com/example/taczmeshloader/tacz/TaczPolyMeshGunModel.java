package com.example.taczmeshloader.tacz;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.util.TmlItemData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.IFunctionalRenderer;
import com.tacz.guns.client.model.GunModelConstant;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.animation.AnimationListener;
import com.tacz.guns.api.client.animation.ObjectAnimationChannel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.model.listener.model.ModelAdditionalMagazineListener;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.List;
import java.util.stream.Collectors;

@OnlyIn(Dist.CLIENT)
public class TaczPolyMeshGunModel extends com.tacz.guns.client.model.BedrockGunModel implements com.example.taczmeshloader.render.FxParticleSource {

    /**
     * 【AR 対応】true にすると、メッシュ銃を Accelerated Rendering（AR）に載せる
     * （スコープ付きも含む。インベントリ画面などの GUI 表示中は除く）。
     * false で元の動作（メッシュ銃は常に AR を止める）に戻る。
     */
    private static final boolean AR_TEST_ENABLED = true;

    private PolyMeshModel polyMeshModel;
    private ResourceLocation cachedTexture = null;
    private ResourceLocation sourceGeo = null;

    public void setSourceGeo(@Nullable ResourceLocation geo) {
        this.sourceGeo = geo;
    }

    @Nullable
    public ResourceLocation getSourceGeo() {
        return this.sourceGeo;
    }
    private List<IPolyMeshBone> cachedRootChildren = null;
    /** LODモデル用にテクスチャを固定する場合にセット。nullなら通常通りTimelessAPIから取得。 */
    private ResourceLocation overrideTexture = null;
    private String skinNbtKey = "MeshSkin";
    private String defaultSkinId = "base";
    private final Map<String, ResourceLocation> skinTextures = new LinkedHashMap<>();
    private com.example.taczmeshloader.tacz.GunConfig gunConfig = null;
    private com.example.taczmeshloader.render.FxIndependentAnimation independentClip = null;
    private com.example.taczmeshloader.render.FxIndependentAnimation.Binding independentBinding = null;
    private Map<String, float[]> staticScales = new java.util.HashMap<>();
    private com.example.taczmeshloader.render.InspectMeshFade.Policy inspectFadePolicy = null;
    private final Map<String, StarflowCfg> skinStarflow = new LinkedHashMap<>();
    private final java.util.Set<String> skinNoStarflow = new java.util.HashSet<>();
    private StarflowCfg defaultStarflow = null;
    private final Map<String, Map<String, float[]>> skinBoneOffsets = new LinkedHashMap<>();
    private final Map<String, String> skinIronViewBones = new LinkedHashMap<>();
    private final Map<String, List<BedrockPart>> skinSightPathCache = new java.util.HashMap<>();
    private volatile boolean hideFirstPersonArms = false;
    private boolean suppressSuperRenderHand = false;
    private volatile com.example.taczmeshloader.engine.rig.RigBoneProfile rigBoneProfile =
            com.example.taczmeshloader.engine.rig.RigBoneProfile.DISABLED;
    private volatile java.util.List<String> rigCaptureBonesCache = null;
    private final com.example.taczmeshloader.engine.rig.McFirstPersonArmRenderer rigArmRenderer =
            new com.example.taczmeshloader.engine.rig.McFirstPersonArmRenderer();
    private volatile boolean reloadEjectFired = false;
    private volatile String reloadEjectAction = "";
    private volatile float reloadEjectFrom = 0f;
    private volatile float reloadEjectTo = 0f;
    private volatile float reloadEjectVx = 0f, reloadEjectVy = 0f, reloadEjectVz = 0f;
    private record StarflowCfg(ResourceLocation texture, float speedU, float speedV, float alpha, float r, float g, float b) {}
    private final Map<String, EmissiveSpec> skinEmissives = new LinkedHashMap<>();
    private EmissiveSpec defaultEmissive = null;
    private int lightSkyCap = -1;
    private int lightBlockCap = -1;
    private float lightSkyKeep = 0f;
    private float lightBlockKeep = 0f;
    private boolean arDisabledForGlow = false;
    private final com.example.taczmeshloader.render.TintingVertexConsumer glowTintVc =
            new com.example.taczmeshloader.render.TintingVertexConsumer();
    private final Map<String, List<BoneTexGroup>> cachedBoneTexGroups = new java.util.HashMap<>();
    private final Map<String, java.util.Set<String>> cachedBoneTexOverrides = new java.util.HashMap<>();

    private record EmissiveSpec(@Nullable ResourceLocation texture, float r, float g, float b, float alpha, float pulseHz, float pulseAmt) {}
    private record BoneTexGroup(ResourceLocation texture, boolean glow, String blendMode, float alpha,
                                float speedU, float speedV, float r, float g, float b, java.util.Set<String> bones) {}
    /**
     * MAG_NORMAL_NODE 配下に poly_mesh があるかどうかのキャッシュ（loadPolyMesh 時に確定）。
     * additional_magazine のメッシュ描画要否判定に使う。
     */
    private boolean cachedHasMagMesh = false;
    /**
     * additional_magazine ボーン自体に poly_mesh があるかどうかのキャッシュ。
     * MAG_ADDITIONAL_NODE サブツリーに直接メッシュを持つ場合の判定に使う。
     */
    private boolean cachedHasAdditionalMagMesh = false;

    private static final org.apache.logging.log4j.Logger MESH_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");

    public TaczPolyMeshGunModel(
            com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO pojo,
            com.tacz.guns.client.resource.pojo.model.BedrockVersion version) {
        super(pojo, version);
    }

    @Override
    public List<BedrockPart> getRefitAttachmentViewPath(com.tacz.guns.api.item.attachment.AttachmentType type) {
        List<BedrockPart> path = super.getRefitAttachmentViewPath(type);
        if ((path == null || path.isEmpty()) && type != com.tacz.guns.api.item.attachment.AttachmentType.NONE) {
            return super.getRefitAttachmentViewPath(com.tacz.guns.api.item.attachment.AttachmentType.NONE);
        }
        return path;
    }

    /**
     * 【TacZ 1.2.0（公式 NeoForge 版）対応】上書きする render を「最終的に必ず通る」11 引数版に変更。
     *
     * <p>TacZ 1.2.0 では BedrockGunModel.render に描画先バッファ（MultiBufferSource）を
     * 受け取る版が追加され、古い 6 引数版を含む全ての render がこの 11 引数版に
     * 集約されるようになった。一人称描画はこの新しい版を直接呼ぶため、以前のように
     * 6 引数版だけを上書きしていると TML の処理が一度も呼ばれず、
     * メッシュのみの銃が完全に消えていた。</p>
     *
     * <p>また、描画先も TacZ から渡されたバッファを使う（一人称＋Iris 時は
     * Iris の手部用バッファが渡される）。</p>
     */
    @Override
    public void render(PoseStack poseStack, ItemStack stack, ItemDisplayContext transformType,
                       RenderType renderType, int light, int overlay,
                       float red, float green, float blue, float alpha,
                       MultiBufferSource bufferSource) {

        if (!this.hasPolyMesh()) {
            super.render(poseStack, stack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
            return;
        }

        if (cachedTexture == null) {
            if (overrideTexture != null) {
                cachedTexture = overrideTexture;
            } else {
                TimelessAPI.getGunDisplay(stack).ifPresent(display ->
                        cachedTexture = display.getModelTexture()
                );
            }
        }

        if (cachedTexture == null) {
            super.render(poseStack, stack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
            return;
        }

        final boolean isFirstPersonFx = transformType.firstPerson()
                && !com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen()
                && !com.tacz.guns.compat.iris.IrisCompat.isRenderShadow();
        final long renderFrame = com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId();
        final boolean shaderPipeLoaded = com.example.taczmeshloader.render.OculusStateGuard.isShaderPipelineLoaded()
                || com.tacz.guns.compat.iris.IrisCompat.isUsingRenderPack();
        final boolean oculusHandPass = com.example.taczmeshloader.render.OculusStateGuard.isOculusHandPass();
        if (isFirstPersonFx && shaderPipeLoaded && renderFrame > 0L
                && fxHandProjectionFrame == renderFrame && fxHandProjectionOculus && !oculusHandPass) {
            return;
        }

        this.lastSkinStack = stack;
        if (this.independentClip != null && transformType.firstPerson()) {
            double indepTime = com.example.taczmeshloader.render.FxParticles.independentAnimationTime(this);
            if (Double.isFinite(indepTime)) {
                LAST_LOCAL_FP_MODEL = this;
                if (this.independentBinding == null) {
                    this.independentBinding = this.independentClip.bind(this);
                }
                this.independentBinding.apply(indepTime);
            }
        }
        if (isFirstPersonFx) {
            LAST_LOCAL_FP_MODEL = this;
            captureFxHandProjection(com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix(),
                    com.mojang.blaze3d.systems.RenderSystem.getModelViewMatrix(), oculusHandPass);
            if (this.polyMeshModel != null) {
                if (this.rigBoneProfile.enabled) {
                    if (rigCaptureBonesCache == null) {
                        java.util.LinkedHashSet<String> rb = new java.util.LinkedHashSet<>();
                        if (!this.rigBoneProfile.leftHandBone.isEmpty()) rb.add(this.rigBoneProfile.leftHandBone);
                        if (!this.rigBoneProfile.leftForeArmBone.isEmpty()) rb.add(this.rigBoneProfile.leftForeArmBone);
                        if (!this.rigBoneProfile.leftUpperArmBone.isEmpty()) rb.add(this.rigBoneProfile.leftUpperArmBone);
                        if (!this.rigBoneProfile.rightHandBone.isEmpty()) rb.add(this.rigBoneProfile.rightHandBone);
                        if (!this.rigBoneProfile.rightForeArmBone.isEmpty()) rb.add(this.rigBoneProfile.rightForeArmBone);
                        if (!this.rigBoneProfile.rightUpperArmBone.isEmpty()) rb.add(this.rigBoneProfile.rightUpperArmBone);
                        rigCaptureBonesCache = rb.isEmpty() ? java.util.List.of() : java.util.List.copyOf(rb);
                    }
                    if (!rigCaptureBonesCache.isEmpty()) {
                        this.polyMeshModel.getSocketPoseProvider().registerCaptureBones("native_rig", rigCaptureBonesCache);
                    } else {
                        this.polyMeshModel.getSocketPoseProvider().unregisterConsumer("native_rig");
                    }
                } else {
                    this.polyMeshModel.getSocketPoseProvider().unregisterConsumer("native_rig");
                }
            }
            if (hasFxParticles()) {
                activeFxEmitters();
            }
        }
        final String activeSkin = resolveActiveSkinId(stack);
        final ResourceLocation effectiveTexture = resolveEffectiveTexture(activeSkin, cachedTexture);
        this.polyMeshModel.setActiveSkin(activeSkin);
        this.polyMeshModel.updateBoneNbtVisibility(stack);
        this.polyMeshModel.setViewFilter(true, transformType == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || transformType == ItemDisplayContext.FIRST_PERSON_LEFT_HAND);
        this.polyMeshModel.setBonePositionOffsets(null);
        if (!transformType.firstPerson()) {
            applyStaticScales();
        }
        float inspectSec = transformType.firstPerson()
                ? com.example.taczmeshloader.tacz.InspectAttachmentPolicy.liveProgress(this, stack) : -1f;
        boolean inspectHide = this.gunConfig != null && this.gunConfig.hasInspectHide
                && inspectSec >= this.gunConfig.inspectHideFrom && inspectSec <= this.gunConfig.inspectHideTo;
        this.polyMeshModel.setInspectHideActive(inspectHide);
        if (this.inspectFadePolicy != null && inspectSec >= 0f) {
            this.polyMeshModel.setInspectFade(this.inspectFadePolicy.bones(), this.inspectFadePolicy.alpha(inspectSec));
        } else {
            this.polyMeshModel.setInspectFade(null, 1f);
        }
        this.polyMeshModel.setLightLimits(lightSkyCap, lightBlockCap, lightSkyKeep, lightBlockKeep);
        final List<BoneTexGroup> boneGroups = getBoneTexGroups(activeSkin);
        this.polyMeshModel.setCustomPassBones(getBoneTexOverrideSet(activeSkin));
        this.currentActiveSkin = activeSkin;
        this.currentBoneGroups = boneGroups;

        int safeLight = light;
        int safeOverlay = overlay;

        // インベントリのプレイヤープレビュー（ドール表示）など、GUI 画面が開いている
        // 状態では VBO 直接描画が正しく表示されないことが実機で確認されているため、
        // その場合は VBO を無効化する。「メニューが開いているか」ではなく、実際に
        // GUI 描画（Screen#render()）が実行されている「瞬間」だけを検出する
        // （ワールド内の無関係な描画への影響を避けるため）。
        final boolean isGuiLike = com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen();
        final boolean tmlDissolveFp = transformType.firstPerson() && !isGuiLike && !com.example.taczmeshloader.render.dissolve.MeshDissolveContext.isGloballyInterrupted();
        final boolean tmlInterrupted = !transformType.firstPerson() || com.example.taczmeshloader.render.dissolve.MeshDissolveContext.isInspectInterrupted(stack);
        final float tmlInspectSec = tmlInterrupted ? -1.0f : getInspectProgressSeconds(stack);
        if (tmlInspectSec < 0.0f && (com.example.taczmeshloader.render.dissolve.MeshDissolveContext.getActiveDissolveProgress() > 0.0f || tmlInterrupted)) {
            com.example.taczmeshloader.render.dissolve.MeshDissolveContext.clearActiveDissolve();
        }
        final boolean tmlPushedDissolve = tmlDissolveFp;
        if (tmlPushedDissolve) {
            com.example.taczmeshloader.render.dissolve.MeshDissolveContext.pushFpGun(stack, tmlInspectSec, activeSkin);
        }
        this.polyMeshModel.tml$beginFrame(tmlDissolveFp, tmlInspectSec, activeSkin);
        final boolean tmlGunSurface = !isGuiLike && com.example.taczmeshloader.render.GunSurfacePass.begin(this.polyMeshModel, transformType.firstPerson());
        // 【TacZ 1.2.0 サーマル対応】サーマルスコープ使用中は、TacZ がエンティティの描画バッファを
        // ThermalBuffers で包んで熱画像用に頂点を写し取る。VBO で直接描くとこれを通らず
        // 熱画像にメッシュ銃が写らないため、その間だけ通常の描画経路（バッファ経由）で描く。
        final boolean useVBO = !isGuiLike
                && !(bufferSource instanceof com.tacz.guns.client.renderer.scope.ScopeThermalRenderer.ThermalBuffers);

        Minecraft mc2 = Minecraft.getInstance();

        if (cachedHasAdditionalMagMesh) {
            polyMeshModel.setExcludeSubtree(GunModelConstant.MAG_ADDITIONAL_NODE);
        } else {
            polyMeshModel.clearExcludeSubtree();
        }

        // ---------- AR (Accelerated Rendering) との関わり方 ----------
        //
        // 長期にわたる調査の結果（Forge/NeoForge/Fabric 1.20.1/1.21.1 全プラット
        // フォームで検証）、AR のレイヤー機構（setRenderLayer /
        // setRenderBeforeFunction による遅延実行）を介して poly_mesh の
        // 描画とキューブボディの AR 加速を部分的に協調させようとする試みは、
        // プラットフォームごとに異なる形で（スコープのレンズが真っ黒になる、
        // poly_mesh のアニメーションがフリーズする、Iris 環境での FPS 異常、
        // NeoForge での照準以外の場面での FPS 低下など）繰り返し不具合を
        // 引き起こすことが判明した。
        //
        // そのため方針を統一し、AR が有効な場合は、このメッシュ銃の描画全体
        // （キューブボディ・poly_mesh の両方）を AR の介入対象から完全に外す。
        // AR が有効な間だけ一時的に無効化し、AR が全く導入されていない場合と
        // 完全に同じコードパス（常に非加速）で描画する。
        //
        // トレードオフ: メッシュ銃はキューブボディも含めて AR 加速の恩恵を
        // 受けられなくなる。しかし AR とレイヤー機構経由で協調させようとする
        // ことに起因する不具合の再発を避けるため、確実な動作を優先する。
        // （なお、MeshyLoader が一切関与しない純粋なキューブオンリーの銃は
        // これまで通り正常に AR 加速される。）
        // 【AR 対応】AR が使える場面では AR を止めずに描く（Forge 1.20.1 版からの移植）。
        // TacZ 本体は AR 使用時、描画が後回しになることを前提に、スコープのステンシル処理を
        // 「レイヤー」（-943〜-940）と「レイヤーの直前・直後の処理」で後からまとめて行う。
        // AR 使用中は、メッシュを TacZ のキューブと同じレイヤーに入れて、ステンシル処理を TacZ に合わせる
        // （renderWithAccelerated / renderAccelerated を参照）。
        // AR_TEST_ENABLED を false にすると、元の動作（メッシュ銃は常に AR を止める）に戻る。
        final Map<String, float[]> activeBoneOffsets = transformType.firstPerson()
                ? this.skinBoneOffsets.get(activeSkin) : null;
        if (AR_TEST_ENABLED && !isGuiLike && !tmlGunSurface
                && !this.polyMeshModel.tml$hasActiveLayerThisFrame()
                && !(isFirstPersonFx && this.rigBoneProfile.enabled)
                && !(isFirstPersonFx && com.example.taczmeshloader.render.GunFxDepthPolicy.enabled(this))
                && alpha >= 1.0F
                && com.example.taczmeshloader.config.TmlClientConfig.currentArMode() != com.example.taczmeshloader.config.TmlClientConfig.ArMode.OFF
                && com.tacz.guns.compat.ar.ARCompat.shouldAccelerate()) {
            BedrockPart[] arOffsetParts = null;
            float[] arSavedOffsets = null;
            int arOffsetCount = 0;
            try {
                if (activeBoneOffsets != null && !activeBoneOffsets.isEmpty()) {
                    int cap = activeBoneOffsets.size();
                    arOffsetParts = new BedrockPart[cap];
                    arSavedOffsets = new float[cap * 3];
                    for (Map.Entry<String, float[]> entry : activeBoneOffsets.entrySet()) {
                        com.tacz.guns.client.model.bedrock.ModelRendererWrapper w = this.modelMap.get(entry.getKey());
                        if (w == null) continue;
                        BedrockPart part = w.getModelRenderer();
                        if (part == null) continue;
                        float[] d = entry.getValue();
                        arOffsetParts[arOffsetCount] = part;
                        int base = arOffsetCount * 3;
                        arSavedOffsets[base] = part.offsetX;
                        arSavedOffsets[base + 1] = part.offsetY;
                        arSavedOffsets[base + 2] = part.offsetZ;
                        part.offsetX += d[0] / 16.0f;
                        part.offsetY -= d[1] / 16.0f;
                        part.offsetZ += d[2] / 16.0f;
                        arOffsetCount++;
                    }
                }
                renderWithAccelerated(poseStack, stack, transformType, renderType, light, overlay,
                        red, green, blue, alpha, bufferSource, effectiveTexture);
                updateReloadShell(stack, transformType.firstPerson());
                if (isFirstPersonFx && hasFxParticles()) {
                    com.example.taczmeshloader.render.FxParticles.onSourceRendered(this);
                }
            } finally {
                for (int i = arOffsetCount - 1; i >= 0; i--) {
                    int base = i * 3;
                    arOffsetParts[i].offsetX = arSavedOffsets[base];
                    arOffsetParts[i].offsetY = arSavedOffsets[base + 1];
                    arOffsetParts[i].offsetZ = arSavedOffsets[base + 2];
                }
                if (tmlGunSurface) {
                    com.example.taczmeshloader.render.GunSurfacePass.end(this.polyMeshModel);
                }
                this.polyMeshModel.tml$endFrame();
                if (tmlPushedDissolve) {
                    com.example.taczmeshloader.render.dissolve.MeshDissolveContext.popFpGunIfActive();
                }
            }
            return;
        }
        final boolean shouldRestoreAcceleration = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (shouldRestoreAcceleration) {
            com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        }
        BedrockPart[] offsetParts = null;
        float[] savedOffsets = null;
        int offsetCount = 0;
        try {
            if (activeBoneOffsets != null && !activeBoneOffsets.isEmpty()) {
                int cap = activeBoneOffsets.size();
                offsetParts = new BedrockPart[cap];
                savedOffsets = new float[cap * 3];
                for (Map.Entry<String, float[]> entry : activeBoneOffsets.entrySet()) {
                    com.tacz.guns.client.model.bedrock.ModelRendererWrapper w = this.modelMap.get(entry.getKey());
                    if (w == null) continue;
                    BedrockPart part = w.getModelRenderer();
                    if (part == null) continue;
                    float[] d = entry.getValue();
                    offsetParts[offsetCount] = part;
                    int base = offsetCount * 3;
                    savedOffsets[base] = part.offsetX;
                    savedOffsets[base + 1] = part.offsetY;
                    savedOffsets[base + 2] = part.offsetZ;
                    part.offsetX += d[0] / 16.0f;
                    part.offsetY -= d[1] / 16.0f;
                    part.offsetZ += d[2] / 16.0f;
                    offsetCount++;
                }
            }
            poseStack.pushPose();
            final boolean pushedVmProj = isFirstPersonFx && this.rigBoneProfile.enabled
                    && com.example.taczmeshloader.engine.rig.ViewModelCameraController.pushViewModelProjection(
                            this.rigBoneProfile, getFirstPersonFov());
            try {
                // TaCZ: Scope Overhaul 導入時：TacZ が描画の最後に行うステンシルのクリアを止めてもらい、
                // スコープが書き込んだステンシルをそのまま残す（BedrockGunModelStencilMixin）。
                // こうすると、下でスコープをもう一度描き直す必要がなくなる。
                // （描き直すと TSO のレンズ処理・ガラス効果が 1 フレームに 2 回走り、
                //   レンズの映像がずれて重なったり、照準が揺れ続けたりする）
                final boolean requestKeepStencil = com.example.taczmeshloader.compat.tso.TsoCompat.isLoaded();
                if (requestKeepStencil) {
                    com.example.taczmeshloader.compat.tso.TsoCompat.beginKeepGunStencil();
                }
                final boolean rigControlsArms = this.rigBoneProfile.enabled
                        && (this.rigBoneProfile.hasLeftArmBones() || this.rigBoneProfile.hasRightArmBones());
                final boolean allowRigArms = isFirstPersonFx && rigControlsArms
                        && !this.hideFirstPersonArms
                        && super.getRenderHand()
                        && com.tacz.guns.client.animation.screen.RefitTransform.getOpeningProgress() == 0.0f
                        && !(mc2.screen instanceof com.tacz.guns.client.gui.GunRefitScreen);
                final boolean stencilKept;
                if (rigControlsArms) {
                    this.suppressSuperRenderHand = true;
                }
                try {
                    super.render(poseStack, stack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
                    com.example.taczmeshloader.render.FramebufferCompatLayer.syncIrisDepthFormatIfMainStencilChanged();
                } finally {
                    this.suppressSuperRenderHand = false;
                    // Mixin が実際にクリアを止めたかどうか（止められなかった場合は従来通りの処理に戻す）
                    stencilKept = requestKeepStencil
                            && com.example.taczmeshloader.compat.tso.TsoCompat.endKeepGunStencil();
                }

                final boolean hideClassicAdsGun = com.example.taczmeshloader.tacz.ClassicSniperScopeManager
                        .shouldHideGunInClassicAds(stack, transformType);
                final ItemStack scopeItem = getCurrentAttachmentItem().get(com.tacz.guns.api.item.attachment.AttachmentType.SCOPE);
                final com.tacz.guns.api.item.IAttachment iAttachment = com.tacz.guns.api.item.IAttachment.getIAttachmentOrNull(scopeItem);
                final boolean hasScope = scopePosPath != null && scopeItem != null && !scopeItem.isEmpty();

                if (!isGuiLike && !hideClassicAdsGun) {
                    mc2.gameRenderer.lightTexture().turnOnLightLayer();
                }
                if (hideClassicAdsGun) {
                    if (stencilKept) {
                        com.tacz.guns.util.RenderHelper.disableItemEntityStencilTest();
                        com.mojang.blaze3d.systems.RenderSystem.clearStencil(0);
                        com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_STENCIL_BUFFER_BIT, Minecraft.ON_OSX);
                    }
                } else if (hasScope && iAttachment != null) {
                    // ステンシルが残っている場合は、スコープの描き直しは不要
                    if (scopePosPath != null && !stencilKept) {
                        poseStack.pushPose();
                        for (com.tacz.guns.client.model.bedrock.BedrockPart p : scopePosPath) {
                            p.translateAndRotateAndScale(poseStack);
                        }
                        reRenderingScope = true;
                        try {
                            com.tacz.guns.client.model.functional.AttachmentRender.renderAttachment(
                                    scopeItem, getCurrentGunItem(), com.tacz.guns.api.item.attachment.AttachmentType.SCOPE,
                                    poseStack, transformType, safeLight, safeOverlay, bufferSource);
                        } finally {
                            reRenderingScope = false;
                        }
                        poseStack.popPose();
                    }
                    java.util.Optional<com.tacz.guns.client.resource.index.ClientAttachmentIndex> attachmentIndex =
                            com.tacz.guns.api.TimelessAPI.getClientAttachmentIndex(iAttachment.getAttachmentId(scopeItem));
                    final boolean[] stencilUsed = {false};
                    attachmentIndex.ifPresent(index -> {
                        if (index.isScope()) {
                            com.tacz.guns.util.RenderHelper.enableItemEntityStencilTest();
                            com.mojang.blaze3d.systems.RenderSystem.stencilFunc(org.lwjgl.opengl.GL11.GL_GREATER, 127, 0xFF);
                            stencilUsed[0] = true;
                        }
                    });
                    boolean opticalAiming = false;
                    if (stencilUsed[0] && transformType.firstPerson() && mc2.player != null) {
                        try {
                            float aimProg = com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator.fromLocalPlayer(mc2.player)
                                    .getClientAimingProgress(mc2.getTimer().getGameTimeDeltaPartialTick(false));
                            opticalAiming = aimProg > 0.35f;
                        } catch (Throwable ignored) {
                            opticalAiming = true;
                        }
                    }
                    com.mojang.blaze3d.systems.RenderSystem.stencilOp(
                            org.lwjgl.opengl.GL11.GL_KEEP, org.lwjgl.opengl.GL11.GL_KEEP, org.lwjgl.opengl.GL11.GL_KEEP);
                    boolean deferScoped = com.example.taczmeshloader.render.MeleeTranslucentHandPass.beginCaptureScope(
                            isGuiLike, com.tacz.guns.compat.iris.IrisCompat.isRenderShadow(),
                            transformType.firstPerson() && !opticalAiming, stack);
                    try {
                        renderPolyMeshWithStencil(poseStack, bufferSource, effectiveTexture, safeLight, safeOverlay, useVBO);
                    } finally {
                        if (deferScoped) {
                            com.example.taczmeshloader.render.MeleeTranslucentHandPass.endCaptureScope();
                        }
                    }
                    if (stencilUsed[0]) {
                        com.tacz.guns.util.RenderHelper.disableItemEntityStencilTest();
                    }
                    com.mojang.blaze3d.systems.RenderSystem.clearStencil(0);
                    com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_STENCIL_BUFFER_BIT, Minecraft.ON_OSX);
                } else {
                    boolean deferNormal = com.example.taczmeshloader.render.MeleeTranslucentHandPass.beginCaptureScope(
                            isGuiLike, com.tacz.guns.compat.iris.IrisCompat.isRenderShadow(),
                            transformType.firstPerson(), stack);
                    try {
                        renderPolyMeshNormal(poseStack, bufferSource, effectiveTexture, safeLight, safeOverlay, useVBO);
                    } finally {
                        if (deferNormal) {
                            com.example.taczmeshloader.render.MeleeTranslucentHandPass.endCaptureScope();
                        }
                    }
                    if (stencilKept) {
                        com.tacz.guns.util.RenderHelper.disableItemEntityStencilTest();
                        com.mojang.blaze3d.systems.RenderSystem.clearStencil(0);
                        com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_STENCIL_BUFFER_BIT, Minecraft.ON_OSX);
                    }
                }
                if (!hideClassicAdsGun && tmlGunSurface) {
                    com.example.taczmeshloader.render.GunSurfacePass.draw(this.polyMeshModel, poseStack, effectiveTexture, safeLight, stack);
                }
                if (!hideClassicAdsGun && allowRigArms && polyMeshModel != null) {
                    var spp = polyMeshModel.getSocketPoseProvider();
                    org.joml.Matrix4f lHand = this.rigBoneProfile.hasLeftArmBones() ? spp.getCapturedPose(this.rigBoneProfile.leftHandBone) : null;
                    org.joml.Matrix4f lFore = !this.rigBoneProfile.leftForeArmBone.isEmpty() ? spp.getCapturedPose(this.rigBoneProfile.leftForeArmBone) : null;
                    org.joml.Matrix4f rHand = this.rigBoneProfile.hasRightArmBones() ? spp.getCapturedPose(this.rigBoneProfile.rightHandBone) : null;
                    org.joml.Matrix4f rFore = !this.rigBoneProfile.rightForeArmBone.isEmpty() ? spp.getCapturedPose(this.rigBoneProfile.rightForeArmBone) : null;
                    rigArmRenderer.renderArms(lHand, lFore, rHand, rFore, this.rigBoneProfile, safeLight, null, null);
                }
            } finally {
                if (pushedVmProj) {
                    com.example.taczmeshloader.engine.rig.ViewModelCameraController.popViewModelProjection();
                }
            }
            if (!isGuiLike) {
                mc2.gameRenderer.lightTexture().turnOffLightLayer();
            }
            updateReloadShell(stack, transformType.firstPerson());
            if (isFirstPersonFx && hasFxParticles()) {
                com.example.taczmeshloader.render.FxParticles.onSourceRendered(this);
            }
            poseStack.popPose();
            if (!isGuiLike && transformType != ItemDisplayContext.GUI
                    && !com.example.taczmeshloader.tacz.ClassicSniperScopeManager.shouldHideGunInClassicAds(stack, transformType)) {
                com.example.taczmeshloader.charm.CharmRenderer.render(
                        this, this.polyMeshModel, stack, poseStack, bufferSource, transformType, safeLight, safeOverlay);
            }
            if (isFirstPersonFx && com.example.taczmeshloader.render.GunFxDepthPolicy.enabled(this)
                    && validLocalOwner(mc2) && !activeFxEmitters().isEmpty()
                    && !(shaderPipeLoaded && !oculusHandPass)) {
                double itemFov = com.tacz.guns.client.event.CameraSetupEvent.ITEM_MODEL_FOV_DYNAMICS.get();
                double worldFov = com.tacz.guns.client.event.CameraSetupEvent.WORLD_FOV_DYNAMICS.get();
                float scale = itemFov > 0 && worldFov > 0
                        ? (float) (Math.tan(Math.toRadians(itemFov) / 2.0) / Math.tan(Math.toRadians(worldFov) / 2.0)) : 1f;
                if (Float.isFinite(scale) && scale > 0f) {
                    if (!com.example.taczmeshloader.render.MeshyBuffers.endOculusBatch(bufferSource)
                            && bufferSource instanceof MultiBufferSource.BufferSource bs) {
                        bs.endBatch();
                    }
                    com.example.taczmeshloader.render.FxHeldDepth.capture(this, 1f, scale, polyMeshModel.wasCutoutDirectVbo());
                }
            }
        } finally {
            for (int i = offsetCount - 1; i >= 0; i--) {
                int base = i * 3;
                offsetParts[i].offsetX = savedOffsets[base];
                offsetParts[i].offsetY = savedOffsets[base + 1];
                offsetParts[i].offsetZ = savedOffsets[base + 2];
            }
            if (tmlGunSurface) {
                com.example.taczmeshloader.render.GunSurfacePass.end(this.polyMeshModel);
            }
            this.polyMeshModel.tml$endFrame();
            if (tmlPushedDissolve) {
                com.example.taczmeshloader.render.dissolve.MeshDissolveContext.popFpGunIfActive();
            }
            if (shouldRestoreAcceleration) {
                com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }


    /**

     * geo.json を読み込み、poly_mesh ボーンを PolyMeshModel に登録する。
     *
     * <h3>キューブ・メッシュ混在対応</h3>
     * cubes の消去は一切行わない。理由は次の通り:
     * <ul>
     *   <li><b>poly_mesh のみ</b>のボーンは geo.json 上で cubes が元々空。
     *       TacZ 側は何も描画しないため PolyMesh との二重描画は起きない。</li>
     *   <li><b>cubes のみ</b>のボーンは PolyMeshModel の meshMap に存在しないため
     *       PolyMesh 側は何もしない。TacZ が正常にキューブを描画する。</li>
     *   <li><b>両方を持つ混在ボーン</b>は TacZ がキューブを、PolyMesh がメッシュを
     *       それぞれ描画し、両者が正しく合わさる。cubes を消す必要はない。</li>
     * </ul>
     */

    // =========================================================================
    // PolyMesh 描画ヘルパー
    // =========================================================================

    // 【TacZ 1.2.0 対応】TacZ から渡された描画先バッファ（MultiBufferSource）を使い、
    // 書き出しは MeshyBuffers にまとめた（IrisCompat.endBatch の引数の型が変わったため）。
    private void renderPolyMeshWithStencil(PoseStack poseStack, MultiBufferSource bufferSource,
                                           ResourceLocation tex, int light, int overlay, boolean useVBO) {
        polyMeshModel.renderCutoutOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
        com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, tex);
        if (polyMeshModel.hasTranslucentMeshes()) {
            boolean deferred = com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive()
                    && !polyMeshModel.tml$hasActiveLayerThisFrame()
                    && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                            tex,
                            com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                            true,
                            0f, 0f, 1f, 1f,
                            vc -> polyMeshModel.renderTranslucentConsumer(poseStack, vc, light, overlay));
            if (!deferred) {
                polyMeshModel.renderTranslucentOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
                if (!com.tacz.guns.compat.iris.IrisCompat.endBatch(bufferSource)) {
                    com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, RenderType.entityTranslucentCull(tex));
                }
            }
        }
        renderPerBoneTexturesAndGlow(poseStack, bufferSource, light, overlay, true);
        renderEmissivePass(poseStack, bufferSource, light, overlay, currentActiveSkin);
        renderStarflowPass(poseStack, bufferSource, overlay, currentActiveSkin);
        if (!com.example.taczmeshloader.config.TmlClientConfig.skipMeshInThisShadowPass()) {
            com.example.taczmeshloader.render.GunLineFx.render(polyMeshModel, poseStack, currentActiveSkin);
        }
    }

    private void renderStarflowPass(PoseStack poseStack, MultiBufferSource bufferSource, int overlay, String skinId) {
        if (polyMeshModel == null || !polyMeshModel.hasStarflowBones()) return;
        if (!com.example.taczmeshloader.config.TmlClientConfig.starflowEnabled()) return;
        if (this.skinNoStarflow.contains(skinId)) return;
        StarflowCfg cfg = this.skinStarflow.getOrDefault(skinId, this.defaultStarflow);
        if (cfg == null) return;
        float t = (float) ((System.nanoTime() / 1e9) % 3600.0);
        float uOff = (t * cfg.speedU) % 1f;
        float vOff = (t * cfg.speedV) % 1f;
        if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive()
                && !polyMeshModel.tml$hasActiveLayerThisFrame()) {
            java.util.Set<String> sfBones = polyMeshModel.getStarflowBones();
            if (!sfBones.isEmpty() && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                    cfg.texture,
                    com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ADDITIVE,
                    false,
                    uOff, vOff, 1f, 1f,
                    vc -> polyMeshModel.renderSubsetConsumer(poseStack, vc, sfBones, 15728880, overlay, cfg.r, cfg.g, cfg.b, cfg.alpha))) {
                return;
            }
        }
        com.example.taczmeshloader.render.MeshyRenderTypes.setStarflowOffset(uOff, vOff);
        polyMeshModel.renderStarflow(poseStack, bufferSource, cfg.texture, overlay, cfg.r, cfg.g, cfg.b, cfg.alpha);
    }

    private void renderPolyMeshNormal(PoseStack poseStack, MultiBufferSource bufferSource,
                                      ResourceLocation tex, int light, int overlay, boolean useVBO) {
        polyMeshModel.renderCutoutOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
        com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, tex);
        if (polyMeshModel.hasTranslucentMeshes()) {
            boolean deferred = com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive()
                    && !polyMeshModel.tml$hasActiveLayerThisFrame()
                    && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                            tex,
                            com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                            true,
                            0f, 0f, 1f, 1f,
                            vc -> polyMeshModel.renderTranslucentConsumer(poseStack, vc, light, overlay));
            if (!deferred) {
                polyMeshModel.renderTranslucentOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
                com.example.taczmeshloader.render.MeshyBuffers.flushTranslucent(bufferSource, tex);
            }
        }
        renderPerBoneTexturesAndGlow(poseStack, bufferSource, light, overlay, false);
        renderEmissivePass(poseStack, bufferSource, light, overlay, currentActiveSkin);
        renderStarflowPass(poseStack, bufferSource, overlay, currentActiveSkin);
        if (!com.example.taczmeshloader.config.TmlClientConfig.skipMeshInThisShadowPass()) {
            com.example.taczmeshloader.render.GunLineFx.render(polyMeshModel, poseStack, currentActiveSkin);
        }
    }

    private String currentActiveSkin = "base";
    private List<BoneTexGroup> currentBoneGroups = java.util.Collections.emptyList();

    private void renderPerBoneTexturesAndGlow(PoseStack poseStack, MultiBufferSource bufferSource,
                                              int light, int overlay, boolean flushImmediately) {
        List<BoneTexGroup> groups = this.currentBoneGroups;
        if (groups == null || groups.isEmpty() || polyMeshModel == null) return;
        boolean inShadow = com.example.taczmeshloader.config.TmlClientConfig.skipMeshInThisShadowPass();
        float timeSec = (System.nanoTime() % 1_000_000_000_000L) * 1.0e-9f;
        for (BoneTexGroup g : groups) {
            if (inShadow && ((g.glow && !"opaque".equals(g.blendMode)) || "glass".equals(g.blendMode))) continue;
            float u = g.speedU * timeSec;
            float v = g.speedV * timeSec;
            if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive()
                    && !polyMeshModel.tml$hasActiveLayerThisFrame()) {
                if ("glass".equals(g.blendMode)) {
                    if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                            g.texture,
                            com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                            false,
                            0f, 0f, 1f, 1f,
                            vc -> polyMeshModel.renderSubsetConsumer(poseStack, vc, g.bones, light, overlay, 1f, 1f, 1f, 1f))) {
                        continue;
                    }
                } else if (g.glow && !"opaque".equals(g.blendMode)) {
                    int deferMode = "translucent".equals(g.blendMode)
                            ? com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ALPHA
                            : com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ADDITIVE;
                    int dLight = ("translucent".equals(g.blendMode) && u == 0f && v == 0f) ? light : 15728880;
                    if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                            g.texture,
                            deferMode,
                            false,
                            u, v, 1f, 1f,
                            vc -> polyMeshModel.renderSubsetConsumer(poseStack, vc, g.bones, dLight, overlay, g.r, g.g, g.b, g.alpha))) {
                        continue;
                    }
                }
            }
            RenderType rt;
            int drawLight;
            if (g.glow) {
                drawLight = 15728880;
                if ("opaque".equals(g.blendMode)) {
                    rt = (u != 0f || v != 0f)
                            ? com.example.taczmeshloader.render.MeshyRenderTypes.flowOpaque(g.texture, u, v)
                            : RenderType.entityCutoutNoCull(g.texture);
                } else if ("translucent".equals(g.blendMode)) {
                    rt = com.example.taczmeshloader.render.MeshyRenderTypes.glowTranslucent(g.texture, u, v);
                    if (u == 0f && v == 0f) drawLight = light;
                } else {
                    rt = com.example.taczmeshloader.render.MeshyRenderTypes.glowAdditive(g.texture, u, v);
                }
            } else if ("glass".equals(g.blendMode)) {
                drawLight = light;
                rt = RenderType.entityTranslucent(g.texture);
            } else {
                drawLight = light;
                rt = RenderType.entityCutoutNoCull(g.texture);
            }
            boolean restoreAr = g.glow && com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
            if (restoreAr) com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
            try {
                com.mojang.blaze3d.vertex.VertexConsumer vc = bufferSource.getBuffer(rt);
                if (g.glow && (g.r < 0.999f || g.g < 0.999f || g.b < 0.999f || g.alpha < 0.999f)) {
                    vc = glowTintVc.reset(vc, g.r, g.g, g.b, g.alpha);
                }
                polyMeshModel.renderSubsetConsumer(poseStack, vc, g.bones, drawLight, overlay, 1f, 1f, 1f, 1f);
                if (flushImmediately || g.glow) {
                    com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, rt);
                } else {
                    com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, g.texture);
                }
            } finally {
                if (restoreAr) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }

    private void renderEmissivePass(PoseStack poseStack, MultiBufferSource bufferSource,
                                    int light, int overlay, String skinId) {
        if (polyMeshModel == null || com.example.taczmeshloader.config.TmlClientConfig.skipMeshInThisShadowPass()) return;
        EmissiveSpec spec = skinEmissives.getOrDefault(skinId, defaultEmissive);
        if (spec == null || spec.texture == null) return;
        float alpha = spec.alpha;
        if (spec.pulseHz > 0f && spec.pulseAmt > 0f) {
            float t = (System.nanoTime() % 1_000_000_000_000L) * 1.0e-9f;
            float wave = 0.5f + 0.5f * (float) Math.sin(t * spec.pulseHz * Math.PI * 2.0);
            alpha = Math.max(0f, Math.min(1f, alpha * (1f - spec.pulseAmt + spec.pulseAmt * wave)));
        }
        java.util.Set<String> bodyBones = polyMeshModel.getEmissiveBodyBones();
        if (bodyBones.isEmpty()) return;
        final float fAlpha = alpha;
        if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive()
                && !polyMeshModel.tml$hasActiveLayerThisFrame()
                && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                        spec.texture,
                        com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ADDITIVE,
                        false,
                        0f, 0f, 1f, 1f,
                        vc -> polyMeshModel.renderSubsetConsumer(poseStack, vc, bodyBones, 15728880, overlay, spec.r, spec.g, spec.b, fAlpha))) {
            return;
        }
        boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (restoreAr) com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        try {
            RenderType rt = com.example.taczmeshloader.render.MeshyRenderTypes.glowAdditive(spec.texture, 0f, 0f);
            com.mojang.blaze3d.vertex.VertexConsumer vc = glowTintVc.reset(bufferSource.getBuffer(rt), spec.r, spec.g, spec.b, alpha);
            polyMeshModel.renderSubsetConsumer(poseStack, vc, bodyBones, 15728880, overlay, 1f, 1f, 1f, 1f);
            com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, rt);
        } finally {
            if (restoreAr) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
        }
    }

    private List<BoneTexGroup> getBoneTexGroups(String skinId) {
        if (polyMeshModel == null) return java.util.Collections.emptyList();
        return cachedBoneTexGroups.computeIfAbsent(skinId, id -> {
            Map<String, String> btex = polyMeshModel.getBoneTexturesForSkin(id);
            if (btex.isEmpty()) return java.util.Collections.emptyList();
            Map<String, List<String>> byKey = new LinkedHashMap<>();
            Map<String, BoneTexGroup> meta = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : btex.entrySet()) {
                String boneName = e.getKey();
                ResourceLocation texLoc = GunSkinCatalog.normalizeTextureLocation(e.getValue());
                if (texLoc == null) continue;
                boolean glow = polyMeshModel.isGlowBone(boneName);
                String mode = "none";
                float alpha = 1f, su = 0f, sv = 0f, tr = 1f, tg = 1f, tb = 1f;
                if (glow) {
                    String explicit = polyMeshModel.getGlowBlendMode(boneName);
                    if (explicit != null) mode = explicit;
                    else if (polyMeshModel.isGlowOpaque(boneName)) mode = "opaque";
                    else mode = "additive";
                    alpha = polyMeshModel.getGlowAlpha(boneName);
                    float[] sc = polyMeshModel.getGlowScroll(boneName);
                    if (sc != null) { su = sc[0]; sv = sc[1]; }
                    float[] ti = polyMeshModel.getGlowTint(boneName, id);
                    if (ti != null) { tr = ti[0]; tg = ti[1]; tb = ti[2]; }
                } else {
                    String lower = boneName.toLowerCase(java.util.Locale.ROOT);
                    if (lower.contains("translucent") || lower.contains("lens_glass")) {
                        mode = "glass";
                    }
                }
                String key = texLoc + "|" + glow + "|" + mode + "|" + alpha + "|" + su + "|" + sv + "|" + tr + "|" + tg + "|" + tb;
                byKey.computeIfAbsent(key, k -> new ArrayList<>()).add(boneName);
                final String fMode = mode;
                final float fAlpha = alpha, fSu = su, fSv = sv, fTr = tr, fTg = tg, fTb = tb;
                meta.computeIfAbsent(key, k -> new BoneTexGroup(texLoc, glow, fMode, fAlpha, fSu, fSv, fTr, fTg, fTb, new java.util.LinkedHashSet<>()));
            }
            List<BoneTexGroup> out = new ArrayList<>(byKey.size());
            for (Map.Entry<String, List<String>> e : byKey.entrySet()) {
                BoneTexGroup m = meta.get(e.getKey());
                out.add(new BoneTexGroup(m.texture, m.glow, m.blendMode, m.alpha, m.speedU, m.speedV, m.r, m.g, m.b,
                        java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(e.getValue()))));
            }
            return java.util.Collections.unmodifiableList(out);
        });
    }

    private java.util.Set<String> getBoneTexOverrideSet(String skinId) {
        if (polyMeshModel == null) return java.util.Collections.emptySet();
        return cachedBoneTexOverrides.computeIfAbsent(skinId, id -> {
            Map<String, String> btex = polyMeshModel.getBoneTexturesForSkin(id);
            if (btex.isEmpty()) return java.util.Collections.emptySet();
            return java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(btex.keySet()));
        });
    }

    // =========================================================================
    // 【AR 対応】Accelerated Rendering 使用時の描画（Forge 1.20.1 版からの移植）
    // =========================================================================

    /** renderWithAccelerated の実行中だけ true（renderAccelerated でメッシュを描くかの判定に使う） */
    private boolean arRenderActive = false;
    /** 今回の描画でメッシュを描き終えたか（二重描画・描き漏れ防止） */
    private boolean arMeshesDrawn = false;
    private ResourceLocation arTexture = null;
    private int arLight = 0;
    private int arOverlay = 0;

    /**
     * AR 使用時の描画。ステンシル操作・描画の確定・ライトマップの切り替えなど
     * 「その場で GL を操作する処理」は一切行わず、すべて TacZ と AR の仕組みに任せる。
     * TacZ の render は AR 使用時に {@link #renderAccelerated} を呼ぶので、TML はそれを上書きし、
     * TacZ がキューブを描き終えた直後に、同じレイヤーでメッシュを描く。
     */
    private void renderWithAccelerated(PoseStack poseStack, ItemStack stack, ItemDisplayContext transformType,
                                       RenderType renderType, int light, int overlay,
                                       float red, float green, float blue, float alpha,
                                       MultiBufferSource bufferSource, ResourceLocation effectiveTexture) {
        arMeshesDrawn = false;
        arTexture = effectiveTexture;
        arLight = light;
        arOverlay = overlay;
        arRenderActive = true;
        try {
            super.render(poseStack, stack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
        } finally {
            arRenderActive = false;
        }
        if (!arMeshesDrawn) {
            // 念のため: TacZ が AR 用の経路を通らなかった場合は、今のレイヤーのまま描く
            drawMeshesForAccelerated(poseStack, bufferSource);
        }
        if (!com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen()
                && transformType != ItemDisplayContext.GUI) {
            com.example.taczmeshloader.charm.CharmRenderer.render(
                    this, this.polyMeshModel, stack, poseStack, bufferSource, transformType, light, overlay);
        }
    }

    /**
     * TacZ 本体の AR 用描画（BedrockGunModel#renderAccelerated）を上書き。
     *
     * <p>【スコープのレンズに銃が映り込む修正】TacZ は「レンズ部分には銃本体を描かない」ステンシル処理を、
     * レイヤー -940 の直前・直後の処理として登録する。しかし AR はこの処理を「そのレイヤーで実際に
     * 何かを描いたとき」にしか受け取らないため、キューブが 1 つも無い（全部メッシュの）銃では
     * TacZ の処理が一度も登録されない。そこで TacZ と同じ処理を TML 自身も登録する。</p>
     */
    @Override
    public void renderAccelerated(PoseStack matrixStack, ItemStack gunItem, ItemDisplayContext transformType,
                                  RenderType renderType, int light, int overlay, MultiBufferSource bufferSource) {
        super.renderAccelerated(matrixStack, gunItem, transformType, renderType, light, overlay, bufferSource);
        if (!arRenderActive || arMeshesDrawn) return;

        final boolean useScopeStencil = currentScopeUsesStencil();
        com.tacz.guns.compat.ar.ARCompat.setRenderLayer(-943 + 3);
        com.tacz.guns.compat.ar.ARCompat.setRenderBeforeFunction(() -> {
            if (useScopeStencil) {
                com.tacz.guns.util.RenderHelper.enableItemEntityStencilTest();
                com.mojang.blaze3d.systems.RenderSystem.stencilFunc(org.lwjgl.opengl.GL11.GL_GREATER, 127, 0xFF);
            }
            com.mojang.blaze3d.systems.RenderSystem.stencilOp(
                    org.lwjgl.opengl.GL11.GL_KEEP, org.lwjgl.opengl.GL11.GL_KEEP, org.lwjgl.opengl.GL11.GL_KEEP);
        });
        com.tacz.guns.compat.ar.ARCompat.setRenderAfterFunction(() -> {
            com.tacz.guns.util.RenderHelper.disableItemEntityStencilTest();
            com.mojang.blaze3d.systems.RenderSystem.clearStencil(0);
            com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_STENCIL_BUFFER_BIT, Minecraft.ON_OSX);
        });
        try {
            drawMeshesForAccelerated(matrixStack, bufferSource);
        } finally {
            com.tacz.guns.compat.ar.ARCompat.resetRenderAfterFunction();
            com.tacz.guns.compat.ar.ARCompat.resetRenderBeforeFunction();
            com.tacz.guns.compat.ar.ARCompat.resetRenderLayer();
        }
    }

    /**
     * 今付いているスコープが、銃本体にステンシル処理を必要とするか（TacZ の renderAccelerated と同じ判定）。
     * TacZ の render の中で呼ぶこと（付いているアタッチメントの情報は render の中で更新されるため）。
     */
    private boolean currentScopeUsesStencil() {
        ItemStack scopeItem = getCurrentAttachmentItem().get(com.tacz.guns.api.item.attachment.AttachmentType.SCOPE);
        if (scopePosPath == null || scopeItem == null || scopeItem.isEmpty()) return false;
        com.tacz.guns.api.item.IAttachment iAttachment = com.tacz.guns.api.item.IAttachment.getIAttachmentOrNull(scopeItem);
        if (iAttachment == null) return false;
        return TimelessAPI.getClientAttachmentIndex(iAttachment.getAttachmentId(scopeItem))
                .map(com.tacz.guns.client.resource.index.ClientAttachmentIndex::isScope)
                .orElse(false);
    }

    /** メッシュを描く（VBO は使わず通常描画 → PolyMesh#renderAccelerated で AR に載る）。 */
    private void drawMeshesForAccelerated(PoseStack poseStack, MultiBufferSource bufferSource) {
        arMeshesDrawn = true;
        if (arTexture == null) return;
        polyMeshModel.renderCutoutOnly(poseStack, bufferSource, arTexture, arLight, arOverlay, false);
        if (polyMeshModel.hasTranslucentMeshes()) {
            polyMeshModel.renderTranslucentOnly(poseStack, bufferSource, arTexture, arLight, arOverlay, false);
        }
        renderPerBoneTexturesAndGlow(poseStack, bufferSource, arLight, arOverlay, false);
        renderEmissivePass(poseStack, bufferSource, arLight, arOverlay, currentActiveSkin);
        renderStarflowPass(poseStack, bufferSource, arOverlay, currentActiveSkin);
        if (!com.example.taczmeshloader.config.TmlClientConfig.skipMeshInThisShadowPass()) {
            com.example.taczmeshloader.render.GunLineFx.render(polyMeshModel, poseStack, currentActiveSkin);
        }
    }

    public void loadPolyMesh(ResourceLocation modelLocation) {
        try {
            if (this.polyMeshModel != null) {
                this.polyMeshModel.close();
            }

            var resource = Minecraft.getInstance().getResourceManager()
                    .getResource(modelLocation).orElseThrow();

            try (var in = resource.open()) {
                JsonObject rawJson = com.example.taczmeshloader.core.PolyMeshDiskCache.parseGeoJsonCached(in.readAllBytes());

                IPolyMeshBone adaptedRoot = new IPolyMeshBone() {
                    @Override public String getName()    { return "meshy_dummy_root"; }
                    @Override public float getPivotX()   { return 0; }
                    @Override public float getPivotY()   { return 0; }
                    @Override public float getPivotZ()   { return 0; }
                    @Override public float getRotX()     { return 0; }
                    @Override public float getRotY()     { return 0; }
                    @Override public float getRotZ()     { return 0; }
                    @Override public boolean isVisible() { return true; }
                    @Override public void applyTransform(PoseStack ps) {}
                    @Override
                    public List<? extends IPolyMeshBone> getChildren() {
                        if (cachedRootChildren != null) return cachedRootChildren;
                        cachedRootChildren = getShouldRender().stream()
                                .map(TaczPartAdapter::new).collect(Collectors.toList());
                        return cachedRootChildren;
                    }
                };

                this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
                this.staticScales = new java.util.HashMap<>(this.polyMeshModel.getStaticScales());
                applyStaticScales();
                this.sourceGeo = modelLocation;
                this.gunConfig = GunConfig.fromGeo(rawJson);
                applyFxAndShotConfig(this.gunConfig);
                com.example.taczmeshloader.render.GunFxDepthPolicy.bind(this, this.gunConfig);
                com.example.taczmeshloader.render.GunLineFx.configure(this.polyMeshModel, rawJson);
                if (this.gunConfig != null) {
                    this.polyMeshModel.tml$setDissolveConfig(this.gunConfig.tml$getDissolveConfig());
                }
                com.example.taczmeshloader.tacz.InspectAttachmentPolicy.bind(this, this.gunConfig);
                this.inspectFadePolicy = com.example.taczmeshloader.render.InspectMeshFade.get(this.gunConfig);
                loadSkinExtras(modelLocation, rawJson);
                com.example.taczmeshloader.charm.CharmRenderer.registerSocketsForGun(this.polyMeshModel, rawJson);

                // cubes の消去は一切行わない（クラス Javadoc 参照）

                this.cachedTexture = null;
                this.cachedRootChildren = null;

                com.example.taczmeshloader.render.ShaderStateTracker.register(this.polyMeshModel);
                cachedHasMagMesh = this.polyMeshModel.hasMeshInSubtree(GunModelConstant.MAG_NORMAL_NODE);
                cachedHasAdditionalMagMesh = this.polyMeshModel.hasMeshInSubtree(GunModelConstant.MAG_ADDITIONAL_NODE);

                // loadPolyMesh 後に additional_magazine の FunctionalRenderer を再セットアップする。
                // BedrockGunModel のコンストラクタで setFunctionalRenderer が呼ばれた時点では
                // cachedHasMagMesh / cachedHasAdditionalMagMesh がまだ false のため、
                // PolyMesh 描画のフックが適用されていない。
                // poly_mesh が確定した今のタイミングで改めてフックを適用する。
                if (cachedHasMagMesh || cachedHasAdditionalMagMesh) {
                    applyAdditionalMagazineMeshHook();
                }

                MESH_LOG.info("[MeshyLoader] Loaded poly_mesh from: {}", modelLocation);
            }
        } catch (Exception e) {
            MESH_LOG.error("[MeshyDebug][loadPolyMesh] FAILED: location={}", modelLocation, e);
        }
    }

    /**
     * additional_magazine ボーンの FunctionalRenderer に poly_mesh 描画フックを適用する。
     *
     * <p>このメソッドは loadPolyMesh() の末尾から呼ばれる。
     * BedrockGunModel のコンストラクタで設定された FunctionalRenderer の上に、
     * PolyMesh の magazine サブツリー描画を追加でラップする。</p>
     *
     * <h3>描画戦略</h3>
     * <ul>
     *   <li>TacZ オリジナルの FunctionalRenderer（キューブ描画 + visible 制御）を先に実行</li>
     *   <li>additional_magazine の visible が true のとき（アニメーション中）のみ、
     *       続けて poly_mesh の magazine サブツリーを同じ VertexConsumer に書き込む</li>
     *   <li>additional_magazine サブツリー自体に poly_mesh がある場合はそちらも描画</li>
     * </ul>
     */
    private void applyAdditionalMagazineMeshHook() {
        com.tacz.guns.client.model.bedrock.ModelRendererWrapper wrapper =
                modelMap.get(GunModelConstant.MAG_ADDITIONAL_NODE);
        if (wrapper == null) return;

        com.tacz.guns.client.model.bedrock.BedrockPart part = wrapper.getModelRenderer();
        if (!(part instanceof com.tacz.guns.client.model.FunctionalBedrockPart functionalPart)) return;

        // 現在セットされている FunctionalRenderer を取得しておく
        // （BedrockGunModel のコンストラクタが設定した renderAdditionalMagazine ラムダ）
        java.util.function.Function<com.tacz.guns.client.model.bedrock.BedrockPart,
                IFunctionalRenderer> existingFunction = functionalPart.functionalRenderer;

        functionalPart.functionalRenderer = (bp) -> {
            // 既存のレンダラー（TacZ オリジナル: キューブ描画）を取得
            IFunctionalRenderer originalRenderer = (existingFunction != null) ? existingFunction.apply(bp) : null;

            // 【TacZ 1.2.0 対応】IFunctionalRenderer に描画先バッファ付きの render が追加されたため、
            // 両方の版を実装し、バッファ付きで呼ばれた場合は TacZ オリジナルにもそのまま渡す。
            return new IFunctionalRenderer() {
                @Override
                public void render(PoseStack poseStack, com.mojang.blaze3d.vertex.VertexConsumer vertexBuffer,
                                   ItemDisplayContext transformType, int light, int overlay) {
                    if (originalRenderer != null) {
                        originalRenderer.render(poseStack, vertexBuffer, transformType, light, overlay);
                    }
                    renderMagazineMesh(bp, poseStack, vertexBuffer, light, overlay);
                }

                @Override
                public void render(PoseStack poseStack, com.mojang.blaze3d.vertex.VertexConsumer vertexBuffer,
                                   ItemDisplayContext transformType, int light, int overlay,
                                   MultiBufferSource bufferSource) {
                    if (originalRenderer != null) {
                        originalRenderer.render(poseStack, vertexBuffer, transformType, light, overlay, bufferSource);
                    }
                    renderMagazineMesh(bp, poseStack, vertexBuffer, light, overlay);
                }
            };
        };
    }

    /** additional_magazine 用の poly_mesh 描画（旧ラムダ内の処理をそのまま移動）。 */
    private void renderMagazineMesh(com.tacz.guns.client.model.bedrock.BedrockPart bp, PoseStack poseStack,
                                    com.mojang.blaze3d.vertex.VertexConsumer vertexBuffer, int light, int overlay) {

        // 2. additional_magazine の visible が true のときのみ poly_mesh を描画する。
        //    visible は ModelAdditionalMagazineListener によってアニメーション再生中に
        //    true にセットされる。false のときは描画しない（TacZ と同じ挙動）。
        if (!bp.visible) return;

        if (hasPolyMesh()) {
            // 2a. magazine（MAG_NORMAL_NODE）サブツリーの poly_mesh を描画。
            //     TacZ オリジナルが magazine キューブを複製して描画するのと同様に、
            //     PolyMesh 側も magazine メッシュを additional_magazine の座標に描画する。
            if (cachedHasMagMesh) {
                polyMeshModel.renderSubtreeDirect(
                        GunModelConstant.MAG_NORMAL_NODE, poseStack, vertexBuffer, light, overlay);
            }
            // 2b. additional_magazine サブツリー自体の poly_mesh を描画。
            if (cachedHasAdditionalMagMesh) {
                polyMeshModel.renderSubtreeDirect(
                        GunModelConstant.MAG_ADDITIONAL_NODE, poseStack, vertexBuffer, light, overlay);
            }
        }
    }

    /**
     * BedrockGunModel のコンストラクタが MAG_ADDITIONAL_NODE に対して
     * setFunctionalRenderer を呼んだタイミングでは、まだ loadPolyMesh() が
     * 実行されていないため cachedHasMagMesh が false になっている。
     * そのため、ここでは super を呼ぶだけにとどめ、実際のフック適用は
     * loadPolyMesh() 末尾の applyAdditionalMagazineMeshHook() に委ねる。
     */
    @Override
    public void setFunctionalRenderer(String node,
                                      java.util.function.Function<com.tacz.guns.client.model.bedrock.BedrockPart,
                                              IFunctionalRenderer> function) {
        super.setFunctionalRenderer(node, function);
        // loadPolyMesh() 後に再度呼ばれた場合（外部から上書き）は何もしない。
        // フック適用は loadPolyMesh() → applyAdditionalMagazineMeshHook() が担う。
    }

    /**
     * アニメーション用リスナーのサプライ。
     * BedrockGunModel の実装を継承しつつ、additional_magazine ノードに対して
     * {@link MeshAdditionalMagazineListener} を返すことで、
     * poly_mesh モデルの additional_magazine サブツリーの visible も
     * 同時に制御する。
     */
    @Override
    public AnimationListener supplyListeners(String nodeName, ObjectAnimationChannel.ChannelType type) {
        AnimationListener listener = super.supplyListeners(nodeName, type);
        if (listener == null) return null;

        if (GunModelConstant.MAG_ADDITIONAL_NODE.equals(nodeName) && hasPolyMesh()
                && (cachedHasMagMesh || cachedHasAdditionalMagMesh)) {
            // BedrockGunModel.supplyListeners は MAG_ADDITIONAL_NODE に対して
            // すでに ModelAdditionalMagazineListener を返している（BedrockPart.visible を true にする）。
            // ここではさらにそれをラップして、PolyMeshModel 側の除外制御も連動させる。
            return new MeshAdditionalMagazineListener(listener, this);
        }
        return listener;
    }

    /**
     * アニメーションリセット時に additional_magazine poly_mesh の除外設定も
     * cleanAnimationTransform に合わせてリセットする。
     */
    @Override
    public void cleanAnimationTransform() {
        super.cleanAnimationTransform();
        applyStaticScales();
        // super.cleanAnimationTransform() が additionalMagazineNode.visible = false にする。
        // PolyMeshModel 側の除外設定は render() の冒頭で毎フレーム再設定するため、
        // ここで明示的にリセットする必要はない。
    }

    private void applyStaticScales() {
        if (staticScales.isEmpty()) return;
        for (Map.Entry<String, float[]> entry : staticScales.entrySet()) {
            com.tacz.guns.client.model.bedrock.ModelRendererWrapper wrapper = modelMap.get(entry.getKey());
            if (wrapper != null) {
                float[] sc = entry.getValue();
                wrapper.setScaleX(sc[0]);
                wrapper.setScaleY(sc[1]);
                wrapper.setScaleZ(sc[2]);
            }
        }
    }

    /**
     * 【TacZ 1.2.0 新スコープレンズ対応】TML がステンシル作り直しのためにスコープを
     * 描き直している最中なら true（描画スレッドからのみ使う）。
     */
    private static boolean reRenderingScope = false;

    public static boolean isReRenderingScope() { return reRenderingScope; }

    public boolean hasPolyMesh() { return polyMeshModel != null; }

    /**
     * 【TacZ 1.2.0 対応】読み込んだファイルに実際にメッシュが含まれていれば true。
     * hasPolyMesh() は「メッシュ読み込み処理が動いたか」しか見ておらず、
     * キューブだけのモデルでも true になるため、こちらで中身まで確認する。
     */
    public boolean hasMeshData() { return polyMeshModel != null && polyMeshModel.hasAnyMesh(); }

    public float getFirstPersonFov() {
        if (this.rigBoneProfile.enabled && this.rigBoneProfile.viewModelFov > 0f) {
            return this.rigBoneProfile.viewModelFov;
        }
        return this.gunConfig != null ? this.gunConfig.firstPersonFov : 0f;
    }

    public com.example.taczmeshloader.engine.rig.RigBoneProfile getRigBoneProfile() {
        return this.rigBoneProfile;
    }

    /** LODモデル用テクスチャを固定する。checkLod介入時に呼ぶ。 */
    private void loadSkinExtras(ResourceLocation modelLocation, JsonObject rawJson) {
        this.skinTextures.clear();
        this.skinEmissives.clear();
        this.skinStarflow.clear();
        this.skinNoStarflow.clear();
        this.skinBoneOffsets.clear();
        this.skinIronViewBones.clear();
        this.skinSightPathCache.clear();
        this.defaultStarflow = null;
        this.cachedBoneTexGroups.clear();
        this.cachedBoneTexOverrides.clear();
        this.defaultEmissive = null;
        this.lightSkyCap = -1;
        this.lightBlockCap = -1;
        this.lightSkyKeep = 0f;
        this.lightBlockKeep = 0f;
        this.skinNbtKey = "MeshSkin";
        this.defaultSkinId = "base";
        if (rawJson == null || !rawJson.has("extras") || !rawJson.get("extras").isJsonObject()) return;
        JsonObject extras = rawJson.getAsJsonObject("extras");
        GunSkinCatalog.rememberGeoSkins(modelLocation, extras);
        if (extras.has("light_limit") && extras.get("light_limit").isJsonObject()) {
            JsonObject ll = extras.getAsJsonObject("light_limit");
            if (ll.has("sky") && ll.get("sky").isJsonPrimitive()) this.lightSkyCap = ll.get("sky").getAsInt();
            if (ll.has("block") && ll.get("block").isJsonPrimitive()) this.lightBlockCap = ll.get("block").getAsInt();
            if (ll.has("keep") && ll.get("keep").isJsonPrimitive()) {
                float k = ll.get("keep").getAsFloat();
                this.lightSkyKeep = k;
                this.lightBlockKeep = k;
            }
            if (ll.has("sky_keep") && ll.get("sky_keep").isJsonPrimitive()) this.lightSkyKeep = ll.get("sky_keep").getAsFloat();
            if (ll.has("block_keep") && ll.get("block_keep").isJsonPrimitive()) this.lightBlockKeep = ll.get("block_keep").getAsFloat();
        }
        if (extras.has("starflow") && extras.get("starflow").isJsonObject()) {
            this.defaultStarflow = parseStarflowCfg(extras.getAsJsonObject("starflow"));
        }
        if (extras.has("emissive") && extras.get("emissive").isJsonObject()) {
            this.defaultEmissive = parseEmissiveSpec(extras.getAsJsonObject("emissive"));
        }
        if (extras.has("skin_nbt_key") && extras.get("skin_nbt_key").isJsonPrimitive()) {
            String k = extras.get("skin_nbt_key").getAsString().trim();
            if (!k.isEmpty()) this.skinNbtKey = k;
        }
        if (!extras.has("skins") || !extras.get("skins").isJsonArray()) return;
        JsonArray arr = extras.getAsJsonArray("skins");
        boolean first = true;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject sk = el.getAsJsonObject();
            if (!sk.has("id") || !sk.get("id").isJsonPrimitive()) continue;
            String id = sk.get("id").getAsString().trim();
            if (id.isEmpty()) continue;
            if (first) {
                this.defaultSkinId = id;
                first = false;
            }
            if (sk.has("texture") && sk.get("texture").isJsonPrimitive()) {
                ResourceLocation tex = GunSkinCatalog.normalizeTextureLocation(sk.get("texture").getAsString());
                if (tex != null) {
                    this.skinTextures.put(id, tex);
                }
            }
            if (sk.has("emissive") && sk.get("emissive").isJsonObject()) {
                EmissiveSpec es = parseEmissiveSpec(sk.getAsJsonObject("emissive"));
                this.skinEmissives.put(id, es);
            }
            if (sk.has("starflow")) {
                JsonElement sfEl = sk.get("starflow");
                if (sfEl.isJsonPrimitive() && sfEl.getAsJsonPrimitive().isBoolean() && !sfEl.getAsBoolean()) {
                    this.skinNoStarflow.add(id);
                } else if (sfEl.isJsonObject()) {
                    StarflowCfg c = parseStarflowCfg(sfEl.getAsJsonObject());
                    if (c != null) this.skinStarflow.put(id, c);
                }
            }
            if (sk.has("bone_offsets") && sk.get("bone_offsets").isJsonObject()) {
                Map<String, float[]> offsets = new LinkedHashMap<>();
                JsonObject bo = sk.getAsJsonObject("bone_offsets");
                for (Map.Entry<String, JsonElement> be : bo.entrySet()) {
                    JsonElement val = be.getValue();
                    JsonArray arrPos = val != null && val.isJsonArray() ? val.getAsJsonArray()
                            : (val != null && val.isJsonObject() && val.getAsJsonObject().has("position")
                            && val.getAsJsonObject().get("position").isJsonArray()
                            ? val.getAsJsonObject().getAsJsonArray("position") : null);
                    if (arrPos != null && arrPos.size() >= 3) {
                        float dx = arrPos.get(0).getAsFloat();
                        float dy = arrPos.get(1).getAsFloat();
                        float dz = arrPos.get(2).getAsFloat();
                        if (Float.isFinite(dx) && Float.isFinite(dy) && Float.isFinite(dz)) {
                            offsets.put(be.getKey(), new float[]{dx, dy, dz});
                        }
                    }
                }
                if (!offsets.isEmpty()) this.skinBoneOffsets.put(id, offsets);
            }
            if (sk.has("iron_view_bone") && sk.get("iron_view_bone").isJsonPrimitive()) {
                String ivb = sk.get("iron_view_bone").getAsString().trim();
                if (!ivb.isEmpty()) this.skinIronViewBones.put(id, ivb);
            }
        }
    }

    @Nullable
    private static StarflowCfg parseStarflowCfg(JsonObject sf) {
        if (!sf.has("texture") || !sf.get("texture").isJsonPrimitive()) return null;
        ResourceLocation tex = GunSkinCatalog.normalizeTextureLocation(sf.get("texture").getAsString());
        if (tex == null) return null;
        float su = sf.has("speed_u") ? sf.get("speed_u").getAsFloat() : 0.03f;
        float sv = sf.has("speed_v") ? sf.get("speed_v").getAsFloat() : 0.01f;
        float alpha = sf.has("alpha") ? sf.get("alpha").getAsFloat() : 1.0f;
        float r = 1f, g = 1f, b = 1f;
        if (sf.has("tint") && sf.get("tint").isJsonArray()) {
            JsonArray t = sf.getAsJsonArray("tint");
            if (t.size() >= 3) {
                r = t.get(0).getAsFloat();
                g = t.get(1).getAsFloat();
                b = t.get(2).getAsFloat();
            }
        }
        return new StarflowCfg(tex, su, sv, alpha, r, g, b);
    }

    private static EmissiveSpec parseEmissiveSpec(JsonObject o) {
        ResourceLocation tex = null;
        if (o.has("texture") && o.get("texture").isJsonPrimitive()) {
            String raw = o.get("texture").getAsString().trim();
            if (!raw.isEmpty()) tex = GunSkinCatalog.normalizeTextureLocation(raw);
        }
        float r = 1f, g = 1f, b = 1f;
        if (o.has("tint") && o.get("tint").isJsonArray()) {
            JsonArray arr = o.getAsJsonArray("tint");
            if (arr.size() > 0) r = arr.get(0).getAsFloat();
            if (arr.size() > 1) g = arr.get(1).getAsFloat();
            if (arr.size() > 2) b = arr.get(2).getAsFloat();
        }
        float alpha = o.has("alpha") ? o.get("alpha").getAsFloat() : 1f;
        float pulseHz = o.has("pulse_hz") ? o.get("pulse_hz").getAsFloat() : 0f;
        float pulseAmt = o.has("pulse_amt") ? o.get("pulse_amt").getAsFloat() : 0f;
        return new EmissiveSpec(tex, r, g, b, alpha, pulseHz, pulseAmt);
    }

    private String resolveActiveSkinId(@Nullable ItemStack stack) {
        if (stack != null && !stack.isEmpty()) {
            CompoundTag tag = TmlItemData.getTag(stack);
            if (tag != null && tag.contains(this.skinNbtKey)) {
                String val = tag.getString(this.skinNbtKey).trim();
                if (!val.isEmpty()) return val;
            }
        }
        return this.defaultSkinId;
    }

    private ResourceLocation resolveEffectiveTexture(String activeSkin, ResourceLocation baseTex) {
        if (this.skinTextures.isEmpty() || this.overrideTexture != null) return baseTex;
        ResourceLocation tex = this.skinTextures.get(activeSkin);
        return tex != null ? tex : baseTex;
    }

    public void setOverrideTexture(ResourceLocation texture) {
        this.overrideTexture = texture;
        this.cachedTexture = null;
    }

    public static void register() {
        com.tacz.guns.api.client.other.GunModelTypeManager.registerModelType(
                "mesh", TaczPolyMeshGunModel::new);
        MESH_LOG.info("[TacZMeshLoader] Registered TacZ model type: meshy");
    }

    // =========================================================================
    // 内部クラス
    // =========================================================================

    /**
     * additional_magazine アニメーションリスナーの PolyMesh 対応版。
     *
     * <p>BedrockGunModel の {@link ModelAdditionalMagazineListener} は
     * {@code BedrockPart.visible = true} にするだけだが、このリスナーは
     * {@link PolyMeshModel#clearExcludeSubtree()} を追加で呼ぶことで、
     * render() 冒頭で設定した除外を解除し、FunctionalRenderer 経由での
     * poly_mesh 描画が正しく動くようにする。</p>
     *
     * <p>実際の poly_mesh 描画は {@link #applyAdditionalMagazineMeshHook()} が
     * セットした FunctionalRenderer 内で行うため、ここでは除外制御のみ担当する。</p>
     */
    private static class MeshAdditionalMagazineListener implements AnimationListener {
        private final AnimationListener delegate;
        private final TaczPolyMeshGunModel model;

        MeshAdditionalMagazineListener(AnimationListener delegate, TaczPolyMeshGunModel model) {
            this.delegate = delegate;
            this.model = model;
        }

        @Override
        public void update(float[] values, boolean blend) {
            delegate.update(values, blend);
            // additional_magazine アニメーション再生中は polyMeshModel の
            // additional_magazine サブツリー除外を解除する。
            // これにより FunctionalRenderer 内の renderSubtreeDirect が機能する。
            if (model.polyMeshModel != null) {
                model.polyMeshModel.clearExcludeSubtree();
            }
        }

        @Override
        public float[] initialValue() { return delegate.initialValue(); }

        @Override
        public ObjectAnimationChannel.ChannelType getType() { return delegate.getType(); }
    }

    /**
     * BedrockPart（TacZ ボーン）を {@link IPolyMeshBone} に適合させるアダプタ。
     */
    private static class TaczPartAdapter implements IPolyMeshBone {
        private final BedrockPart part;
        private List<IPolyMeshBone> cachedChildren;
        TaczPartAdapter(BedrockPart part) { this.part = part; }
        @Override public String getName()        { return part.name == null ? "" : part.name; }
        @Override public float getPivotX()       { return part.x; }
        @Override public float getPivotY()       { return part.y; }
        @Override public float getPivotZ()       { return part.z; }
        @Override public float getRotX()         { return part.xRot; }
        @Override public float getRotY()         { return part.yRot; }
        @Override public float getRotZ()         { return part.zRot; }
        @Override public float getScaleX()       { return part.xScale == 0 ? 1f : part.xScale; }
        @Override public float getScaleY()       { return part.yScale == 0 ? 1f : part.yScale; }
        @Override public float getScaleZ()       { return part.zScale == 0 ? 1f : part.zScale; }
        @Override public float getOffsetX()      { return part.offsetX; }
        @Override public float getOffsetY()      { return part.offsetY; }
        @Override public float getOffsetZ()      { return part.offsetZ; }
        @Override public org.joml.Quaternionf getAdditionalQuaternion() { return part.additionalQuaternion; }
        @Override public boolean isVisible()     { return part.visible; }
        @Override public boolean isIlluminated() { return part.illuminated; }
        @Override
        public List<? extends IPolyMeshBone> getChildren() {
            if (cachedChildren != null) return cachedChildren;
            cachedChildren = new ArrayList<>();
            if (part.children != null) {
                for (BedrockPart c : part.children) cachedChildren.add(new TaczPartAdapter(c));
            }
            return cachedChildren;
        }
        @Override public void applyTransform(PoseStack ps) { part.translateAndRotateAndScale(ps); }
    }

    // =========================================================================
    // FxParticleSource + ShotFx + Hand Projection Bridge
    // =========================================================================
    private static volatile TaczPolyMeshGunModel LAST_LOCAL_FP_MODEL = null;
    private volatile ItemStack lastSkinStack = ItemStack.EMPTY;
    private volatile List<GunConfig.FxEmitter> fxEmitters = List.of();
    private volatile List<GunConfig.FxEmitter> fxBridgeSource = null;
    private volatile ItemStack fxBridgeStack = null;
    private volatile String fxBridgeSkin = null;
    private volatile String fxBridgeNbtSig = null;
    private volatile List<GunConfig.FxEmitter> fxBridgeSelected = List.of();
    private volatile boolean fxDeferUntilHand = false;
    private com.tacz.guns.api.client.animation.ObjectAnimationRunner[] fxBridgeRunners = null;

    private final org.joml.Matrix4f fxHandProjection = new org.joml.Matrix4f();
    private final org.joml.Matrix4f fxHandView = new org.joml.Matrix4f();
    private final org.joml.Matrix4f fxWorldProjection = new org.joml.Matrix4f();
    private final org.joml.Matrix4f fxWorldView = new org.joml.Matrix4f();
    private final org.joml.Matrix4f fxHeldToWorld = new org.joml.Matrix4f();
    private final org.joml.Matrix4f fxProjectionScratch = new org.joml.Matrix4f();
    private long fxHandProjectionFrame = -1L;
    private boolean fxHandProjectionOculus = false;
    private long fxMatchedProjectionFrame = -1L;
    private boolean fxMatchedProjection = false;

    private boolean SHOT_FX_ENABLED = false;
    private String SHOT_FX_MUZZLE_BONE = "";
    private float SHOT_FX_AIM_THRESHOLD = 0.9f;
    private String SHOT_FX_HIP_PARTICLE = "";
    private int SHOT_FX_HIP_COUNT = 0;
    private double SHOT_FX_HIP_SPEED = 0.0;
    private String SHOT_FX_CHAIN_PARTICLE = "";
    private double SHOT_FX_CHAIN_SPACING = 0.5;
    private int SHOT_FX_CHAIN_WAVES = 1;
    private double SHOT_FX_CHAIN_RANGE = 32.0;
    private double SHOT_FX_CHAIN_JITTER = 0.0;

    private void applyFxAndShotConfig(@Nullable GunConfig cfg) {
        com.example.taczmeshloader.render.FxParticles.invalidateIndependentAnimation(this);
        this.independentClip = cfg == null ? null : cfg.independentAnimation;
        this.independentBinding = null;
        this.reloadEjectFired = false;
        if (cfg == null) {
            hideFirstPersonArms = false;
            rigBoneProfile = com.example.taczmeshloader.engine.rig.RigBoneProfile.DISABLED;
            rigCaptureBonesCache = null;
            reloadEjectAction = "";
            reloadEjectFrom = 0f;
            reloadEjectTo = 0f;
            reloadEjectVx = 0f;
            reloadEjectVy = 0f;
            reloadEjectVz = 0f;
            fxEmitters = List.of();
            SHOT_FX_ENABLED = false;
            SHOT_FX_MUZZLE_BONE = "";
            fxBridgeSource = null;
            fxBridgeSelected = List.of();
            fxDeferUntilHand = false;
            fxHandProjectionFrame = -1L;
            fxHandProjectionOculus = false;
            fxMatchedProjectionFrame = -1L;
            fxMatchedProjection = false;
            return;
        }
        hideFirstPersonArms = cfg.hideFirstPersonArms;
        rigBoneProfile = cfg.nativeRig != null
                ? cfg.nativeRig
                : com.example.taczmeshloader.engine.rig.RigBoneProfile.DISABLED;
        rigCaptureBonesCache = null;
        reloadEjectAction = cfg.reloadEjectAction == null ? "" : cfg.reloadEjectAction;
        reloadEjectFrom = cfg.reloadEjectFrom;
        reloadEjectTo = cfg.reloadEjectTo;
        reloadEjectVx = cfg.reloadEjectVx;
        reloadEjectVy = cfg.reloadEjectVy;
        reloadEjectVz = cfg.reloadEjectVz;
        SHOT_FX_ENABLED = cfg.shotFxEnabled;
        SHOT_FX_MUZZLE_BONE = cfg.shotFxMuzzleBone == null ? "" : cfg.shotFxMuzzleBone;
        SHOT_FX_AIM_THRESHOLD = cfg.shotFxAimThreshold;
        SHOT_FX_HIP_PARTICLE = cfg.shotFxHipBurstParticle == null ? "" : cfg.shotFxHipBurstParticle;
        SHOT_FX_HIP_COUNT = cfg.shotFxHipBurstCount;
        SHOT_FX_HIP_SPEED = cfg.shotFxHipBurstSpeed;
        SHOT_FX_CHAIN_PARTICLE = cfg.shotFxChainParticle == null ? "" : cfg.shotFxChainParticle;
        SHOT_FX_CHAIN_SPACING = cfg.shotFxChainSpacing;
        SHOT_FX_CHAIN_WAVES = cfg.shotFxChainWaves;
        SHOT_FX_CHAIN_RANGE = cfg.shotFxChainRange;
        SHOT_FX_CHAIN_JITTER = cfg.shotFxChainJitter;
        fxEmitters = cfg.fxEmitters.isEmpty() ? List.of() : List.copyOf(cfg.fxEmitters);
        fxBridgeSource = null;
        fxBridgeSelected = List.of();
        fxDeferUntilHand = false;
        if (polyMeshModel != null) {
            java.util.LinkedHashSet<String> bones = new java.util.LinkedHashSet<>();
            if (!SHOT_FX_MUZZLE_BONE.isEmpty()) bones.add(SHOT_FX_MUZZLE_BONE);
            for (GunConfig.FxEmitter em : fxEmitters) {
                if (em.bone != null && !em.bone.isEmpty()) bones.add(em.bone);
                if (em.beam != null && em.beam.targetBone != null && !em.beam.targetBone.isEmpty()) {
                    bones.add(em.beam.targetBone);
                }
            }
            polyMeshModel.setFxCaptureBones(bones);
        }
    }

    @Override
    public boolean getRenderHand() {
        if (this.suppressSuperRenderHand) {
            return false;
        }
        return !this.hideFirstPersonArms && super.getRenderHand();
    }

    @Override
    public List<BedrockPart> getIronSightPath() {
        if (!skinIronViewBones.isEmpty()) {
            ItemStack stack = null;
            try {
                com.tacz.guns.api.client.other.KeepingItemRenderer kir =
                        com.tacz.guns.api.client.other.KeepingItemRenderer.getRenderer();
                if (kir != null) stack = kir.getCurrentItem();
            } catch (Throwable ignored) {
            }
            if (stack == null || stack.isEmpty()) {
                Minecraft mc = Minecraft.getInstance();
                stack = (mc != null && mc.player != null) ? mc.player.getMainHandItem() : this.lastSkinStack;
            }
            String activeSkin = resolveActiveSkinId(stack);
            String boneName = skinIronViewBones.get(activeSkin);
            if (boneName != null && !boneName.isEmpty()) {
                List<BedrockPart> custom = skinSightPathCache.computeIfAbsent(boneName, bn -> {
                    com.tacz.guns.client.model.bedrock.ModelRendererWrapper w = this.modelMap.get(bn);
                    return w != null ? this.getPath(w) : java.util.Collections.emptyList();
                });
                if (custom != null && !custom.isEmpty()) {
                    return custom;
                }
            }
        }
        return super.getIronSightPath();
    }

    private float findActionProgress(ItemStack stack, String wanted) {
        var opt = TimelessAPI.getGunDisplay(stack);
        if (opt.isEmpty()) return -1f;
        var sm = opt.get().getAnimationStateMachine();
        if (sm == null) return -1f;
        var ctl = sm.getAnimationController();
        if (ctl == null) return -1f;
        for (int track = 0; track < 16; track++) {
            var runner = ctl.getAnimation(track);
            if (runner == null) continue;
            var t = runner.getTransitionTo();
            if (t != null) runner = t;
            if (wanted.equals(runner.getAnimation().name)) {
                return runner.getProgressNs() / 1e9f;
            }
        }
        return -1f;
    }

    private void updateReloadShell(ItemStack stack, boolean firstPerson) {
        if (!firstPerson || reloadEjectAction.isEmpty()) {
            reloadEjectFired = false;
            return;
        }
        float prog = findActionProgress(stack, reloadEjectAction);
        if (prog < 0f) {
            reloadEjectFired = false;
            return;
        }
        if (!reloadEjectFired && prog >= reloadEjectFrom && prog <= reloadEjectTo) {
            reloadEjectFired = true;
            try {
                com.tacz.guns.client.model.functional.ShellRender sr0 = getShellRender(0);
                if (sr0 != null) {
                    sr0.addShell(new org.joml.Vector3f(reloadEjectVx, reloadEjectVy, reloadEjectVz));
                }
            } catch (Exception shellErr) {
                MESH_LOG.error("[MeshLoader] reload eject failed", shellErr);
            }
        } else if (prog < reloadEjectFrom || prog > reloadEjectTo) {
            reloadEjectFired = false;
        }
    }

    public static TaczPolyMeshGunModel lastLocalFirstPersonModel() { return LAST_LOCAL_FP_MODEL; }
    public ItemStack lastRenderStack() { return lastSkinStack; }
    public boolean hasFxParticles() { return !fxEmitters.isEmpty(); }
    public boolean isShotFxEnabled() { return SHOT_FX_ENABLED && polyMeshModel != null && !SHOT_FX_MUZZLE_BONE.isEmpty(); }
    public boolean rawShotFxEnabled() { return SHOT_FX_ENABLED; }
    public String rawShotFxBone() { return SHOT_FX_MUZZLE_BONE; }
    public boolean rawHasPolyMesh() { return polyMeshModel != null; }
    public String getShotFxHipBurstParticle() { return SHOT_FX_HIP_PARTICLE; }
    public int getShotFxHipBurstCount() { return SHOT_FX_HIP_COUNT; }
    public double getShotFxHipBurstSpeed() { return SHOT_FX_HIP_SPEED; }
    public String getShotFxChainParticle() { return SHOT_FX_CHAIN_PARTICLE; }
    public double getShotFxChainSpacing() { return SHOT_FX_CHAIN_SPACING; }
    public int getShotFxChainWaves() { return SHOT_FX_CHAIN_WAVES; }
    public double getShotFxChainRange() { return SHOT_FX_CHAIN_RANGE; }
    public double getShotFxChainJitter() { return SHOT_FX_CHAIN_JITTER; }

    private void captureFxHandProjection(org.joml.Matrix4f preRenderProjection, org.joml.Matrix4f preRenderModelView, boolean oculusHandPass) {
        fxHandProjection.set(preRenderProjection);
        if (preRenderModelView != null && preRenderModelView.isFinite()) {
            fxHandView.set(preRenderModelView);
        } else {
            fxHandView.identity();
        }
        fxHandProjectionFrame = com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId();
        fxHandProjectionOculus = oculusHandPass;
        fxMatchedProjection = false;
        fxMatchedProjectionFrame = -1L;
    }

    private boolean prepareFxHeldProjection() {
        long frame = com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId();
        if (frame <= 0L) return false;
        if (fxMatchedProjectionFrame == frame) return fxMatchedProjection;
        fxMatchedProjection = false;
        if (fxHandProjectionFrame != frame
                || !com.example.taczmeshloader.render.FxParticles.copyLevelProjection(fxWorldProjection, fxWorldView)) {
            return false;
        }
        fxMatchedProjection = com.example.taczmeshloader.render.FxHandProjection.map(
                fxHandProjection, fxHandView, fxWorldProjection, fxWorldView,
                fxHeldToWorld, fxProjectionScratch);
        if (fxMatchedProjection) fxMatchedProjectionFrame = frame;
        return fxMatchedProjection;
    }

    @Override
    public boolean copyFxHeldHandTransform(org.joml.Matrix4f outHandClipFromLocal, org.joml.Matrix4f outHeldToWorld) {
        if (!prepareFxHeldProjection()) return false;
        outHandClipFromLocal.set(fxHandProjection).mul(fxHandView);
        outHeldToWorld.set(fxHeldToWorld);
        return outHandClipFromLocal.isFinite() && outHeldToWorld.isFinite();
    }

    @Override
    public boolean validLocalOwner(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null || !mc.player.isAlive()
                || mc.getCameraEntity() != mc.player || !mc.options.getCameraType().isFirstPerson()
                || this.sourceGeo == null || !this.hasFxParticles()) {
            return false;
        }
        ItemStack held = mc.player.getMainHandItem();
        if (held.isEmpty() || !ItemStack.isSameItem(this.lastSkinStack, held)) return false;
        return com.example.taczmeshloader.client.GunSkinCatalog.modelBelongsTo(this.sourceGeo, held);
    }

    @Override
    public boolean isShooterAiming(Minecraft mc) {
        if (mc == null || mc.player == null) return false;
        try {
            Float progress = com.tacz.guns.entity.sync.ModSyncedEntityData.AIMING_PROGRESS_KEY.getValue(mc.player);
            if (progress != null) return progress >= SHOT_FX_AIM_THRESHOLD;
        } catch (Throwable ignored) {}
        return false;
    }

    @Override
    public float getInspectProgressSeconds(ItemStack stack) {
        return com.example.taczmeshloader.tacz.InspectAttachmentPolicy.liveProgress(this, stack);
    }

    public net.minecraft.world.phys.Vec3 getShotFxMuzzleWorld(Minecraft mc) {
        if (polyMeshModel == null || SHOT_FX_MUZZLE_BONE.isEmpty()) return null;
        org.joml.Matrix4f pose = polyMeshModel.getFxCapturedPose(SHOT_FX_MUZZLE_BONE);
        return pose == null ? null : toWorldPos(mc, pose);
    }

    @Override
    public net.minecraft.world.phys.Vec3 fxBoneWorld(String bone, float ox, float oy, float oz, boolean boneSpace, Minecraft mc) {
        if (bone == null || bone.isEmpty() || polyMeshModel == null || mc == null) return null;
        if (prepareFxHeldProjection()) {
            org.joml.Matrix4f scratch = new org.joml.Matrix4f();
            if (!polyMeshModel.copyFxCapturedPose(bone, scratch)) return null;
            org.joml.Vector3f offset = new org.joml.Vector3f();
            if (boneSpace) scratch.transformPosition(offset.set(ox, oy, oz));
            else offset.set(scratch.m30() + ox, scratch.m31() + oy, scratch.m32() + oz);
            fxHeldToWorld.transformPosition(offset);
            return mc.gameRenderer.getMainCamera().getPosition().add(offset.x, offset.y, offset.z);
        }
        org.joml.Matrix4f pose = polyMeshModel.getFxCapturedPose(bone);
        if (pose == null) return null;
        if (ox != 0f || oy != 0f || oz != 0f) {
            pose = boneSpace ? new org.joml.Matrix4f(pose).translate(ox, oy, oz)
                    : new org.joml.Matrix4f(pose).setTranslation(pose.m30() + ox, pose.m31() + oy, pose.m32() + oz);
        }
        return toWorldPos(mc, pose);
    }

    @Override
    public boolean fxBoneWorldOffset(String bone, float ox, float oy, float oz, boolean boneSpace,
                                     Minecraft mc, float fovScale, org.joml.Matrix4f scratch, org.joml.Vector3f result) {
        if (polyMeshModel == null || !polyMeshModel.copyFxCapturedPose(bone, scratch)) return false;
        if (boneSpace) scratch.transformPosition(result.set(ox, oy, oz));
        else result.set(scratch.m30() + ox, scratch.m31() + oy, scratch.m32() + oz);
        if (prepareFxHeldProjection()) {
            fxHeldToWorld.transformPosition(result);
            return true;
        }
        if (fxHandProjectionFrame == com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId()) {
            fxHandView.transformPosition(result);
        } else {
            mc.gameRenderer.getMainCamera().rotation().conjugate(new org.joml.Quaternionf()).transform(result);
        }
        result.z *= fovScale;
        mc.gameRenderer.getMainCamera().rotation().transform(result);
        return true;
    }

    @Override
    public boolean fxBoneWorldPose(String bone, Minecraft mc, float fovScale, org.joml.Matrix4f result) {
        if (polyMeshModel == null || !polyMeshModel.copyFxCapturedPose(bone, result)) return false;
        if (prepareFxHeldProjection()) {
            fxProjectionScratch.set(fxHeldToWorld).mul(result);
            result.set(fxProjectionScratch);
            return true;
        }
        if (fxHandProjectionFrame == com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId()) {
            fxProjectionScratch.set(fxHandView).mul(result);
            result.set(fxProjectionScratch);
        } else {
            result.rotateLocal(mc.gameRenderer.getMainCamera().rotation().conjugate(new org.joml.Quaternionf()));
        }
        result.scaleLocal(1f, 1f, fovScale).rotateLocal(mc.gameRenderer.getMainCamera().rotation());
        return true;
    }

    private net.minecraft.world.phys.Vec3 toWorldPos(Minecraft mc, org.joml.Matrix4f camSpacePose) {
        net.minecraft.client.Camera cam = mc.gameRenderer.getMainCamera();
        double itemFov = com.tacz.guns.client.event.CameraSetupEvent.ITEM_MODEL_FOV_DYNAMICS.get();
        double levelFov = com.tacz.guns.client.event.CameraSetupEvent.WORLD_FOV_DYNAMICS.get();
        double fovScale = 1.0;
        if (itemFov > 0 && levelFov > 0) {
            fovScale = Math.tan(Math.toRadians(itemFov) / 2.0) / Math.tan(Math.toRadians(levelFov) / 2.0);
        }
        org.joml.Vector3f v = new org.joml.Vector3f(camSpacePose.m30(), camSpacePose.m31(), camSpacePose.m32());
        if (fxHandProjectionFrame == com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId()) {
            fxHandView.transformPosition(v);
        } else {
            cam.rotation().conjugate(new org.joml.Quaternionf()).transform(v);
        }
        v.z *= (float) fovScale;
        cam.rotation().transform(v);
        return cam.getPosition().add(v.x, v.y, v.z);
    }

    private static boolean fxNbtMatches(GunConfig.FxEmitter emitter, ItemStack stack) {
        if (emitter.nbtKey == null || emitter.nbtKey.isEmpty()) return true;
        var tag = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
        String val = (tag != null && tag.contains(emitter.nbtKey)) ? tag.getString(emitter.nbtKey) : "";
        if (val.isEmpty()) return emitter.nbtValues.isEmpty();
        return emitter.nbtValues.contains(val);
    }

    private static String fxNbtSignature(List<GunConfig.FxEmitter> emitters, ItemStack stack) {
        var tag = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
        if (emitters == null || stack == null || stack.isEmpty() || tag == null) return "";
        StringBuilder sb = null;
        for (GunConfig.FxEmitter em : emitters) {
            if (em.nbtKey != null && !em.nbtKey.isEmpty()) {
                if (sb == null) sb = new StringBuilder();
                sb.append(em.nbtKey).append('=').append(tag.getString(em.nbtKey)).append(';');
            }
        }
        return sb == null ? "" : sb.toString();
    }

    @Override
    public List<GunConfig.FxEmitter> activeFxEmitters() {
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = mc.player == null ? ItemStack.EMPTY : mc.player.getMainHandItem();
        String skin = resolveActiveSkinId(stack);
        if (skin == null || skin.isEmpty()) skin = "base";
        String nbtSig = fxNbtSignature(fxEmitters, stack);
        if (fxBridgeSource != fxEmitters || fxBridgeStack != stack
                || !java.util.Objects.equals(fxBridgeSkin, skin)
                || !java.util.Objects.equals(fxBridgeNbtSig, nbtSig)) {
            ArrayList<GunConfig.FxEmitter> selected = new ArrayList<>();
            boolean hasHeld = false;
            if (!stack.isEmpty() && fxEmitters != null) {
                for (GunConfig.FxEmitter emitter : fxEmitters) {
                    if (emitter.enabled
                            && (emitter.skins.isEmpty() || emitter.skins.contains(skin))
                            && fxNbtMatches(emitter, stack)) {
                        selected.add(emitter);
                        if ("held".equals(emitter.trigger)) hasHeld = true;
                    }
                }
            }
            fxDeferUntilHand = hasHeld;
            fxBridgeSource = fxEmitters;
            fxBridgeStack = stack;
            fxBridgeSkin = skin;
            fxBridgeNbtSig = nbtSig;
            if (fxBridgeSelected == null || !fxBridgeSelected.equals(selected)) {
                fxBridgeSelected = java.util.Collections.unmodifiableList(selected);
                if (fxBridgeRunners != null) java.util.Arrays.fill(fxBridgeRunners, null);
            }
        }
        return fxBridgeSelected == null ? List.of() : fxBridgeSelected;
    }

    @Override
    public boolean deferEmissionUntilHand() { return fxDeferUntilHand; }

    @Override
    public void sampleAnimations() {
        if (fxBridgeRunners == null) {
            fxBridgeRunners = new com.tacz.guns.api.client.animation.ObjectAnimationRunner[16];
        }
        java.util.Arrays.fill(fxBridgeRunners, null);
        activeFxEmitters();
        if (fxBridgeStack == null || fxBridgeStack.isEmpty()) return;
        var display = TimelessAPI.getGunDisplay(fxBridgeStack);
        if (display.isEmpty() || !com.example.taczmeshloader.client.GunSkinCatalog.modelBelongsTo(getSourceGeo(), fxBridgeStack)) return;
        var stateMachine = display.get().getAnimationStateMachine();
        if (stateMachine == null) return;
        var controller = stateMachine.getAnimationController();
        if (controller == null) return;
        for (int track = 0; track < fxBridgeRunners.length; track++) {
            var runner = controller.getAnimation(track);
            if (runner != null && runner.getTransitionTo() != null) runner = runner.getTransitionTo();
            if (runner != null && !runner.isStopped() && !runner.isHolding()) {
                fxBridgeRunners[track] = runner;
            }
        }
    }

    @Override
    public com.tacz.guns.api.client.animation.ObjectAnimationRunner animation(GunConfig.FxEmitter emitter) {
        if (fxBridgeRunners == null || fxBridgeSelected == null || !fxBridgeSelected.contains(emitter)) return null;
        for (var runner : fxBridgeRunners) {
            if (runner != null && emitter.animations.contains(runner.getAnimation().name)) return runner;
        }
        return null;
    }
}
