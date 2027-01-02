package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.core.PolyMeshPoseCache;
import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.render.MeshyRenderTypes;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.compat.oculus.OculusCompat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.*;

/** Completes LR's base pass: PolyMeshModel excludes all per-bone texture overrides. */
public final class LrBoneTexturePass {
    private static final int FULL_BRIGHT = 15728880;
    private static final List<String> PASS_ORDER = List.of("opaque", "glow_opaque", "glass", "glow");

    private LrBoneTexturePass() {}

    private static String classifyMode(PolyMeshModel model, String boneName) {
        if (model.isGlowOpaqueBone(boneName)) return "glow_opaque";
        if (model.isGlowBone(boneName)) return "glow";
        String lower = boneName.toLowerCase(Locale.ROOT);
        if (lower.contains("translucent") || lower.contains("lens_glass")) return "glass";
        return "opaque";
    }

    private static String glowStateKey(PolyMeshModel model, String boneName, String skin) {
        float[] scroll = model.getGlowScroll(boneName);
        float[] tint = model.getGlowTint(boneName, skin);
        float alpha = model.getGlowAlpha(boneName);
        return (scroll == null ? "0,0" : Float.floatToRawIntBits(scroll[0]) + "," + Float.floatToRawIntBits(scroll[1]))
                + "|"
                + (tint == null ? "1,1,1" : Float.floatToRawIntBits(tint[0]) + ","
                        + Float.floatToRawIntBits(tint[1]) + "," + Float.floatToRawIntBits(tint[2]))
                + "|"
                + Float.floatToRawIntBits(alpha);
    }

    public static void render(PolyMeshModel model, PoseStack pose, MultiBufferSource.BufferSource buffers,
                              ItemStack stack, String skinKey, int light, int overlay) {
        render(model, pose, buffers, stack, skinKey, light, overlay, true);
    }

