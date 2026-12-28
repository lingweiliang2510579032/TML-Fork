package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;

/**
 * S2C payload triggering the killer-only animated HUD Kill Icon overlay.
 */
public record TriggerKillIconPayload(
        ResourceLocation iconId,
        String skinId,
        int streakCount,
        boolean headshot
) implements CustomPacketPayload {

    public static final Type<TriggerKillIconPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "trigger_killicon"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TriggerKillIconPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> {
                        buf.writeResourceLocation(msg.iconId);
                        buf.writeUtf(msg.skinId == null ? "" : msg.skinId, 64);
                        buf.writeVarInt(msg.streakCount);
                        buf.writeBoolean(msg.headshot);
                    },
                    buf -> new TriggerKillIconPayload(
                            buf.readResourceLocation(),
                            buf.readUtf(64),
                            buf.readVarInt(),
                            buf.readBoolean()
                    )
            );

    public TriggerKillIconPayload(ResourceLocation iconId, @Nullable String skinId, int streakCount, boolean headshot) {
        this.iconId = iconId;
        this.skinId = skinId == null ? "" : skinId;
        this.streakCount = Math.max(1, streakCount);
        this.headshot = headshot;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(TriggerKillIconPayload msg, IPayloadContext ctx) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        ctx.enqueueWork(() -> ClientDispatch.trigger(msg));
    }

    private static final class ClientDispatch {
        private static void trigger(TriggerKillIconPayload msg) {
            KillIconHudOverlay.trigger(msg.iconId, msg.skinId, msg.streakCount, msg.headshot);
        }
    }
}
