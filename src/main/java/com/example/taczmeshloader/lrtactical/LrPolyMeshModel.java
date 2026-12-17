package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.MeshyBatchFlushHandler;
import com.example.taczmeshloader.render.ShaderStateTracker;
import com.example.taczmeshloader.util.TmlItemData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import me.xjqsh.lrtactical.client.renderer.model.CustomBedrockModel;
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
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * LesRaisins Tactical Equipements 用の poly_mesh 対応モデルクラス。
 *
 * <p>NeoForge 1.21.1 版は、非公式移植版
 * （https://github.com/Nahiyus512/LesRaisins-Tactical-Equipements-1.21.1）に対応する。
 * 移植版の CustomBedrockModel / 各 DisplayInstance の構造は Forge 1.20.1 版と同じ。</p>
 *
 * <p>{@link CustomBedrockModel} のサブクラスであるため、poly_mesh を使わない
 * 通常の cubeモデルでも完全に同じ動作をする。
 * {@code LrDisplayInstanceMixin} が {@code @Redirect} で
 * {@code new CustomBedrockModel(...)} をこのクラスに差し替えることで、
 * AnimationController が最初からこのインスタンスに紐づく。</p>
 */
@OnlyIn(Dist.CLIENT)
public class LrPolyMeshModel extends CustomBedrockModel {

    private PolyMeshModel polyMeshModel;
    private LrFxSource fxSource;
    private final java.util.Map<String, com.example.taczmeshloader.render.MeleeSurfaceMaterial> surfaceMaterials = new java.util.LinkedHashMap<>();
    private ResourceLocation texture;
    private ResourceLocation baseTexture;
    private ResourceLocation geoLocation;
    private String skinNbtKey = "MeshSkin";
    private String defaultSkinId = "base";
    private final Map<String, ResourceLocation> skinTextures = new LinkedHashMap<>();
    private final Map<String, List<BoneTexGroup>> cachedBoneTexGroups = new java.util.HashMap<>();
    private final Map<String, java.util.Set<String>> cachedBoneTexOverrides = new java.util.HashMap<>();
    private final com.example.taczmeshloader.render.TintingVertexConsumer glowTintVc =
            new com.example.taczmeshloader.render.TintingVertexConsumer();
    private ItemStack skinStack = ItemStack.EMPTY;
    private List<IPolyMeshBone> cachedRootChildren = null;
    private LrPolyMeshModel thirdPersonRight;
    private LrPolyMeshModel thirdPersonLeft;
    private LrPolyMeshModel projectileModel;
    private LrPolyMeshModel displayModel;
    private boolean dualWieldThirdPerson = false;
    private boolean allowThirdPersonModels = true;

    public boolean hasThirdPersonPair() {
        return dualWieldThirdPerson && thirdPersonRight != null && thirdPersonLeft != null;
    }

    public boolean hasProjectileModel() {
        return projectileModel != null;
    }

    public boolean hasDisplayModel() {
        return displayModel != null;
    }

    private record BoneTexGroup(ResourceLocation texture, boolean glow, String blendMode, float alpha,
                                float speedU, float speedV, float r, float g, float b, java.util.Set<String> bones) {}

    @Nullable
    public ResourceLocation geoLocation() {
        return this.geoLocation;
    }

    public void setSkinStack(@Nullable ItemStack stack) {
        this.skinStack = stack != null ? stack : ItemStack.EMPTY;
        if (thirdPersonRight != null) thirdPersonRight.setSkinStack(this.skinStack);
        if (thirdPersonLeft != null) thirdPersonLeft.setSkinStack(this.skinStack);
        if (projectileModel != null) projectileModel.setSkinStack(this.skinStack);
        if (displayModel != null) displayModel.setSkinStack(this.skinStack);
    }

    private static final org.apache.logging.log4j.Logger MESH_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");

    public LrPolyMeshModel(BedrockModelPOJO pojo, BedrockVersion version) {
        super(pojo, version);
    }

    // -------------------------------------------------------------------------
    // レンダリング
    // -------------------------------------------------------------------------

