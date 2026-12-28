package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * NeoForge 1.21.1 CustomPacketPayload messages for data-driven melee weapon mode switching.
 */
public final class MeleeModeSwitchNetwork {

    private static volatile boolean registered = false;

    private MeleeModeSwitchNetwork() {}

    public static void register(PayloadRegistrar registrar) {
        registered = true;
        registrar.playToServer(RequestC2SPacket.TYPE, RequestC2SPacket.STREAM_CODEC, RequestC2SPacket::handle);
        registrar.playToClient(ConfirmS2CPacket.TYPE, ConfirmS2CPacket.STREAM_CODEC, ConfirmS2CPacket::handle);
    }

    public static void sendSwitchRequest() {
        if (registered) {
            PacketDistributor.sendToServer(RequestC2SPacket.INSTANCE);
        }
    }

    public static void sendSwitchConfirm(ServerPlayer player, ResourceLocation nextId) {
        if (registered && player != null && nextId != null) {
            PacketDistributor.sendToPlayer(player, new ConfirmS2CPacket(nextId));
        }
    }

    public static final class RequestC2SPacket implements CustomPacketPayload {
        public static final RequestC2SPacket INSTANCE = new RequestC2SPacket();
        public static final Type<RequestC2SPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "melee_mode_switch_req"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RequestC2SPacket> STREAM_CODEC =
                StreamCodec.unit(INSTANCE);

        private RequestC2SPacket() {}

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(RequestC2SPacket msg, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer player && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeModeSwitchServer.handleSwitchRequest(player);
                }
            });
        }
    }

    public static final class ConfirmS2CPacket implements CustomPacketPayload {
        public static final Type<ConfirmS2CPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "melee_mode_switch_ok"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ConfirmS2CPacket> STREAM_CODEC =
                StreamCodec.of(ConfirmS2CPacket::encode, ConfirmS2CPacket::decode);

        public final ResourceLocation nextId;

        public ConfirmS2CPacket(ResourceLocation nextId) {
            this.nextId = nextId;
        }

        public static void encode(RegistryFriendlyByteBuf buf, ConfirmS2CPacket msg) {
            buf.writeResourceLocation(msg.nextId);
        }

        public static ConfirmS2CPacket decode(RegistryFriendlyByteBuf buf) {
            return new ConfirmS2CPacket(buf.readResourceLocation());
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(ConfirmS2CPacket msg, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (FMLLoader.getDist() == Dist.CLIENT && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeModeSwitchClient.onModeSwitched(msg.nextId);
                }
            });
        }
    }
}
