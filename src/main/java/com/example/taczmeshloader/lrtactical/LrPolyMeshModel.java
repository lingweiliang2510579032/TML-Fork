package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.MeshyBatchFlushHandler;
import com.example.taczmeshloader.render.ShaderStateTracker;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import com.tacz.guns.client.resource.ClientAssetsManager;
import me.xjqsh.lrtactical.client.renderer.model.CustomBedrockModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.io.InputStreamReader;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * LesRaisins Tactical Equipements 用の poly_mesh 対応モデルクラス。
 *
 * <p>{@link CustomBedrockModel} のサブクラスであるため、poly_mesh を使わない
 * 通常の cubeモデルでも完全に同じ動作をする。
 * {@link } が {@code @Redirect} で
 * {@code new CustomBedrockModel(...)} をこのクラスに差し替えることで、
 * AnimationController が最初からこのインスタンスに紐づく。</p>
 */
@OnlyIn(Dist.CLIENT)
public class LrPolyMeshModel extends CustomBedrockModel {

    private PolyMeshModel polyMeshModel;
    private ResourceLocation texture;
    private ResourceLocation baseTexture;
    private ResourceLocation geoLocation;
    private String skinNbtKey = "MeshSkin";
    private String activeSkinId = "";
    private final java.util.Map<String, ResourceLocation> skinTextures = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, ResourceLocation> skinModelOverridePaths = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, PolyMeshModel> skinModelOverrides = new java.util.LinkedHashMap<>();
    private final java.util.Set<String> failedSkinModelOverrides = new java.util.HashSet<>();
    private final java.util.Map<String, SkinThirdPersonSet> skinThirdPersonOverrides = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, java.util.Map<String, String>> mergedAddonBoneTextures = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, java.util.Map<String, float[]>> mergedAddonGlowTints = new java.util.LinkedHashMap<>();
    private List<IPolyMeshBone> cachedRootChildren = null;
    private LrPolyMeshModel thirdPersonRight;
    private LrPolyMeshModel thirdPersonLeft;
    private LrPolyMeshModel projectileModel;
    private LrPolyMeshModel displayModel;
    private boolean dualWieldThirdPerson = false;
    private boolean allowThirdPersonModels = true;
    private LrFxSource fxSource;
    private final org.joml.Matrix4f fxPreRenderProjection = new org.joml.Matrix4f();
    private final org.joml.Matrix4f fxPreRenderModelView = new org.joml.Matrix4f();
    private volatile float firstPersonFov = 0f;
    private int baseLightSkyCap = -1;
    private int baseLightBlockCap = -1;
    private float baseLightKeep = 0f;
    private final java.util.Map<String, com.example.taczmeshloader.render.MeleeSurfaceMaterial> surfaceMaterials = new java.util.LinkedHashMap<>();
    private ItemStack renderStack = ItemStack.EMPTY;

    private static final class SkinThirdPersonSet {
        LrPolyMeshModel right;
        LrPolyMeshModel left;
        LrPolyMeshModel display;
        boolean dualWield;

        void close() {
            if (right != null && right.polyMeshModel != null) right.polyMeshModel.close();
            if (left != null && left.polyMeshModel != null) left.polyMeshModel.close();
            if (display != null && display.polyMeshModel != null) display.polyMeshModel.close();
        }
    }

