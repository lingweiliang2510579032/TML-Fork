package com.example.taczmeshloader.gunext;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;

/**
 * Per-projectile runtime data attached to TaCZ {@code EntityKineticBullet} for bouncing grenades,
 * zero-gravity energy orbs, and homing micro-missiles. Synced cleanly at entity spawn.
 */
public final class GunExtBulletData {

    public enum Mode {
        NONE,
        BOUNCE_GRENADE,
        ENERGY_ORB,
        HOMING_MISSILE,
        RICOCHET;

        public static Mode fromOrdinal(int ord) {
            Mode[] v = values();
            return (ord >= 0 && ord < v.length) ? v[ord] : NONE;
        }
    }

    public Mode mode;
    public float gravityScale;
    public float bounceWallRate;
    public float bounceGroundRate;
    public int bouncesLeft;
    public int fuseTicks;
    public int postBounceFuseTicks;
    public int ageTicks;
    public boolean explodeOnImpact;
    public float explosionDamage;
    public float explosionRadius;
    public boolean breakBlocks;
    public float knockback;
    public float damageOverride;
    public int targetEntityId;
    public float turnRateDeg;
    public float homingSpeed;
    public boolean homingOnBounce;
    public float homingRange;
    public int rgbColor;
    public float orbScale;
    public boolean selfDamage;
    @Nullable public ResourceLocation soundBounce;
    @Nullable public ResourceLocation soundExplode;
    public transient boolean exploded = false;
    public transient boolean bounced = false;
    public transient boolean resting = false;
    public transient int lastBounceTick = -10;
    public transient int lastBounceEntityId = -1;
    public transient int lastEntityBounceTick = -10;
    @Nullable public transient java.util.Set<Integer> sweptEntityIds;
    @Nullable public transient java.util.Set<Integer> hitHistoryEntityIds;

    public GunExtBulletData() {
        this.mode = Mode.NONE;
    }

    public static GunExtBulletData fromProjectileSpec(GunExtConfig.ProjectileSpec spec) {
        GunExtBulletData d = new GunExtBulletData();
        d.mode = spec.mode;
        d.gravityScale = spec.gravityScale;
        d.bounceWallRate = spec.bounceWallRate;
        d.bounceGroundRate = spec.bounceGroundRate;
        d.bouncesLeft = spec.maxBounces;
        d.fuseTicks = spec.fuseTicks;
        d.postBounceFuseTicks = spec.postBounceFuseTicks;
        d.explodeOnImpact = spec.explodeOnImpact;
        d.explosionDamage = spec.explosionDamage;
        d.explosionRadius = spec.explosionRadius;
        d.breakBlocks = spec.breakBlocks;
        d.knockback = spec.explosionKnockback;
        d.damageOverride = -1f;
        d.targetEntityId = -1;
        d.turnRateDeg = spec.homingTurnDeg;
        d.homingSpeed = 0f;
        d.homingOnBounce = spec.homingOnBounce;
        d.homingRange = spec.homingRange;
        d.rgbColor = spec.rgbColor;
        d.orbScale = spec.orbScale;
        d.selfDamage = spec.selfDamage;
        d.soundBounce = spec.soundBounce;
        d.soundExplode = spec.soundExplode;
        return d;
    }

    public static GunExtBulletData forHomingMissile(GunExtConfig.HomingMissileSpec spec, int targetEntityId) {
        GunExtBulletData d = new GunExtBulletData();
        d.mode = Mode.HOMING_MISSILE;
        d.gravityScale = 0.0f;
        d.bounceWallRate = 0f;
        d.bounceGroundRate = 0f;
        d.bouncesLeft = 0;
        d.fuseTicks = 95;
        d.explodeOnImpact = true;
        d.explosionDamage = spec.damage;
        d.explosionRadius = spec.explosionRadius;
        d.breakBlocks = spec.breakBlocks;
        d.knockback = 0.45f;
        d.damageOverride = spec.damage;
        d.targetEntityId = targetEntityId;
        d.turnRateDeg = spec.turnRateDeg;
        d.homingSpeed = spec.speed;
        d.rgbColor = spec.hudColor;
        d.orbScale = 0.42f;
        d.selfDamage = false;
        d.soundExplode = spec.soundExplode;
        return d;
    }

    public static void write(@Nullable GunExtBulletData d, FriendlyByteBuf buf) {
        if (d == null || d.mode == Mode.NONE) {
            buf.writeBoolean(false);
            return;
        }
        buf.writeBoolean(true);
        buf.writeByte(d.mode.ordinal());
        buf.writeFloat(d.gravityScale);
        buf.writeFloat(d.bounceWallRate);
        buf.writeFloat(d.bounceGroundRate);
        buf.writeVarInt(d.bouncesLeft);
        buf.writeVarInt(d.fuseTicks);
        buf.writeVarInt(d.postBounceFuseTicks);
        buf.writeBoolean(d.explodeOnImpact);
        buf.writeFloat(d.explosionDamage);
        buf.writeFloat(d.explosionRadius);
        buf.writeBoolean(d.breakBlocks);
        buf.writeFloat(d.knockback);
        buf.writeFloat(d.damageOverride);
        buf.writeVarInt(d.targetEntityId);
        buf.writeFloat(d.turnRateDeg);
        buf.writeFloat(d.homingSpeed);
        buf.writeBoolean(d.homingOnBounce);
        buf.writeFloat(d.homingRange);
        buf.writeInt(d.rgbColor);
        buf.writeFloat(d.orbScale);
        buf.writeBoolean(d.selfDamage);
        buf.writeBoolean(d.soundBounce != null);
        if (d.soundBounce != null) buf.writeResourceLocation(d.soundBounce);
        buf.writeBoolean(d.soundExplode != null);
        if (d.soundExplode != null) buf.writeResourceLocation(d.soundExplode);
    }

    @Nullable
    public static GunExtBulletData read(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return null;
        GunExtBulletData d = new GunExtBulletData();
        d.mode = Mode.fromOrdinal(buf.readUnsignedByte());
        d.gravityScale = buf.readFloat();
        d.bounceWallRate = buf.readFloat();
        d.bounceGroundRate = buf.readFloat();
        d.bouncesLeft = buf.readVarInt();
        d.fuseTicks = buf.readVarInt();
        d.postBounceFuseTicks = buf.readVarInt();
        d.explodeOnImpact = buf.readBoolean();
        d.explosionDamage = buf.readFloat();
        d.explosionRadius = buf.readFloat();
        d.breakBlocks = buf.readBoolean();
        d.knockback = buf.readFloat();
        d.damageOverride = buf.readFloat();
        d.targetEntityId = buf.readVarInt();
        d.turnRateDeg = buf.readFloat();
        d.homingSpeed = buf.readFloat();
        d.homingOnBounce = buf.readBoolean();
        d.homingRange = buf.readFloat();
        d.rgbColor = buf.readInt();
        d.orbScale = buf.readFloat();
        d.selfDamage = buf.readBoolean();
        d.soundBounce = buf.readBoolean() ? buf.readResourceLocation() : null;
        d.soundExplode = buf.readBoolean() ? buf.readResourceLocation() : null;
        return d;
    }
}
