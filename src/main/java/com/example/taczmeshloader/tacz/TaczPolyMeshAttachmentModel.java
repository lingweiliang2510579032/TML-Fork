package com.example.taczmeshloader.tacz;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.render.TintingVertexConsumer;
import com.example.taczmeshloader.util.TmlItemData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.client.model.BedrockAttachmentModel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import com.tacz.guns.client.resource.index.ClientAttachmentIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.lwjgl.opengl.GL11;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@OnlyIn(Dist.CLIENT)
public class TaczPolyMeshAttachmentModel extends BedrockAttachmentModel {

    private PolyMeshModel polyMeshModel;
    private ResourceLocation cachedTexture = null;
    private List<IPolyMeshBone> cachedRootChildren = null;

    private final Set<String> ocularPolyMeshBoneNames = new HashSet<>();
    private final Set<String> ocularRingPolyMeshBoneNames = new HashSet<>();
    private final Set<String> divisionPolyMeshBoneNames = new HashSet<>();

    public record StarflowCfg(ResourceLocation texture, float speedU, float speedV, float alpha, float adsAlpha,
                              float r, float g, float b) {}

    // Skin, lighting, ADS & starflow extras (matches TaczPolyMeshGunModel & 1.20.1 attachment contract)
    public record AttachmentExtras(@Nullable String skinNbtKey, Map<String, ResourceLocation> skinTextures,
                                   int lightSkyCap, int lightBlockCap, float lightSkyKeep, float lightBlockKeep,
                                   String adsSoundOpen, String adsSoundClose, boolean adsBodyVisible,
                                   boolean adsStarflow, @Nullable StarflowCfg defaultStarflow,
                                   Map<String, StarflowCfg> skinStarflow, Set<String> skinNoStarflow,
                                   Set<String> skinAdsStarflow) {}

    private final Map<String, ResourceLocation> skinTextures = new java.util.LinkedHashMap<>();
    @Nullable private String skinNbtKey = null;
    private int lightSkyCap = -1;
    private int lightBlockCap = -1;
    private float lightSkyKeep = 0f;
    private float lightBlockKeep = 0f;
    private String adsSoundOpen = "";
    private String adsSoundClose = "";
    private boolean adsBodyVisible = false;
    private boolean adsStarflow = false;
    @Nullable private StarflowCfg defaultStarflow = null;
    private final Map<String, StarflowCfg> skinStarflow = new java.util.LinkedHashMap<>();
    private final Set<String> skinNoStarflow = new HashSet<>();
    private final Set<String> skinAdsStarflow = new HashSet<>();
    private boolean lastAdsState = false;
    private static final Map<String, Boolean> LAST_ADS_BY_KEY = new java.util.HashMap<>();

    private record BoneTexGroup(ResourceLocation texture, boolean glow, String blendMode, float alpha,
                                float speedU, float speedV, float r, float g, float b, Set<String> bones) {}
    private final Map<String, List<BoneTexGroup>> cachedBoneTexGroups = new java.util.HashMap<>();
    private final Map<String, Set<String>> cachedBoneTexOverrides = new java.util.HashMap<>();
    private final TintingVertexConsumer glowTintVc = new TintingVertexConsumer();
    private List<BoneTexGroup> currentBoneGroups = java.util.Collections.emptyList();

    public static AttachmentExtras parseAttachmentExtras(JsonObject rawJson) {
        JsonObject extras = null;
        if (rawJson != null && rawJson.has("extras") && rawJson.get("extras").isJsonObject()) {
            extras = rawJson.getAsJsonObject("extras");
        } else if (rawJson != null && rawJson.has("minecraft:geometry") && rawJson.get("minecraft:geometry").isJsonArray()) {
            JsonArray arr = rawJson.getAsJsonArray("minecraft:geometry");
            if (!arr.isEmpty() && arr.get(0).isJsonObject()) {
                JsonObject g0 = arr.get(0).getAsJsonObject();
                if (g0.has("extras") && g0.get("extras").isJsonObject()) {
                    extras = g0.getAsJsonObject("extras");
                }
            }
        }
        String nbtKey = null;
        Map<String, ResourceLocation> skinsMap = new java.util.LinkedHashMap<>();
        int skyCap = -1, blockCap = -1;
        float skyKeep = 0f, blockKeep = 0f;
        String soundOpen = "", soundClose = "";
        boolean bodyVisible = false, adsSf = false;
        StarflowCfg defSf = null;
        Map<String, StarflowCfg> skSf = new java.util.LinkedHashMap<>();
        Set<String> skNoSf = new HashSet<>();
        Set<String> skAdsSf = new HashSet<>();
        if (extras != null) {
            if (extras.has("ads_body") && extras.get("ads_body").isJsonPrimitive()
                    && extras.get("ads_body").getAsJsonPrimitive().isString()) {
                bodyVisible = "show".equalsIgnoreCase(extras.get("ads_body").getAsString());
            }
            if (extras.has("ads_starflow") && extras.get("ads_starflow").isJsonPrimitive()
                    && extras.get("ads_starflow").getAsJsonPrimitive().isBoolean()) {
                adsSf = extras.get("ads_starflow").getAsBoolean();
            }
            if (extras.has("ads_sound") && extras.get("ads_sound").isJsonObject()) {
                JsonObject as = extras.getAsJsonObject("ads_sound");
                if (as.has("open") && as.get("open").isJsonPrimitive()) soundOpen = as.get("open").getAsString();
                if (as.has("close") && as.get("close").isJsonPrimitive()) soundClose = as.get("close").getAsString();
            }
            if (extras.has("starflow") && extras.get("starflow").isJsonObject()) {
                defSf = parseStarflowCfg(extras.getAsJsonObject("starflow"));
            }
            if (extras.has("skins") && extras.get("skins").isJsonArray()) {
                String k = extras.has("skin_nbt_key") && extras.get("skin_nbt_key").isJsonPrimitive()
                        ? extras.get("skin_nbt_key").getAsString().trim() : "MeshSkin";
                nbtKey = k.isEmpty() ? "MeshSkin" : k;
                for (JsonElement el : extras.getAsJsonArray("skins")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject so = el.getAsJsonObject();
                    if (!so.has("id") || !so.has("texture")) continue;
                    String id = so.get("id").getAsString().trim();
                    ResourceLocation tex = GunSkinCatalog.normalizeTextureLocation(so.get("texture").getAsString());
                    if (!id.isEmpty() && tex != null) {
                        skinsMap.put(id, tex);
                    }
                    if (!id.isEmpty()) {
                        if (so.has("ads_starflow") && so.get("ads_starflow").isJsonPrimitive()
                                && so.get("ads_starflow").getAsJsonPrimitive().isBoolean()
                                && so.get("ads_starflow").getAsBoolean()) {
                            skAdsSf.add(id);
                        }
                        if (so.has("starflow")) {
                            JsonElement sfEl = so.get("starflow");
                            if (sfEl.isJsonPrimitive() && sfEl.getAsJsonPrimitive().isBoolean() && !sfEl.getAsBoolean()) {
                                skNoSf.add(id);
                            } else if (sfEl.isJsonObject()) {
                                StarflowCfg c = parseStarflowCfg(sfEl.getAsJsonObject());
                                if (c != null) skSf.put(id, c);
                            }
                        }
                    }
                }
            }
            if (extras.has("light_limit") && extras.get("light_limit").isJsonObject()) {
                JsonObject ll = extras.getAsJsonObject("light_limit");
                if (ll.has("sky")) skyCap = ll.get("sky").getAsInt();
                if (ll.has("block")) blockCap = ll.get("block").getAsInt();
                float defKeep = ll.has("keep") ? ll.get("keep").getAsFloat() : 0f;
                skyKeep = ll.has("sky_keep") ? ll.get("sky_keep").getAsFloat() : defKeep;
                blockKeep = ll.has("block_keep") ? ll.get("block_keep").getAsFloat() : defKeep;
            }
        }
        return new AttachmentExtras(nbtKey, java.util.Collections.unmodifiableMap(skinsMap),
                skyCap, blockCap, skyKeep, blockKeep, soundOpen, soundClose, bodyVisible, adsSf,
                defSf, java.util.Collections.unmodifiableMap(skSf),
                java.util.Collections.unmodifiableSet(skNoSf),
                java.util.Collections.unmodifiableSet(skAdsSf));
    }