    private static final org.apache.logging.log4j.Logger MESH_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");
    private static final MethodHandle SUPER_RENDER_10 = findSuperRender10();
    private static final MethodHandle LR_BONE_TEXTURE_PASS = findLrBoneTexturePass();
    private static final ThreadLocal<Boolean> IN_SUPER_9 = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static MethodHandle findSuperRender10() {
        try {
            return MethodHandles.lookup().findSpecial(
                    CustomBedrockModel.class,
                    "render",
                    MethodType.methodType(void.class,
                            PoseStack.class, ItemDisplayContext.class, RenderType.class,
                            int.class, int.class, float.class, float.class, float.class, float.class,
                            MultiBufferSource.class),
                    LrPolyMeshModel.class);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static MethodHandle findLrBoneTexturePass() {
        try {
            Class<?> passClass = Class.forName("com.example.taczmeshloader.lrtactical.LrBoneTexturePass");
            return MethodHandles.publicLookup().findStatic(passClass, "render",
                    MethodType.methodType(void.class,
                            PolyMeshModel.class, PoseStack.class, MultiBufferSource.BufferSource.class,
                            ItemStack.class, String.class, int.class, int.class, boolean.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public LrPolyMeshModel(BedrockModelPOJO pojo, BedrockVersion version) {
        super(pojo, version);
    }

    public float getFirstPersonFov() {
        return this.firstPersonFov;
    }

    // -------------------------------------------------------------------------
    // レンダリング
    // -------------------------------------------------------------------------

    @Override
    public void render(PoseStack poseStack,
                       ItemDisplayContext transformType,
                       RenderType renderType,
                       int light, int overlay,
                       float red, float green, float blue, float alpha) {
        if (SUPER_RENDER_10 != null || Boolean.TRUE.equals(IN_SUPER_9.get())) {
            super.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha);
            return;
        }
        render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha,
                Minecraft.getInstance().renderBuffers().bufferSource());
    }

    @Override
    public void render(PoseStack poseStack,
                       ItemDisplayContext transformType,
                       RenderType renderType,
                       int light, int overlay,
                       float red, float green, float blue, float alpha,
                       MultiBufferSource bufferSource) {
        if (isEntityRendering() && projectileModel != null) {
            projectileModel.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
            return;
        }
        // GUI previews share this model but never own the first-person FX lifecycle.
        if (transformType.firstPerson() && fxSource != null
                && !com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen()) {
            fxSource.bind(renderStack);
        }
        SkinThirdPersonSet skinTp = skinThirdPersonOverrides.get(activeSkinId);
        LrPolyMeshModel handModel = null;
        if (transformType == ItemDisplayContext.THIRD_PERSON_LEFT_HAND) {
            handModel = (skinTp != null && skinTp.left != null) ? skinTp.left : thirdPersonLeft;
        } else if (transformType == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) {
            handModel = (skinTp != null && skinTp.right != null) ? skinTp.right : thirdPersonRight;
        }
        if (handModel != null) {
            handModel.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
            return;
        }
        if (transformType == ItemDisplayContext.GROUND
                || transformType == ItemDisplayContext.FIXED
                || transformType == ItemDisplayContext.HEAD
                || transformType == ItemDisplayContext.GUI) {
            LrPolyMeshModel resolvedDisplay = null;
            if (skinTp != null && skinTp.display != null) {
                resolvedDisplay = skinTp.display;
            } else if (skinTp != null && skinTp.right != null) {
                resolvedDisplay = skinTp.right;
            } else if (!skinModelOverrides.containsKey(activeSkinId) && displayModel != null) {
                resolvedDisplay = displayModel;
            }
            if (resolvedDisplay != null) {
                resolvedDisplay.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
                return;
            }
        }
        // Mesh skins and held FX capture depth before returning to the hand renderer.
        // AR's queued cube draws are not submitted by OculusCompat.endBatch.
        final PolyMeshModel activeMesh = resolveActivePolyMesh();
        final boolean shouldRestoreAcceleration = activeMesh != null
                && com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (shouldRestoreAcceleration) com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        final boolean appliedOrbit = transformType.firstPerson()
                && !com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen()
                && com.example.taczmeshloader.charm.CharmEditorSession.isOrbitMode();
        if (appliedOrbit) {
            poseStack.pushPose();
            com.example.taczmeshloader.charm.CharmEditorSession.applyFreeOrbitTransform(poseStack, -0.85f);
        }
        try {
            if (SUPER_RENDER_10 != null) {
                try {
                    SUPER_RENDER_10.invokeExact(this, poseStack, transformType, renderType,
                            light, overlay, red, green, blue, alpha, bufferSource);
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable t) {
                    throw new RuntimeException(t);
                }
            } else {
                IN_SUPER_9.set(Boolean.TRUE);
                try {
                    super.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha);
                } finally {
                    IN_SUPER_9.set(Boolean.FALSE);
                }
            }
            renderPolyMeshLayer(poseStack, transformType, light, overlay, bufferSource);
        } finally {
            if (appliedOrbit) poseStack.popPose();
            if (shouldRestoreAcceleration) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
        }
    }

    public boolean hasPolyMesh() {
        return polyMeshModel != null && polyMeshModel.hasAnyPolyMeshes();
    }

    private PolyMeshModel resolveActivePolyMesh() {
        if (activeSkinId != null && !activeSkinId.isEmpty() && !"base".equals(activeSkinId)) {
            PolyMeshModel override = skinModelOverrides.get(activeSkinId);
            if (override != null) return override;
        }
        return polyMeshModel;
    }

    public boolean hasThirdPersonPair() {
        return hasThirdPersonPair(this.renderStack);
    }

    public boolean hasThirdPersonPair(ItemStack stack) {
        String skin = extractSkinId(stack);
        SkinThirdPersonSet skinTp = skinThirdPersonOverrides.get(skin);
        if (skinTp != null) {
            return skinTp.dualWield && skinTp.right != null && skinTp.left != null;
        }
        return dualWieldThirdPerson && thirdPersonRight != null && thirdPersonLeft != null;
    }

    public ResourceLocation geoLocation() {
        return geoLocation;
    }

    public void collectPolyMeshModelsForWarmup(List<PolyMeshModel> out) {
        if (polyMeshModel != null) out.add(polyMeshModel);
        for (PolyMeshModel override : skinModelOverrides.values()) {
            if (override != null) out.add(override);
        }
        if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) out.add(thirdPersonRight.polyMeshModel);
        if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) out.add(thirdPersonLeft.polyMeshModel);
        if (projectileModel != null && projectileModel.polyMeshModel != null) out.add(projectileModel.polyMeshModel);
        if (displayModel != null && displayModel.polyMeshModel != null) out.add(displayModel.polyMeshModel);
        for (SkinThirdPersonSet tp : skinThirdPersonOverrides.values()) {
            if (tp.right != null && tp.right.polyMeshModel != null) out.add(tp.right.polyMeshModel);
            if (tp.left != null && tp.left.polyMeshModel != null) out.add(tp.left.polyMeshModel);
            if (tp.display != null && tp.display.polyMeshModel != null) out.add(tp.display.polyMeshModel);
        }
    }

    public void collectWarmupTextures(java.util.Map<ResourceLocation, Boolean> out) {
        if (baseTexture != null) out.putIfAbsent(baseTexture, Boolean.TRUE);
        if (texture != null) out.putIfAbsent(texture, Boolean.TRUE);
        for (ResourceLocation st : skinTextures.values()) {
            if (st != null) out.putIfAbsent(st, Boolean.TRUE);
        }
        for (com.example.taczmeshloader.render.MeleeSurfaceMaterial mat : surfaceMaterials.values()) {
            if (mat != null) {
                for (ResourceLocation surfTex : mat.textures) {
                    if (surfTex != null) out.putIfAbsent(surfTex, Boolean.FALSE);
                }
            }
        }
        collectSingleLrGeoWarmup(this, out);
        for (ResourceLocation overrideGeo : skinModelOverridePaths.values()) {
            for (ResourceLocation loc : com.example.taczmeshloader.client.MeshTextureWarmup.getTexturesForGeo(overrideGeo)) {
                out.merge(loc, com.example.taczmeshloader.client.MeshTextureWarmup.hasKnownPbr(loc), (a, b) -> a || b);
            }
        }
        for (PolyMeshModel override : skinModelOverrides.values()) {
            collectPolyMeshBoneTextures(override, out);
        }
        if (thirdPersonRight != null) collectSingleLrGeoWarmup(thirdPersonRight, out);
        if (thirdPersonLeft != null) collectSingleLrGeoWarmup(thirdPersonLeft, out);
        if (projectileModel != null) collectSingleLrGeoWarmup(projectileModel, out);
        if (displayModel != null) collectSingleLrGeoWarmup(displayModel, out);
        for (SkinThirdPersonSet tp : skinThirdPersonOverrides.values()) {
            if (tp.right != null) collectSingleLrGeoWarmup(tp.right, out);
            if (tp.left != null) collectSingleLrGeoWarmup(tp.left, out);
            if (tp.display != null) collectSingleLrGeoWarmup(tp.display, out);
        }
    }

    private static void collectSingleLrGeoWarmup(LrPolyMeshModel m, java.util.Map<ResourceLocation, Boolean> out) {
        if (m.geoLocation != null) {
            for (ResourceLocation loc : com.example.taczmeshloader.client.MeshTextureWarmup.getTexturesForGeo(m.geoLocation)) {
                out.merge(loc, com.example.taczmeshloader.client.MeshTextureWarmup.hasKnownPbr(loc), (a, b) -> a || b);
            }
        }
        collectPolyMeshBoneTextures(m.polyMeshModel, out);
    }

    private static void collectPolyMeshBoneTextures(PolyMeshModel mesh, java.util.Map<ResourceLocation, Boolean> out) {
        if (mesh == null) return;
        for (String rawBt : mesh.getAllRawBoneTextureIds()) {
            ResourceLocation rl = ResourceLocation.tryParse(rawBt);
            if (rl != null) {
                String p = rl.getPath();
                ResourceLocation texFile = (p.startsWith("textures/") && p.endsWith(".png"))
                        ? rl
                        : new ResourceLocation(rl.getNamespace(), "textures/" + p + ".png");
                out.putIfAbsent(texFile, Boolean.TRUE);
            }
        }
    }

    private String extractSkinId(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.hasTag()) return "";
        String raw = stack.getTag().getString(skinNbtKey);
        return raw == null ? "" : raw;
    }

