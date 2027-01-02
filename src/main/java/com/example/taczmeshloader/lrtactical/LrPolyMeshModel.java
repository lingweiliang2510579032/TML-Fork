package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.TmlSkinAddonRegistry;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.MeleeSurfaceMaterial;
import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.render.OculusStateGuard;
import com.example.taczmeshloader.render.ShaderStateTracker;
import com.example.taczmeshloader.util.TmlItemData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.model.bedrock.ModelRendererWrapper;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import me.xjqsh.lrtactical.client.renderer.model.CustomBedrockModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * LesRaisins Tactical Equipements poly_mesh model wrapper for MC 1.21.1 NeoForge.
 * Supports 1P/3P remodel skins, external {@code tml_skin_addons}, custom first-person FOV,
 * pre-render FX projection snapshots, and per-bone texture/glow/surface overrides.
 */
@OnlyIn(Dist.CLIENT)
public class LrPolyMeshModel extends CustomBedrockModel {

    private PolyMeshModel polyMeshModel;
    private LrFxSource fxSource;
    private final Matrix4f fxPreRenderProjection = new Matrix4f();
    private final Matrix4f fxPreRenderModelView = new Matrix4f();
    private volatile float firstPersonFov = 0f;
    private int baseLightSkyCap = -1;
    private int baseLightBlockCap = -1;
    private float baseLightKeep = 0f;
    private final Map<String, MeleeSurfaceMaterial> surfaceMaterials = new LinkedHashMap<>();
    private ResourceLocation texture;
    private ResourceLocation baseTexture;
    private ResourceLocation geoLocation;
    private String skinNbtKey = "MeshSkin";
    private String defaultSkinId = "base";
    private String activeSkinId = "";
    private final Map<String, ResourceLocation> skinTextures = new LinkedHashMap<>();
    private final Map<String, ResourceLocation> skinModelOverridePaths = new LinkedHashMap<>();
    private final Map<String, PolyMeshModel> skinModelOverrides = new LinkedHashMap<>();
    private final Set<String> failedSkinModelOverrides = new LinkedHashSet<>();
    private final Map<String, SkinThirdPersonSet> skinThirdPersonOverrides = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> mergedAddonBoneTextures = new LinkedHashMap<>();
    private final Map<String, Map<String, float[]>> mergedAddonGlowTints = new LinkedHashMap<>();
    private final Map<String, List<BoneTexGroup>> cachedBoneTexGroups = new java.util.HashMap<>();
    private final Map<String, Set<String>> cachedBoneTexOverrides = new java.util.HashMap<>();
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

    private record BoneTexGroup(ResourceLocation texture, boolean glow, String blendMode, float alpha,
                                float speedU, float speedV, float r, float g, float b, Set<String> bones) {}

    private static final org.apache.logging.log4j.Logger MESH_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");

    public LrPolyMeshModel(BedrockModelPOJO pojo, BedrockVersion version) {
        super(pojo, version);
    }

    public float getFirstPersonFov() {
        return this.firstPersonFov;
    }

    public boolean hasPolyMesh() {
        return this.polyMeshModel != null && this.polyMeshModel.hasAnyMesh();
    }

    public boolean hasThirdPersonPair() {
        return hasThirdPersonPair(this.skinStack);
    }

    public boolean hasThirdPersonPair(@Nullable ItemStack stack) {
        String skin = resolveActiveSkinId(stack);
        SkinThirdPersonSet skinTp = skinThirdPersonOverrides.get(skin);
        if (skinTp != null) {
            return skinTp.dualWield && skinTp.right != null && skinTp.left != null;
        }
        return dualWieldThirdPerson && thirdPersonRight != null && thirdPersonLeft != null;
    }

    public boolean hasProjectileModel() {
        return projectileModel != null;
    }

    public boolean hasDisplayModel() {
        return displayModel != null;
    }

    @Nullable
    public ResourceLocation geoLocation() {
        return this.geoLocation;
    }

    private PolyMeshModel resolveActivePolyMesh(String activeSkin) {
        if (activeSkin != null && !activeSkin.isEmpty() && !"base".equals(activeSkin)) {
            PolyMeshModel override = skinModelOverrides.get(activeSkin);
            if (override != null) return override;
        }
        return polyMeshModel;
    }

    private static void syncSubModelSkin(@Nullable LrPolyMeshModel sub, ResourceLocation selectedTex, ItemStack stack, String skinId) {
        if (sub == null) return;
        sub.texture = selectedTex;
        sub.skinStack = stack;
        sub.activeSkinId = skinId;
        if (sub.polyMeshModel != null) {
            sub.polyMeshModel.setActiveSkin(skinId);
            sub.polyMeshModel.updateBoneNbtVisibility(stack);
        }
    }

