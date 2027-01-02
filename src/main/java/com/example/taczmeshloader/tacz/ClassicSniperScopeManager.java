package com.example.taczmeshloader.tacz;

import com.example.taczmeshloader.client.TmlPackOwnership;
import com.example.taczmeshloader.client.TmlTextureQuality;
import com.example.taczmeshloader.config.TmlClientConfig;
import com.example.taczmeshloader.render.ReticleDepthRenderTypes;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.animation.screen.RefitTransform;
import com.tacz.guns.client.gui.GunRefitScreen;
import com.tacz.guns.client.model.BedrockAttachmentModel;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.index.ClientAttachmentIndex;
import com.tacz.guns.client.resource.pojo.display.IDisplay;
import com.tacz.guns.client.resource.pojo.display.attachment.AttachmentDisplay;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import com.tacz.guns.compat.oculus.OculusCompat;
import com.tacz.guns.resource.pojo.AttachmentIndexPOJO;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * 纯数据驱动「狙击镜开镜风格：TaCZ 版 / 原版」管理器（Forge 1.20.1，零硬编码武器名）。
 * <p>
 * 读取瞄具 {@code display/attachments/*.json} 下的可选 {@code "tml_classic_scope"} 字段：
 * <ul>
 *   <li>{@code "model"}: 原版全屏光学遮罩镜模型 ID（支持 poly_mesh 与标准几何体，独立实例不受 3D 镜 skins/starflow 干扰）</li>
 *   <li>{@code "texture"}: 原版镜贴图 ID（可选，未填时回退基础贴图）</li>
 *   <li>{@code "views_fov"}: 开镜视场角数组（如 {@code [21.0, 21.0]}，可选）</li>
 *   <li>{@code "hide_gun_in_ads"}: 进入有效开镜态时是否隐藏第一人称枪体与手部/挂件（默认 {@code true}）</li>
 *   <li>{@code "ads_threshold"}: 切换进入全屏原版镜的 {@code aimProgress} 阈值（默认 {@code 0.85f}）</li>
 * </ul>
 */
public final class ClassicSniperScopeManager {

    public static final String JSON_KEY = "tml_classic_scope";
    public static final float DEFAULT_ADS_THRESHOLD = 0.85f;

    public static final class ClassicScopeEntry {
        public final ResourceLocation modelId;
        @Nullable public final ResourceLocation rawTextureId;
        @Nullable public final float[] viewsFov;
        public final boolean hideGunInAds;
        public final float adsThreshold;
        @Nullable public volatile BedrockAttachmentModel classicModel;
        @Nullable public volatile ResourceLocation classicTexture;
        public volatile boolean modelAttempted = false;

        ClassicScopeEntry(ResourceLocation modelId, @Nullable ResourceLocation rawTextureId,
                          @Nullable float[] viewsFov, boolean hideGunInAds, float adsThreshold) {
            this.modelId = modelId;
            this.rawTextureId = rawTextureId;
            this.viewsFov = viewsFov;
            this.hideGunInAds = hideGunInAds;
            this.adsThreshold = adsThreshold;
        }
    }

    private static final Map<ClientAttachmentIndex, ClassicScopeEntry> ENTRIES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final ThreadLocal<int[]> FP_LOCAL_GUN_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private static boolean scopeLensProbed = false;
    @Nullable private static Method getScopeLensMethod = null;
    @Nullable private static Method setScopeLensMethod = null;

    private ClassicSniperScopeManager() {}

    public static void pushLocalFirstPersonGunContext(@Nullable ItemStack gunStack, @Nullable ItemDisplayContext ctx) {
        if (isTrueLocalFirstPersonContext(gunStack, ctx)) {
            FP_LOCAL_GUN_DEPTH.get()[0]++;
        }
    }

    public static void popLocalFirstPersonGunContext(@Nullable ItemStack gunStack, @Nullable ItemDisplayContext ctx) {
        if (isTrueLocalFirstPersonContext(gunStack, ctx)) {
            int[] d = FP_LOCAL_GUN_DEPTH.get();
            if (--d[0] < 0) {
                d[0] = 0;
            }
        }
    }

    private static boolean isTrueLocalFirstPersonContext(@Nullable ItemStack gunStack, @Nullable ItemDisplayContext ctx) {
        if (ctx == null || !ctx.firstPerson() || gunStack == null || gunStack.isEmpty()) {
            return false;
        }
        if (ScreenRenderTracker.isRenderingScreen() || OculusCompat.isRenderShadow()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.screen instanceof GunRefitScreen) {
            return false;
        }
        return RefitTransform.getOpeningProgress() == 0.0f;
    }

    public static void onCheckDisplay(@Nullable AttachmentIndexPOJO pojo, @Nullable ClientAttachmentIndex index) {
        if (pojo == null || index == null) {
            return;
        }
        ResourceLocation displayId = pojo.getDisplay();
        if (displayId == null) {
            return;
        }
        JsonObject root = readAttachmentDisplayJson(displayId);
        if (root == null || !root.has(JSON_KEY) || !root.get(JSON_KEY).isJsonObject()) {
            ENTRIES.remove(index);
            return;
        }
        ClassicScopeEntry parsed = parseSpec(root.getAsJsonObject(JSON_KEY));
        if (parsed != null) {
            ENTRIES.put(index, parsed);
        } else {
            ENTRIES.remove(index);
        }
    }

    public static void onCheckTextureAndModel(@Nullable AttachmentDisplay display,
                                              @Nullable ClientAttachmentIndex index,
                                              @Nullable ResourceLocation baseModelTexture) {
        if (index == null) {
            return;
        }
        ClassicScopeEntry entry = ENTRIES.get(index);
        if (entry == null) {
            return;
        }
        ensureClassicAssetsLoaded(entry, display, baseModelTexture);
    }

    private static void ensureClassicAssetsLoaded(ClassicScopeEntry entry,
                                                  @Nullable AttachmentDisplay display,
                                                  @Nullable ResourceLocation fallbackTexture) {
        if (entry.modelAttempted && entry.classicModel != null) {
            return;
        }
        entry.modelAttempted = true;

        ResourceLocation resolvedTex = entry.rawTextureId != null
                ? normalizeTextureFile(entry.rawTextureId)
                : fallbackTexture;
        entry.classicTexture = resolvedTex;
        if (resolvedTex != null && TmlPackOwnership.isOwnedTexture(resolvedTex)) {
            TmlTextureQuality.protectTexture(resolvedTex);
        }

        ResourceLocation shortModelId = toShortModelId(entry.modelId);
        ResourceLocation geoPath = toGeoJsonLocation(entry.modelId);
        BedrockModelPOJO modelPojo = ClientAssetsManager.INSTANCE.getBedrockModelPOJO(shortModelId);
        if (modelPojo == null) {
            try {
                JsonObject rawGeo = GeoMeshProbe.readGeoJsonCached(Minecraft.getInstance().getResourceManager(), geoPath);
                if (rawGeo != null) {
                    modelPojo = ClientAssetsManager.GSON.fromJson(rawGeo, BedrockModelPOJO.class);
                }
            } catch (Throwable ignored) {
            }
        }
        if (modelPojo == null) {
            return;
        }

        BedrockVersion version = BedrockVersion.isLegacyVersion(modelPojo)
                ? BedrockVersion.LEGACY : BedrockVersion.NEW;
        boolean isScope = display == null || display.isScope();
        boolean isSight = display != null && display.isSight();

        if (GeoMeshProbe.containsPolyMesh(geoPath)) {
            TaczPolyMeshAttachmentModel poly = new TaczPolyMeshAttachmentModel(modelPojo, version);
            poly.setIsScope(isScope);
            poly.setIsSight(isSight);
            poly.loadPolyMesh(geoPath);
            if (poly.hasPolyMesh()) {
                applyScopeLensIfAvailable(poly, display);
                entry.classicModel = poly;
                return;
            }
        }
        BedrockAttachmentModel bedrock = new BedrockAttachmentModel(modelPojo, version);
        bedrock.setIsScope(isScope);
        bedrock.setIsSight(isSight);
        applyScopeLensIfAvailable(bedrock, display);
        entry.classicModel = bedrock;
    }

    @Nullable
    public static float[] overrideViewsFov(ClientAttachmentIndex index, @Nullable float[] baseViewsFov) {
        if (!TmlClientConfig.classicSniperScopeEnabled() || index == null) {
            return null;
        }
        ClassicScopeEntry entry = ENTRIES.get(index);
        if (entry != null && entry.viewsFov != null && entry.viewsFov.length > 0) {
            if (baseViewsFov != null && baseViewsFov.length > entry.viewsFov.length) {
                float[] expanded = new float[baseViewsFov.length];
                for (int i = 0; i < expanded.length; i++) {
                    expanded[i] = entry.viewsFov[Math.min(i, entry.viewsFov.length - 1)];
                }
                return expanded;
            }
            return entry.viewsFov;
        }
        return null;
    }

    @Nullable
    public static BedrockAttachmentModel resolveAttachmentModel(ClientAttachmentIndex index,
                                                                @Nullable BedrockAttachmentModel baseModel,
                                                                @Nullable AttachmentDisplay display,
                                                                @Nullable ResourceLocation baseTex) {
        if (index != null && isInClassicAdsWindow(index, display, baseTex)) {
            ClassicScopeEntry entry = ENTRIES.get(index);
            if (entry != null && entry.classicModel != null) {
                return entry.classicModel;
            }
        }
        return baseModel;
    }

    @Nullable
    public static ResourceLocation resolveModelTexture(ClientAttachmentIndex index,
                                                       @Nullable ResourceLocation baseTex,
                                                       @Nullable AttachmentDisplay display) {
        ResourceLocation out = baseTex;
        if (index != null && isInClassicAdsWindow(index, display, baseTex)) {
            ClassicScopeEntry entry = ENTRIES.get(index);
            if (entry != null && entry.classicModel != null && entry.classicTexture != null) {
                out = entry.classicTexture;
            }
        }
        ReticleDepthRenderTypes.setCurrentAttachmentTexture(out);
        return out;
    }

    public static boolean shouldHideGunInClassicAds(@Nullable ItemStack gunStack,
                                                    @Nullable ItemDisplayContext transformType) {
        if (!TmlClientConfig.classicSniperScopeEnabled() || !isTrueLocalFirstPersonContext(gunStack, transformType)) {
            return false;
        }
        IGun iGun = IGun.getIGunOrNull(gunStack);
        if (iGun == null) {
            return false;
        }
        ItemStack scopeStack = iGun.getAttachment(gunStack, AttachmentType.SCOPE);
        if (scopeStack == null || scopeStack.isEmpty()) {
            scopeStack = iGun.getBuiltinAttachment(gunStack, AttachmentType.SCOPE);
        }
        if (scopeStack == null || scopeStack.isEmpty()) {
            return false;
        }
        IAttachment iAttachment = IAttachment.getIAttachmentOrNull(scopeStack);
        if (iAttachment == null) {
            return false;
        }
        ResourceLocation attId = iAttachment.getAttachmentId(scopeStack);
        ClientAttachmentIndex index = TimelessAPI.getClientAttachmentIndex(attId).orElse(null);
        if (index == null) {
            return false;
        }
        ClassicScopeEntry entry = ENTRIES.get(index);
        if (entry == null || !entry.hideGunInAds) {
            return false;
        }
        if (!entry.modelAttempted) {
            ensureClassicAssetsLoaded(entry, null, index.getModelTexture());
        }
        if (entry.classicModel == null) {
            return false;
        }
        return currentLocalAimProgress() >= entry.adsThreshold;
    }

    private static boolean isInClassicAdsWindow(ClientAttachmentIndex index,
                                                @Nullable AttachmentDisplay display,
                                                @Nullable ResourceLocation baseTex) {
        if (!TmlClientConfig.classicSniperScopeEnabled() || FP_LOCAL_GUN_DEPTH.get()[0] <= 0) {
            return false;
        }
        ClassicScopeEntry entry = ENTRIES.get(index);
        if (entry == null) {
            return false;
        }
        if (!entry.modelAttempted) {
            ensureClassicAssetsLoaded(entry, display, baseTex);
        }
        if (entry.classicModel == null) {
            return false;
        }
        return currentLocalAimProgress() >= entry.adsThreshold;
    }

    private static float currentLocalAimProgress() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return 0f;
        }
        try {
            return IClientPlayerGunOperator.fromLocalPlayer(mc.player)
                    .getClientAimingProgress(mc.getFrameTime());
        } catch (Throwable ignored) {
            return 0f;
        }
    }

    @Nullable
    private static ClassicScopeEntry parseSpec(JsonObject obj) {
        if (!obj.has("model") || !obj.get("model").isJsonPrimitive()) {
            return null;
        }
        ResourceLocation modelId = ResourceLocation.tryParse(obj.get("model").getAsString().trim());
        if (modelId == null) {
            return null;
        }
        ResourceLocation texId = null;
        if (obj.has("texture") && obj.get("texture").isJsonPrimitive()) {
            String rawTex = obj.get("texture").getAsString().trim();
            if (!rawTex.isEmpty()) {
                texId = ResourceLocation.tryParse(rawTex);
            }
        }
        float[] viewsFov = null;
        if (obj.has("views_fov")) {
            JsonElement vfEl = obj.get("views_fov");
            if (vfEl.isJsonArray()) {
                JsonArray arr = vfEl.getAsJsonArray();
                if (!arr.isEmpty()) {
                    float[] parsed = new float[arr.size()];
                    boolean ok = true;
                    for (int i = 0; i < arr.size(); i++) {
                        float v = arr.get(i).getAsFloat();
                        if (!Float.isFinite(v) || v <= 0f) {
                            ok = false;
                            break;
                        }
                        parsed[i] = v;
                    }
                    if (ok) {
                        viewsFov = parsed;
                    }
                }
            } else if (vfEl.isJsonPrimitive()) {
                float v = vfEl.getAsFloat();
                if (Float.isFinite(v) && v > 0f) {
                    viewsFov = new float[]{v};
                }
            }
        }
        boolean hideGun = !obj.has("hide_gun_in_ads")
                || !obj.get("hide_gun_in_ads").isJsonPrimitive()
                || obj.get("hide_gun_in_ads").getAsBoolean();
        float threshold = DEFAULT_ADS_THRESHOLD;
        if (obj.has("ads_threshold") && obj.get("ads_threshold").isJsonPrimitive()) {
            float t = obj.get("ads_threshold").getAsFloat();
            if (Float.isFinite(t)) {
                threshold = Math.max(0.20f, Math.min(0.99f, t));
            }
        }
        return new ClassicScopeEntry(modelId, texId, viewsFov, hideGun, threshold);
    }

    @Nullable
    private static JsonObject readAttachmentDisplayJson(ResourceLocation displayId) {
        Minecraft mc = Minecraft.getInstance();
        ResourceManager rm = mc != null ? mc.getResourceManager() : null;
        if (rm == null) {
            return null;
        }
        String path = displayId.getPath();
        if (path.endsWith(".json")) {
            path = path.substring(0, path.length() - 5);
        }
        ResourceLocation primary = new ResourceLocation(displayId.getNamespace(),
                path.startsWith("display/") ? (path + ".json") : ("display/attachments/" + path + ".json"));
        Optional<Resource> res = rm.getResource(primary);
        if (res.isEmpty() && !path.startsWith("display/")) {
            res = rm.getResource(new ResourceLocation(displayId.getNamespace(), "display/" + path + ".json"));
        }
        if (res.isEmpty()) {
            return null;
        }
        try (var reader = new InputStreamReader(res.get().open(), StandardCharsets.UTF_8)) {
            JsonElement el = JsonParser.parseReader(reader);
            return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ResourceLocation toShortModelId(ResourceLocation raw) {
        String p = raw.getPath();
        if (p.startsWith("geo_models/")) {
            p = p.substring("geo_models/".length());
        }
        if (p.endsWith(".json")) {
            p = p.substring(0, p.length() - 5);
        }
        return new ResourceLocation(raw.getNamespace(), p);
    }

    private static ResourceLocation toGeoJsonLocation(ResourceLocation raw) {
        ResourceLocation shortId = toShortModelId(raw);
        return new ResourceLocation(shortId.getNamespace(), "geo_models/" + shortId.getPath() + ".json");
    }

    private static ResourceLocation normalizeTextureFile(ResourceLocation raw) {
        String p = raw.getPath();
        if (p.startsWith("textures/") && p.endsWith(".png")) {
            return raw;
        }
        try {
            return IDisplay.converter.idToFile(raw);
        } catch (Throwable ignored) {
            return new ResourceLocation(raw.getNamespace(), "textures/" + p + ".png");
        }
    }

    private static void applyScopeLensIfAvailable(BedrockAttachmentModel model, @Nullable AttachmentDisplay display) {
        if (display == null) {
            return;
        }
        if (!scopeLensProbed) {
            scopeLensProbed = true;
            try {
                Method g = AttachmentDisplay.class.getMethod("getScopeLens");
                Method s = BedrockAttachmentModel.class.getMethod("setScopeLens", g.getReturnType());
                getScopeLensMethod = g;
                setScopeLensMethod = s;
            } catch (Throwable ignored) {
                getScopeLensMethod = null;
                setScopeLensMethod = null;
            }
        }
        if (getScopeLensMethod != null && setScopeLensMethod != null) {
            try {
                setScopeLensMethod.invoke(model, getScopeLensMethod.invoke(display));
            } catch (Throwable ignored) {
            }
        }
    }
}
