package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.util.TmlItemData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Per-weapon runtime transform override for equipped weapon charms or dolls (MC 1.21.1 NeoForge).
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
        return new CharmTransform(
                cleanBone,
                clampOffset(offsetX), clampOffset(offsetY), clampOffset(offsetZ),
                normalizeDeg(rotXDeg), normalizeDeg(rotYDeg), normalizeDeg(rotZDeg),
                clampScale(scale),
                (byte) Math.max(PHYS_AUTO, Math.min(PHYS_LOOSE, physicsMode)),
                hideInAds
        );
    }

    public CharmTransform withBone(String nextBone) {
        return new CharmTransform(sanitizeBone(nextBone), offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, scale, physicsMode, hideInAds);
    }

    public CharmTransform withOffsets(float ox, float oy, float oz) {
        return new CharmTransform(bone, clampOffset(ox), clampOffset(oy), clampOffset(oz),
                rotXDeg, rotYDeg, rotZDeg, scale, physicsMode, hideInAds);
    }

    public CharmTransform withRotations(float rx, float ry, float rz) {
        return new CharmTransform(bone, offsetX, offsetY, offsetZ,
                normalizeDeg(rx), normalizeDeg(ry), normalizeDeg(rz), scale, physicsMode, hideInAds);
    }

    public CharmTransform withScale(float s) {
        return new CharmTransform(bone, offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, clampScale(s), physicsMode, hideInAds);
    }

    public CharmTransform withPhysicsMode(byte mode) {
        byte clamped = (byte) Math.max(PHYS_AUTO, Math.min(PHYS_LOOSE, mode));
        return new CharmTransform(bone, offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, scale, clamped, hideInAds);
    }

    public CharmTransform withHideInAds(boolean hide) {
        return new CharmTransform(bone, offsetX, offsetY, offsetZ,
                rotXDeg, rotYDeg, rotZDeg, scale, physicsMode, hide);
    }

    public CharmTransform mirroredSide() {
        return new CharmTransform(bone, -offsetX, offsetY, offsetZ,
                rotXDeg, -rotYDeg, -rotZDeg, scale, physicsMode, hideInAds);
    }

    @Nullable
    public static CharmTransform readFromGun(@Nullable ItemStack gunStack) {
        CompoundTag root = TmlItemData.getTag(gunStack);
        if (root == null || !root.contains(TAG_GUN_CHARM_TRANSFORM, Tag.TAG_COMPOUND)) {
            return null;
        }
        return fromTag(root.getCompound(TAG_GUN_CHARM_TRANSFORM));
    }

    public static void writeToGun(@Nullable ItemStack gunStack, @Nullable CharmTransform transform) {
        if (gunStack == null || gunStack.isEmpty()) return;
        if (transform == null) {
            TmlItemData.updateTag(gunStack, tag -> tag.remove(TAG_GUN_CHARM_TRANSFORM));
        } else {
            CompoundTag t = transform.sanitize().toTag();
            TmlItemData.updateTag(gunStack, tag -> tag.put(TAG_GUN_CHARM_TRANSFORM, t));
        }
    }

    public CompoundTag toTag() {
        CompoundTag t = new CompoundTag();
        t.putByte("v", NBT_VERSION);
        if (!bone.isEmpty()) t.putString("bone", bone);
        t.putFloat("ox", offsetX);
        t.putFloat("oy", offsetY);
        t.putFloat("oz", offsetZ);
        t.putFloat("rx", rotXDeg);
        t.putFloat("ry", rotYDeg);
        t.putFloat("rz", rotZDeg);
        t.putFloat("sc", scale);
        t.putByte("ph", physicsMode);
        t.putBoolean("ads", hideInAds);
        return t;
    }

    public static CharmTransform fromTag(CompoundTag t) {
        return new CharmTransform(
                t.contains("bone", Tag.TAG_STRING) ? t.getString("bone") : "",
                t.getFloat("ox"), t.getFloat("oy"), t.getFloat("oz"),
                t.getFloat("rx"), t.getFloat("ry"), t.getFloat("rz"),
                t.contains("sc", Tag.TAG_FLOAT) ? t.getFloat("sc") : 1.0f,
                t.getByte("ph"),
                t.getBoolean("ads")
        ).sanitize();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(bone, MAX_BONE_LEN);
        buf.writeFloat(offsetX);
        buf.writeFloat(offsetY);
        buf.writeFloat(offsetZ);
        buf.writeFloat(rotXDeg);
        buf.writeFloat(rotYDeg);
        buf.writeFloat(rotZDeg);
        buf.writeFloat(scale);
        buf.writeByte(physicsMode);
        buf.writeBoolean(hideInAds);
    }

    public static CharmTransform decode(FriendlyByteBuf buf) {
        return new CharmTransform(
                buf.readUtf(MAX_BONE_LEN),
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(),
                buf.readByte(),
                buf.readBoolean()
        ).sanitize();
    }

    public String toCharmSocketJson(@Nullable String resolvedBone, String socketKey) {
        String effectiveBone = !bone.isEmpty() ? bone : (resolvedBone != null ? resolvedBone : "root");
        return String.format(Locale.ROOT,
                "\"%s\": {\n  \"bone\": \"%s\",\n  \"offset\": [%.4f, %.4f, %.4f],\n  \"rotation\": [%.2f, %.2f, %.2f],\n  \"scale\": %.3f\n}",
                socketKey, effectiveBone, offsetX, offsetY, offsetZ, rotXDeg, rotYDeg, rotZDeg, scale);
    }

    private static String sanitizeBone(@Nullable String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        return trimmed.length() > MAX_BONE_LEN ? trimmed.substring(0, MAX_BONE_LEN) : trimmed;
    }

    private static float clampOffset(float v) {
        return Float.isFinite(v) ? Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, v)) : 0f;
    }

    private static float clampScale(float v) {
        return Float.isFinite(v) ? Math.max(MIN_SCALE, Math.min(MAX_SCALE, v)) : 1.0f;
    }

    private static float normalizeDeg(float v) {
        if (!Float.isFinite(v)) return 0f;
        float r = v % 360.0f;
        if (r > 180.0f) r -= 360.0f;
        if (r < -180.0f) r += 360.0f;
        return r;
    }
}