    private static void syncSubModelSkin(LrPolyMeshModel sub, ResourceLocation selectedTex, ItemStack stack, String skinId) {
        if (sub == null) return;
        sub.texture = selectedTex;
        sub.renderStack = stack;
        sub.activeSkinId = skinId;
        if (sub.polyMeshModel != null) {
            sub.polyMeshModel.applyActiveSkinState(skinId);
        }
    }

    /** Called with the actual rendered stack, including previews and dropped items. */
    public void setSkinStack(ItemStack stack) {
        renderStack = stack == null ? ItemStack.EMPTY : stack;
        String skin = extractSkinId(renderStack);
        activeSkinId = skin;
        ResourceLocation selected = skinTextures.getOrDefault(skin, baseTexture);
        texture = selected;
        if (polyMeshModel != null) {
            polyMeshModel.applyActiveSkinState(skin);
        }
        PolyMeshModel overrideMesh = skinModelOverrides.get(skin);
        if (overrideMesh != null) {
            overrideMesh.applyActiveSkinState(skin);
        }
        syncSubModelSkin(thirdPersonRight, selected, renderStack, skin);
        syncSubModelSkin(thirdPersonLeft, selected, renderStack, skin);
        syncSubModelSkin(projectileModel, selected, renderStack, skin);
        syncSubModelSkin(displayModel, selected, renderStack, skin);
        SkinThirdPersonSet skinTp = skinThirdPersonOverrides.get(skin);
        if (skinTp != null) {
            syncSubModelSkin(skinTp.right, selected, renderStack, skin);
            syncSubModelSkin(skinTp.left, selected, renderStack, skin);
            syncSubModelSkin(skinTp.display, selected, renderStack, skin);
        }
    }

    private void loadSkinTexturesAndOverrides(JsonObject rawJson, java.util.Set<String> registeredSkinIds) {
        skinTextures.clear();
        skinModelOverridePaths.clear();
        skinNbtKey = "MeshSkin";
        if (!rawJson.has("extras") || !rawJson.get("extras").isJsonObject()) return;
        JsonObject extras = rawJson.getAsJsonObject("extras");
        if (extras.has("skin_nbt_key") && extras.get("skin_nbt_key").isJsonPrimitive()) {
            skinNbtKey = extras.get("skin_nbt_key").getAsString();
        }
        if (!extras.has("skins") || !extras.get("skins").isJsonArray()) return;
        for (var entry : extras.getAsJsonArray("skins")) {
            if (!entry.isJsonObject()) continue;
            JsonObject skin = entry.getAsJsonObject();
            if (!skin.has("id") || !skin.get("id").isJsonPrimitive()) continue;
            String skinId = skin.get("id").getAsString().trim();
            if (skinId.isEmpty()) continue;
            registeredSkinIds.add(skinId);
            ResourceLocation skinTexFile = baseTexture;
            if (skin.has("texture") && skin.get("texture").isJsonPrimitive()) {
                ResourceLocation file = com.example.taczmeshloader.client.TmlSkinAddonRegistry
                        .toTextureFileLocation(skin.get("texture").getAsString());
                if (file != null) {
                    skinTextures.put(skinId, file);
                    skinTexFile = file;
                }
            }
            if (!allowThirdPersonModels) continue;
            if (skin.has("model") && skin.get("model").isJsonPrimitive()) {
                ResourceLocation overrideGeo = com.example.taczmeshloader.client.TmlSkinAddonRegistry
                        .normalizeGeoLocation(skin.get("model").getAsString());
                if (overrideGeo != null) {
                    skinModelOverridePaths.put(skinId, overrideGeo);
                }
            }
            JsonObject tpHands = (skin.has("third_person_hand_models") && skin.get("third_person_hand_models").isJsonObject())
                    ? skin.getAsJsonObject("third_person_hand_models") : null;
            String skinDisplay = (skin.has("display_model") && skin.get("display_model").isJsonPrimitive())
                    ? skin.get("display_model").getAsString() : null;
            if (tpHands != null || (skinDisplay != null && !skinDisplay.isBlank())) {
                loadSkinThirdPersonSet(skinId, tpHands, skinDisplay, skinTexFile);
            }
        }
    }

    private void loadSkinThirdPersonSet(String skinId, JsonObject hands, String displayModelName, ResourceLocation skinTex) {
        SkinThirdPersonSet set = new SkinThirdPersonSet();
        try {
            if (hands != null) {
                if (hands.has("right") && hands.get("right").isJsonPrimitive()) {
                    set.right = loadThirdPersonHand(hands.get("right").getAsString(), skinTex);
                }
                if (hands.has("left") && hands.get("left").isJsonPrimitive()) {
                    set.left = loadThirdPersonHand(hands.get("left").getAsString(), skinTex);
                }
                set.dualWield = hands.has("dual_wield") && hands.get("dual_wield").isJsonPrimitive()
                        ? hands.get("dual_wield").getAsBoolean()
                        : (set.right != null && set.left != null);
            }
            if (displayModelName != null && !displayModelName.isBlank()) {
                set.display = loadThirdPersonHand(displayModelName, skinTex);
            }
            if (set.right != null || set.left != null || set.display != null) {
                skinThirdPersonOverrides.put(skinId, set);
            }
        } catch (Exception error) {
            set.close();
            MESH_LOG.warn("[MeshyLoader] Failed to load 3P override for skin '{}' on {}; falling back to base 3P: {}",
                    skinId, geoLocation, error.toString());
        }
    }

