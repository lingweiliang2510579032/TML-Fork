package com.example.taczmeshloader.scorpion;

import com.tacz.guns.entity.EntityKineticBullet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Persistent representation of captured birth metadata; never resolves current control eligibility. */
public final class NativeProjectileOrigins {
    private static final String KEY = "TmlNativeProjectileOrigin";
    private static final String LEGACY_SIDE = "TmlScorpionSide";

    public static CompoundTag toTag(NativeProjectileOrigin origin) {
        if (origin == null) return null;
        var identity = origin.identity();
        CompoundTag tag = new CompoundTag();
        tag.putByte("Format", (byte) 1);
        tag.putString("GunId", identity.gunId().toString());
        tag.putString("Profile", identity.profile());
        tag.putUUID("Instance", identity.instance());
        tag.putUUID("Token", identity.token());
        tag.putByte("Side", (byte) origin.side().ordinal());
        tag.putByte("Mode", (byte) origin.mode().ordinal());
        return tag;
    }

    /** Invalid stored metadata is unusable. It never falls back to the legacy side or live configuration. */
    public static NativeProjectileOrigin fromTag(CompoundTag tag, ResourceLocation actualGunId) {
        if (tag == null || actualGunId == null || !tag.contains("Format", Tag.TAG_BYTE) || tag.getByte("Format") != 1
                || !tag.contains("GunId", Tag.TAG_STRING) || !tag.contains("Profile", Tag.TAG_STRING)
                || !tag.hasUUID("Instance") || !tag.hasUUID("Token")
                || !tag.contains("Side", Tag.TAG_BYTE) || !tag.contains("Mode", Tag.TAG_BYTE)) return null;
        int side = tag.getByte("Side"), mode = tag.getByte("Mode");
        if (side < 0 || side >= Side.values().length || mode < 0 || mode >= Mode.values().length) return null;
        ResourceLocation gunId = ResourceLocation.tryParse(tag.getString("GunId"));
        if (!actualGunId.equals(gunId)) return null;
        try {
            return new NativeProjectileOrigin(new NativeControlIdentity(gunId, tag.getString("Profile"),
                    tag.getUUID("Instance"), tag.getUUID("Token")), Side.values()[side], Mode.values()[mode]);
        } catch (IllegalArgumentException malformed) { return null; }
    }

    public static NativeProjectileOrigin get(EntityKineticBullet bullet) {
        if (!(bullet instanceof NativeProjectileOriginAccess access)) return null;
        NativeProjectileOrigin origin = access.tml$getProjectileOrigin();
        return origin != null && origin.identity().gunId().equals(bullet.getGunId()) ? origin : null;
    }

    public static void set(EntityKineticBullet bullet, NativeProjectileOrigin origin) {
        if (origin != null && !origin.identity().gunId().equals(bullet.getGunId()))
            throw new IllegalArgumentException("Projectile origin gun does not match projectile");
        if (!(bullet instanceof NativeProjectileOriginAccess access))
            throw new IllegalStateException("Projectile origin mixin unavailable");
        CompoundTag data = bullet.getPersistentData();
        if (origin == null) { data.remove(KEY); data.remove(LEGACY_SIDE); }
        else {
            data.put(KEY, toTag(origin));
            data.putByte(LEGACY_SIDE, (byte) (origin.side().ordinal() + 1));
        }
        access.tml$setProjectileOrigin(origin);
    }

    private NativeProjectileOrigins() {}
}
