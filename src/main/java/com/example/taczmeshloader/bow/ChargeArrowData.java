package com.example.taczmeshloader.bow;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Per-projectile payload synced over {@code IEntityAdditionalSpawnData} for charge-weapon arrows.
 * Non-charge TaCZ bullets write a single {@code false} byte and incur zero behavioral change.
 */
public final class ChargeArrowData {

    public enum PickupMode {
        NONE,
        ALLOWED,
        CREATIVE_ONLY
    }

    public final ChargeWeaponConfig.EffectType effectType;
    public final float chargeRatio;
    public final String trailParticle;
    @Nullable public final ResourceLocation impactSound;
    public final int rgbColor;
    public boolean enableTracer;

    // Synced stuck-in-block state (only written in full when stuck == true)
    public boolean stuck;
    public double stuckX;
    public double stuckY;
    public double stuckZ;
    public float stuckYRot;
    public float stuckXRot;

    // Server-only transient fields (never sent over wire)
    @Nullable public transient ChargeWeaponConfig.EffectSpec serverEffectSpec;
    @Nullable public transient UUID shooterUuid;
    public transient float damageOverride;
    public transient boolean impactTriggered;
    public transient int pierceHits;
    public transient PickupMode pickupMode = PickupMode.NONE;
    @Nullable public transient ResourceLocation ammoId;
    public transient int nextRecoverUsed;
    public transient int maxRecoverCount;
    public transient int recoverLifetimeTicks = 1200;
    public transient boolean recoverFromEntities;
    public transient int stuckTicks;
    public transient int pickupDelayTicks;
    @Nullable public transient BlockPos supportBlockPos;

    public ChargeArrowData(ChargeWeaponConfig.EffectType effectType, float chargeRatio,
                           String trailParticle, @Nullable ResourceLocation impactSound, int rgbColor) {
        this.effectType = effectType == null ? ChargeWeaponConfig.EffectType.NORMAL : effectType;
        this.chargeRatio = Math.max(0f, Math.min(1f, chargeRatio));
        this.trailParticle = trailParticle == null ? "" : trailParticle;
        this.impactSound = impactSound;
        this.rgbColor = rgbColor & 0xFFFFFF;
    }

    public static void write(@Nullable ChargeArrowData data, FriendlyByteBuf buf) {
        if (data == null) {
            buf.writeBoolean(false);
            return;
        }
        buf.writeBoolean(true);
        buf.writeByte(data.effectType.ordinal());
        buf.writeFloat(data.chargeRatio);
        buf.writeUtf(data.trailParticle, 128);
        buf.writeUtf(data.impactSound == null ? "" : data.impactSound.toString(), 128);
        buf.writeInt(data.rgbColor);
        buf.writeBoolean(data.enableTracer);
        buf.writeBoolean(data.stuck);
        if (data.stuck) {
            buf.writeDouble(data.stuckX);
            buf.writeDouble(data.stuckY);
            buf.writeDouble(data.stuckZ);
            buf.writeFloat(data.stuckYRot);
            buf.writeFloat(data.stuckXRot);
        }
    }

    @Nullable
    public static ChargeArrowData read(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return null;
        ChargeWeaponConfig.EffectType type = ChargeWeaponConfig.EffectType.fromOrdinal(buf.readByte());
        float charge = buf.readFloat();
        String particle = buf.readUtf(128);
        String soundStr = buf.readUtf(128);
        int rgb = buf.readInt();
        boolean enableTracer = buf.readBoolean();
        ResourceLocation snd = soundStr.isEmpty() ? null : ResourceLocation.tryParse(soundStr);
        ChargeArrowData out = new ChargeArrowData(type, charge, particle, snd, rgb);
        out.enableTracer = enableTracer;
        if (buf.readBoolean()) {
            out.stuck = true;
            out.stuckX = buf.readDouble();
            out.stuckY = buf.readDouble();
            out.stuckZ = buf.readDouble();
            out.stuckYRot = buf.readFloat();
            out.stuckXRot = buf.readFloat();
        }
        return out;
    }
}
