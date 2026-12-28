package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/**
 * S2C payload notifying clients to play a 3D world KillFX summon/particle/sound sequence
 * and optionally display the killer-only HUD banner (MC 1.21.1 NeoForge).
 */
public final class TriggerKillFxPayload implements CustomPacketPayload {

    private static final int MAX_SKIN_LEN = 128;

    public static final Type<TriggerKillFxPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "trigger_killfx"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TriggerKillFxPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> {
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
                    },
                    buf -> new TriggerKillFxPayload(
                            buf.readDouble(),
                            buf.readDouble(),
                            buf.readDouble(),
                            buf.readFloat(),
                            buf.readFloat(),
                            buf.readVarInt(),
                            buf.readFloat(),
                            buf.readResourceLocation(),
                            buf.readUtf(MAX_SKIN_LEN),
                            buf.readUUID(),
                            buf.readBoolean()
                    )
            );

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

    public TriggerKillFxPayload(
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

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(TriggerKillFxPayload msg, IPayloadContext ctx) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        ctx.enqueueWork(() -> ClientDispatch.handle(msg));
    }

    private static final class ClientDispatch {
        private static void handle(TriggerKillFxPayload msg) {
            KillFxWorldRenderer.onTriggerPacket(msg);
            if (msg.showHudBanner) {
                KillFxHudOverlay.trigger(msg.effectId, msg.skinId);
            }
        }
    }
}