    public void setSkinStack(@Nullable ItemStack stack) {
        this.skinStack = stack != null ? stack : ItemStack.EMPTY;
        String skin = resolveActiveSkinId(this.skinStack);
        this.activeSkinId = skin;
        ResourceLocation selected = resolveEffectiveTexture(skin, baseTexture != null ? baseTexture : texture);
        if (selected != null) {
            this.texture = selected;
        }
        if (polyMeshModel != null) {
            polyMeshModel.setActiveSkin(skin);
            polyMeshModel.updateBoneNbtVisibility(this.skinStack);
        }
        PolyMeshModel overrideMesh = skinModelOverrides.get(skin);
        if (overrideMesh != null) {
            overrideMesh.setActiveSkin(skin);
            overrideMesh.updateBoneNbtVisibility(this.skinStack);
        }
        syncSubModelSkin(thirdPersonRight, this.texture, this.skinStack, skin);
        syncSubModelSkin(thirdPersonLeft, this.texture, this.skinStack, skin);
        syncSubModelSkin(projectileModel, this.texture, this.skinStack, skin);
        syncSubModelSkin(displayModel, this.texture, this.skinStack, skin);
        SkinThirdPersonSet skinTp = skinThirdPersonOverrides.get(skin);
        if (skinTp != null) {
            syncSubModelSkin(skinTp.right, this.texture, this.skinStack, skin);
            syncSubModelSkin(skinTp.left, this.texture, this.skinStack, skin);
            syncSubModelSkin(skinTp.display, this.texture, this.skinStack, skin);
        }
    }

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
        String activeSkin = resolveActiveSkinId(skinStack);
        SkinThirdPersonSet skinTp = skinThirdPersonOverrides.get(activeSkin);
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
            } else if (!skinModelOverrides.containsKey(activeSkin) && displayModel != null) {
                resolvedDisplay = displayModel;
            }
            if (resolvedDisplay != null) {
                resolvedDisplay.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
                return;
            }
        }
        super.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha, bufferSource);
        renderPolyMeshLayer(poseStack, transformType, light, overlay, bufferSource);
    }

    private void renderPolyMeshLayer(PoseStack poseStack, ItemDisplayContext ctx,
                                     int light, int overlay, MultiBufferSource bufferSource) {
        String activeSkin = resolveActiveSkinId(skinStack);
        this.activeSkinId = activeSkin;
        PolyMeshModel activeMesh = resolveActivePolyMesh(activeSkin);
        if (activeMesh == null) return;
        ResourceLocation effectiveTex = resolveEffectiveTexture(activeSkin, baseTexture != null ? baseTexture : texture);
        if (effectiveTex == null) return;

        activeMesh.setActiveSkin(activeSkin);
        activeMesh.updateBoneNbtVisibility(skinStack);
        activeMesh.setViewFilter(true, ctx == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || ctx == ItemDisplayContext.FIRST_PERSON_LEFT_HAND);
        activeMesh.setCustomPassBones(getBoneTexOverrideSet(activeMesh, activeSkin));

        Minecraft mc = Minecraft.getInstance();
        final boolean isIconContext = ctx == ItemDisplayContext.GUI
                || ctx == ItemDisplayContext.HEAD
                || ctx == ItemDisplayContext.FIXED
                || ctx == ItemDisplayContext.NONE;
        final boolean useVBO = !isIconContext;
        final boolean isGuiLike = isIconContext || com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen();

        if (!isGuiLike) {
            mc.gameRenderer.lightTexture().turnOnLightLayer();
        }

        final boolean inShadow = OculusStateGuard.isShadowPass()
                || com.example.taczmeshloader.config.TmlClientConfig.skipMeshInThisShadowPass();
        final boolean oculusHandPass = OculusStateGuard.isOculusHandPass();
        final long curFrame = com.example.taczmeshloader.render.BloomPostProcessor.currentFrameId();
        final boolean captureFxPass = !isGuiLike && !inShadow && ctx.firstPerson() && fxSource != null
                && (!fxSource.hasCapturedOculusHandThisFrame(curFrame) || oculusHandPass);
        if (captureFxPass) {
            fxPreRenderProjection.set(RenderSystem.getProjectionMatrix());
            fxPreRenderModelView.set(RenderSystem.getModelViewMatrix());
        }
        if (fxSource != null) {
            activeMesh.setSocketCaptureEnabled(captureFxPass);
        }

        try {
            activeMesh.renderCutoutOnly(poseStack, bufferSource, effectiveTex, light, overlay, useVBO);
            if (!MeshyBuffers.endOculusBatch(bufferSource)) {
                if (!isGuiLike && !inShadow && ctx.firstPerson()
                        && bufferSource instanceof MultiBufferSource.BufferSource bs) {
                    bs.endBatch();
                } else {
                    MeshyBuffers.endBatch(bufferSource, RenderType.entityCutoutNoCull(effectiveTex));
                    MeshyBuffers.endBatch(bufferSource, RenderType.entityCutout(effectiveTex));
                }
            }

            final boolean deferHandTranslucent = com.example.taczmeshloader.render.MeleeTranslucentHandPass
                    .beginCaptureScope(isGuiLike, inShadow, ctx.firstPerson(), skinStack);
            try {
                if (activeMesh.hasTranslucentMeshes()) {
                    boolean deferredBase = deferHandTranslucent
                            && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                                    effectiveTex,
                                    com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                                    true,
                                    0f, 0f, 1f, 1f,
                                    vc -> activeMesh.renderTranslucentConsumer(poseStack, vc, light, overlay));
                    if (!deferredBase) {
                        activeMesh.renderTranslucentOnly(poseStack, bufferSource, effectiveTex, light, overlay, useVBO);
                        MeshyBuffers.flushTranslucent(bufferSource, effectiveTex);
                    }
                }
                renderPerBoneTexturesAndGlow(activeMesh, poseStack, bufferSource, activeSkin, light, overlay, inShadow);
            } finally {
                if (deferHandTranslucent) {
                    com.example.taczmeshloader.render.MeleeTranslucentHandPass.endCaptureScope();
                }
            }

            if (!isIconContext && bufferSource instanceof MultiBufferSource.BufferSource bs) {
                com.example.taczmeshloader.charm.CharmRenderer.render(
                        null, activeMesh, this.skinStack, poseStack, bs, ctx, light, overlay);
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
            boolean isBaseSkin = activeSkin == null || activeSkin.isEmpty() || "base".equals(activeSkin);
            MeleeSurfaceMaterial mat;
            if (isBaseSkin) {
                mat = surfaceMaterials.get("base");
            } else {
                mat = surfaceMaterials.get(activeSkin);
                if (mat == null
                        && !skinModelOverrides.containsKey(activeSkin)
                        && java.util.Objects.equals(effectiveTex, baseTexture)) {
                    mat = surfaceMaterials.get("base");
                }
            }
            if (mat != null) {
                com.example.taczmeshloader.render.MeleeSurfaceRenderer.capture(activeMesh, poseStack, mat, skinStack, skinNbtKey, light);
            }
        }
    }

    private static int boneTexPassPriority(BoneTexGroup g) {
        if (!g.glow) {
            return "glass".equals(g.blendMode) ? 2 : 0;
        }
        if ("opaque".equals(g.blendMode)) return 1;
        if ("translucent".equals(g.blendMode)) return 3;
        return 4;
    }

    private void renderPerBoneTexturesAndGlow(PolyMeshModel activeMesh, PoseStack poseStack, MultiBufferSource bufferSource,
                                              String skinId, int light, int overlay, boolean inShadow) {
        List<BoneTexGroup> groups = getBoneTexGroups(activeMesh, skinId);
        if (groups.isEmpty()) return;
        float timeSec = (System.nanoTime() % 1_000_000_000_000L) * 1.0e-9f;
        final boolean deferActive = com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive();
        for (BoneTexGroup g : groups) {
            boolean isGlass = !g.glow && "glass".equals(g.blendMode);
            if (inShadow && (isGlass || (g.glow && !"opaque".equals(g.blendMode)))) continue;
            float u = g.speedU * timeSec;
            float v = g.speedV * timeSec;
            if (deferActive) {
                if (isGlass) {
                    if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                            g.texture,
                            com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                            false, 0f, 0f, 1f, 1f,
                            outVc -> activeMesh.renderSubsetConsumer(poseStack, outVc, g.bones, light, overlay, 1f, 1f, 1f, 1f))) {
                        continue;
                    }
                } else if (g.glow && !"opaque".equals(g.blendMode)) {
                    int deferMode = "translucent".equals(g.blendMode)
                            ? com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ALPHA
                            : com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ADDITIVE;
                    int deferLight = ("translucent".equals(g.blendMode) && u == 0f && v == 0f) ? light : 15728880;
                    if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                            g.texture,
                            deferMode,
                            false, u % 1f, v % 1f, 1f, 1f,
                            outVc -> activeMesh.renderSubsetConsumer(poseStack, outVc, g.bones, deferLight, overlay, g.r, g.g, g.b, g.alpha))) {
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
            } else if (isGlass) {
                drawLight = light;
                rt = com.example.taczmeshloader.render.MeshyRenderTypes.translucentGlass(g.texture);
            } else {
                drawLight = light;
                rt = RenderType.entityCutoutNoCull(g.texture);
            }
            com.mojang.blaze3d.vertex.VertexConsumer vc = bufferSource.getBuffer(rt);
            if (g.glow && (g.r < 0.999f || g.g < 0.999f || g.b < 0.999f || g.alpha < 0.999f)) {
                vc = glowTintVc.reset(vc, g.r, g.g, g.b, g.alpha);
            }
            activeMesh.renderSubsetConsumer(poseStack, vc, g.bones, drawLight, overlay, 1f, 1f, 1f, 1f);
            if (g.glow || isGlass) {
                MeshyBuffers.endBatch(bufferSource, rt);
            } else {
                MeshyBuffers.flushCutout(bufferSource, g.texture);
            }
        }
    }

    private String boneTexCacheKey(PolyMeshModel activeMesh, String skinId) {
        return activeMesh == this.polyMeshModel ? skinId : ("@" + System.identityHashCode(activeMesh) + "|" + skinId);
    }

    private List<BoneTexGroup> getBoneTexGroups(PolyMeshModel activeMesh, String skinId) {
        String cacheKey = boneTexCacheKey(activeMesh, skinId);
        return cachedBoneTexGroups.computeIfAbsent(cacheKey, k -> {
            Map<String, String> btex = activeMesh.getBoneTexturesForSkin(skinId);
            if (btex.isEmpty()) return java.util.Collections.emptyList();
            Map<String, List<String>> byKey = new LinkedHashMap<>();
            Map<String, BoneTexGroup> meta = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : btex.entrySet()) {
                String boneName = e.getKey();
                ResourceLocation texLoc = GunSkinCatalog.normalizeTextureLocation(e.getValue());
                if (texLoc == null) continue;
                boolean glow = activeMesh.isGlowBone(boneName);
                String mode = "none";
                float alpha = 1f, su = 0f, sv = 0f, tr = 1f, tg = 1f, tb = 1f;
                if (glow) {
                    String explicit = activeMesh.getGlowBlendMode(boneName);
                    if (explicit != null) mode = explicit;
                    else if (activeMesh.isGlowOpaque(boneName)) mode = "opaque";
                    else mode = "additive";
                    alpha = activeMesh.getGlowAlpha(boneName);
                    float[] sc = activeMesh.getGlowScroll(boneName);
                    if (sc != null) { su = sc[0]; sv = sc[1]; }
                    float[] ti = activeMesh.getGlowTint(boneName, skinId);
                    if (ti != null) { tr = ti[0]; tg = ti[1]; tb = ti[2]; }
                } else {
                    String lower = boneName.toLowerCase(java.util.Locale.ROOT);
                    if (lower.contains("translucent") || lower.contains("lens_glass")) {
                        mode = "glass";
                    }
                }
                String key = texLoc + "|" + glow + "|" + mode + "|" + alpha + "|" + su + "|" + sv + "|" + tr + "|" + tg + "|" + tb;
                byKey.computeIfAbsent(key, x -> new ArrayList<>()).add(boneName);
                final String fMode = mode;
                final float fAlpha = alpha, fSu = su, fSv = sv, fTr = tr, fTg = tg, fTb = tb;
                meta.computeIfAbsent(key, x -> new BoneTexGroup(texLoc, glow, fMode, fAlpha, fSu, fSv, fTr, fTg, fTb, new LinkedHashSet<>()));
            }
            List<BoneTexGroup> out = new ArrayList<>(byKey.size());
            for (Map.Entry<String, List<String>> e : byKey.entrySet()) {
                BoneTexGroup m = meta.get(e.getKey());
                out.add(new BoneTexGroup(m.texture, m.glow, m.blendMode, m.alpha, m.speedU, m.speedV, m.r, m.g, m.b,
                        java.util.Collections.unmodifiableSet(new LinkedHashSet<>(e.getValue()))));
            }
            out.sort(java.util.Comparator.comparingInt(LrPolyMeshModel::boneTexPassPriority));
            return java.util.Collections.unmodifiableList(out);
        });
    }

    private Set<String> getBoneTexOverrideSet(PolyMeshModel activeMesh, String skinId) {
        String cacheKey = boneTexCacheKey(activeMesh, skinId);
        return cachedBoneTexOverrides.computeIfAbsent(cacheKey, k -> {
            Map<String, String> btex = activeMesh.getBoneTexturesForSkin(skinId);
            if (btex.isEmpty()) return java.util.Collections.emptySet();
            return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(btex.keySet()));
        });
    }

    public static JsonObject parseGeoJson(ResourceLocation geoPath, ResourceManager rm) throws Exception {
        var resource = rm.getResource(geoPath).orElseThrow();
        try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    public static void tryLoadPolyMesh(LrPolyMeshModel model,
                                       ResourceLocation modelLocation,
                                       ResourceLocation texture) {
        if (modelLocation == null) return;
        ResourceLocation geoPath = ResourceLocation.fromNamespaceAndPath(
                modelLocation.getNamespace(),
                "geo_models/" + modelLocation.getPath() + ".json"
        );
        if (!com.example.taczmeshloader.tacz.GeoMeshProbe.containsPolyMesh(geoPath)) return;
        model.loadPolyMesh(geoPath, texture);
    }

    public void loadPolyMesh(ResourceLocation modelLocation, ResourceLocation texture) {
        this.texture = texture;
        this.baseTexture = texture;
        this.geoLocation = modelLocation;
        try {
            if (this.polyMeshModel != null) this.polyMeshModel.close();
            clearSubModelsAndOverrides();
            this.fxSource = null;
            this.firstPersonFov = 0f;
            this.baseLightSkyCap = -1;
            this.baseLightBlockCap = -1;
            this.baseLightKeep = 0f;
            this.activeSkinId = "";
            this.surfaceMaterials.clear();
            this.cachedBoneTexGroups.clear();
            this.cachedBoneTexOverrides.clear();

            ResourceManager rm = Minecraft.getInstance().getResourceManager();
            JsonObject rawJson = parseGeoJson(modelLocation, rm);

            Set<String> registeredSkinIds = new LinkedHashSet<>();
            registeredSkinIds.add("base");
            loadSkinExtras(modelLocation, rawJson, registeredSkinIds);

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
                    this.surfaceMaterials.putAll(MeleeSurfaceMaterial.parse(baseExtras));
                } catch (RuntimeException invalidSurface) {
                    this.surfaceMaterials.clear();
                    MESH_LOG.warn("[MeshyLoader] Invalid melee surface config for {}: {}", modelLocation, invalidSurface.toString());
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

            this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
            if (!this.polyMeshModel.hasAnyMesh()) {
                MESH_LOG.warn("[MeshyLoader] Geo contains no poly_mesh bones: {}; disabling poly_mesh wrapper", modelLocation);
                this.polyMeshModel.close();
                this.polyMeshModel = null;
                return;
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
                    this.baseLightSkyCap = (ll.has("sky") && ll.get("sky").isJsonPrimitive()) ? ll.get("sky").getAsInt() : -1;
                    this.baseLightBlockCap = (ll.has("block") && ll.get("block").isJsonPrimitive()) ? ll.get("block").getAsInt() : -1;
                    this.baseLightKeep = (ll.has("keep") && ll.get("keep").isJsonPrimitive()) ? ll.get("keep").getAsFloat() : 0f;
                    this.polyMeshModel.setLightLimits(baseLightSkyCap, baseLightBlockCap, baseLightKeep, baseLightKeep);
                }
            }
            com.example.taczmeshloader.charm.CharmRenderer.registerSocketsForGun(this.polyMeshModel, rawJson);
            this.cachedRootChildren = null;
            ShaderStateTracker.register(this.polyMeshModel);

            List<com.example.taczmeshloader.tacz.GunConfig.FxEmitter> addonEmitters = new ArrayList<>();
            Set<String> addonSkinIds = new LinkedHashSet<>();
            if (allowThirdPersonModels) {
                List<TmlSkinAddonRegistry.AddonManifest> addons = TmlSkinAddonRegistry.findAddonsForGeo(modelLocation);
                for (var manifest : addons) {
                    Set<String> acceptedFromThisAddon = new LinkedHashSet<>();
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
                            this.skinTextures.put(skin.id, skin.textureFile);
                        }
                        if (skin.model != null) {
                            ResourceLocation overrideGeo = TmlSkinAddonRegistry.normalizeGeoLocation(skin.model);
                            if (overrideGeo != null) {
                                this.skinModelOverridePaths.put(skin.id, overrideGeo);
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
                            surfaceMaterials.put(surfSkin, MeleeSurfaceMaterial.parseSingle(surfEntry.getValue(), surfaceDefaults));
                        } catch (RuntimeException invalidSurf) {
                            MESH_LOG.warn("[MeleeSurface] Invalid addon surface for skin '{}' in {} on {}: {}",
                                    surfSkin, manifest.addonId, modelLocation, invalidSurf.toString());
                        }
                    }
                    for (var btEntry : manifest.boneTextures.entrySet()) {
                        String btSkin = btEntry.getKey();
                        if ("base".equals(btSkin) || !acceptedFromThisAddon.contains(btSkin)) continue;
                        Map<String, String> perSkin = mergedAddonBoneTextures
                                .computeIfAbsent(btSkin, k -> new LinkedHashMap<>());
                        for (var boneTex : btEntry.getValue().entrySet()) {
                            perSkin.put(boneTex.getKey(), boneTex.getValue());
                            this.polyMeshModel.registerSkinBoneTexture(btSkin, boneTex.getKey(), boneTex.getValue());
                        }
                    }
                    for (var gtEntry : manifest.glowTints.entrySet()) {
                        String gtSkin = gtEntry.getKey();
                        if ("base".equals(gtSkin) || !acceptedFromThisAddon.contains(gtSkin)) continue;
                        Map<String, float[]> perSkin = mergedAddonGlowTints
                                .computeIfAbsent(gtSkin, k -> new LinkedHashMap<>());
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
                    this.fxSource = new LrFxSource(this, baseExtras, this.polyMeshModel, addonEmitters, addonSkinIds);
                } catch (Exception err) {
                    MESH_LOG.error("[MeshyLoader] Failed to initialize FX source for {}", modelLocation, err);
                }
            }
            if (allowThirdPersonModels && !skinModelOverridePaths.isEmpty()) {
                for (var overrideEntry : skinModelOverridePaths.entrySet()) {
                    String skinId = overrideEntry.getKey();
                    if (failedSkinModelOverrides.contains(skinId)) continue;
                    PolyMeshModel loaded = loadSkinFirstPersonOverride(skinId, overrideEntry.getValue(), rm);
                    if (loaded != null) {
                        skinModelOverrides.put(skinId, loaded);
                    }
                }
            }
            loadBaseSubModels(modelLocation, baseExtras);
            if (allowThirdPersonModels) {
                propagateAddonMapsToSubModels();
            }
            MESH_LOG.info("[MeshyLoader] Loaded LR poly_mesh from: {}", modelLocation);
        } catch (Exception e) {
            MESH_LOG.error("[MeshyDebug][LrPolyMeshModel] FAILED: location={}", modelLocation, e);
        }
    }

    private void loadSkinExtras(ResourceLocation modelLocation, JsonObject rawJson, Set<String> registeredSkinIds) {
        this.skinTextures.clear();
        this.skinModelOverridePaths.clear();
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
            registeredSkinIds.add(id);
            ResourceLocation skinTexFile = this.baseTexture;
            if (sk.has("texture") && sk.get("texture").isJsonPrimitive()) {
                ResourceLocation tex = TmlSkinAddonRegistry.toTextureFileLocation(sk.get("texture").getAsString());
                if (tex != null) {
                    this.skinTextures.put(id, tex);
                    skinTexFile = tex;
                }
            }
            if (!allowThirdPersonModels) continue;
            if (sk.has("model") && sk.get("model").isJsonPrimitive()) {
                ResourceLocation overrideGeo = TmlSkinAddonRegistry.normalizeGeoLocation(sk.get("model").getAsString());
                if (overrideGeo != null) {
                    this.skinModelOverridePaths.put(id, overrideGeo);
                }
            }
            JsonObject tpHands = (sk.has("third_person_hand_models") && sk.get("third_person_hand_models").isJsonObject())
                    ? sk.getAsJsonObject("third_person_hand_models") : null;
            String skinDisplay = (sk.has("display_model") && sk.get("display_model").isJsonPrimitive())
                    ? sk.get("display_model").getAsString() : null;
            if (tpHands != null || (skinDisplay != null && !skinDisplay.isBlank())) {
                loadSkinThirdPersonSet(id, tpHands, skinDisplay, skinTexFile);
            }
        }
    }

    private void loadSkinThirdPersonSet(String skinId, @Nullable JsonObject hands, @Nullable String displayModelName, ResourceLocation skinTex) {
        SkinThirdPersonSet set = new SkinThirdPersonSet();
        try {
            if (hands != null) {
                if (hands.has("right") && hands.get("right").isJsonPrimitive()) {
                    set.right = loadSubModel(hands.get("right").getAsString(), skinTex);
                }
                if (hands.has("left") && hands.get("left").isJsonPrimitive()) {
                    set.left = loadSubModel(hands.get("left").getAsString(), skinTex);
                }
                set.dualWield = (hands.has("dual_wield") && hands.get("dual_wield").isJsonPrimitive())
                        ? hands.get("dual_wield").getAsBoolean()
                        : (set.right != null && set.left != null);
            }
            if (displayModelName != null && !displayModelName.isBlank()) {
                set.display = loadSubModel(displayModelName, skinTex);
            }
            if (set.right != null || set.left != null || set.display != null) {
                skinThirdPersonOverrides.put(skinId, set);
            }
        } catch (Exception err) {
            set.close();
            MESH_LOG.warn("[MeshyLoader] Failed to load 3P override for skin '{}' on {}: {}",
                    skinId, geoLocation, err.toString());
        }
    }

    private static BedrockModelPOJO resolveBedrockModelPOJO(@Nullable ResourceLocation shortId, @Nullable JsonObject rawGeoJson) {
        BedrockModelPOJO pojo = shortId != null ? ClientAssetsManager.INSTANCE.getBedrockModelPOJO(shortId) : null;
        if (pojo == null && rawGeoJson != null) {
            pojo = ClientAssetsManager.GSON.fromJson(rawGeoJson, BedrockModelPOJO.class);
        }
        return pojo;
    }

    private PolyMeshModel loadSkinFirstPersonOverride(String skinId, ResourceLocation overrideGeoPath, ResourceManager rm) {
        try {
            JsonObject overrideJson = parseGeoJson(overrideGeoPath, rm);
            ResourceLocation shortId = TmlSkinAddonRegistry.toShortModelId(overrideGeoPath);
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
            PolyMeshModel overrideMesh = new PolyMeshModel(sharedDummyRoot, overrideJson);
            if (!overrideMesh.hasAnyMesh()) {
                overrideMesh.close();
                throw new IllegalArgumentException("Override geo contains no poly_mesh bones: " + overrideGeoPath);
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
            Map<String, String> addonBt = mergedAddonBoneTextures.get(skinId);
            if (addonBt != null) {
                for (var e : addonBt.entrySet()) {
                    overrideMesh.registerSkinBoneTexture(skinId, e.getKey(), e.getValue());
                }
            }
            Map<String, float[]> addonGt = mergedAddonGlowTints.get(skinId);
            if (addonGt != null) {
                for (var e : addonGt.entrySet()) {
                    overrideMesh.registerSkinGlowTint(skinId, e.getKey(), e.getValue());
                }
            }
            if (fxSource != null) {
                overrideMesh.setFxCaptureBones(fxSource.captureBoneNames());
            }
            overrideMesh.setActiveSkin(skinId);
            return overrideMesh;
        } catch (Exception err) {
            failedSkinModelOverrides.add(skinId);
            MESH_LOG.warn("[MeshyLoader] Failed to load 1P skin remodel '{}' ({}) for {}; falling back to base model: {}",
                    skinId, overrideGeoPath, geoLocation, err.toString());
            return null;
        }
    }

    private void clearSubModelsAndOverrides() {
        if (projectileModel != null && projectileModel.polyMeshModel != null) projectileModel.polyMeshModel.close();
        if (displayModel != null && displayModel.polyMeshModel != null) displayModel.polyMeshModel.close();
        if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) thirdPersonRight.polyMeshModel.close();
        if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) thirdPersonLeft.polyMeshModel.close();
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

    private void loadBaseSubModels(ResourceLocation modelLocation, @Nullable JsonObject extras) {
        if (!allowThirdPersonModels || extras == null) return;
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
                dualWieldThirdPerson = (hands.has("dual_wield") && hands.get("dual_wield").isJsonPrimitive())
                        ? hands.get("dual_wield").getAsBoolean()
                        : (thirdPersonRight != null && thirdPersonLeft != null);
            } catch (Exception err) {
                if (thirdPersonRight != null && thirdPersonRight.polyMeshModel != null) thirdPersonRight.polyMeshModel.close();
                if (thirdPersonLeft != null && thirdPersonLeft.polyMeshModel != null) thirdPersonLeft.polyMeshModel.close();
                thirdPersonRight = null;
                thirdPersonLeft = null;
                dualWieldThirdPerson = false;
                MESH_LOG.warn("[MeshyLoader] Failed to load third_person_hand_models for {}: {}", modelLocation, err.toString());
            }
        }
    }

    private void propagateAddonMapsToSubModels() {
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

    private LrPolyMeshModel loadSubModel(String name, @Nullable ResourceLocation tex) throws Exception {
        ResourceLocation shortId = TmlSkinAddonRegistry.toShortModelId(name);
        ResourceLocation geoPath = TmlSkinAddonRegistry.normalizeGeoLocation(name);
        if (shortId == null || geoPath == null) {
            throw new IllegalArgumentException("Invalid LR sub-model id: " + name);
        }
        JsonObject raw = parseGeoJson(geoPath, Minecraft.getInstance().getResourceManager());
        BedrockModelPOJO pojo = resolveBedrockModelPOJO(shortId, raw);
        if (pojo == null) throw new IllegalArgumentException("Missing LR sub-model: " + shortId);
        BedrockVersion version = BedrockVersion.isLegacyVersion(pojo) ? BedrockVersion.LEGACY : BedrockVersion.NEW;
        LrPolyMeshModel model = new LrPolyMeshModel(pojo, version);
        model.allowThirdPersonModels = false;
        model.texture = tex != null ? tex : this.texture;
        model.baseTexture = this.baseTexture != null ? this.baseTexture : model.texture;
        model.loadPolyMesh(geoPath, model.texture);
        if (model.polyMeshModel == null || !model.polyMeshModel.hasAnyMesh()) {
            throw new IllegalArgumentException("Missing LR sub-mesh: " + shortId);
        }
        return model;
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

    private ResourceLocation resolveEffectiveTexture(String activeSkin, ResourceLocation fallback) {
        if (this.skinTextures.isEmpty()) return fallback;
        ResourceLocation tex = this.skinTextures.get(activeSkin);
        return tex != null ? tex : fallback;
    }

    private static class SharedAnimatedPartAdapter implements IPolyMeshBone {
        private final BedrockPart remodelPart;
        private final BedrockPart livePart;
        private final Map<String, ModelRendererWrapper> liveMap;
        private List<IPolyMeshBone> cachedChildren;

        SharedAnimatedPartAdapter(BedrockPart remodelPart, Map<String, ModelRendererWrapper> liveMap) {
            this.remodelPart = remodelPart;
            this.liveMap = liveMap;
            ModelRendererWrapper wrapper = (remodelPart.name != null && liveMap != null)
                    ? liveMap.get(remodelPart.name) : null;
            this.livePart = (wrapper != null && wrapper.getModelRenderer() != null)
                    ? wrapper.getModelRenderer() : remodelPart;
        }

        @Override public String getName()        { return remodelPart.name == null ? "" : remodelPart.name; }
        @Override public float getPivotX()       { return livePart.x; }
        @Override public float getPivotY()       { return livePart.y; }
        @Override public float getPivotZ()       { return livePart.z; }
        @Override public float getRotX()         { return livePart.xRot; }
        @Override public float getRotY()         { return livePart.yRot; }
        @Override public float getRotZ()         { return livePart.zRot; }
        @Override public float getScaleX()       { return livePart.xScale == 0 ? 1f : livePart.xScale; }
        @Override public float getScaleY()       { return livePart.yScale == 0 ? 1f : livePart.yScale; }
        @Override public float getScaleZ()       { return livePart.zScale == 0 ? 1f : livePart.zScale; }
        @Override public float getOffsetX()      { return livePart.offsetX; }
        @Override public float getOffsetY()      { return livePart.offsetY; }
        @Override public float getOffsetZ()      { return livePart.offsetZ; }
        @Override public Quaternionf getAdditionalQuaternion() { return livePart.additionalQuaternion; }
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
        @Override public float getScaleX()       { return part.xScale == 0 ? 1f : part.xScale; }
        @Override public float getScaleY()       { return part.yScale == 0 ? 1f : part.yScale; }
        @Override public float getScaleZ()       { return part.zScale == 0 ? 1f : part.zScale; }
        @Override public float getOffsetX()      { return part.offsetX; }
        @Override public float getOffsetY()      { return part.offsetY; }
        @Override public float getOffsetZ()      { return part.offsetZ; }
        @Override public Quaternionf getAdditionalQuaternion() { return part.additionalQuaternion; }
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