    @Nullable
    private static StarflowCfg parseStarflowCfg(JsonObject sf) {
        if (!sf.has("texture") || !sf.get("texture").isJsonPrimitive()) return null;
        ResourceLocation tex = GunSkinCatalog.normalizeTextureLocation(sf.get("texture").getAsString());
        if (tex == null) return null;
        float su = sf.has("speed_u") ? sf.get("speed_u").getAsFloat() : 0.03f;
        float sv = sf.has("speed_v") ? sf.get("speed_v").getAsFloat() : 0.01f;
        float alpha = sf.has("alpha") ? sf.get("alpha").getAsFloat() : 1.0f;
        float adsAlpha = sf.has("ads_alpha") ? sf.get("ads_alpha").getAsFloat() : alpha;
        float r = 1f, g = 1f, b = 1f;
        if (sf.has("tint") && sf.get("tint").isJsonArray()) {
            JsonArray t = sf.getAsJsonArray("tint");
            if (t.size() >= 3) {
                r = t.get(0).getAsFloat();
                g = t.get(1).getAsFloat();
                b = t.get(2).getAsFloat();
            }
        }
        return new StarflowCfg(tex, su, sv, alpha, adsAlpha, r, g, b);
    }

    private void updateAdsSound(boolean isFirstPersonScopeOrSight) {
        if (!isFirstPersonScopeOrSight || (adsSoundOpen.isEmpty() && adsSoundClose.isEmpty())) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        boolean nowAds = false;
        try {
            float prog = com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator.fromLocalPlayer(mc.player)
                    .getClientAimingProgress(mc.getTimer().getGameTimeDeltaPartialTick(false));
            nowAds = prog >= 0.85f;
        } catch (Throwable ignored) {
            return;
        }
        String key = adsSoundOpen + "|" + adsSoundClose;
        Boolean prev = LAST_ADS_BY_KEY.put(key, nowAds);
        if (prev != null && prev != nowAds) {
            String snd = nowAds ? adsSoundOpen : adsSoundClose;
            if (!snd.isEmpty()) {
                ResourceLocation rl = ResourceLocation.tryParse(snd);
                if (rl != null) {
                    try {
                        mc.player.playSound(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(rl), 1.0f, 1.0f);
                    } catch (Throwable ignored) {}
                }
            }
        }
    }

    private void renderStarflowPass(PoseStack poseStack, MultiBufferSource bufferSource, String activeSkin,
                                    int overlay, float alpha, boolean inAds) {
        if (polyMeshModel == null || !polyMeshModel.hasStarflowBones()) return;
        if (!com.example.taczmeshloader.config.TmlClientConfig.starflowEnabled()) return;
        if (skinNoStarflow.contains(activeSkin)) return;
        StarflowCfg cfg = skinStarflow.getOrDefault(activeSkin, defaultStarflow);
        if (cfg == null) return;
        if (inAds && !adsStarflow && !skinAdsStarflow.contains(activeSkin)) return;
        float t = (float) ((System.nanoTime() / 1e9) % 3600.0);
        com.example.taczmeshloader.render.MeshyRenderTypes.setStarflowOffset((t * cfg.speedU) % 1f, (t * cfg.speedV) % 1f);
        float a = (inAds ? cfg.adsAlpha : cfg.alpha) * alpha;
        polyMeshModel.renderStarflow(poseStack, bufferSource, cfg.texture, overlay, cfg.r, cfg.g, cfg.b, a);
    }

