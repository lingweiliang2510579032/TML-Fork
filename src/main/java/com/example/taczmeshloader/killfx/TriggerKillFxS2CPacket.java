package com.example.taczmeshloader.killfx;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * S2C packet notifying clients to play a 3D world KillFX summon/particle/sound sequence
 * and optionally display the killer-only HUD banner.
 */
public final class TriggerKillFxS2CPacket {

    private static final int MAX_SKIN_LEN = 128;

    public final double victimX;
    public final double victimY;
    public final double victimZ;
    public final float victimBbHeight;
    public final float victimBbWidth;
    public final int victimEntityId;
    public final float killerYaw;
    public final ResourceLocation effectId;
    public final String skinId;
    public final UUID killerUuid;
    public final boolean showHudBanner;

    public TriggerKillFxS2CPacket(
            double victimX,
            double victimY,
            double victimZ,
            float victimBbHeight,
            float killerYaw,
            ResourceLocation effectId,
            String skinId,
            UUID killerUuid,
            boolean showHudBanner) {
        this(victimX, victimY, victimZ, victimBbHeight, 0.6f, -1, killerYaw, effectId, skinId, killerUuid, showHudBanner);
    }

    public TriggerKillFxS2CPacket(
            double victimX,
            double victimY,
            double victimZ,
            float victimBbHeight,
            float victimBbWidth,
            int victimEntityId,
            float killerYaw,
            ResourceLocation effectId,
            String skinId,
            UUID killerUuid,
            boolean showHudBanner) {
        this.victimX = victimX;
        this.victimY = victimY;
        this.victimZ = victimZ;
        this.victimBbHeight = victimBbHeight;
        this.victimBbWidth = Float.isFinite(victimBbWidth) && victimBbWidth > 0.05f ? victimBbWidth : 0.6f;
        this.victimEntityId = victimEntityId;
        this.killerYaw = killerYaw;
        this.effectId = effectId;
        this.skinId = skinId != null ? skinId : "";
        this.killerUuid = killerUuid;
        this.showHudBanner = showHudBanner;
    }

    public static void encode(TriggerKillFxS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeDouble(msg.victimX);
        buf.writeDouble(msg.victimY);
        buf.writeDouble(msg.victimZ);
        buf.writeFloat(msg.victimBbHeight);
        buf.writeFloat(msg.victimBbWidth);
        buf.writeVarInt(msg.victimEntityId);
        buf.writeFloat(msg.killerYaw);
        buf.writeResourceLocation(msg.effectId);
        buf.writeUtf(msg.skinId, MAX_SKIN_LEN);
        buf.writeUUID(msg.killerUuid);
        buf.writeBoolean(msg.showHudBanner);
    }

    public static TriggerKillFxS2CPacket decode(FriendlyByteBuf buf) {
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        float bbHeight = buf.readFloat();
        float bbWidth = buf.readFloat();
        int victimId = buf.readVarInt();
        float killerYaw = buf.readFloat();
        ResourceLocation effectId = buf.readResourceLocation();
        String skinId = buf.readUtf(MAX_SKIN_LEN);
        UUID killerUuid = buf.readUUID();
        boolean showHud = buf.readBoolean();
        return new TriggerKillFxS2CPacket(x, y, z, bbHeight, bbWidth, victimId, killerYaw, effectId, skinId, killerUuid, showHud);
    }

    public static void handle(TriggerKillFxS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        try {
            if (!context.getDirection().getReceptionSide().isClient()) {
                return;
            }
            context.enqueueWork(() ->
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientHandler.handle(msg)));
        } finally {
            context.setPacketHandled(true);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientHandler {
        static void handle(TriggerKillFxS2CPacket msg) {
            // Final KillFX slot plays 3D world finisher + particles + spatial audio only;
            // HUD kill icons are handled independently by the KillIcon subsystem.
            KillFxWorldRenderer.onTriggerPacket(msg);
        }
    }
}
