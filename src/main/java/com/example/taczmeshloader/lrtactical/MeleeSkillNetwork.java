package com.example.taczmeshloader.lrtactical;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

/**
 * Network channel messages for data-driven melee special skill energy sync and 360° burst VFX.
 * Guards LRTactical and client classloading cleanly.
 */
public final class MeleeSkillNetwork {

    private static SimpleChannel channel;

    private MeleeSkillNetwork() {}

    public static void register(SimpleChannel ch, int firstId) {
        channel = ch;
        int id = firstId;
        ch.registerMessage(id++, EnergySyncS2CPacket.class,
                EnergySyncS2CPacket::encode, EnergySyncS2CPacket::decode, EnergySyncS2CPacket::handle);
        ch.registerMessage(id++, SkillBurstS2CPacket.class,
                SkillBurstS2CPacket::encode, SkillBurstS2CPacket::decode, SkillBurstS2CPacket::handle);
    }

    /** Registers active melee rush C2S/S2C packets at the end of the channel without shifting existing IDs. */
    public static void registerRush(SimpleChannel ch, int firstId) {
        channel = ch;
        int id = firstId;
        ch.registerMessage(id++, RushTriggerC2SPacket.class,
                RushTriggerC2SPacket::encode, RushTriggerC2SPacket::decode, RushTriggerC2SPacket::handle);
        ch.registerMessage(id++, RushSyncS2CPacket.class,
                RushSyncS2CPacket::encode, RushSyncS2CPacket::decode, RushSyncS2CPacket::handle);
    }

    public static void sendRushTrigger() {
        if (channel != null) {
            channel.sendToServer(new RushTriggerC2SPacket());
        }
    }