    private String resolveActiveSkinId(@Nullable ItemStack gunStack) {
        if (skinNbtKey == null || gunStack == null || gunStack.isEmpty()) return "base";
        CompoundTag tag = TmlItemData.getTag(gunStack);
        if (tag != null && tag.contains(skinNbtKey)) {
            String s = tag.getString(skinNbtKey).trim();
            if (!s.isEmpty()) return s;
        }
        return "base";
    }

    private ResourceLocation resolveEffectiveTexture(String activeSkin, ResourceLocation fallback) {
        if (skinNbtKey == null) return fallback;
        ResourceLocation st = skinTextures.get(activeSkin);
        return st != null ? st : fallback;
    }

    private static final java.lang.reflect.Field SCOPE_VIEW_RADIUS_FIELD;
    static {
        java.lang.reflect.Field f = null;
        try {
            f = BedrockAttachmentModel.class.getDeclaredField("scopeViewRadiusModifier");
            f.setAccessible(true);
        } catch (NoSuchFieldException ignored) {}
        SCOPE_VIEW_RADIUS_FIELD = f;
    }

    private float getScopeViewRadiusModifier() {
        if (SCOPE_VIEW_RADIUS_FIELD != null) {
            try { return SCOPE_VIEW_RADIUS_FIELD.getFloat(this); }
            catch (IllegalAccessException ignored) {}
        }
        return 1.0f;
    }

    private static final org.apache.logging.log4j.Logger MESH_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");

    public TaczPolyMeshAttachmentModel(BedrockModelPOJO pojo, BedrockVersion version) {
        super(pojo, version);
    }

    // =========================================================================
    // visibility 復元
    // =========================================================================

    /**
     * TacZ が非表示にしている scope_body / ocular_ring / ocular を、メッシュを描く間だけ表示にする。
     *
     * <p>【AR 対応で修正】以前は表示にしたまま戻さなかった。TacZ は接眼部（ocular）を普段は非表示にしておき、
     * ステンシルを書く瞬間だけ表示にして描く。AR 使用時は TacZ のこの処理が描画の最後まで後回しになるため、
     * その前に TacZ が「その他の部分」を描くとき、表示のまま残した接眼部が普通のパーツとして描かれ、
     * レンズを黒く塞いでいた。今は、表示にしたパーツを返し、描き終えたら {@link #hidePartsAgain} で戻す。</p>
     *
     * @return このメソッドで表示に切り替えたパーツ（元は非表示だったもの）
     */
    private List<BedrockPart> restorePartVisibilityForPolyMesh(boolean firstPersonScope) {
        List<BedrockPart> changed = new ArrayList<>();
        Set<BedrockPart> divisionLeaves = new HashSet<>();
        if (divisionNodePaths != null) {
            for (List<BedrockPart> path : divisionNodePaths) {
                if (path != null && !path.isEmpty()) divisionLeaves.add(path.get(path.size() - 1));
            }
        }
        if (!firstPersonScope || adsBodyVisible) {
            restorePathLeaf(scopeBodyPath, divisionLeaves, changed);
        }
        restorePathLeaf(ocularRingPath, divisionLeaves, changed);
        if (ocularNodePaths != null) {
            for (List<BedrockPart> path : ocularNodePaths) restorePathLeaf(path, divisionLeaves, changed);
        }
        return changed;
    }

    private static void restorePathLeaf(@Nullable List<BedrockPart> path, Set<BedrockPart> excluded,
                                        List<BedrockPart> changed) {
        if (path == null || path.isEmpty()) return;
        BedrockPart leaf = path.get(path.size() - 1);
        if (!excluded.contains(leaf) && !leaf.visible) {
            leaf.visible = true;
            changed.add(leaf);
        }
    }

    /** {@link #restorePartVisibilityForPolyMesh} で表示にしたパーツを、元の非表示に戻す */
    private static void hidePartsAgain(List<BedrockPart> changed) {
        for (BedrockPart part : changed) part.visible = false;
    }

    /**
     * scope/sight 一人称時の PolyMesh 描画。ステンシルバッファの残留値を利用して穴描画。
     */
    private void renderPolyMeshThroughStencilHole(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            ResourceLocation tex,
            int light, int overlay, boolean useVBO) {
        if (!adsBodyVisible) {
            return;
        }

        com.tacz.guns.util.RenderHelper.enableItemEntityStencilTest();
        RenderSystem.stencilFunc(GL11.GL_EQUAL, 0, 0xFF);
        RenderSystem.stencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);

