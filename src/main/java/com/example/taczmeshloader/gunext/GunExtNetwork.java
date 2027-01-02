package com.example.taczmeshloader.gunext;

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
import java.util.List;
import java.util.function.Supplier;

/**
 * Network channel packets for data-driven gun mode switching, spinup, homing missiles,
 * chain lightning VFX, gravity grab state sync, and non-destructive burst explosions.
 * Strictly client-class-free so dedicated servers never classload client types.
 */
public final class GunExtNetwork {

    public enum Action {
        SPINUP_START,
        SPINUP_STOP,
        MISSILE_MODE_START,
        MISSILE_MODE_STOP,
        MISSILE_FIRE,
        GRAB_START,
        GRAB_STOP,
        GRAB_THROW,
        PVE_PVP_SWITCH;

        public static Action fromOrdinal(int ord) {
            Action[] v = values();
            return (ord >= 0 && ord < v.length) ? v[ord] : SPINUP_STOP;
        }
    }

    public enum SyncType {
        MISSILE_STATE,
        GRAB_STATE,
        CHAIN_LIGHTNING,
        EXPLOSION_BURST,
        CLIENT_SOUND,
        BULLET_STATE,
        WEAKPOINT_COMBO;

        public static SyncType fromOrdinal(int ord) {
            SyncType[] v = values();
            return (ord >= 0 && ord < v.length) ? v[ord] : CLIENT_SOUND;
        }
    }

    private static SimpleChannel channel;

    private GunExtNetwork() {}

    public static void register(SimpleChannel ch, int firstId) {
        channel = ch;
        int id = firstId;
        ch.registerMessage(id++, ModeSwitchC2SPacket.class,
                ModeSwitchC2SPacket::encode, ModeSwitchC2SPacket::decode, ModeSwitchC2SPacket::handle);
        ch.registerMessage(id++, ModeSwitchConfirmS2CPacket.class,
                ModeSwitchConfirmS2CPacket::encode, ModeSwitchConfirmS2CPacket::decode, ModeSwitchConfirmS2CPacket::handle);
        ch.registerMessage(id++, ActionC2SPacket.class,
                ActionC2SPacket::encode, ActionC2SPacket::decode, ActionC2SPacket::handle);
        ch.registerMessage(id++, SyncS2CPacket.class,
                SyncS2CPacket::encode, SyncS2CPacket::decode, SyncS2CPacket::handle);
    }

    public static void sendModeSwitchRequest() {
        if (channel != null) {
            channel.sendToServer(new ModeSwitchC2SPacket());
        }
    }

    public static void sendAction(Action action, int intArg, float floatArg) {
        if (channel != null) {
            channel.sendToServer(new ActionC2SPacket(action, intArg, floatArg));
        }
    }

