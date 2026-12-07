package com.example.taczmeshloader.bow;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/** Network messages for data-driven charge-draw multi-ammo weapons. */
public final class ChargeWeaponNetwork {

    private static SimpleChannel channel;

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

    public static void register(SimpleChannel ch, int firstId) {
        channel = ch;
        int id = firstId;
        ch.registerMessage(id++, ActionC2SPacket.class,
                ActionC2SPacket::encode, ActionC2SPacket::decode, ActionC2SPacket::handle);
        ch.registerMessage(id++, FeedbackS2CPacket.class,
                FeedbackS2CPacket::encode, FeedbackS2CPacket::decode, FeedbackS2CPacket::handle);
    }

    public static void sendToServer(ActionC2SPacket msg) {
        if (channel != null) {
            channel.sendToServer(msg);
        }
    }

    public static void sendToPlayer(ServerPlayer player, FeedbackS2CPacket msg) {
        if (channel != null && player != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), msg);
        }
    }

    public static void broadcastWorldSound(ServerLevel level, Vec3 pos, @Nullable ResourceLocation soundId,
                                           float volume, float pitch, float range) {
        if (channel == null || level == null || soundId == null) return;
        FeedbackS2CPacket pkt = FeedbackS2CPacket.worldSound(soundId, pos.x, pos.y, pos.z, volume, pitch, range);
        channel.send(PacketDistributor.NEAR.with(() ->
                new PacketDistributor.TargetPoint(pos.x, pos.y, pos.z, Math.max(24.0, range), level.dimension())), pkt);
    }

    public static void broadcastArrowStuck(ServerLevel level, int entityId, double x, double y, double z,
                                           float yRot, float xRot) {
        if (channel == null || level == null) return;
        FeedbackS2CPacket pkt = FeedbackS2CPacket.arrowStuck(entityId, x, y, z, yRot, xRot);
        channel.send(PacketDistributor.NEAR.with(() ->
                new PacketDistributor.TargetPoint(x, y, z, 96.0, level.dimension())), pkt);
    }

    public static final class ActionC2SPacket {
        public final Action action;
        public final float chargeRatio;
        public final boolean aiming;
        public final float pitch;
        public final float yaw;

        public ActionC2SPacket(Action action, float chargeRatio, boolean aiming, float pitch, float yaw) {
            this.action = action;
            this.chargeRatio = chargeRatio;
            this.aiming = aiming;
            this.pitch = pitch;
            this.yaw = yaw;
        }

        public static void encode(ActionC2SPacket m, FriendlyByteBuf buf) {
            buf.writeByte(m.action.ordinal());
            buf.writeFloat(m.chargeRatio);
            buf.writeBoolean(m.aiming);
            buf.writeFloat(m.pitch);
            buf.writeFloat(m.yaw);
        }

        public static ActionC2SPacket decode(FriendlyByteBuf buf) {
            int ord = buf.readByte();
            Action[] vals = Action.values();
            Action act = (ord >= 0 && ord < vals.length) ? vals[ord] : Action.CANCEL_CHARGE;
            return new ActionC2SPacket(act, buf.readFloat(), buf.readBoolean(), buf.readFloat(), buf.readFloat());
        }

        public static void handle(ActionC2SPacket m, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isServer()) return;
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player != null) {
                    ChargeWeaponServer.handleAction(player, m);
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public static final class FeedbackS2CPacket {
        public final FeedbackType type;
        @Nullable public final ResourceLocation resourceId;
        public final String textKey;
        public final double x, y, z;
        public final float volume;
        public final float pitch;
        public final float range;
        public final int count;

        public FeedbackS2CPacket(FeedbackType type, @Nullable ResourceLocation resourceId, String textKey,
                                 double x, double y, double z, float volume, float pitch, float range, int count) {
            this.type = type;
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

        public static void encode(FeedbackS2CPacket m, FriendlyByteBuf buf) {
            buf.writeByte(m.type.ordinal());
            buf.writeUtf(m.resourceId == null ? "" : m.resourceId.toString(), 128);
            buf.writeUtf(m.textKey, 128);
            buf.writeDouble(m.x);
            buf.writeDouble(m.y);
            buf.writeDouble(m.z);
            buf.writeFloat(m.volume);
            buf.writeFloat(m.pitch);
            buf.writeFloat(m.range);
            buf.writeVarInt(m.count);
        }

        public static FeedbackS2CPacket decode(FriendlyByteBuf buf) {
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

        public static void handle(FeedbackS2CPacket m, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isClient()) return;
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> new Runnable() {
                @Override
                public void run() {
                    com.example.taczmeshloader.bow.client.ChargeWeaponClient.handleFeedback(m);
                }
            }));
            ctx.setPacketHandled(true);
        }
    }
}