        polyMeshModel.renderCutoutOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
        // 【TacZ 1.2.0 対応】渡されたバッファのまま書き出す（ステンシル有効中に確定させる）
        if (!com.tacz.guns.compat.iris.IrisCompat.endBatch(bufferSource)) {
            com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, RenderType.entityCutoutNoCull(tex));
            com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, RenderType.entityCutout(tex));
        }

        if (polyMeshModel.hasTranslucentMeshes()) {
            polyMeshModel.renderTranslucentOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
            if (!com.tacz.guns.compat.iris.IrisCompat.endBatch(bufferSource)) {
                com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, RenderType.entityTranslucentCull(tex));
            }
        }
        renderPerBoneTexturesAndGlow(poseStack, bufferSource, light, overlay, true);

        RenderSystem.stencilFunc(GL11.GL_ALWAYS, 0, 0xFF);
        com.tacz.guns.util.RenderHelper.disableItemEntityStencilTest();
    }

    /**
     * 非 scope/sight 時（通常描画）の PolyMesh 描画。
     */

    private void renderPolyMeshNormalAttachment(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            @Nullable ItemStack currentGunItem,
            ResourceLocation tex,
            int light, int overlay, boolean useVBO) {

        boolean surface = com.example.taczmeshloader.render.GunSurfacePass.begin(polyMeshModel, useVBO);
        try {
            polyMeshModel.renderCutoutOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
            renderPerBoneTexturesAndGlow(poseStack, bufferSource, light, overlay, false);
            if (polyMeshModel.hasTranslucentMeshes()) {
                polyMeshModel.renderTranslucentOnly(poseStack, bufferSource, tex, light, overlay, useVBO);
            }
            if (surface) {
                com.example.taczmeshloader.render.GunSurfacePass.draw(polyMeshModel, poseStack, tex, light,
                        currentGunItem != null ? currentGunItem : ItemStack.EMPTY);
            }
        } finally {
            if (surface) com.example.taczmeshloader.render.GunSurfacePass.end(polyMeshModel);
        }
    }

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
                VertexConsumer vc = bufferSource.getBuffer(rt);
                if (g.glow && (g.r < 0.999f || g.g < 0.999f || g.b < 0.999f || g.alpha < 0.999f)) {
                    vc = glowTintVc.reset(vc, g.r, g.g, g.b, g.alpha);
                }
                polyMeshModel.renderSubsetConsumer(poseStack, vc, g.bones, drawLight, overlay, 1f, 1f, 1f, 1f);
                if (flushImmediately || g.glow) {
                    com.example.taczmeshloader.render.MeshyBuffers.endBatch(bufferSource, rt);
                } else if ("glass".equals(g.blendMode)) {
                    com.example.taczmeshloader.render.MeshyBuffers.flushTranslucent(bufferSource, g.texture);
                } else {
                    com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, g.texture);
                }
            } finally {
                if (restoreAr) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }

    private List<BoneTexGroup> getBoneTexGroups(String skinId) {
        if (polyMeshModel == null) return java.util.Collections.emptyList();
        return cachedBoneTexGroups.computeIfAbsent(skinId, id -> {
            Map<String, String> btex = polyMeshModel.getBoneTexturesForSkin(id);
            if (btex.isEmpty()) return java.util.Collections.emptyList();
            Map<String, List<String>> byKey = new java.util.LinkedHashMap<>();
            Map<String, BoneTexGroup> meta = new java.util.LinkedHashMap<>();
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

    private Set<String> getBoneTexOverrideSet(String skinId) {
        if (polyMeshModel == null) return java.util.Collections.emptySet();
        return cachedBoneTexOverrides.computeIfAbsent(skinId, id -> {
            Map<String, String> btex = polyMeshModel.getBoneTexturesForSkin(id);
            if (btex.isEmpty()) return java.util.Collections.emptySet();
            return java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(btex.keySet()));
        });
    }

    /**
     * 【TacZ 1.2.0（公式 NeoForge 版）対応】上書きする render を「最終的に必ず通る」9 引数版
     * （不透明度 alpha と描画先バッファ付き）に変更。TacZ 1.2.0 では古い 7 引数版を含む
     * 全ての render がこの版に集約され、銃に付いたアタッチメントの描画
     * （AttachmentRender）もこの版を直接呼ぶため、古い版の上書きでは
     * メッシュが描かれなくなる。
     */
    @Override
    public void render(@Nullable ItemStack attachmentItem, ItemStack currentGunItem, PoseStack poseStack,
                       ItemDisplayContext transformType, RenderType renderType, int light, int overlay,
                       float alpha, MultiBufferSource bufferSource) {

        if (!this.hasPolyMesh()) {
            super.render(attachmentItem, currentGunItem, poseStack, transformType, renderType, light, overlay, alpha, bufferSource);
            return;
        }

        // ---- テクスチャ解決 ----
        if (cachedTexture == null) {
            if (attachmentItem != null) {
                IAttachment iAttachment = IAttachment.getIAttachmentOrNull(attachmentItem);
                if (iAttachment != null) {
                    TimelessAPI.getClientAttachmentIndex(iAttachment.getAttachmentId(attachmentItem))
                            .ifPresent(index -> cachedTexture = index.getModelTexture());
                }
            } else {
                for (Map.Entry<ResourceLocation, ClientAttachmentIndex> entry : TimelessAPI.getAllClientAttachmentIndex()) {
                    if (entry.getValue().getAttachmentModel() == this) {
                        cachedTexture = entry.getValue().getModelTexture();
                        break;
                    }
                }
            }
        }

        if (cachedTexture == null) {
            super.render(attachmentItem, currentGunItem, poseStack, transformType, renderType, light, overlay, alpha, bufferSource);
            return;
        }

        final String activeSkin = resolveActiveSkinId(currentGunItem);
        final ResourceLocation useTex = resolveEffectiveTexture(activeSkin, cachedTexture);
        polyMeshModel.setActiveSkin(activeSkin);
        polyMeshModel.updateBoneNbtVisibility(currentGunItem);
        polyMeshModel.setViewFilter(true, transformType.firstPerson());
        polyMeshModel.setLightLimits(lightSkyCap, lightBlockCap, lightSkyKeep, lightBlockKeep);
        this.currentBoneGroups = getBoneTexGroups(activeSkin);
        final Set<String> overrideSet = getBoneTexOverrideSet(activeSkin);

        // ---- ライト・オーバーレイ計算 ----
        int safeLight = light;
        int safeOverlay = overlay;

        boolean isStandalone = (currentGunItem == null || currentGunItem.isEmpty());

        // インベントリのプレイヤープレビュー（ドール表示）など、GUI 画面が開いている
        // 状態では VBO 直接描画が正しく表示されないことが実機で確認されているため、
        // その場合は VBO を無効化する。
        final boolean isGuiLike = com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen();
        final boolean tmlAttDissolveFp = transformType.firstPerson() && !isGuiLike
                && !com.example.taczmeshloader.render.dissolve.MeshDissolveContext.isGloballyInterrupted()
                && com.example.taczmeshloader.render.dissolve.MeshDissolveContext.hasActiveFpGun();
        this.polyMeshModel.tml$beginFrame(tmlAttDissolveFp,
                tmlAttDissolveFp ? com.example.taczmeshloader.render.dissolve.MeshDissolveContext.getInspectSeconds() : -1f,
                (activeSkin != null && !activeSkin.isEmpty()) ? activeSkin : com.example.taczmeshloader.render.dissolve.MeshDissolveContext.getSkinId());
        try {
        // 【TacZ 1.2.0 サーマル対応】サーマルスコープ使用中は、TacZ がエンティティの描画バッファを
        // ThermalBuffers で包んで熱画像用に頂点を写し取る。VBO で直接描くとこれを通らず
        // 熱画像にメッシュが写らないため、その間だけ通常の描画経路（バッファ経由）で描く。
        final boolean useVBO = !isGuiLike
                && !(bufferSource instanceof com.tacz.guns.client.renderer.scope.ScopeThermalRenderer.ThermalBuffers);
        final boolean isFirstPersonScopeOrSight = transformType.firstPerson() && isScope();
        updateAdsSound(isFirstPersonScopeOrSight);
        // TacZ は一人称で scope または sight のとき、ocular をステンシル処理の中でのみ描画し、
        // 通常描画では描かない。メッシュの ocular も同じ扱いにするため、この条件の間は
        // 通常のメッシュ描画パスから ocular 系ボーンを除外する
        // （ステンシル処理側の描画は BedrockAttachmentModelMixin → renderStencilPartMesh が担当）。
        final boolean hideOcularMeshes = transformType.firstPerson() && (isScope() || isSight())
                && !ocularPolyMeshBoneNames.isEmpty();
        // ocular_ring も同様。TacZ は一人称スコープ時、ocular_ring を「ステンシル書き込みより前」に
        // 描く（リングが手前にあると、その部分には ocular のステンシルが書き込まれない）。
        // 通常のメッシュ描画パスで後から描くと、ocular のステンシル領域に隠されて消えてしまうため、
        // この条件の間は通常パスから外し、TacZ の描画タイミングで描く（renderStencilPartMesh が担当）。
        final boolean hideOcularRingMeshes = isFirstPersonScopeOrSight
                && !ocularRingPolyMeshBoneNames.isEmpty();

        Minecraft mc2 = Minecraft.getInstance();
        // 描画先は TacZ から渡されたバッファ（bufferSource 引数）をそのまま使う

        // ---------- AR (Accelerated Rendering) との関わり方 ----------
        // TaczPolyMeshGunModel と同じ方針・同じ理由。AR のレイヤー機構経由で
        // 部分的に協調させようとすることに起因する不具合の再発を避けるため、
        // AR が有効な場合はこのアタッチメントの描画全体を AR の介入対象から
        // 完全に外す（一時的に無効化してから、AR 未導入時と同じコードパスで
        // 描画する）。
        // 【AR 対応】AR が使える場面では AR を止めずに描く（Forge 1.20.1 版からの移植）。
        // 一人称のスコープ・サイトは、設定 arForScopes が true のときだけ AR で描く
        // （false のときは、ステンシル処理をその場で行う従来の経路。銃本体は AR のまま）。
        final boolean scopeArBlocked = transformType.firstPerson() && (isScope() || isSight())
                && !com.example.taczmeshloader.config.TmlClientConfig.arForScopes();
        if (AR_ENABLED && !isGuiLike && !scopeArBlocked
                && com.example.taczmeshloader.config.TmlClientConfig.currentArMode() != com.example.taczmeshloader.config.TmlClientConfig.ArMode.OFF
                && com.tacz.guns.compat.ar.ARCompat.shouldAccelerate()) {
            renderAttachmentWithAccelerated(attachmentItem, currentGunItem, poseStack, transformType, renderType,
                    light, overlay, alpha, bufferSource, hideOcularMeshes, hideOcularRingMeshes, useTex, overrideSet);
            return;
        }
        final boolean shouldRestoreAcceleration = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (shouldRestoreAcceleration) {
            com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        }
        try {
            com.example.taczmeshloader.render.ReticleDepthRenderTypes.setCurrentAttachmentTexture(useTex);
            super.render(attachmentItem, currentGunItem, poseStack, transformType, renderType, light, overlay, alpha, bufferSource);
            com.example.taczmeshloader.render.FramebufferCompatLayer.syncIrisDepthFormatIfMainStencilChanged();
            final List<BedrockPart> shownParts = restorePartVisibilityForPolyMesh(isFirstPersonScopeOrSight);

            if (!isGuiLike) {
                mc2.gameRenderer.lightTexture().turnOnLightLayer();
            }

            polyMeshModel.setOcularBonesHidden(hideOcularMeshes);
            polyMeshModel.setOcularRingBonesHidden(hideOcularRingMeshes);
            polyMeshModel.setCustomPassBones(overrideSet);
            try {
                if (isFirstPersonScopeOrSight) {
                    renderPolyMeshThroughStencilHole(poseStack, bufferSource, useTex, light, overlay, useVBO);
                    if (adsStarflow || skinAdsStarflow.contains(activeSkin)) {
                        renderStarflowPass(poseStack, bufferSource, activeSkin, overlay, alpha, true);
                    }
                } else {
                    renderPolyMeshNormalAttachment(poseStack, bufferSource, currentGunItem, useTex, light, overlay, useVBO);
                    renderStarflowPass(poseStack, bufferSource, activeSkin, overlay, alpha, false);
                }
            } finally {
                polyMeshModel.setCustomPassBones(null);
                polyMeshModel.setOcularBonesHidden(false);
                polyMeshModel.setOcularRingBonesHidden(false);
                hidePartsAgain(shownParts);
            }
            boolean hasTrans = this.polyMeshModel.hasTranslucentMeshes();

            // 【TacZ 1.2.0 対応】書き出しを MeshyBuffers にまとめた（渡されたバッファを使うため）
            com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, useTex);
            if (hasTrans) {
                com.example.taczmeshloader.render.MeshyBuffers.flushTranslucent(bufferSource, useTex);
            }

            if (!isGuiLike) {
                mc2.gameRenderer.lightTexture().turnOffLightLayer();
            }
        } finally {
            if (shouldRestoreAcceleration) {
                com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
        } finally {
            this.polyMeshModel.tml$endFrame();
        }
    }


    /**
     * geo.json を読み込み、poly_mesh ボーンを PolyMeshModel に登録する。
     *
     * cubes の消去は一切行わない（TaczPolyMeshGunModel と同じ方針）。
     */
    // =========================================================================
    // 【AR 対応】Accelerated Rendering 使用時の描画（Forge 1.20.1 版からの移植）
    // =========================================================================

    /** false にすると、元の動作（メッシュのアタッチメントは常に AR を止める）に戻る。 */
    private static final boolean AR_ENABLED = true;

    /**
     * AR 使用時のアタッチメント描画。その場で GL を操作する処理（ステンシル設定・描画の確定・
     * ライトマップ切り替え）は一切行わず、TacZ と AR の仕組みに任せる。
     *
     * <p>一人称でスコープを覗くとき、TacZ は -943 接眼部の外枠 → -942 スコープ本体（直前に接眼部の
     * ステンシルを書き込み、「ステンシルが 0 の所だけ描く」設定にする）→ -941 その他 → -940 銃本体
     * の順で描く。メッシュを -942 で描けば、従来の「ステンシルの穴を避けて描く」処理と同じ結果になる。</p>
     */
    private void renderAttachmentWithAccelerated(@Nullable ItemStack attachmentItem, ItemStack currentGunItem,
                                                 PoseStack poseStack, ItemDisplayContext transformType,
                                                 RenderType renderType, int light, int overlay, float alpha,
                                                 MultiBufferSource bufferSource,
                                                 boolean hideOcularMeshes, boolean hideOcularRingMeshes,
                                                 ResourceLocation useTex, Set<String> overrideSet) {
        com.example.taczmeshloader.render.ReticleDepthRenderTypes.setCurrentAttachmentTexture(useTex);
        super.render(attachmentItem, currentGunItem, poseStack, transformType, renderType, light, overlay, alpha, bufferSource);
        com.example.taczmeshloader.render.FramebufferCompatLayer.syncIrisDepthFormatIfMainStencilChanged();

        final List<BedrockPart> shownParts = restorePartVisibilityForPolyMesh(transformType.firstPerson() && isScope());
        final boolean useScopeBodyLayer = transformType.firstPerson() && isScope();
        polyMeshModel.setOcularBonesHidden(hideOcularMeshes);
        polyMeshModel.setOcularRingBonesHidden(hideOcularRingMeshes);
        polyMeshModel.setCustomPassBones(overrideSet);
        if (useScopeBodyLayer) {
            com.tacz.guns.compat.ar.ARCompat.setRenderLayer(-943 + 1);
        }
        try {
            renderPolyMeshNormalAttachment(poseStack, bufferSource, currentGunItem, useTex, light, overlay, false);
            renderStarflowPass(poseStack, bufferSource, resolveActiveSkinId(currentGunItem), overlay, alpha, useScopeBodyLayer);
        } finally {
            if (useScopeBodyLayer) {
                com.tacz.guns.compat.ar.ARCompat.resetRenderLayer();
            }
            polyMeshModel.setCustomPassBones(null);
            polyMeshModel.setOcularBonesHidden(false);
            polyMeshModel.setOcularRingBonesHidden(false);
            hidePartsAgain(shownParts);
        }
    }

    public void loadPolyMesh(ResourceLocation modelLocation) {
        try {
            if (this.polyMeshModel != null) {
                this.polyMeshModel.close();
            }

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
                                .map(TaczPartAdapter::new).collect(Collectors.toList());
                        return cachedRootChildren;
                    }
                };

                this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
                this.polyMeshModel.tml$setDissolveConfig(com.example.taczmeshloader.render.dissolve.MeshDissolveConfig.fromGeo(rawJson));

                AttachmentExtras ex = parseAttachmentExtras(rawJson);
                this.skinNbtKey = ex.skinNbtKey();
                this.skinTextures.clear();
                this.skinTextures.putAll(ex.skinTextures());
                this.lightSkyCap = ex.lightSkyCap();
                this.lightBlockCap = ex.lightBlockCap();
                this.lightSkyKeep = ex.lightSkyKeep();
                this.lightBlockKeep = ex.lightBlockKeep();
                this.adsSoundOpen = ex.adsSoundOpen();
                this.adsSoundClose = ex.adsSoundClose();
                this.adsBodyVisible = ex.adsBodyVisible();
                this.adsStarflow = ex.adsStarflow();
                this.defaultStarflow = ex.defaultStarflow();
                this.skinStarflow.clear();
                this.skinStarflow.putAll(ex.skinStarflow());
                this.skinNoStarflow.clear();
                this.skinNoStarflow.addAll(ex.skinNoStarflow());
                this.skinAdsStarflow.clear();
                this.skinAdsStarflow.addAll(ex.skinAdsStarflow());
                this.polyMeshModel.setLightLimits(lightSkyCap, lightBlockCap, lightSkyKeep, lightBlockKeep);
                this.cachedBoneTexGroups.clear();
                this.cachedBoneTexOverrides.clear();
                this.currentBoneGroups = java.util.Collections.emptyList();

                // cubes の消去は一切行わない（クラス Javadoc 参照）

                this.cachedTexture = null;
                this.cachedRootChildren = null;

                com.example.taczmeshloader.render.ShaderStateTracker.register(this.polyMeshModel);

                ocularPolyMeshBoneNames.clear();
                if (ocularNodePaths != null) {
                    for (List<BedrockPart> path : ocularNodePaths) {
                        if (path == null || path.isEmpty()) continue;
                        BedrockPart leaf = path.get(path.size() - 1);
                        if (leaf.name != null && polyMeshModel.hasMeshInSubtree(leaf.name)) {
                            ocularPolyMeshBoneNames.add(leaf.name);
                        }
                    }
                }

                ocularRingPolyMeshBoneNames.clear();
                if (ocularRingPath != null && !ocularRingPath.isEmpty()) {
                    BedrockPart ringLeaf = ocularRingPath.get(ocularRingPath.size() - 1);
                    if (ringLeaf.name != null && polyMeshModel.hasMeshInSubtree(ringLeaf.name)) {
                        ocularRingPolyMeshBoneNames.add(ringLeaf.name);
                    }
                }

                divisionPolyMeshBoneNames.clear();
                if (divisionNodePaths != null) {
                    for (List<BedrockPart> path : divisionNodePaths) {
                        if (path == null || path.isEmpty()) continue;
                        BedrockPart leaf = path.get(path.size() - 1);
                        if (leaf.name != null && polyMeshModel.hasMeshInSubtree(leaf.name)) {
                            divisionPolyMeshBoneNames.add(leaf.name);
                        }
                    }
                }

                polyMeshModel.setOcularSubtrees(ocularPolyMeshBoneNames);
                polyMeshModel.setOcularRingSubtrees(ocularRingPolyMeshBoneNames);
                polyMeshModel.setDivisionSubtrees(divisionPolyMeshBoneNames);

                // TaCZ: Scope Overhaul 導入時のみ：メッシュの範囲を TSO に伝える見えないキューブを追加
                if (com.example.taczmeshloader.compat.tso.TsoCompat.isLoaded()) {
                    installTsoMeshBoundsCubes();
                }

                MESH_LOG.info("[MeshyLoader] Loaded attachment poly_mesh from: {} (ocularPolyMeshBones={}, ocularRingPolyMeshBones={}, divisionPolyMeshBones={})",
                        modelLocation, ocularPolyMeshBoneNames, ocularRingPolyMeshBoneNames, divisionPolyMeshBoneNames);
            }
        } catch (Exception e) {
            MESH_LOG.error("[MeshyDebug][loadPolyMesh] FAILED: location={}", modelLocation, e);
        }
    }

    public boolean hasPolyMesh() { return polyMeshModel != null; }

    /**
     * 【TacZ 1.2.0 対応】読み込んだファイルに実際にメッシュが含まれていれば true。
     * hasPolyMesh() は「メッシュ読み込み処理が動いたか」しか見ておらず、
     * キューブだけのモデルでも true になるため、こちらで中身まで確認する。
     */
    public boolean hasMeshData() { return polyMeshModel != null && polyMeshModel.hasAnyMesh(); }

    // =========================================================================
    // ocular / ocular_ring / division メッシュ対応（BedrockAttachmentModelMixin から呼ばれる）
    // =========================================================================

    /**
     * 【TacZ 1.2.0 新スコープレンズ対応】TacZ 1.2.0 の新しいレンズ処理（ScopeLensRenderer）は、
     * 接眼部（ocular）の「キューブ」だけを読み取ってレンズの範囲（画面上の位置と大きさ）を決める。
     * 接眼部がメッシュだけのスコープでは範囲がゼロとなり、新しいレンズ表示
     * （切り抜き・歪み・暗視 NVG・サーマル）が丸ごと使われなくなっていた。
     * キューブとメッシュが混在する場合も、範囲が実際より小さく計算されていた。
     *
     * <p>BedrockAttachmentModelMixin から、TacZ が範囲を計算する直前に呼ばれ、
     * メッシュの接眼部の頂点も同じ計算用の受け皿（bounds）に流し込む。
     * bounds は頂点の位置だけを使い、描画は一切行わない。</p>
     */
    public void captureLensMeshBounds(PoseStack poseStack, List<BedrockPart> path, VertexConsumer bounds) {
        if (polyMeshModel == null || path == null || path.isEmpty() || bounds == null) return;
        BedrockPart leaf = path.get(path.size() - 1);
        if (leaf.name == null || !ocularPolyMeshBoneNames.contains(leaf.name)) return;

        poseStack.pushPose();
        try {
            // TacZ の captureLensBounds() と同様に、親パーツまでの変換を適用
            // （対象ボーン自身の変換は PolyMeshModel 側で適用）
            for (int i = 0; i < path.size() - 1; i++) {
                path.get(i).translateAndRotateAndScale(poseStack);
            }
            polyMeshModel.renderSubtreeForStencil(leaf.name, poseStack, bounds,
                    15728880, net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * TacZ の BedrockAttachmentModel#renderTempPart() の先頭から呼ばれる。
     *
     * <p>TacZ はスコープ処理の各段階（ocular_ring の描画、ocular のステンシル書き込み、
     * 目鏡の黒マスク、division（レティクル）の描画）で renderTempPart() を使うが、これはキューブしか描けない。
     * ここでメッシュを TacZ のバッファに先に書き込んでおくことで、
     * キューブと同じ結果になるようにする。</p>
     *
     * <ul>
     *   <li>ocular 系：常に描く（TacZ が renderTempPart で ocular を描くのは一人称の時だけ）</li>
     *   <li>division 系：常に描く（TacZ が renderTempPart で division を描くのは一人称の時だけ。
     *       通常描画パスからは常に除外されている）</li>
     *   <li>ocular_ring：一人称の時だけ描く。三人称では TacZ も renderTempPart で
     *       ocular_ring を描くが、そちらは従来通り通常のメッシュ描画パスに任せる
     *       （ここでも描くと二重描画になるため）</li>
     * </ul>
     *
     * <p><b>書き込み先は、TacZ がそのパーツのキューブを描くのに使う RenderType の
     * バッファそのもの</b>にする。TacZ は直後に同じ RenderType でキューブを書き込み、
     * まとめて描画を確定させるので、メッシュはキューブと完全に同じタイミング・
     * 同じ描画設定（シェーダー、テクスチャ、カリング、深度など）で描かれる。</p>
     *
     * <p>【経緯】以前はメッシュを独自の RenderType（entityCutoutNoCull）で描いて
     * その場で確定させていた。この方法だと、メッシュのみのパーツでは TacZ 側の
     * 描画が空になるため、直後の TacZ の処理（スコープの覗き穴の円など）が
     * 「キューブのときとは違う描画設定」のまま実行されてしまう。NeoForge 1.21.1 版の
     * TacZ（1.1.8-hotfix-r6）では、メッシュ化したスコープでのみ覗き穴が開かない
     * 問題が起きており、この違いが原因と考えられる。
     * TacZ の RenderType は裏面カリングありなので、面は両面で書き込む
     * （{@link com.example.taczmeshloader.core.PolyMesh#compileConsumerDoubleSided}）。</p>
     *
     * @param renderType TacZ が renderTempPart() に渡した RenderType
     * @param path TacZ が描画しようとしているパーツのパス（ルート → 対象パーツ）
     */
    public void renderStencilPartMesh(PoseStack poseStack, ItemDisplayContext transformType,
                                      RenderType renderType, List<BedrockPart> path,
                                      int light, int overlay, @Nullable MultiBufferSource stencilBuffer) {
        if (polyMeshModel == null || renderType == null) return;
        if (path == null || path.isEmpty()) return;
        BedrockPart leaf = path.get(path.size() - 1);
        if (leaf.name == null) return;

        final boolean target =
                ocularPolyMeshBoneNames.contains(leaf.name)
                || divisionPolyMeshBoneNames.contains(leaf.name)
                || (ocularRingPolyMeshBoneNames.contains(leaf.name) && transformType.firstPerson());
        if (!target) return;

        // 【TacZ 1.2.0 対応】TacZ が renderTempPart で使うのと同じバッファ（Mixin 経由で受け取る）に書く。
        // 取得できない場合だけ Minecraft 全体のバッファに戻す。
        MultiBufferSource bufferSource = stencilBuffer != null
                ? stencilBuffer : Minecraft.getInstance().renderBuffers().bufferSource();

        poseStack.pushPose();
        // renderTempPart() と同様に、親パーツまでの変換を適用（対象ボーン自身の変換は PolyMeshModel 側で適用）
        for (int i = 0; i < path.size() - 1; i++) {
            path.get(i).translateAndRotateAndScale(poseStack);
        }
        // TacZ が直後に使うのと同じバッファに書き込む（確定は TacZ の renderTempPart() に任せる）
        VertexConsumer vc = bufferSource.getBuffer(renderType);
        polyMeshModel.renderSubtreeForStencil(leaf.name, poseStack, vc, light, overlay);
        poseStack.popPose();
    }

    // =========================================================================
    // TaCZ: Scope Overhaul（TSO）互換
    // =========================================================================

    /**
     * メッシュを持つ ocular / ocular_ring / division パーツに、メッシュと同じ範囲の
     * 見えないキューブ（{@link com.example.taczmeshloader.compat.tso.TsoMeshBoundsCube}）を追加する。
     *
     * <p>TSO はレンズの位置・大きさをパーツのキューブから計算するため、メッシュのみの
     * パーツだと計算できない。見えないキューブは通常何も描かないので、TacZ 本体の描画や
     * TSO 未導入時の動作には影響しない。</p>
     */
    private void installTsoMeshBoundsCubes() {
        if (ocularNodePaths != null) {
            for (List<BedrockPart> path : ocularNodePaths) {
                installTsoMeshBoundsCube(path, ocularPolyMeshBoneNames);
                // TSO のレンズの形の計算を、向きに依存しない計算で補正する対象として登録
                if (path != null && !path.isEmpty()) {
                    com.example.taczmeshloader.compat.tso.TsoCompat.registerOcular(path.get(path.size() - 1));
                }
            }
        }
        installTsoMeshBoundsCube(ocularRingPath, ocularRingPolyMeshBoneNames);
        if (divisionNodePaths != null) {
            for (List<BedrockPart> path : divisionNodePaths) {
                installTsoMeshBoundsCube(path, divisionPolyMeshBoneNames);
            }
        }
    }

    private void installTsoMeshBoundsCube(@Nullable List<BedrockPart> path, Set<String> meshBoneNames) {
        if (path == null || path.isEmpty()) return;
        BedrockPart leaf = path.get(path.size() - 1);
        // 再読み込み時に重複しないよう、以前に追加したものは取り除く
        leaf.cubes.removeIf(c -> c instanceof com.example.taczmeshloader.compat.tso.TsoMeshBoundsCube);
        if (leaf.name == null || !meshBoneNames.contains(leaf.name)) return;

        float[] bounds = polyMeshModel.computeSubtreeBoundsInBoneSpace(leaf.name);
        if (bounds == null) return;
        leaf.cubes.add(new com.example.taczmeshloader.compat.tso.TsoMeshBoundsCube(this, leaf.name, bounds));
        MESH_LOG.debug("[MeshyLoader] TSO bounds cube added: bone={} bounds=[{}, {}, {}] - [{}, {}, {}]",
                leaf.name, bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]);
    }

    /**
     * {@link com.example.taczmeshloader.compat.tso.TsoMeshBoundsCube} から、TSO の遅延描画
     * （シェーダー使用時の ocular / division の描き直し）の実行中にだけ呼ばれる。
     * 指定ボーン配下のメッシュを、TSO が用意した VertexConsumer にそのまま書き込む。
     *
     * @param pose 対象ボーン自身の変換まで適用済みの姿勢（キューブを描くときと同じ）
     */
    public void renderTsoDeferredMesh(String boneName, PoseStack.Pose pose, VertexConsumer consumer,
                                      int light, int overlay, float red, float green, float blue, float alpha) {
        if (polyMeshModel == null) return;
        PoseStack poseStack = new PoseStack();
        poseStack.last().pose().set(pose.pose());
        poseStack.last().normal().set(pose.normal());
        polyMeshModel.renderSubtreeInBoneSpace(boneName, poseStack, consumer, light, overlay, red, green, blue, alpha);
    }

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
        @Override public boolean isVisible()     { return true; }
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
}