    public static void sendRushSync(ServerPlayer player, ResourceLocation weaponId,
                                    boolean triggered, int cooldownTicks, int activeTicks) {
        if (channel != null && player != null && weaponId != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player),
                    new RushSyncS2CPacket(weaponId, triggered, cooldownTicks, activeTicks));
        }
    }

    public static void sendRushVfxNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                         Vec3 origin, double dirX, double dirZ,
                                         MeleeSkillRegistry.RushSpec spec, int colorRgb) {
        if (channel == null || level == null || attacker == null || weaponId == null || spec == null) return;
        float yawRad = (float) Math.atan2(-dirX, dirZ);
        float r1 = ((colorRgb >> 16) & 0xFF) / 255f;
        float g1 = ((colorRgb >> 8) & 0xFF) / 255f;
        float b1 = (colorRgb & 0xFF) / 255f;
        int coreRgb = spec.vfx.coreColor;
        float r2 = ((coreRgb >> 16) & 0xFF) / 255f;
        float g2 = ((coreRgb >> 8) & 0xFF) / 255f;
        float b2 = (coreRgb & 0xFF) / 255f;
        SkillBurstS2CPacket pkt = new SkillBurstS2CPacket(
                attacker.getId(), weaponId,
                origin.x, origin.y, origin.z,
                dirX, 0.0, dirZ, -1,
                yawRad,
                (float) Math.max(1.0, spec.hitWidth * 0.75),
                r1, g1, b1,
                r2, g2, b2,
                spec.vfx.durationTicks,
                0f, 0,
                (float) spec.maxDistance, (float) spec.hitWidth,
                "melee_rush",
                0, false
        );
        for (ServerPlayer viewer : level.players()) {
            if (viewer == attacker || viewer.distanceToSqr(origin.x, origin.y, origin.z) <= 64.0 * 64.0) {
                channel.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public static void sendEnergySync(ServerPlayer player, ResourceLocation weaponId, float energy, boolean justReady) {
        if (channel != null && player != null && weaponId != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player),
                    new EnergySyncS2CPacket(weaponId, energy, justReady));
        }
    }

    public static void sendBurstNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                       Vec3 pos, Vec3 surfPos, int surfaceFace, float yawRad,
                                       MeleeSkillRegistry.SkillSpec spec) {
        if (channel == null || level == null || attacker == null || weaponId == null || spec == null) return;
        String style = spec.vfx.groundImpactStyle != null ? spec.vfx.groundImpactStyle : "cleave_crater";
        SkillBurstS2CPacket pkt = new SkillBurstS2CPacket(
                attacker.getId(), weaponId, pos.x, pos.y, pos.z,
                surfPos.x, surfPos.y, surfPos.z, surfaceFace,
                yawRad,
                spec.vfx.ringRadius,
                spec.vfx.ringColor[0], spec.vfx.ringColor[1], spec.vfx.ringColor[2],
                spec.vfx.coreColor[0], spec.vfx.coreColor[1], spec.vfx.coreColor[2],
                spec.vfx.durationTicks,
                spec.vfx.groundCrackRadius, spec.vfx.groundCrackCount,
                spec.vfx.groundSlashLength, spec.vfx.groundSlashWidth,
                style,
                spec.vfx.fissureDurationTicks, spec.vfx.forwardWave
        );
        for (ServerPlayer viewer : level.players()) {
            if (viewer == attacker || viewer.distanceToSqr(pos.x, pos.y, pos.z) <= 64.0 * 64.0) {
                channel.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public static void sendWhirlwindNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                            Vec3 origin, Vec3 velPerTick, MeleeSkillRegistry.WhirlwindSpec spec) {
        if (channel == null || level == null || attacker == null || weaponId == null || spec == null) return;
        float yawRad = (float) Math.atan2(-velPerTick.x, velPerTick.z);
        SkillBurstS2CPacket pkt = new SkillBurstS2CPacket(
                attacker.getId(), weaponId, origin.x, origin.y, origin.z,
                velPerTick.x, velPerTick.y, velPerTick.z, -1,
                yawRad,
                spec.visualRadius,
                spec.color[0], spec.color[1], spec.color[2],
                spec.coreColor[0], spec.coreColor[1], spec.coreColor[2],
                spec.lifeTicks,
                0f, 0, 0f, 0.2f,
                "whirlwind_proj",
                0, false
        );
        for (ServerPlayer viewer : level.players()) {
            if (viewer == attacker || viewer.distanceToSqr(origin.x, origin.y, origin.z) <= 64.0 * 64.0) {
                channel.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public static void sendWhirlwindImpactNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                                  Vec3 pos, MeleeSkillRegistry.WhirlwindSpec spec) {
        if (channel == null || level == null || attacker == null || weaponId == null || spec == null) return;
        SkillBurstS2CPacket pkt = new SkillBurstS2CPacket(
                attacker.getId(), weaponId, pos.x, pos.y, pos.z,
                pos.x, pos.y, pos.z, -1,
                0f,
                spec.hitRadius * 1.15f,
                spec.color[0], spec.color[1], spec.color[2],
                spec.coreColor[0], spec.coreColor[1], spec.coreColor[2],
                10,
                0f, 0, 0f, 0.2f,
                "radial_ring",
                0, false
        );
        for (ServerPlayer viewer : level.players()) {
            if (viewer == attacker || viewer.distanceToSqr(pos.x, pos.y, pos.z) <= 64.0 * 64.0) {
                channel.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public static final class EnergySyncS2CPacket {
        public final ResourceLocation weaponId;
        public final float energy;
        public final boolean justReady;

        public EnergySyncS2CPacket(ResourceLocation weaponId, float energy, boolean justReady) {
            this.weaponId = weaponId;
            this.energy = energy;
            this.justReady = justReady;
        }

        public static void encode(EnergySyncS2CPacket msg, FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.weaponId);
            buf.writeFloat(msg.energy);
            buf.writeBoolean(msg.justReady);
        }

        public static EnergySyncS2CPacket decode(FriendlyByteBuf buf) {
            return new EnergySyncS2CPacket(buf.readResourceLocation(), buf.readFloat(), buf.readBoolean());
        }

        public static void handle(EnergySyncS2CPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isClient()) return;
            ctx.enqueueWork(() -> {
                if (ModList.get().isLoaded("lrtactical")) {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> LrMeleeSkillClient.onEnergySync(msg));
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public static final class SkillBurstS2CPacket {
        public final int entityId;
        public final ResourceLocation weaponId;
        public final double x, y, z;
        public final double surfX, surfY, surfZ;
        public final int surfaceFace;
        public final float yawRad;
        public final float radius;
        public final float r1, g1, b1;
        public final float r2, g2, b2;
        public final int durationTicks;
        public final float crackRadius;
        public final int crackCount;
        public final float slashLength;
        public final float slashWidth;
        public final String impactStyle;
        public final int fissureTicks;
        public final boolean forwardWave;

        public SkillBurstS2CPacket(int entityId, ResourceLocation weaponId,
                                   double x, double y, double z,
                                   double surfX, double surfY, double surfZ, int surfaceFace,
                                   float yawRad,
                                   float radius,
                                   float r1, float g1, float b1,
                                   float r2, float g2, float b2, int durationTicks,
                                   float crackRadius, int crackCount,
                                   float slashLength, float slashWidth, String impactStyle,
                                   int fissureTicks, boolean forwardWave) {
            this.entityId = entityId;
            this.weaponId = weaponId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.surfX = surfX;
            this.surfY = surfY;
            this.surfZ = surfZ;
            this.surfaceFace = surfaceFace;
            this.yawRad = yawRad;
            this.radius = radius;
            this.r1 = r1;
            this.g1 = g1;
            this.b1 = b1;
            this.r2 = r2;
            this.g2 = g2;
            this.b2 = b2;
            this.durationTicks = durationTicks;
            this.crackRadius = crackRadius;
            this.crackCount = crackCount;
            this.slashLength = slashLength;
            this.slashWidth = slashWidth;
            this.impactStyle = impactStyle != null ? impactStyle : "cleave_crater";
            this.fissureTicks = fissureTicks;
            this.forwardWave = forwardWave;
        }

        public static void encode(SkillBurstS2CPacket msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.entityId);
            buf.writeResourceLocation(msg.weaponId);
            buf.writeDouble(msg.x);
            buf.writeDouble(msg.y);
            buf.writeDouble(msg.z);
            buf.writeDouble(msg.surfX);
            buf.writeDouble(msg.surfY);
            buf.writeDouble(msg.surfZ);
            buf.writeByte(msg.surfaceFace);
            buf.writeFloat(msg.yawRad);
            buf.writeFloat(msg.radius);
            buf.writeFloat(msg.r1);
            buf.writeFloat(msg.g1);
            buf.writeFloat(msg.b1);
            buf.writeFloat(msg.r2);
            buf.writeFloat(msg.g2);
            buf.writeFloat(msg.b2);
            buf.writeVarInt(msg.durationTicks);
            buf.writeFloat(msg.crackRadius);
            buf.writeVarInt(msg.crackCount);
            buf.writeFloat(msg.slashLength);
            buf.writeFloat(msg.slashWidth);
            buf.writeUtf(msg.impactStyle, 32);
            buf.writeVarInt(msg.fissureTicks);
            buf.writeBoolean(msg.forwardWave);
        }

        public static SkillBurstS2CPacket decode(FriendlyByteBuf buf) {
            return new SkillBurstS2CPacket(
                    buf.readVarInt(),
                    buf.readResourceLocation(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readByte(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readVarInt(),
                    buf.readFloat(), buf.readVarInt(),
                    buf.readFloat(), buf.readFloat(), buf.readUtf(32),
                    buf.readVarInt(), buf.readBoolean()
            );
        }

        public static void handle(SkillBurstS2CPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isClient()) return;
            ctx.enqueueWork(() -> {
                if (ModList.get().isLoaded("lrtactical")) {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> LrMeleeSkillClient.onSkillBurst(msg));
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public static final class RushTriggerC2SPacket {
        public RushTriggerC2SPacket() {}

        public static void encode(RushTriggerC2SPacket msg, FriendlyByteBuf buf) {
        }

        public static RushTriggerC2SPacket decode(FriendlyByteBuf buf) {
            return new RushTriggerC2SPacket();
        }

        public static void handle(RushTriggerC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isServer()) return;
            ServerPlayer sender = ctx.getSender();
            ctx.enqueueWork(() -> {
                if (sender != null && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeSkillServer.onRushTriggerRequest(sender);
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public static final class RushSyncS2CPacket {
        public final ResourceLocation weaponId;
        public final boolean triggered;
        public final int cooldownTicks;
        public final int activeTicks;

        public RushSyncS2CPacket(ResourceLocation weaponId, boolean triggered, int cooldownTicks, int activeTicks) {
            this.weaponId = weaponId;
            this.triggered = triggered;
            this.cooldownTicks = Math.max(0, cooldownTicks);
            this.activeTicks = Math.max(0, activeTicks);
        }

        public static void encode(RushSyncS2CPacket msg, FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.weaponId);
            buf.writeBoolean(msg.triggered);
            buf.writeVarInt(msg.cooldownTicks);
            buf.writeVarInt(msg.activeTicks);
        }

        public static RushSyncS2CPacket decode(FriendlyByteBuf buf) {
            return new RushSyncS2CPacket(
                    buf.readResourceLocation(),
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readVarInt()
            );
        }

        public static void handle(RushSyncS2CPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            if (!ctx.getDirection().getReceptionSide().isClient()) return;
            ctx.enqueueWork(() -> {
                if (ModList.get().isLoaded("lrtactical")) {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> LrMeleeSkillClient.onRushSync(msg));
                }
            });
            ctx.setPacketHandled(true);
        }
    }
}