    /**
     * 【LR Tactical 0.4.4 / TacZ 1.2.0 対応】
     * LR 0.4.3 以前は 5 引数版の render を、LR 0.4.4 からは描画先バッファ付きの
     * 6 引数版の render を呼ぶようになった。TacZ 1.2.0 では render のどの版も
     * 最終的にこの 10 引数版に集約されるため、ここだけを上書きすれば
     * LR のどのバージョンから呼ばれてもメッシュが描かれる。
     * （以前は 5 引数版だけを上書きしていたため、LR 0.4.4 ではメッシュが描かれなかった）
     * 描画先は TacZ / LR から渡されたバッファをそのまま使う。
     */
    @Override
    public void render(PoseStack poseStack, ItemDisplayContext transformType,
                       RenderType renderType, int light, int overlay,
                       float red, float green, float blue, float alpha,
                       MultiBufferSource bufferSource) {
        if (projectileModel != null && transformType == ItemDisplayContext.NONE) {
            projectileModel.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
            return;
        }
        if (transformType.firstPerson() && fxSource != null
                && !com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen()) {
            fxSource.bind(skinStack);
        }
        LrPolyMeshModel handModel = transformType == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                ? thirdPersonLeft : transformType == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                ? thirdPersonRight : null;
        if (handModel != null) {
            handModel.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
            return;
        }
        if (displayModel != null && (transformType == ItemDisplayContext.GROUND
                || transformType == ItemDisplayContext.FIXED
                || transformType == ItemDisplayContext.HEAD
                || transformType == ItemDisplayContext.GUI)) {
            displayModel.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
            return;
        }
        super.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
        renderPolyMeshLayer(poseStack, transformType, light, overlay, bufferSource);
    }

    private void renderPolyMeshLayer(PoseStack poseStack, ItemDisplayContext ctx,
                                     int light, int overlay, MultiBufferSource bufferSource) {
        if (polyMeshModel == null || texture == null) return;

        String activeSkin = resolveActiveSkinId(skinStack);
        ResourceLocation effectiveTex = resolveEffectiveTexture(activeSkin, baseTexture != null ? baseTexture : texture);
        polyMeshModel.setActiveSkin(activeSkin);
        polyMeshModel.updateBoneNbtVisibility(skinStack);
        polyMeshModel.setViewFilter(true, ctx == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || ctx == ItemDisplayContext.FIRST_PERSON_LEFT_HAND);
        polyMeshModel.setCustomPassBones(getBoneTexOverrideSet(activeSkin));

        Minecraft mc = Minecraft.getInstance();

        // GUI・HEAD などのアイコン/2D表示コンテキストでは、VBO 直接描画が
        // GUI のフレームバッファーに正しく書き込めずアイコンが透明になるため VBO を使わない。
        final boolean isIconContext = ctx == ItemDisplayContext.GUI
                || ctx == ItemDisplayContext.HEAD
                || ctx == ItemDisplayContext.FIXED
                || ctx == ItemDisplayContext.NONE;
        final boolean useVBO = !isIconContext;

        // インベントリのプレイヤープレビュー（近接武器等を手に持って表示する
        // ケースを含む）など、GUI 画面が開いている状態で lightTexture の
        // 有効/無効化を毎フレーム行うと重い処理になり、メニューを開いている間
        // FPS が大幅に低下することが分かっているため、画面が開いている間は
        // この操作をスキップする（VBO 自体は無効化しない）。
        final boolean isGuiLike = isIconContext || com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen();

        if (!isGuiLike) {
            mc.gameRenderer.lightTexture().turnOnLightLayer();
        }

        polyMeshModel.renderCutoutOnly(poseStack, bufferSource, effectiveTex, light, overlay, useVBO);
        com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, effectiveTex);

        if (polyMeshModel.hasTranslucentMeshes()) {
            polyMeshModel.renderTranslucentOnly(poseStack, bufferSource, effectiveTex, light, overlay, useVBO);
            com.example.taczmeshloader.render.MeshyBuffers.flushTranslucent(bufferSource, effectiveTex);
        }
        renderPerBoneTexturesAndGlow(poseStack, bufferSource, activeSkin, light, overlay);
        if (!isGuiLike && ctx.firstPerson() && fxSource != null) {
            fxSource.capture(polyMeshModel);
        }
        if (!isGuiLike && ctx.firstPerson() && !surfaceMaterials.isEmpty()) {
            var mat = surfaceMaterials.getOrDefault(activeSkin, surfaceMaterials.get("base"));
            if (mat != null) {
                com.example.taczmeshloader.render.MeleeSurfaceRenderer.capture(polyMeshModel, poseStack, mat, skinStack, skinNbtKey, light);
            }
        }

