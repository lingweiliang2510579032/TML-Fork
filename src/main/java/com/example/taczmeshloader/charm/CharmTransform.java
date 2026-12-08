package com.example.taczmeshloader.charm;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Per-weapon runtime transform override for equipped weapon charms or dolls.
 * Stored under gun stack NBT {@link #TAG_GUN_CHARM_TRANSFORM} so all players in
 * multiplayer see the exact customized mount bone, position, orientation, scale,
 * and physics mode.
 */
public record CharmTransform(
        String bone,
        float offsetX,
        float offsetY,
        float offsetZ,
        float rotXDeg,
        float rotYDeg,
        float rotZDeg,
        float scale,
        byte physicsMode,
        boolean hideInAds
) {
    public static final String TAG_GUN_CHARM_TRANSFORM = "TmlCharmTransform";
    public static final byte NBT_VERSION = 2;

    public static final byte PHYS_AUTO = 0;
    public static final byte PHYS_RIGID = 1;
    public static final byte PHYS_TIGHT = 2;
    public static final byte PHYS_NORMAL = 3;
    public static final byte PHYS_LOOSE = 4;

    public static final float MIN_OFFSET = -1.5f;
    public static final float MAX_OFFSET = 1.5f;
    public static final float MIN_SCALE = 0.25f;
    public static final float MAX_SCALE = 3.0f;
    public static final int MAX_BONE_LEN = 64;

    public static final CharmTransform IDENTITY =
            new CharmTransform("", 0f, 0f, 0f, 0f, 0f, 0f, 1.0f, PHYS_AUTO, false);

    public CharmTransform sanitize() {
        String cleanBone = sanitizeBone(bone);
        float ox = clampOffset(offsetX);
        float oy = clampOffset(offsetY);
        float oz = clampOffset(offsetZ);
        float rx = normalizeDeg(rotXDeg);
        float ry = normalizeDeg(rotYDeg);
        float rz = normalizeDeg(rotZDeg);
        float sc = clampScale(scale);
        byte phys = (byte) Math.max(PHYS_AUTO, Math.min(PHYS_LOOSE, physicsMode));
        return new CharmTransform(cleanBone, ox, oy, oz, rx, ry, rz, sc, phys, hideInAds);
    }

    public CharmTransform withBone(String nextBone) {
        return new CharmTransform(sanitizeBone(nextBone), offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, scale, physicsMode, hideInAds).sanitize();
    }

    public CharmTransform withOffsets(float ox, float oy, float oz) {
        return new CharmTransform(bone, ox, oy, oz, rotXDeg, rotYDeg, rotZDeg, scale, physicsMode, hideInAds).sanitize();
    }

    public CharmTransform withRotations(float rx, float ry, float rz) {
        return new CharmTransform(bone, offsetX, offsetY, offsetZ, rx, ry, rz, scale, physicsMode, hideInAds).sanitize();
    }

    public CharmTransform withScale(float nextScale) {
        return new CharmTransform(bone, offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, nextScale, physicsMode, hideInAds).sanitize();
    }

    public CharmTransform withPhysicsMode(byte mode) {
        return new CharmTransform(bone, offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, scale, mode, hideInAds).sanitize();
    }

    public CharmTransform withHideInAds(boolean hide) {
        return new CharmTransform(bone, offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, scale, physicsMode, hide).sanitize();
    }

    /** Mirrors the mount across the weapon symmetry plane (left <-> right side). */
    public CharmTransform mirroredSide() {
        return new CharmTransform(
                bone,
                -offsetX,
                offsetY,
                offsetZ,
                rotXDeg,
                normalizeDeg(rotYDeg + 180.0f),
                -rotZDeg,
                scale,
                physicsMode,
                hideInAds
        ).sanitize();
    }

    public CompoundTag toNbt() {
        CharmTransform s = sanitize();
        CompoundTag tag = new CompoundTag();
        tag.putByte("Ver", NBT_VERSION);
        if (!s.bone.isEmpty()) {
            tag.putString("Bone", s.bone);
        }
        tag.putFloat("OX", s.offsetX);
        tag.putFloat("OY", s.offsetY);
        tag.putFloat("OZ", s.offsetZ);
        tag.putFloat("RX", s.rotXDeg);
        tag.putFloat("RY", s.rotYDeg);
        tag.putFloat("RZ", s.rotZDeg);
        tag.putFloat("Scale", s.scale);
        tag.putByte("Phys", s.physicsMode);
        if (s.hideInAds) {
            tag.putBoolean("HideAds", true);
        }
        return tag;
    }

    @Nullable
    public static CharmTransform fromNbt(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return null;
        int ver = tag.contains("Ver", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Ver") : 1;
        String bone = tag.contains("Bone", Tag.TAG_STRING) ? tag.getString("Bone") : "";
        if (ver < NBT_VERSION && CharmSocketConfig.isLegacyStationaryBone(bone)) {
            bone = "";
        }
        float ox = tag.contains("OX", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("OX") : 0f;
        float oy = tag.contains("OY", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("OY") : 0f;
        float oz = tag.contains("OZ", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("OZ") : 0f;
        float rx = tag.contains("RX", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("RX") : 0f;
        float ry = tag.contains("RY", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("RY") : 0f;
        float rz = tag.contains("RZ", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("RZ") : 0f;
        float sc = tag.contains("Scale", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("Scale") : 1.0f;
        byte phys = tag.contains("Phys", Tag.TAG_ANY_NUMERIC) ? tag.getByte("Phys") : PHYS_AUTO;
        boolean hideAds = tag.getBoolean("HideAds");
        return new CharmTransform(bone, ox, oy, oz, rx, ry, rz, sc, phys, hideAds).sanitize();
    }

    @Nullable
    public static CharmTransform readFromGun(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return null;
        CompoundTag tag = gunStack.getTag();
        if (tag == null || !tag.contains(TAG_GUN_CHARM_TRANSFORM, Tag.TAG_COMPOUND)) {
            return null;
        }
        return fromNbt(tag.getCompound(TAG_GUN_CHARM_TRANSFORM));
    }

    public static void writeToGun(@Nullable ItemStack gunStack, @Nullable CharmTransform transform) {
        if (gunStack == null || gunStack.isEmpty()) return;
        if (transform == null) {
            CompoundTag tag = gunStack.getTag();
            if (tag == null) return;
            tag.remove(TAG_GUN_CHARM_TRANSFORM);
            if (tag.isEmpty()) {
                gunStack.setTag(null);
            }
            return;
        }
        gunStack.getOrCreateTag().put(TAG_GUN_CHARM_TRANSFORM, transform.toNbt());
    }

    public void encode(FriendlyByteBuf buf) {
        CharmTransform s = sanitize();
        buf.writeUtf(s.bone, MAX_BONE_LEN);
        buf.writeFloat(s.offsetX);
        buf.writeFloat(s.offsetY);
        buf.writeFloat(s.offsetZ);
        buf.writeFloat(s.rotXDeg);
        buf.writeFloat(s.rotYDeg);
        buf.writeFloat(s.rotZDeg);
        buf.writeFloat(s.scale);
        buf.writeByte(s.physicsMode);
        buf.writeBoolean(s.hideInAds);
    }

    public static CharmTransform decode(FriendlyByteBuf buf) {
        String bone = buf.readUtf(MAX_BONE_LEN);
        float ox = buf.readFloat();
        float oy = buf.readFloat();
        float oz = buf.readFloat();
        float rx = buf.readFloat();
        float ry = buf.readFloat();
        float rz = buf.readFloat();
        float sc = buf.readFloat();
        byte phys = buf.readByte();
        boolean hideAds = buf.readBoolean();
        return new CharmTransform(bone, ox, oy, oz, rx, ry, rz, sc, phys, hideAds).sanitize();
    }

    /** Formats a ready-to-paste {@code "charm_socket"} snippet for gun geo {@code extras}. */
    public String toCharmSocketJson(String effectiveBone, String socketKey) {
        CharmTransform s = sanitize();
        String outBone = !s.bone.isEmpty() ? s.bone : sanitizeBone(effectiveBone);
        String key = (socketKey != null && !socketKey.isBlank()) ? socketKey.trim() : "charm_socket";
        return String.format(
                Locale.ROOT,
                "\"%s\": {\n  \"bone\": \"%s\",\n  \"offset\": [%.4f, %.4f, %.4f],\n  \"rotation_deg\": [%.2f, %.2f, %.2f],\n  \"scale\": %.4f\n}",
                escapeJson(key),
                escapeJson(outBone),
                s.offsetX, s.offsetY, s.offsetZ,
                s.rotXDeg, s.rotYDeg, s.rotZDeg,
                s.scale
        );
    }

    private static String sanitizeBone(@Nullable String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), MAX_BONE_LEN));
        for (int i = 0; i < raw.length() && sb.length() < MAX_BONE_LEN; i++) {
            char c = raw.charAt(i);
            if (c >= 0x20 && c != 0x7F) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    private static float clampOffset(float v) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, v));
    }

    private static float clampScale(float v) {
        if (!Float.isFinite(v)) return 1.0f;
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, v));
    }

    public static float normalizeDeg(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        float d = deg % 360.0f;
        if (d > 180.0f) d -= 360.0f;
        if (d < -180.0f) d += 360.0f;
        if (Math.abs(d) < 1e-4f) return 0f;
        return d;
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
