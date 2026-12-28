package com.example.taczmeshloader.bow;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import javax.annotation.Nullable;

/** Network payloads for data-driven charge-draw multi-ammo weapons (MC 1.21.1 NeoForge). */
public final class ChargeWeaponNetwork {

    private ChargeWeaponNetwork() {}

    public enum Action {
        START_CHARGE,
        RELEASE_FIRE,
        CANCEL_CHARGE,
        SWITCH_AMMO
    }

    public enum FeedbackType {
        AMMO_SWITCHED,
        AMMO_AUTO_SWITCHED,
        ONLY_ONE_AMMO,
        NO_AMMO,
        SHOT_CONFIRMED,
        WORLD_SOUND,
        ARROW_STUCK
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(
                ActionC2SPacket.TYPE,
                ActionC2SPacket.STREAM_CODEC,
                ActionC2SPacket::handle
        );
        registrar.playToClient(
                FeedbackS2CPacket.TYPE,
                FeedbackS2CPacket.STREAM_CODEC,
                FeedbackS2CPacket::handle
        );
    }

    public static void sendToServer(ActionC2SPacket msg) {
        PacketDistributor.sendToServer(msg);
    }

    public static void sendToPlayer(ServerPlayer player, FeedbackS2CPacket msg) {
        if (player != null) {
            PacketDistributor.sendToPlayer(player, msg);
        }
    }

    public static void broadcastWorldSound(ServerLevel level, Vec3 pos, @Nullable ResourceLocation soundId,
                                           float volume, float pitch, float range) {
        if (level == null || soundId == null) return;
        FeedbackS2CPacket pkt = FeedbackS2CPacket.worldSound(soundId, pos.x, pos.y, pos.z, volume, pitch, range);
        PacketDistributor.sendToPlayersNear(level, null, pos.x, pos.y, pos.z, Math.max(24.0, range), pkt);
    }

    public static void broadcastArrowStuck(ServerLevel level, int entityId, double x, double y, double z,
                                           float yRot, float xRot) {
        if (level == null) return;
        FeedbackS2CPacket pkt = FeedbackS2CPacket.arrowStuck(entityId, x, y, z, yRot, xRot);
        PacketDistributor.sendToPlayersNear(level, null, x, y, z, 96.0, pkt);
    }

    public record ActionC2SPacket(
            Action action,
            float chargeRatio,
            boolean aiming,
            float pitch,
            float yaw
    ) implements CustomPacketPayload {

        public static final Type<ActionC2SPacket> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "charge_weapon_action"));

        public static final StreamCodec<RegistryFriendlyByteBuf, ActionC2SPacket> STREAM_CODEC =
                StreamCodec.of(
                        (buf, m) -> {
                            buf.writeByte(m.action.ordinal());
                            buf.writeFloat(m.chargeRatio);
                            buf.writeBoolean(m.aiming);
                            buf.writeFloat(m.pitch);
                            buf.writeFloat(m.yaw);
                        },
                        buf -> {
                            int ord = buf.readByte();
                            Action[] vals = Action.values();
                            Action act = (ord >= 0 && ord < vals.length) ? vals[ord] : Action.CANCEL_CHARGE;
                            return new ActionC2SPacket(act, buf.readFloat(), buf.readBoolean(), buf.readFloat(), buf.readFloat());
                        }
                );

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(ActionC2SPacket m, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer player) {
                    ChargeWeaponServer.handleAction(player, m);
                }
            });
        }
    }

    public record FeedbackS2CPacket(
            FeedbackType feedbackType,
            @Nullable ResourceLocation resourceId,
            String textKey,
            double x,
            double y,
            double z,
            float volume,
            float pitch,
            float range,
            int count
    ) implements CustomPacketPayload {

        public static final Type<FeedbackS2CPacket> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "charge_weapon_feedback"));

        public static final StreamCodec<RegistryFriendlyByteBuf, FeedbackS2CPacket> STREAM_CODEC =
                StreamCodec.of(
                        (buf, m) -> {
                            buf.writeByte(m.feedbackType.ordinal());
                            buf.writeUtf(m.resourceId == null ? "" : m.resourceId.toString(), 128);
                            buf.writeUtf(m.textKey == null ? "" : m.textKey, 128);
                            buf.writeDouble(m.x);
                            buf.writeDouble(m.y);
                            buf.writeDouble(m.z);
                            buf.writeFloat(m.volume);
                            buf.writeFloat(m.pitch);
                            buf.writeFloat(m.range);
                            buf.writeVarInt(m.count);
                        },
                        buf -> {
                            int ord = buf.readByte();
                            FeedbackType[] vals = FeedbackType.values();
                            FeedbackType t = (ord >= 0 && ord < vals.length) ? vals[ord] : FeedbackType.NO_AMMO;
                            String rlStr = buf.readUtf(128);
                            ResourceLocation rl = rlStr.isEmpty() ? null : ResourceLocation.tryParse(rlStr);
                            String tk = buf.readUtf(128);
                            double x = buf.readDouble(), y = buf.readDouble(), z = buf.readDouble();
                            float vol = buf.readFloat(), pit = buf.readFloat(), rng = buf.readFloat();
                            int cnt = buf.readVarInt();
                            return new FeedbackS2CPacket(t, rl, tk, x, y, z, vol, pit, rng, cnt);
                        }
                );

        public FeedbackS2CPacket(FeedbackType feedbackType, @Nullable ResourceLocation resourceId, String textKey,
                                 double x, double y, double z, float volume, float pitch, float range, int count) {
            this.feedbackType = feedbackType;
            this.resourceId = resourceId;
            this.textKey = textKey == null ? "" : textKey;
            this.x = x;
            this.y = y;
            this.z = z;
            this.volume = volume;
            this.pitch = pitch;
            this.range = range;
            this.count = count;
        }

        public static FeedbackS2CPacket ammoFeedback(FeedbackType type, @Nullable ResourceLocation ammoId,
                                                     String nameKey, int count) {
            return new FeedbackS2CPacket(type, ammoId, nameKey, 0, 0, 0, 1f, 1f, 32f, count);
        }

        public static FeedbackS2CPacket shotConfirmed(@Nullable ResourceLocation shootSound, int arrowsFired) {
            return new FeedbackS2CPacket(FeedbackType.SHOT_CONFIRMED, shootSound, "", 0, 0, 0, 1f, 1f, 48f, arrowsFired);
        }

        public static FeedbackS2CPacket worldSound(ResourceLocation soundId, double x, double y, double z,
                                                   float volume, float pitch, float range) {
            return new FeedbackS2CPacket(FeedbackType.WORLD_SOUND, soundId, "", x, y, z, volume, pitch, range, 0);
        }

        public static FeedbackS2CPacket arrowStuck(int entityId, double x, double y, double z,
                                                   float yRot, float xRot) {
            return new FeedbackS2CPacket(FeedbackType.ARROW_STUCK, null, "", x, y, z, yRot, xRot, 96f, entityId);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(FeedbackS2CPacket m, IPayloadContext ctx) {
            if (FMLEnvironment.dist != Dist.CLIENT) return;
            ctx.enqueueWork(() -> ClientDispatch.handle(m));
        }
    }

    private static final class ClientDispatch {
        private static void handle(FeedbackS2CPacket m) {
            com.example.taczmeshloader.bow.client.ChargeWeaponClient.handleFeedback(m);
        }
    }
}