    public static void render(PolyMeshModel model, PoseStack pose, MultiBufferSource.BufferSource buffers,
                              ItemStack stack, String skinKey, int light, int overlay, boolean useVBO) {
        if (!model.hasBoneOverrides()) return;
        String skin = stack != null && stack.hasTag() ? stack.getTag().getString(skinKey) : "";
        Map<String, String> overrides = model.getBoneTextures(skin);
        if (overrides.isEmpty()) return;
        final boolean inShadow = OculusCompat.isRenderShadow();
        final boolean canUseVbo = useVBO
                && !model.forceImmediate
                && !model.hasActiveDissolveThisFrame()
                && (!model.hasSmoothMeshes() || OculusCompat.isUsingRenderPack());
        Map<String, Set<String>> groups = new LinkedHashMap<>();
        Map<String, ResourceLocation> textures = new HashMap<>();
        for (var e : overrides.entrySet()) {
            String id = e.getValue();
            int colon = id.indexOf(':');
            String ns = colon < 0 ? "minecraft" : id.substring(0, colon);
            String path = colon < 0 ? id : id.substring(colon + 1);
            if (!path.startsWith("textures/")) path = "textures/" + path;
            if (!path.endsWith(".png")) path += ".png";
            ResourceLocation texture = ResourceLocation.tryParse(ns + ":" + path);
            if (texture == null) continue;
            String mode = classifyMode(model, e.getKey());
            if (inShadow && ("glow".equals(mode) || "glass".equals(mode))) continue;
            boolean isGlowVariant = "glow".equals(mode) || "glow_opaque".equals(mode);
            // Batch glow bones that share identical texture, mode, scroll, tint, and alpha into one draw call.
            String key = texture + "|" + mode + (isGlowVariant ? "|" + glowStateKey(model, e.getKey(), skin) : "");
            groups.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(e.getKey());
            textures.put(key, texture);
        }
        if (groups.isEmpty()) return;
        PolyMeshPoseCache poseCache = canUseVbo ? model.getPoseCache() : null;
        // Depth-writing passes (opaque + fullbright glow_opaque) execute before transparent/additive overlays.
        for (String mode : PASS_ORDER) {
            if (inShadow && ("glow".equals(mode) || "glass".equals(mode))) continue;
            for (var group : groups.entrySet()) {
                Set<String> boneNames = group.getValue();
                String bone = boneNames.iterator().next();
                String actual = classifyMode(model, bone);
                if (!actual.equals(mode)) continue;
                ResourceLocation texture = textures.get(group.getKey());
                RenderType type;
                float r = 1f, g = 1f, b = 1f, a = 1f;
                int passLight = light;
                if ("glow_opaque".equals(actual)) {
                    float[] scroll = model.getGlowScroll(bone);
                    float su = 0f, sv = 0f;
                    if (scroll != null && (scroll[0] != 0f || scroll[1] != 0f)) {
                        float t = (float) ((System.nanoTime() / 1e9) % 3600.0);
                        su = (t * scroll[0]) % 1f;
                        sv = (t * scroll[1]) % 1f;
                    }
                    type = (su != 0f || sv != 0f)
                            ? MeshyRenderTypes.flowOpaque(texture, su, sv)
                            : RenderType.entityCutoutNoCull(texture);
                    float[] tint = model.getGlowTint(bone, skin);
                    if (tint != null) { r = tint[0]; g = tint[1]; b = tint[2]; }
                    passLight = FULL_BRIGHT;
                } else if ("glow".equals(actual)) {
                    float[] scroll = model.getGlowScroll(bone);
                    float su = 0f, sv = 0f;
                    if (scroll != null && (scroll[0] != 0f || scroll[1] != 0f)) {
                        float t = (float) ((System.nanoTime() / 1e9) % 3600.0);
                        su = (t * scroll[0]) % 1f;
                        sv = (t * scroll[1]) % 1f;
                    }
                    float[] tint = model.getGlowTint(bone, skin);
                    if (tint != null) { r = tint[0]; g = tint[1]; b = tint[2]; }
                    a = model.getGlowAlpha(bone);
                    passLight = FULL_BRIGHT;
                    if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive()
                            && !model.hasActiveDissolveThisFrame()) {
                        final float fr = r, fg = g, fb = b, fa = a;
                        final int fl = passLight;
                        if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                                texture,
                                com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ADDITIVE,
                                false, su, sv, 1f, 1f,
                                vc -> model.renderSubsetConsumer(pose, vc, boneNames, fl, overlay, fr, fg, fb, fa))) {
                            continue;
                        }
                    }
                    MeshyRenderTypes.setStarflowTransform(su, sv, 1f, 1f);
                    type = MeshyRenderTypes.starflow(texture);
                } else {
                    if ("glass".equals(actual)
                            && com.example.taczmeshloader.render.MeleeTranslucentHandPass.isScopeActive()
                            && !model.hasActiveDissolveThisFrame()) {
                        final int fl = passLight;
                        if (com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                                texture,
                                com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                                false, 0f, 0f, 1f, 1f,
                                vc -> model.renderSubsetConsumer(pose, vc, boneNames, fl, overlay, 1f, 1f, 1f, 1f))) {
                            continue;
                        }
                    }
                    type = "glass".equals(actual)
                            ? MeshyRenderTypes.translucentGlass(texture)
                            : RenderType.entityCutoutNoCull(texture);
                }
                if (canUseVbo && poseCache != null) {
                    int[] ids = new int[boneNames.size()];
                    int count = 0;
                    for (String bn : boneNames) {
                        int bid = poseCache.boneId(bn);
                        if (bid >= 0) ids[count++] = bid;
                    }
                    if (count > 0) {
                        model.renderBonesSubsetVbo(pose, type, ids, count, passLight, r, g, b, a);
                        continue;
                    }
                }
                model.renderBonesSubset(pose, buffers, type, boneNames, passLight, overlay, r, g, b, a);
                if (!MeshyBuffers.endOculusBatch(buffers)) buffers.endBatch(type);
            }
        }
    }
}