    public static void sendModeSwitchConfirm(ServerPlayer player, ResourceLocation nextId) {
        if (channel != null && player != null && nextId != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), new ModeSwitchConfirmS2CPacket(nextId));
        }
    }

    public static void sendToPlayer(ServerPlayer player, SyncS2CPacket pkt) {
        if (channel != null && player != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), pkt);
        }
    }

    public static void sendNearby(ServerLevel level, double x, double y, double z, double range, SyncS2CPacket pkt) {
        if (channel == null || level == null) return;
        double r2 = range * range;
        for (ServerPlayer sp : level.players()) {
            if (sp.distanceToSqr(x, y, z) <= r2) {
                channel.send(PacketDistributor.PLAYER.with(() -> sp), pkt);
            }
        }
    }

    public static final class ModeSwitchC2SPacket {
        public static void encode(ModeSwitchC2SPacket msg, FriendlyByteBuf buf) {}

        public static ModeSwitchC2SPacket decode(FriendlyByteBuf buf) {
            return new ModeSwitchC2SPacket();
        }

        public static void handle(ModeSwitchC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isServer()) return;
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player != null) {
                    GunExtServer.handleModeSwitch(player);
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public static final class ModeSwitchConfirmS2CPacket {
        public final ResourceLocation nextId;

        public ModeSwitchConfirmS2CPacket(ResourceLocation nextId) {
            this.nextId = nextId;
        }

        public static void encode(ModeSwitchConfirmS2CPacket msg, FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.nextId);
        }

        public static ModeSwitchConfirmS2CPacket decode(FriendlyByteBuf buf) {
            return new ModeSwitchConfirmS2CPacket(buf.readResourceLocation());
        }

        public static void handle(ModeSwitchConfirmS2CPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isClient()) return;
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> new Runnable() {
                @Override
                public void run() {
                    com.example.taczmeshloader.gunext.client.GunExtClient.onModeSwitched(msg.nextId);
                }
            }));
            ctx.setPacketHandled(true);
        }
    }

    public static final class ActionC2SPacket {
        public final Action action;
        public final int intArg;
        public final float floatArg;

        public ActionC2SPacket(Action action, int intArg, float floatArg) {
            this.action = action;
            this.intArg = intArg;
            this.floatArg = floatArg;
        }

        public static void encode(ActionC2SPacket msg, FriendlyByteBuf buf) {
            buf.writeByte(msg.action.ordinal());
            buf.writeVarInt(msg.intArg);
            buf.writeFloat(msg.floatArg);
        }

        public static ActionC2SPacket decode(FriendlyByteBuf buf) {
            return new ActionC2SPacket(
                    Action.fromOrdinal(buf.readUnsignedByte()),
                    buf.readVarInt(),
                    buf.readFloat()
            );
        }

        public static void handle(ActionC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isServer()) return;
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player != null) {
                    GunExtServer.handleClientAction(player, msg.action, msg.intArg, msg.floatArg);
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public static final class SyncS2CPacket {
        public final SyncType type;
        @Nullable public final ResourceLocation rl;
        @Nullable public final ResourceLocation soundRl;
        public final int intA;
        public final int intB;
        public final int intC;
        public final int intD;
        public final boolean flag;
        public final double x;
        public final double y;
        public final double z;
        public final float fA;
        public final float fB;
        public final float fC;
        public final float fD;
        public final float fE;
        public final double[] points;

        private SyncS2CPacket(SyncType type, @Nullable ResourceLocation rl, @Nullable ResourceLocation soundRl,
                              int intA, int intB, int intC, int intD, boolean flag,
                              double x, double y, double z,
                              float fA, float fB, float fC, float fD, float fE,
                              double[] points) {
            this.type = type;
            this.rl = rl;
            this.soundRl = soundRl;
            this.intA = intA;
            this.intB = intB;
            this.intC = intC;
            this.intD = intD;
            this.flag = flag;
            this.x = x;
            this.y = y;
            this.z = z;
            this.fA = fA;
            this.fB = fB;
            this.fC = fC;
            this.fD = fD;
            this.fE = fE;
            this.points = points == null ? new double[0] : points;
        }

        public static SyncS2CPacket missileState(ResourceLocation weaponId, int charges, int maxCharges,
                                                 int accumTicks, int rechargeTicks) {
            return new SyncS2CPacket(SyncType.MISSILE_STATE, weaponId, null,
                    charges, maxCharges, accumTicks, rechargeTicks, false,
                    0, 0, 0, 0, 0, 0, 0, 0, null);
        }

        public static SyncS2CPacket weakpointComboState(ResourceLocation weaponId, int combo, int maxCombo,
                                                        int remainTicks, int totalTicks, boolean justHit) {
            return new SyncS2CPacket(SyncType.WEAKPOINT_COMBO, weaponId, null,
                    Math.max(0, combo), Math.max(1, maxCombo), Math.max(0, remainTicks), Math.max(1, totalTicks),
                    justHit, 0, 0, 0, 0, 0, 0, 0, 0, null);
        }

        public static SyncS2CPacket grabState(int grabberEntityId, int targetEntityId, boolean active,
                                              float r, float g, float b) {
            return grabState(grabberEntityId, targetEntityId, active, r, g, b, active ? 1 : 0, 0);
        }

        public static SyncS2CPacket grabState(int grabberEntityId, int targetEntityId, boolean active,
                                              float r, float g, float b, int phase) {
            return grabState(grabberEntityId, targetEntityId, active, r, g, b, phase, 0);
        }

        public static SyncS2CPacket grabState(int grabberEntityId, int targetEntityId, boolean active,
                                              float r, float g, float b, int phase, int durationTicks) {
            return new SyncS2CPacket(SyncType.GRAB_STATE, null, null,
                    grabberEntityId, targetEntityId, phase, Math.max(0, durationTicks), active,
                    0, 0, 0, r, g, b, 0, 0, null);
        }

        public static SyncS2CPacket chainLightning(List<Vec3> pts, float r, float g, float b,
                                                   float width, int durationTicks,
                                                   @Nullable ResourceLocation soundRl) {
            return chainLightning(pts, r, g, b, width, durationTicks, soundRl, -1, false);
        }

        public static SyncS2CPacket chainLightning(List<Vec3> pts, float r, float g, float b,
                                                   float width, int durationTicks,
                                                   @Nullable ResourceLocation soundRl,
                                                   int shooterEntityId, boolean directBeam) {
            double[] arr = new double[pts.size() * 3];
            for (int i = 0; i < pts.size(); i++) {
                Vec3 p = pts.get(i);
                arr[i * 3] = p.x;
                arr[i * 3 + 1] = p.y;
                arr[i * 3 + 2] = p.z;
            }
            return new SyncS2CPacket(SyncType.CHAIN_LIGHTNING, null, soundRl,
                    durationTicks, shooterEntityId, 0, 0, directBeam,
                    pts.isEmpty() ? 0 : pts.get(0).x,
                    pts.isEmpty() ? 0 : pts.get(0).y,
                    pts.isEmpty() ? 0 : pts.get(0).z,
                    r, g, b, width, 0, arr);
        }

        public static SyncS2CPacket explosionBurst(double x, double y, double z, float radius,
                                                 float r, float g, float b,
                                                 @Nullable ResourceLocation soundRl) {
            return new SyncS2CPacket(SyncType.EXPLOSION_BURST, null, soundRl,
                    0, 0, 0, 0, false,
                    x, y, z, r, g, b, radius, 0, null);
        }

        public static SyncS2CPacket clientSound(double x, double y, double z,
                                              ResourceLocation soundRl, float volume, float pitch) {
            return new SyncS2CPacket(SyncType.CLIENT_SOUND, null, soundRl,
                    0, 0, 0, 0, false,
                    x, y, z, volume, pitch, 0, 0, 0, null);
        }

        public static SyncS2CPacket bulletState(int entityId, double px, double py, double pz,
                                                double vx, double vy, double vz, boolean resting) {
            return bulletState(entityId, -1, px, py, pz, vx, vy, vz, resting);
        }

        public static SyncS2CPacket bulletState(int entityId, int targetEntityId, double px, double py, double pz,
                                                double vx, double vy, double vz, boolean resting) {
            return new SyncS2CPacket(SyncType.BULLET_STATE, null, null,
                    entityId, targetEntityId, 0, 0, resting,
                    px, py, pz, (float) vx, (float) vy, (float) vz, 0, 0, null);
        }

        public static SyncS2CPacket bulletState(int entityId, int targetEntityId, double px, double py, double pz,
                                                double vx, double vy, double vz, boolean resting,
                                                boolean smoothMidFlight, int bouncesLeft, boolean bounced) {
            int flags = (smoothMidFlight ? 1 : 0) | (bounced ? 2 : 0);
            return new SyncS2CPacket(SyncType.BULLET_STATE, null, null,
                    entityId, targetEntityId, flags, Math.max(0, bouncesLeft) + 1, resting,
                    px, py, pz, (float) vx, (float) vy, (float) vz, 0, 0, null);
        }

        public static void encode(SyncS2CPacket m, FriendlyByteBuf buf) {
            buf.writeByte(m.type.ordinal());
            buf.writeBoolean(m.rl != null);
            if (m.rl != null) buf.writeResourceLocation(m.rl);
            buf.writeBoolean(m.soundRl != null);
            if (m.soundRl != null) buf.writeResourceLocation(m.soundRl);
            buf.writeVarInt(m.intA);
            buf.writeVarInt(m.intB);
            buf.writeVarInt(m.intC);
            buf.writeVarInt(m.intD);
            buf.writeBoolean(m.flag);
            buf.writeDouble(m.x);
            buf.writeDouble(m.y);
            buf.writeDouble(m.z);
            buf.writeFloat(m.fA);
            buf.writeFloat(m.fB);
            buf.writeFloat(m.fC);
            buf.writeFloat(m.fD);
            buf.writeFloat(m.fE);
            buf.writeVarInt(m.points.length);
            for (double v : m.points) buf.writeDouble(v);
        }

        public static SyncS2CPacket decode(FriendlyByteBuf buf) {
            SyncType type = SyncType.fromOrdinal(buf.readUnsignedByte());
            ResourceLocation rl = buf.readBoolean() ? buf.readResourceLocation() : null;
            ResourceLocation snd = buf.readBoolean() ? buf.readResourceLocation() : null;
            int intA = buf.readVarInt();
            int intB = buf.readVarInt();
            int intC = buf.readVarInt();
            int intD = buf.readVarInt();
            boolean flag = buf.readBoolean();
            double x = buf.readDouble();
            double y = buf.readDouble();
            double z = buf.readDouble();
            float fA = buf.readFloat();
            float fB = buf.readFloat();
            float fC = buf.readFloat();
            float fD = buf.readFloat();
            float fE = buf.readFloat();
            int plen = Math.min(256, Math.max(0, buf.readVarInt()));
            double[] pts = new double[plen];
            for (int i = 0; i < plen; i++) pts[i] = buf.readDouble();
            return new SyncS2CPacket(type, rl, snd, intA, intB, intC, intD, flag,
                    x, y, z, fA, fB, fC, fD, fE, pts);
        }

        public static void handle(SyncS2CPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isClient()) return;
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> new Runnable() {
                @Override
                public void run() {
                    com.example.taczmeshloader.gunext.client.GunExtClient.handleSyncPacket(msg);
                }
            }));
            ctx.setPacketHandled(true);
        }
    }
}