    private static BedrockModelPOJO resolveBedrockModelPOJO(ResourceLocation shortId, JsonObject rawGeoJson) {
        BedrockModelPOJO pojo = shortId != null ? ClientAssetsManager.INSTANCE.getBedrockModelPOJO(shortId) : null;
        if (pojo == null && rawGeoJson != null) {
            pojo = ClientAssetsManager.GSON.fromJson(rawGeoJson, BedrockModelPOJO.class);
        }
        return pojo;
    }

    private LrPolyMeshModel loadThirdPersonHand(String name, ResourceLocation texture) throws Exception {
        ResourceLocation shortId = com.example.taczmeshloader.client.TmlSkinAddonRegistry.toShortModelId(name);
        ResourceLocation geoPath = com.example.taczmeshloader.client.TmlSkinAddonRegistry.normalizeGeoLocation(name);
        if (shortId == null || geoPath == null) {
            throw new IllegalArgumentException("Invalid third-person hand model id: " + name);
        }
        JsonObject raw = LrPolyMeshInjector.getOrParseGeoJson(geoPath, Minecraft.getInstance().getResourceManager());
        BedrockModelPOJO pojo = resolveBedrockModelPOJO(shortId, raw);
        if (pojo == null) throw new IllegalArgumentException("Missing third-person hand model: " + shortId);
        BedrockVersion version = BedrockVersion.isLegacyVersion(pojo) ? BedrockVersion.LEGACY : BedrockVersion.NEW;
        LrPolyMeshModel model = new LrPolyMeshModel(pojo, version);
        // Third-person leaf models never recursively load more hand models.
        model.allowThirdPersonModels = false;
        model.loadPolyMesh(geoPath, texture);
        if (model.polyMeshModel == null || !model.polyMeshModel.hasAnyPolyMeshes()) {
            throw new IllegalArgumentException("Missing third-person mesh: " + shortId);
        }
        return model;
    }

    private PolyMeshModel loadSkinFirstPersonOverride(String skinId, ResourceLocation overrideGeoPath) {
        try {
            var rm = Minecraft.getInstance().getResourceManager();
            JsonObject overrideJson = LrPolyMeshInjector.getOrParseGeoJson(overrideGeoPath, rm);
            ResourceLocation shortId = com.example.taczmeshloader.client.TmlSkinAddonRegistry.toShortModelId(overrideGeoPath);
            BedrockModelPOJO overridePojo = resolveBedrockModelPOJO(shortId, overrideJson);
            if (overridePojo == null) {
                throw new IllegalArgumentException("Missing 1P override BedrockModelPOJO: " + overrideGeoPath);
            }
            BedrockVersion version = BedrockVersion.isLegacyVersion(overridePojo)
                    ? BedrockVersion.LEGACY : BedrockVersion.NEW;
            CustomBedrockModel remodelSkeleton = new CustomBedrockModel(overridePojo, version);
            List<IPolyMeshBone> sharedRoots = remodelSkeleton.getShouldRender().stream()
                    .map(part -> new SharedAnimatedPartAdapter(part, this.modelMap))
                    .collect(Collectors.toList());
            IPolyMeshBone sharedDummyRoot = new IPolyMeshBone() {
                @Override public String getName()    { return "meshy_dummy_root"; }
                @Override public float getPivotX()   { return 0; }
                @Override public float getPivotY()   { return 0; }
                @Override public float getPivotZ()   { return 0; }
                @Override public float getRotX()     { return 0; }
                @Override public float getRotY()     { return 0; }
                @Override public float getRotZ()     { return 0; }
                @Override public boolean isVisible() { return true; }
                @Override public void applyTransform(PoseStack ps) {}
                @Override public List<? extends IPolyMeshBone> getChildren() { return sharedRoots; }
            };
            PolyMeshModel overrideMesh;
            try {
                overrideMesh = new PolyMeshModel(sharedDummyRoot, overrideJson);
            } catch (IllegalStateException staleStub) {
                MESH_LOG.warn("[MeshyLoader] Reloading raw geo for 1P override {} after stale .tmesh stub: {}",
                        overrideGeoPath, staleStub.toString());
                overrideJson = LrPolyMeshInjector.parseGeoJsonFresh(overrideGeoPath, rm);
                overrideMesh = new PolyMeshModel(sharedDummyRoot, overrideJson);
            }
            if (!overrideMesh.hasAnyPolyMeshes()) {
                overrideMesh.close();
                MESH_LOG.warn("[MeshyLoader] Empty 1P override mesh from cached {}; retrying raw JSON", overrideGeoPath);
                overrideJson = LrPolyMeshInjector.parseGeoJsonFresh(overrideGeoPath, rm);
                overrideMesh = new PolyMeshModel(sharedDummyRoot, overrideJson);
                if (!overrideMesh.hasAnyPolyMeshes()) {
                    overrideMesh.close();
                    throw new IllegalArgumentException("Override geo contains no poly_mesh bones: " + overrideGeoPath);
                }
            }
            int skyCap = baseLightSkyCap;
            int blockCap = baseLightBlockCap;
            float keep = baseLightKeep;
            if (overrideJson.has("extras") && overrideJson.get("extras").isJsonObject()) {
                JsonObject ex = overrideJson.getAsJsonObject("extras");
                if (ex.has("light_limit") && ex.get("light_limit").isJsonObject()) {
                    JsonObject ll = ex.getAsJsonObject("light_limit");
                    skyCap = (ll.has("sky") && ll.get("sky").isJsonPrimitive()) ? ll.get("sky").getAsInt() : skyCap;
                    blockCap = (ll.has("block") && ll.get("block").isJsonPrimitive()) ? ll.get("block").getAsInt() : blockCap;
                    keep = (ll.has("keep") && ll.get("keep").isJsonPrimitive()) ? ll.get("keep").getAsFloat() : keep;
                }
            }
            overrideMesh.setLightLimits(skyCap, blockCap, keep, keep);
            com.example.taczmeshloader.charm.CharmRenderer.registerSocketsForGun(overrideMesh, overrideJson);
            ShaderStateTracker.register(overrideMesh);
            java.util.Map<String, String> addonBt = mergedAddonBoneTextures.get(skinId);
            if (addonBt != null) {
                for (var e : addonBt.entrySet()) {
                    overrideMesh.registerSkinBoneTexture(skinId, e.getKey(), e.getValue());
                }
            }
            java.util.Map<String, float[]> addonGt = mergedAddonGlowTints.get(skinId);
            if (addonGt != null) {
                for (var e : addonGt.entrySet()) {
                    overrideMesh.registerSkinGlowTint(skinId, e.getKey(), e.getValue());
                }
            }
            if (fxSource != null) {
                overrideMesh.setFxCaptureBones(fxSource.captureBoneNames());
            }
            overrideMesh.applyActiveSkinState(skinId);
            return overrideMesh;
        } catch (Exception err) {
            failedSkinModelOverrides.add(skinId);
            MESH_LOG.warn("[MeshyLoader] Failed to load 1P skin remodel '{}' ({}) for {}; falling back to base model: {}",
                    skinId, overrideGeoPath, geoLocation, err.toString());
            return null;
        }
    }

