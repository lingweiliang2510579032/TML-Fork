package com.example.taczmeshloader.lrtactical;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

/**
 * Network channel messages for data-driven melee weapon mode switching.
 * Guards LRTactical classloading behind {@code ModList.get().isLoaded("lrtactical")}.
 */
public final class MeleeModeSwitchNetwork {

    private static SimpleChannel channel;

    private MeleeModeSwitchNetwork() {}

    public static void register(SimpleChannel ch, int firstId) {
        channel = ch;
        int id = firstId;
        ch.registerMessage(id++, RequestC2SPacket.class,
                RequestC2SPacket::encode, RequestC2SPacket::decode, RequestC2SPacket::handle);
        ch.registerMessage(id++, ConfirmS2CPacket.class,
                ConfirmS2CPacket::encode, ConfirmS2CPacket::decode, ConfirmS2CPacket::handle);
    }

    public static void sendSwitchRequest() {
        if (channel != null) {
            channel.sendToServer(new RequestC2SPacket());
        }
    }

    public static void sendSwitchConfirm(ServerPlayer player, ResourceLocation nextId) {
        if (channel != null && player != null && nextId != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), new ConfirmS2CPacket(nextId));
        }
    }

    public static final class RequestC2SPacket {
        public static void encode(RequestC2SPacket msg, FriendlyByteBuf buf) {}

        public static RequestC2SPacket decode(FriendlyByteBuf buf) {
            return new RequestC2SPacket();
        }

        public static void handle(RequestC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isServer()) return;
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player != null && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeModeSwitchServer.handleSwitchRequest(player);
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public static final class ConfirmS2CPacket {
        public final ResourceLocation nextId;

        public ConfirmS2CPacket(ResourceLocation nextId) {
            this.nextId = nextId;
        }

        public static void encode(ConfirmS2CPacket msg, FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.nextId);
        }

        public static ConfirmS2CPacket decode(FriendlyByteBuf buf) {
            return new ConfirmS2CPacket(buf.readResourceLocation());
        }

        public static void handle(ConfirmS2CPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isClient()) return;
            ctx.enqueueWork(() -> {
                if (ModList.get().isLoaded("lrtactical")) {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> LrMeleeModeSwitchClient.onModeSwitched(msg.nextId));
                }
            });
            ctx.setPacketHandled(true);
        }
    }
}
