package com.example.taczmeshloader.scorpion;

import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.UUID;

import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Separate protocol payloads for Scorpion dual-control synchronization. */
public final class ScorpionNetwork {
    public enum Action { HELD, FIRE_LEFT, FIRE_RIGHT, RELOAD, MODE, CANCEL }

    public record Input(ResourceLocation gunId, int slot, UUID instance, UUID token,
                        long sequence, long timestamp, Action action, int heldMask, String profile)
            implements CustomPacketPayload {
        public static final Type<Input> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("taczmeshloader", "scorpion_input"));
        public static final StreamCodec<FriendlyByteBuf, Input> STREAM_CODEC =
                StreamCodec.of(
                        (buf, msg) -> NativeControlPackets.encodeInput(msg, buf),
                        NativeControlPackets::decodeInput
                );

        public Input {
            new NativeControlIdentity(gunId, profile, instance, token);
            if (slot < 0 || slot > 8 || (heldMask & ~3) != 0 || action == null)
                throw new IllegalArgumentException("Invalid native control input");
        }

        public NativeControlIdentity identity() {
            return new NativeControlIdentity(gunId, profile, instance, token);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record State(int entityId, UUID ownerUuid, int slot, UUID instance, UUID token, long sequence,
                        long serverTime, Snapshot snapshot, Rules rules, String skin, String reloadSkin,
                        ResourceLocation gunId, String profile, boolean smgNativeClientAutomatic,
                        boolean shotgunNativeClientAutomatic)
            implements CustomPacketPayload {
        public static final Type<State> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("taczmeshloader", "scorpion_state"));
        public static final StreamCodec<FriendlyByteBuf, State> STREAM_CODEC =
                StreamCodec.of(
                        (buf, msg) -> NativeControlPackets.encodeState(msg, buf),
                        NativeControlPackets::decodeState
                );

        public State {
            new NativeControlIdentity(gunId, profile, instance, token);
            if (ownerUuid == null || slot < 0 || slot > 8 || snapshot == null || rules == null
                    || skin == null || reloadSkin == null || skin.length() > 64 || reloadSkin.length() > 64)
                throw new IllegalArgumentException("Invalid native control state");
        }

        public NativeControlIdentity identity() {
            return new NativeControlIdentity(gunId, profile, instance, token);
        }

        public boolean nativeClientAutomatic(Mode mode) {
            return switch (mode) {
                case SMG -> smgNativeClientAutomatic;
                case SHOTGUN -> shotgunNativeClientAutomatic;
            };
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToServer(Input.TYPE, Input.STREAM_CODEC, (message, context) ->
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        ScorpionServer.input(player, message);
                    }
                }));
        registrar.playToClient(State.TYPE, State.STREAM_CODEC, (message, context) ->
                context.enqueueWork(() -> ClientDispatch.handleState(message)));
    }

    public static void sendToServer(Input input) {
        PacketDistributor.sendToServer(input);
    }

    public static void sendToTrackingAndSelf(ServerPlayer player, State state) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, state);
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientDispatch {
        private ClientDispatch() {}

        static void handleState(State state) {
            ScorpionClient.receive(state);
        }
    }

    private ScorpionNetwork() {}
}
