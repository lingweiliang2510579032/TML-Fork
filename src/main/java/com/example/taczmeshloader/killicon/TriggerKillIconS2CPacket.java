package com.example.taczmeshloader.killicon;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * S2C packet notifying the killer's client to display a HUD Kill Icon above the hotbar.
 */
public final class TriggerKillIconS2CPacket {

    private static final int MAX_SKIN_LEN = 128;

    public final ResourceLocation iconId;
    public final String skinId;
    public final int streakCount;
    public final boolean headshot;

    public TriggerKillIconS2CPacket(
            ResourceLocation iconId,
            String skinId,
            int streakCount,
            boolean headshot) {
        this.iconId = iconId;
        this.skinId = skinId != null ? skinId : "";
        this.streakCount = Math.max(1, streakCount);
        this.headshot = headshot;
    }

    public static void encode(TriggerKillIconS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeResourceLocation(msg.iconId);
        buf.writeUtf(msg.skinId, MAX_SKIN_LEN);
        buf.writeVarInt(msg.streakCount);
        buf.writeBoolean(msg.headshot);
    }

    public static TriggerKillIconS2CPacket decode(FriendlyByteBuf buf) {
        ResourceLocation iconId = buf.readResourceLocation();
        String skinId = buf.readUtf(MAX_SKIN_LEN);
        int streak = buf.readVarInt();
        boolean headshot = buf.readBoolean();
        return new TriggerKillIconS2CPacket(iconId, skinId, streak, headshot);
    }

    public static void handle(TriggerKillIconS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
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
        static void handle(TriggerKillIconS2CPacket msg) {
            KillIconHudOverlay.trigger(msg.iconId, msg.skinId, msg.streakCount, msg.headshot);
        }
    }
}
