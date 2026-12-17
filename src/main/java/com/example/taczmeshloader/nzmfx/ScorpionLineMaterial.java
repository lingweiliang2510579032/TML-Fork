package com.example.taczmeshloader.nzmfx;

import com.example.taczmeshloader.render.MeshyRenderTypes;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.Set;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Admits and configures the gunpack-defined translucent strip material and mode-specific emoji offset rules. */
final class ScorpionLineMaterial {
    private static final ResourceLocation FALLBACK_TEX = ResourceLocation.fromNamespaceAndPath("minecraft", "textures/misc/white.png");

    private ScorpionLineMaterial() {}

    /** Admits only the emitter matching the gunpack's configured line-material profile. */
    static boolean isTarget(JsonObject data, JsonObject system, JsonObject emitter, JsonObject modules, JsonObject material) {
        if (data == null || system == null || emitter == null || modules == null || material == null) return false;
        ExGunFxProfile profile = ExGunFxProfile.get();
        Set<String> targetSystems = profile.lineTargetSystems();
        if (targetSystems.isEmpty()) return false;
        String systemName = systemKey(data, system);
        if (!targetSystems.contains(systemName)) return false;
        int emitterIndex = profile.lineEmitterIndex();
        JsonArray emitters = array(system, "emitters");
        if (emitterIndex < 0 || emitters.size() <= emitterIndex || emitters.get(emitterIndex) != emitter) return false;
        String emitterName = profile.lineEmitterName();
        if (!emitterName.isEmpty() && !emitterName.equals(str(object(emitter, "properties"), "EmitterName"))) return false;
        JsonObject meshType = object(modules, "ParticleModuleTypeDataMesh");
        if (!profile.lineTargetMesh().equals(packageName(object(meshType, "Mesh")))) return false;
        JsonObject required = object(modules, "ParticleModuleRequired");
        if (!required.has("bUseLocalSpace") || !required.get("bUseLocalSpace").getAsBoolean()) return false;
        if (!profile.lineTargetMaterial().equals(packageName(object(required, "Material")))) return false;
        if (!modules.has("ParticleModuleParameterDynamic")) return false;
        return profile.lineTargetBaseTexture().equals(str(material, "texture"));
    }

    static RenderType renderType() {
        ExGunFxProfile profile = ExGunFxProfile.get();
        ResourceLocation dissolve = profile.lineDissolveTexture();
        ResourceLocation base = profile.lineBaseTexture();
        ResourceLocation maskB = profile.lineAlphaMaskB();
        ResourceLocation maskA = profile.lineAlphaMaskA();
        return MeshyRenderTypes.fxLineTranslucent(
                dissolve != null ? dissolve : FALLBACK_TEX,
                base != null ? base : FALLBACK_TEX,
                maskB != null ? maskB : FALLBACK_TEX,
                maskA != null ? maskA : FALLBACK_TEX);
    }

    /** Applies gunpack-configured root-offset compensation while preserving the 3x3 basis for facing. */
    static Matrix4f adjustEmojiRelative(String event, ScorpionState.Mode mode, ScorpionState.Side side, Matrix4f relative) {
        ExGunFxProfile profile = ExGunFxProfile.get();
        String emojiEvent = profile.lineEmojiEvent();
        String emojiMode = profile.lineEmojiMode();
        if (emojiEvent.isEmpty() || !emojiEvent.equals(event) || mode == null || side == null || relative == null) {
            return relative;
        }
        if (!emojiMode.isEmpty() && !emojiMode.equals(mode.name())) {
            return relative;
        }
        Vector3f t = relative.getTranslation(new Vector3f());
        String sideName = side.name();
        for (ExGunFxProfile.EmojiOffsetRule rule : profile.lineEmojiOffsets()) {
            if (!sideName.equalsIgnoreCase(rule.side())) continue;
            float coord = switch (rule.axis()) {
                case "x" -> t.x;
                case "y" -> t.y;
                case "z" -> t.z;
                default -> Float.NaN;
            };
            if (Float.isFinite(coord) && Math.abs(coord - rule.target()) < rule.tolerance()) {
                relative.setTranslation(rule.x(), rule.y(), rule.z());
                break;
            }
        }
        return relative;
    }

    private static String systemKey(JsonObject data, JsonObject system) {
        for (var entry : object(data, "systems").entrySet()) {
            if (entry.getValue() == system) return entry.getKey();
        }
        return "";
    }

    private static String packageName(JsonObject ref) {
        return ExGunFxProfile.get().normalizePackagePath(str(ref, "ObjectPath").split("\\.")[0]);
    }
}