        if (!isGuiLike) {
            mc.gameRenderer.lightTexture().turnOffLightLayer();
        }
    }

    private void renderPerBoneTexturesAndGlow(PoseStack poseStack, MultiBufferSource bufferSource,
                                              String skinId, int light, int overlay) {
        List<BoneTexGroup> groups = getBoneTexGroups(skinId);
        if (groups.isEmpty() || polyMeshModel == null) return;
        boolean inShadow = com.example.taczmeshloader.config.TmlClientConfig.skipMeshInThisShadowPass();
        float timeSec = (System.nanoTime() % 1_000_000_000_000L) * 1.0e-9f;
        for (BoneTexGroup g : groups) {
            if (inShadow && g.glow && !"opaque".equals(g.blendMode)) continue;
            float u = g.speedU * timeSec;
            float v = g.speedV * timeSec;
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
            } else {
                drawLight = light;
                rt = RenderType.entityCutoutNoCull(g.texture);
            }
            com.mojang.blaze3d.vertex.VertexConsumer vc = bufferSource.getBuffer(rt);
            if (g.glow && (g.r < 0.999f || g.g < 0.999f || g.b < 0.999f || g.alpha < 0.999f)) {
                vc = glowTintVc.reset(vc, g.r, g.g, g.b, g.alpha);
            }
            polyMeshModel.renderSubsetConsumer(poseStack, vc, g.bones, drawLight, overlay, 1f, 1f, 1f, 1f);
            if (g.glow) {
                com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, rt);
            } else {
                com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, g.texture);
            }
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

    // -------------------------------------------------------------------------
    // poly_mesh ロード
    // -------------------------------------------------------------------------

    /**
     * geo_models/ に対応する poly_mesh JSON が存在すればロードする静的ヘルパー。
     * Mixin（= Mixinパッケージ外から呼べない制約あり）ではなく
     * このクラス自身のメソッドとして定義することで、Mixin から安全に呼べる。
     *
     * @param model         差し替え済みの LrPolyMeshModel インスタンス
     * @param modelLocation display JSON の "model" フィールド値
     * @param texture       解決済みテクスチャ ResourceLocation（textures/〜.png 形式）
     */
    public static void tryLoadPolyMesh(LrPolyMeshModel model,
                                       ResourceLocation modelLocation,
                                       ResourceLocation texture) {
        if (modelLocation == null) return;

        ResourceLocation geoPath = ResourceLocation.fromNamespaceAndPath(
                modelLocation.getNamespace(),
                "geo_models/" + modelLocation.getPath() + ".json"
        );

        // モデルファイルに poly_mesh が書かれている場合のみロード（なければ通常の cubeモデルとして動作）
        if (!com.example.taczmeshloader.tacz.GeoMeshProbe.containsPolyMesh(geoPath)) return;

        model.loadPolyMesh(geoPath, texture);
    }

    public void loadPolyMesh(ResourceLocation modelLocation, ResourceLocation texture) {
        this.texture = texture;
        this.baseTexture = texture;
        this.geoLocation = modelLocation;
        try {
            if (this.polyMeshModel != null) this.polyMeshModel.close();

            var resource = Minecraft.getInstance().getResourceManager()
                    .getResource(modelLocation).orElseThrow();

            try (var reader = new InputStreamReader(resource.open())) {
                JsonObject rawJson = JsonParser.parseReader(reader).getAsJsonObject();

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
                                .map(LrPartAdapter::new).collect(Collectors.toList());
                        return cachedRootChildren;
                    }
                };

                this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
                this.fxSource = null;
                if (allowThirdPersonModels && rawJson.has("extras")
                        && rawJson.getAsJsonObject("extras").has("fx")) {
                    try {
                        this.fxSource = new LrFxSource(this, rawJson.getAsJsonObject("extras"), this.polyMeshModel);
                    } catch (Exception err) {
                        MESH_LOG.error("[MeshyLoader] Failed to initialize FX source for {}", modelLocation, err);
                    }
                }
                this.surfaceMaterials.clear();
                if (rawJson.has("extras") && rawJson.get("extras").isJsonObject()) {
                    try {
                        this.surfaceMaterials.putAll(com.example.taczmeshloader.render.MeleeSurfaceMaterial.parse(rawJson.getAsJsonObject("extras")));
                    } catch (RuntimeException invalidSurface) {
                        MESH_LOG.warn("[MeshyLoader] Invalid melee surface config for {}: {}", modelLocation, invalidSurface.toString());
                    }
                }
                loadSkinExtras(modelLocation, rawJson);
                loadSubModels(modelLocation, rawJson);
                this.cachedRootChildren = null;
                ShaderStateTracker.register(this.polyMeshModel);
                MESH_LOG.info("[MeshyLoader] Loaded LR poly_mesh from: {}", modelLocation);
            }
        } catch (Exception e) {
            MESH_LOG.error("[MeshyDebug][LrPolyMeshModel] FAILED: location={}", modelLocation, e);
        }
    }

    private void loadSkinExtras(ResourceLocation modelLocation, JsonObject rawJson) {
        this.skinTextures.clear();
        this.cachedBoneTexGroups.clear();
        this.cachedBoneTexOverrides.clear();
        this.skinNbtKey = "MeshSkin";
        this.defaultSkinId = "base";
        if (rawJson == null || !rawJson.has("extras") || !rawJson.get("extras").isJsonObject()) return;
        JsonObject extras = rawJson.getAsJsonObject("extras");
        GunSkinCatalog.rememberGeoSkins(modelLocation, extras);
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
                if (tex != null) this.skinTextures.put(id, tex);
            }
        }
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

    private void loadSubModels(ResourceLocation modelLocation, JsonObject rawJson) {
        if (!allowThirdPersonModels || rawJson == null || !rawJson.has("extras") || !rawJson.get("extras").isJsonObject()) return;
        JsonObject extras = rawJson.getAsJsonObject("extras");
        if (projectileModel != null && projectileModel.polyMeshModel != null) projectileModel.polyMeshModel.close();
        if (displayModel != null && displayModel.polyMeshModel != null) displayModel.polyMeshModel.close();
        if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) thirdPersonRight.polyMeshModel.close();
        if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) thirdPersonLeft.polyMeshModel.close();
        projectileModel = null;
        displayModel = null;
        thirdPersonRight = null;
        thirdPersonLeft = null;
        dualWieldThirdPerson = false;
        if (extras.has("projectile_model") && extras.get("projectile_model").isJsonPrimitive()) {
            try {
                projectileModel = loadSubModel(extras.get("projectile_model").getAsString(), texture);
            } catch (Exception err) {
                MESH_LOG.warn("[MeshyLoader] Failed to load projectile_model for {}: {}", modelLocation, err.toString());
            }
        }
        if (extras.has("display_model") && extras.get("display_model").isJsonPrimitive()) {
            try {
                displayModel = loadSubModel(extras.get("display_model").getAsString(), texture);
            } catch (Exception err) {
                MESH_LOG.warn("[MeshyLoader] Failed to load display_model for {}: {}", modelLocation, err.toString());
            }
        }
        if (extras.has("third_person_hand_models") && extras.get("third_person_hand_models").isJsonObject()) {
            JsonObject hands = extras.getAsJsonObject("third_person_hand_models");
            try {
                if (hands.has("right") && hands.get("right").isJsonPrimitive()) {
                    thirdPersonRight = loadSubModel(hands.get("right").getAsString(), texture);
                }
                if (hands.has("left") && hands.get("left").isJsonPrimitive()) {
                    thirdPersonLeft = loadSubModel(hands.get("left").getAsString(), texture);
                }
                if (hands.has("dual_wield") && hands.get("dual_wield").isJsonPrimitive()) {
                    dualWieldThirdPerson = hands.get("dual_wield").getAsBoolean();
                } else {
                    dualWieldThirdPerson = (thirdPersonRight != null && thirdPersonLeft != null);
                }
            } catch (Exception err) {
                MESH_LOG.warn("[MeshyLoader] Failed to load third_person_hand_models for {}: {}", modelLocation, err.toString());
            }
        }
    }

    private LrPolyMeshModel loadSubModel(String name, @Nullable ResourceLocation tex) {
        ResourceLocation id = ResourceLocation.parse(name);
        BedrockModelPOJO pojo = com.tacz.guns.client.resource.ClientAssetsManager.INSTANCE.getBedrockModelPOJO(id);
        if (pojo == null) throw new IllegalArgumentException("Missing LR sub-model: " + id);
        BedrockVersion version = BedrockVersion.isLegacyVersion(pojo) ? BedrockVersion.LEGACY : BedrockVersion.NEW;
        LrPolyMeshModel model = new LrPolyMeshModel(pojo, version);
        model.allowThirdPersonModels = false;
        model.texture = tex != null ? tex : this.texture;
        model.baseTexture = this.baseTexture != null ? this.baseTexture : model.texture;
        model.loadPolyMesh(ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "geo_models/" + id.getPath() + ".json"), model.texture);
        return model;
    }

    private ResourceLocation resolveEffectiveTexture(String activeSkin, ResourceLocation fallback) {
        if (this.skinTextures.isEmpty()) return fallback;
        ResourceLocation tex = this.skinTextures.get(activeSkin);
        return tex != null ? tex : fallback;
    }

    // -------------------------------------------------------------------------
    // BedrockPart → IPolyMeshBone アダプター
    // -------------------------------------------------------------------------

    private static class LrPartAdapter implements IPolyMeshBone {
        private final BedrockPart part;
        private List<IPolyMeshBone> cachedChildren;
        LrPartAdapter(BedrockPart part) { this.part = part; }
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
        @Override public boolean isVisible()     { return part.visible; }
        @Override public boolean isIlluminated() { return part.illuminated; }
        @Override
        public List<? extends IPolyMeshBone> getChildren() {
            if (cachedChildren != null) return cachedChildren;
            cachedChildren = new ArrayList<>();
            if (part.children != null)
                for (BedrockPart c : part.children) cachedChildren.add(new LrPartAdapter(c));
            return cachedChildren;
        }
        @Override public void applyTransform(PoseStack ps) { part.translateAndRotateAndScale(ps); }
    }
}