    private void clearThirdPersonModels() {
        if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) thirdPersonRight.polyMeshModel.close();
        if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) thirdPersonLeft.polyMeshModel.close();
        if (projectileModel != null && projectileModel.polyMeshModel != null) projectileModel.polyMeshModel.close();
        if (displayModel != null && displayModel.polyMeshModel != null) displayModel.polyMeshModel.close();
        for (PolyMeshModel override : skinModelOverrides.values()) {
            if (override != null) override.close();
        }
        for (SkinThirdPersonSet set : skinThirdPersonOverrides.values()) {
            set.close();
        }
        skinModelOverrides.clear();
        skinModelOverridePaths.clear();
        failedSkinModelOverrides.clear();
        skinThirdPersonOverrides.clear();
        mergedAddonBoneTextures.clear();
        mergedAddonGlowTints.clear();
        projectileModel = null;
        displayModel = null;
        thirdPersonRight = null;
        thirdPersonLeft = null;
        dualWieldThirdPerson = false;
    }

    private void renderPolyMeshLayer(PoseStack poseStack, ItemDisplayContext ctx,
                                     int light, int overlay, MultiBufferSource bufferSource) {
        PolyMeshModel activeMesh = resolveActivePolyMesh();
        if (activeMesh == null || texture == null) return;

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

        final boolean inShadow = com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow();
        final boolean oculusHandPass = com.example.taczmeshloader.render.OculusStateGuard.isOculusHandPass();
        final long curFrame = com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId();
        final boolean captureFxPass = !isGuiLike && !inShadow && ctx.firstPerson() && fxSource != null
                && (!fxSource.hasCapturedOculusHandThisFrame(curFrame) || oculusHandPass);
        if (captureFxPass) {
            fxPreRenderProjection.set(com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix());
            fxPreRenderModelView.set(com.mojang.blaze3d.systems.RenderSystem.getModelViewMatrix());
        }
        if (fxSource != null) {
            activeMesh.setSocketCaptureEnabled(captureFxPass);
        }

        try {
            activeMesh.renderCutoutOnly(poseStack, bufferSource, texture, light, overlay, useVBO);
            if (!com.example.taczmeshloader.render.MeshyBuffers.endOculusBatch(bufferSource)) {
                if (!isGuiLike && !inShadow && ctx.firstPerson()
                        && bufferSource instanceof MultiBufferSource.BufferSource bs) {
                    bs.endBatch();
                } else {
                    com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, RenderType.entityCutoutNoCull(texture));
                    com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, RenderType.entityCutout(texture));
                    if (activeMesh.hasSmoothMeshes() && bufferSource instanceof MultiBufferSource.BufferSource bs) {
                        com.example.taczmeshloader.render.SmoothMeshRenderTypes.endBatch(bs, texture);
                    }
                }
            }

            final boolean deferHandTranslucent = com.example.taczmeshloader.render.MeleeTranslucentHandPass
                    .beginCaptureScope(isGuiLike, inShadow, ctx.firstPerson(), renderStack);
            try {
                if (activeMesh.hasTranslucentMeshes()) {
                    boolean deferredBase = deferHandTranslucent
                            && !activeMesh.hasActiveDissolveThisFrame()
                            && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                                    texture,
                                    com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                                    !activeMesh.isTranslucentNoCull(),
                                    0f, 0f, 1f, 1f,
                                    vc -> activeMesh.renderTranslucentConsumer(poseStack, vc, light, overlay));
                    if (!deferredBase) {
                        activeMesh.renderTranslucentOnly(poseStack, bufferSource, texture, light, overlay, useVBO);
                        if (!com.example.taczmeshloader.render.MeshyBuffers.endOculusBatch(bufferSource)) {
                            if (!net.minecraftforge.fml.ModList.get().isLoaded("oculus")
                                    && bufferSource == mc.renderBuffers().bufferSource()) {
                                MeshyBatchFlushHandler.markTranslucentPending(texture);
                            } else {
                                com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, RenderType.entityTranslucentCull(texture));
                            }
                            if (activeMesh.hasSmoothMeshes() && bufferSource instanceof MultiBufferSource.BufferSource bs) {
                                com.example.taczmeshloader.render.SmoothMeshRenderTypes.endBatch(bs, texture);
                            }
                        }
                    }
                }

                if (LR_BONE_TEXTURE_PASS != null) {
                    try {
                        MultiBufferSource.BufferSource bs = bufferSource instanceof MultiBufferSource.BufferSource b
                                ? b : mc.renderBuffers().bufferSource();
                        LR_BONE_TEXTURE_PASS.invokeExact(activeMesh, poseStack, bs, renderStack, skinNbtKey, light, overlay, useVBO);
                    } catch (Throwable ignored) {
                    }
                }
            } finally {
                if (deferHandTranslucent) {
                    com.example.taczmeshloader.render.MeleeTranslucentHandPass.endCaptureScope();
                }
            }

            if (!isIconContext && bufferSource instanceof MultiBufferSource.BufferSource bs) {
                com.example.taczmeshloader.charm.CharmRenderer.render(
                        null, activeMesh, this.renderStack, poseStack, bs, ctx, light, overlay);
            }

            if (!isGuiLike) {
                mc.gameRenderer.lightTexture().turnOffLightLayer();
            }
            if (captureFxPass) {
                fxSource.capture(activeMesh, fxPreRenderProjection, fxPreRenderModelView, oculusHandPass);
            }
        } finally {
            if (fxSource != null) {
                activeMesh.setSocketCaptureEnabled(true);
            }
        }
        if (!isGuiLike && !inShadow && ctx.firstPerson() && !surfaceMaterials.isEmpty()) {
            String skin = extractSkinId(renderStack);
            boolean isBaseSkin = skin.isEmpty() || "base".equals(skin);
            com.example.taczmeshloader.render.MeleeSurfaceMaterial material;
            if (isBaseSkin) {
                material = surfaceMaterials.get("base");
            } else {
                material = surfaceMaterials.get(skin);
                if (material == null
                        && !skinModelOverrides.containsKey(skin)
                        && java.util.Objects.equals(texture, baseTexture)) {
                    material = surfaceMaterials.get("base");
                }
            }
            if (material != null) {
                com.example.taczmeshloader.render.MeleeSurfaceRenderer.capture(activeMesh, poseStack, material,
                        renderStack, skinNbtKey, light);
            }
        }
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

        ResourceLocation geoPath = new ResourceLocation(
                modelLocation.getNamespace(),
                "geo_models/" + modelLocation.getPath() + ".json"
        );

        // poly_mesh が含まれる場合のみロード（なければ通常の cubeモデルとして動作）
        if (!com.example.taczmeshloader.tacz.GeoMeshProbe.containsPolyMesh(geoPath)) return;

        model.loadPolyMesh(geoPath, texture);
    }

    public void loadPolyMesh(ResourceLocation modelLocation, ResourceLocation texture) {
        this.texture = texture;
        this.baseTexture = texture;
        this.geoLocation = modelLocation;
        try {
            if (this.polyMeshModel != null) this.polyMeshModel.close();
            clearThirdPersonModels();
            fxSource = null;
            firstPersonFov = 0f;
            baseLightSkyCap = -1;
            baseLightBlockCap = -1;
            baseLightKeep = 0f;
            activeSkinId = "";
            surfaceMaterials.clear();

            JsonObject rawJson = LrPolyMeshInjector.getOrParseGeoJson(
                    modelLocation, Minecraft.getInstance().getResourceManager());
            {
                java.util.Set<String> registeredSkinIds = new java.util.LinkedHashSet<>();
                registeredSkinIds.add("base");
                loadSkinTexturesAndOverrides(rawJson, registeredSkinIds);
                JsonObject baseExtras = (rawJson.has("extras") && rawJson.get("extras").isJsonObject())
                        ? rawJson.getAsJsonObject("extras") : null;
                JsonObject surfaceDefaults = null;
                if (allowThirdPersonModels && baseExtras != null) {
                    if (baseExtras.has("surface") && baseExtras.get("surface").isJsonObject()) {
                        surfaceDefaults = baseExtras.getAsJsonObject("surface");
                    } else if (baseExtras.has("surface_defaults") && baseExtras.get("surface_defaults").isJsonObject()) {
                        surfaceDefaults = baseExtras.getAsJsonObject("surface_defaults");
                    }
                    try {
                        surfaceMaterials.putAll(com.example.taczmeshloader.render.MeleeSurfaceMaterial.parse(baseExtras));
                    } catch (RuntimeException invalidSurface) {
                        surfaceMaterials.clear();
                        MESH_LOG.warn("[MeleeSurface] Invalid optional surface contract for {}; retaining original material", modelLocation, invalidSurface);
                    }
                }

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

                try {
                    this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
                } catch (IllegalStateException staleStub) {
                    MESH_LOG.warn("[MeshyLoader] Reloading raw geo for {} after stale .tmesh stub: {}",
                            modelLocation, staleStub.toString());
                    rawJson = LrPolyMeshInjector.parseGeoJsonFresh(modelLocation, Minecraft.getInstance().getResourceManager());
                    this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
                }
                if (!this.polyMeshModel.hasAnyPolyMeshes()) {
                    this.polyMeshModel.close();
                    MESH_LOG.warn("[MeshyLoader] Empty poly_mesh from cached {}; retrying raw JSON", modelLocation);
                    rawJson = LrPolyMeshInjector.parseGeoJsonFresh(modelLocation, Minecraft.getInstance().getResourceManager());
                    this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
                    if (!this.polyMeshModel.hasAnyPolyMeshes()) {
                        MESH_LOG.warn("[MeshyLoader] Geo contains no poly_mesh bones: {}; disabling poly_mesh wrapper", modelLocation);
                        this.polyMeshModel.close();
                        this.polyMeshModel = null;
                        return;
                    }
                }
                if (baseExtras != null) {
                    if (baseExtras.has("first_person_fov") && baseExtras.get("first_person_fov").isJsonPrimitive()) {
                        float fov = baseExtras.get("first_person_fov").getAsFloat();
                        if (Float.isFinite(fov) && fov >= 20f && fov <= 90f) {
                            this.firstPersonFov = fov;
                        }
                    }
                    if (baseExtras.has("light_limit") && baseExtras.get("light_limit").isJsonObject()) {
                        JsonObject ll = baseExtras.getAsJsonObject("light_limit");
                        baseLightSkyCap = (ll.has("sky") && ll.get("sky").isJsonPrimitive()) ? ll.get("sky").getAsInt() : -1;
                        baseLightBlockCap = (ll.has("block") && ll.get("block").isJsonPrimitive()) ? ll.get("block").getAsInt() : -1;
                        baseLightKeep = (ll.has("keep") && ll.get("keep").isJsonPrimitive()) ? ll.get("keep").getAsFloat() : 0f;
                        this.polyMeshModel.setLightLimits(baseLightSkyCap, baseLightBlockCap, baseLightKeep, baseLightKeep);
                    }
                }
                com.example.taczmeshloader.charm.CharmRenderer.registerSocketsForGun(this.polyMeshModel, rawJson);
                this.cachedRootChildren = null;
                ShaderStateTracker.register(this.polyMeshModel);

                List<com.example.taczmeshloader.tacz.GunConfig.FxEmitter> addonEmitters = new ArrayList<>();
                java.util.Set<String> addonSkinIds = new java.util.LinkedHashSet<>();
                if (allowThirdPersonModels) {
                    List<com.example.taczmeshloader.client.TmlSkinAddonRegistry.AddonManifest> addons =
                            com.example.taczmeshloader.client.TmlSkinAddonRegistry.findAddonsForGeo(modelLocation);
                    for (var manifest : addons) {
                        java.util.Set<String> acceptedFromThisAddon = new java.util.LinkedHashSet<>();
                        for (var skin : manifest.skins) {
                            if (skin == null || skin.id == null || skin.id.isBlank()) continue;
                            if ("base".equals(skin.id) || registeredSkinIds.contains(skin.id)) {
                                MESH_LOG.warn("[TmlSkinAddon] Duplicate or reserved skin '{}' in {} for {}; skipping",
                                        skin.id, manifest.addonId, modelLocation);
                                continue;
                            }
                            registeredSkinIds.add(skin.id);
                            acceptedFromThisAddon.add(skin.id);
                            addonSkinIds.add(skin.id);
                            ResourceLocation skinTex = skin.textureFile != null ? skin.textureFile : this.baseTexture;
                            if (skin.textureFile != null) {
                                skinTextures.put(skin.id, skin.textureFile);
                            }
                            if (skin.model != null) {
                                ResourceLocation overrideGeo = com.example.taczmeshloader.client.TmlSkinAddonRegistry
                                        .normalizeGeoLocation(skin.model);
                                if (overrideGeo != null) {
                                    skinModelOverridePaths.put(skin.id, overrideGeo);
                                }
                            }
                            if (skin.thirdPersonHandModels != null || (skin.displayModel != null && !skin.displayModel.isBlank())) {
                                loadSkinThirdPersonSet(skin.id, skin.thirdPersonHandModels, skin.displayModel, skinTex);
                            }
                        }
                        for (var surfEntry : manifest.surfaces.entrySet()) {
                            String surfSkin = surfEntry.getKey();
                            if ("base".equals(surfSkin) || surfaceMaterials.containsKey(surfSkin)) continue;
                            if (!acceptedFromThisAddon.contains(surfSkin)) continue;
                            try {
                                surfaceMaterials.put(surfSkin, com.example.taczmeshloader.render.MeleeSurfaceMaterial
                                        .parseSingle(surfEntry.getValue(), surfaceDefaults));
                            } catch (RuntimeException invalidSurf) {
                                MESH_LOG.warn("[MeleeSurface] Invalid addon surface for skin '{}' in {} on {}: {}",
                                        surfSkin, manifest.addonId, modelLocation, invalidSurf.toString());
                            }
                        }
                        for (var btEntry : manifest.boneTextures.entrySet()) {
                            String btSkin = btEntry.getKey();
                            if ("base".equals(btSkin) || !acceptedFromThisAddon.contains(btSkin)) continue;
                            java.util.Map<String, String> perSkin = mergedAddonBoneTextures
                                    .computeIfAbsent(btSkin, k -> new java.util.LinkedHashMap<>());
                            for (var boneTex : btEntry.getValue().entrySet()) {
                                perSkin.put(boneTex.getKey(), boneTex.getValue());
                                this.polyMeshModel.registerSkinBoneTexture(btSkin, boneTex.getKey(), boneTex.getValue());
                            }
                        }
                        for (var gtEntry : manifest.glowTints.entrySet()) {
                            String gtSkin = gtEntry.getKey();
                            if ("base".equals(gtSkin) || !acceptedFromThisAddon.contains(gtSkin)) continue;
                            java.util.Map<String, float[]> perSkin = mergedAddonGlowTints
                                    .computeIfAbsent(gtSkin, k -> new java.util.LinkedHashMap<>());
                            for (var boneTint : gtEntry.getValue().entrySet()) {
                                perSkin.put(boneTint.getKey(), boneTint.getValue());
                                this.polyMeshModel.registerSkinGlowTint(gtSkin, boneTint.getKey(), boneTint.getValue());
                            }
                        }
                        if (manifest.fxEmitters != null) {
                            addonEmitters.addAll(com.example.taczmeshloader.tacz.GunConfig
                                    .parseAddonFxEmitters(manifest.fxEmitters, acceptedFromThisAddon));
                        }
                    }
                }

                if (allowThirdPersonModels && ((baseExtras != null && baseExtras.has("fx")) || !addonEmitters.isEmpty())) {
                    try {
                        fxSource = new LrFxSource(this, baseExtras, polyMeshModel, addonEmitters, addonSkinIds);
                    } catch (Exception error) {
                        MESH_LOG.error("[MeshyLoader] Failed to initialize FX source for {}", modelLocation, error);
                    }
                }
                if (allowThirdPersonModels && !skinModelOverridePaths.isEmpty()) {
                    for (var overrideEntry : skinModelOverridePaths.entrySet()) {
                        String skinId = overrideEntry.getKey();
                        if (failedSkinModelOverrides.contains(skinId)) continue;
                        PolyMeshModel loaded = loadSkinFirstPersonOverride(skinId, overrideEntry.getValue());
                        if (loaded != null) {
                            skinModelOverrides.put(skinId, loaded);
                        }
                    }
                }
                if (allowThirdPersonModels && baseExtras != null) {
                    if (baseExtras.has("projectile_model")) {
                        try {
                            projectileModel = loadThirdPersonHand(baseExtras.get("projectile_model").getAsString(), texture);
                        } catch (Exception error) {
                            MESH_LOG.error("[MeshyLoader] Failed to load projectile model for {}", modelLocation, error);
                        }
                    }
                    if (baseExtras.has("display_model")) {
                        try {
                            displayModel = loadThirdPersonHand(baseExtras.get("display_model").getAsString(), texture);
                        } catch (Exception error) {
                            MESH_LOG.error("[MeshyLoader] Failed to load display model for {}", modelLocation, error);
                        }
                    }
                    if (baseExtras.has("third_person_hand_models")) {
                        JsonObject hands = baseExtras.getAsJsonObject("third_person_hand_models");
                        try {
                            if (hands.has("right")) {
                                thirdPersonRight = loadThirdPersonHand(hands.get("right").getAsString(), texture);
                            }
                            if (hands.has("left")) {
                                thirdPersonLeft = loadThirdPersonHand(hands.get("left").getAsString(), texture);
                            }
                            dualWieldThirdPerson = hands.has("dual_wield")
                                    ? hands.get("dual_wield").getAsBoolean()
                                    : (thirdPersonRight != null && thirdPersonLeft != null);
                        } catch (Exception error) {
                            if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) thirdPersonRight.polyMeshModel.close();
                            if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) thirdPersonLeft.polyMeshModel.close();
                            thirdPersonRight = null;
                            thirdPersonLeft = null;
                            dualWieldThirdPerson = false;
                            MESH_LOG.error("[MeshyLoader] Failed to load third-person hands for {}", modelLocation, error);
                        }
                    }
                }
                if (allowThirdPersonModels) {
                    // Propagate addon bone textures / glow tints to loaded 3P sub-models as well.
                    for (var entry : mergedAddonBoneTextures.entrySet()) {
                        String skinId = entry.getKey();
                        SkinThirdPersonSet tp = skinThirdPersonOverrides.get(skinId);
                        for (var bt : entry.getValue().entrySet()) {
                            if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) {
                                thirdPersonRight.polyMeshModel.registerSkinBoneTexture(skinId, bt.getKey(), bt.getValue());
                            }
                            if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) {
                                thirdPersonLeft.polyMeshModel.registerSkinBoneTexture(skinId, bt.getKey(), bt.getValue());
                            }
                            if (tp != null) {
                                if (tp.right != null && tp.right.polyMeshModel != null) {
                                    tp.right.polyMeshModel.registerSkinBoneTexture(skinId, bt.getKey(), bt.getValue());
                                }
                                if (tp.left != null && tp.left.polyMeshModel != null) {
                                    tp.left.polyMeshModel.registerSkinBoneTexture(skinId, bt.getKey(), bt.getValue());
                                }
                                if (tp.display != null && tp.display.polyMeshModel != null) {
                                    tp.display.polyMeshModel.registerSkinBoneTexture(skinId, bt.getKey(), bt.getValue());
                                }
                            }
                        }
                    }
                    for (var entry : mergedAddonGlowTints.entrySet()) {
                        String skinId = entry.getKey();
                        SkinThirdPersonSet tp = skinThirdPersonOverrides.get(skinId);
                        for (var gt : entry.getValue().entrySet()) {
                            if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) {
                                thirdPersonRight.polyMeshModel.registerSkinGlowTint(skinId, gt.getKey(), gt.getValue());
                            }
                            if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) {
                                thirdPersonLeft.polyMeshModel.registerSkinGlowTint(skinId, gt.getKey(), gt.getValue());
                            }
                            if (tp != null) {
                                if (tp.right != null && tp.right.polyMeshModel != null) {
                                    tp.right.polyMeshModel.registerSkinGlowTint(skinId, gt.getKey(), gt.getValue());
                                }
                                if (tp.left != null && tp.left.polyMeshModel != null) {
                                    tp.left.polyMeshModel.registerSkinGlowTint(skinId, gt.getKey(), gt.getValue());
                                }
                                if (tp.display != null && tp.display.polyMeshModel != null) {
                                    tp.display.polyMeshModel.registerSkinGlowTint(skinId, gt.getKey(), gt.getValue());
                                }
                            }
                        }
                    }
                }
                if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    MESH_LOG.info("[MeshyLoader] Loaded LR poly_mesh from: {}", modelLocation);
                }
            }
        } catch (Exception e) {
            MESH_LOG.error("[MeshyDebug][LrPolyMeshModel] FAILED: location={}", modelLocation, e);
        }
    }

    // -------------------------------------------------------------------------
    // BedrockPart → IPolyMeshBone アダプター
    // -------------------------------------------------------------------------

    /**
     * Hybrid bone adapter for 1P remodel skins: shares live animated {@link BedrockPart} transforms
     * from the base model's {@code modelMap} by bone name, while walking the remodel skeleton's child
     * hierarchy so remodel-only sub-bones (e.g. secondary material slots) attach seamlessly under their
     * animated parent bones.
     */
    private static class SharedAnimatedPartAdapter implements IPolyMeshBone {
        private final BedrockPart remodelPart;
        private final BedrockPart livePart;
        private final java.util.Map<String, com.tacz.guns.client.model.bedrock.ModelRendererWrapper> liveMap;
        private List<IPolyMeshBone> cachedChildren;

        SharedAnimatedPartAdapter(
                BedrockPart remodelPart,
                java.util.Map<String, com.tacz.guns.client.model.bedrock.ModelRendererWrapper> liveMap
        ) {
            this.remodelPart = remodelPart;
            this.liveMap = liveMap;
            com.tacz.guns.client.model.bedrock.ModelRendererWrapper wrapper =
                    (remodelPart.name != null && liveMap != null) ? liveMap.get(remodelPart.name) : null;
            this.livePart = (wrapper != null && wrapper.getModelRenderer() != null)
                    ? wrapper.getModelRenderer()
                    : remodelPart;
        }

        @Override public String getName()        { return remodelPart.name == null ? "" : remodelPart.name; }
        @Override public float getPivotX()       { return livePart.x; }
        @Override public float getPivotY()       { return livePart.y; }
        @Override public float getPivotZ()       { return livePart.z; }
        @Override public float getRotX()         { return livePart.xRot; }
        @Override public float getRotY()         { return livePart.yRot; }
        @Override public float getRotZ()         { return livePart.zRot; }
        @Override public float getScaleX()       { return livePart.xScale; }
        @Override public float getScaleY()       { return livePart.yScale; }
        @Override public float getScaleZ()       { return livePart.zScale; }
        @Override public float getOffsetX()      { return livePart.offsetX; }
        @Override public float getOffsetY()      { return livePart.offsetY; }
        @Override public float getOffsetZ()      { return livePart.offsetZ; }
        @Override public org.joml.Quaternionf getAdditionalQuaternion() { return livePart.additionalQuaternion; }
        @Override public boolean isVisible()     { return livePart.visible; }
        @Override public boolean isIlluminated() { return livePart.illuminated || remodelPart.illuminated; }
        @Override
        public List<? extends IPolyMeshBone> getChildren() {
            if (cachedChildren != null) return cachedChildren;
            cachedChildren = new ArrayList<>();
            if (remodelPart.children != null) {
                for (BedrockPart c : remodelPart.children) {
                    cachedChildren.add(new SharedAnimatedPartAdapter(c, liveMap));
                }
            }
            return cachedChildren;
        }
        @Override public void applyTransform(PoseStack ps) { livePart.translateAndRotateAndScale(ps); }
    }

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
        @Override public float getScaleX()       { return part.xScale; }
        @Override public float getScaleY()       { return part.yScale; }
        @Override public float getScaleZ()       { return part.zScale; }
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
            if (part.children != null)
                for (BedrockPart c : part.children) cachedChildren.add(new LrPartAdapter(c));
            return cachedChildren;
        }
        @Override public void applyTransform(PoseStack ps) { part.translateAndRotateAndScale(ps); }
    }
}
