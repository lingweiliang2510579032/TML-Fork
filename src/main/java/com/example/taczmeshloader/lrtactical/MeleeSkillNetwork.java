package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * NeoForge 1.21.1 CustomPacketPayload network messages for data-driven melee special skills,
 * rush synchronization, and world-space burst VFX.
 */
public final class MeleeSkillNetwork {

    private static volatile boolean registered = false;

    private MeleeSkillNetwork() {}

    public static void register(PayloadRegistrar registrar) {
        registered = true;
        registrar.playToClient(EnergySyncS2CPacket.TYPE, EnergySyncS2CPacket.STREAM_CODEC, EnergySyncS2CPacket::handle);
        registrar.playToClient(SkillBurstS2CPacket.TYPE, SkillBurstS2CPacket.STREAM_CODEC, SkillBurstS2CPacket::handle);
        registrar.playToServer(RushTriggerC2SPacket.TYPE, RushTriggerC2SPacket.STREAM_CODEC, RushTriggerC2SPacket::handle);
        registrar.playToClient(RushSyncS2CPacket.TYPE, RushSyncS2CPacket.STREAM_CODEC, RushSyncS2CPacket::handle);
    }

    public static void sendRushTrigger() {
        if (registered) {
            PacketDistributor.sendToServer(RushTriggerC2SPacket.INSTANCE);
        }
    }

    public static void sendRushSync(ServerPlayer player, ResourceLocation weaponId,
                                    boolean triggered, int cooldownTicks, int activeTicks) {
        if (registered && player != null && weaponId != null) {
            PacketDistributor.sendToPlayer(player, new RushSyncS2CPacket(weaponId, triggered, cooldownTicks, activeTicks));
        }
    }

    public static void sendRushVfxNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                         Vec3 origin, double dirX, double dirZ,
                                         MeleeSkillRegistry.RushSpec spec, int colorRgb) {
        if (!registered || level == null || attacker == null || weaponId == null || spec == null) return;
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
                PacketDistributor.sendToPlayer(viewer, pkt);
            }
        }
    }

    public static void sendEnergySync(ServerPlayer player, ResourceLocation weaponId, float energy, boolean justReady) {
        if (registered && player != null && weaponId != null) {
            PacketDistributor.sendToPlayer(player, new EnergySyncS2CPacket(weaponId, energy, justReady));
        }
    }

    public static void sendBurstNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                       Vec3 pos, Vec3 surfPos, int surfaceFace, float yawRad,
                                       MeleeSkillRegistry.SkillSpec spec) {
        if (!registered || level == null || attacker == null || weaponId == null || spec == null) return;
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
                PacketDistributor.sendToPlayer(viewer, pkt);
            }
        }
    }

    public static void sendWhirlwindNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                            Vec3 origin, Vec3 velPerTick, MeleeSkillRegistry.WhirlwindSpec spec) {
        if (!registered || level == null || attacker == null || weaponId == null || spec == null) return;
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
                PacketDistributor.sendToPlayer(viewer, pkt);
            }
        }
    }

    public static void sendWhirlwindImpactNearby(ServerLevel level, ServerPlayer attacker, ResourceLocation weaponId,
                                                  Vec3 pos, MeleeSkillRegistry.WhirlwindSpec spec) {
        if (!registered || level == null || attacker == null || weaponId == null || spec == null) return;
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
                PacketDistributor.sendToPlayer(viewer, pkt);
            }
        }
    }

    public static final class EnergySyncS2CPacket implements CustomPacketPayload {
        public static final Type<EnergySyncS2CPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "melee_energy_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, EnergySyncS2CPacket> STREAM_CODEC =
                StreamCodec.of(EnergySyncS2CPacket::encode, EnergySyncS2CPacket::decode);

        public final ResourceLocation weaponId;
        public final float energy;
        public final boolean justReady;

        public EnergySyncS2CPacket(ResourceLocation weaponId, float energy, boolean justReady) {
            this.weaponId = weaponId;
            this.energy = energy;
            this.justReady = justReady;
        }

        public static void encode(RegistryFriendlyByteBuf buf, EnergySyncS2CPacket msg) {
            buf.writeResourceLocation(msg.weaponId);
            buf.writeFloat(msg.energy);
            buf.writeBoolean(msg.justReady);
        }

        public static EnergySyncS2CPacket decode(RegistryFriendlyByteBuf buf) {
            return new EnergySyncS2CPacket(buf.readResourceLocation(), buf.readFloat(), buf.readBoolean());
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(EnergySyncS2CPacket msg, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (FMLLoader.getDist() == Dist.CLIENT && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeSkillClient.onEnergySync(msg);
                }
            });
        }
    }

    public static final class SkillBurstS2CPacket implements CustomPacketPayload {
        public static final Type<SkillBurstS2CPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "melee_skill_burst"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SkillBurstS2CPacket> STREAM_CODEC =
                StreamCodec.of(SkillBurstS2CPacket::encode, SkillBurstS2CPacket::decode);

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
            this.x = x; this.y = y; this.z = z;
            this.surfX = surfX; this.surfY = surfY; this.surfZ = surfZ;
            this.surfaceFace = surfaceFace;
            this.yawRad = yawRad;
            this.radius = radius;
            this.r1 = r1; this.g1 = g1; this.b1 = b1;
            this.r2 = r2; this.g2 = g2; this.b2 = b2;
            this.durationTicks = durationTicks;
            this.crackRadius = crackRadius;
            this.crackCount = crackCount;
            this.slashLength = slashLength;
            this.slashWidth = slashWidth;
            this.impactStyle = impactStyle != null ? impactStyle : "cleave_crater";
            this.fissureTicks = fissureTicks;
            this.forwardWave = forwardWave;
        }

        public static void encode(RegistryFriendlyByteBuf buf, SkillBurstS2CPacket msg) {
            buf.writeVarInt(msg.entityId);
            buf.writeResourceLocation(msg.weaponId);
            buf.writeDouble(msg.x); buf.writeDouble(msg.y); buf.writeDouble(msg.z);
            buf.writeDouble(msg.surfX); buf.writeDouble(msg.surfY); buf.writeDouble(msg.surfZ);
            buf.writeByte(msg.surfaceFace);
            buf.writeFloat(msg.yawRad);
            buf.writeFloat(msg.radius);
            buf.writeFloat(msg.r1); buf.writeFloat(msg.g1); buf.writeFloat(msg.b1);
            buf.writeFloat(msg.r2); buf.writeFloat(msg.g2); buf.writeFloat(msg.b2);
            buf.writeVarInt(msg.durationTicks);
            buf.writeFloat(msg.crackRadius);
            buf.writeVarInt(msg.crackCount);
            buf.writeFloat(msg.slashLength);
            buf.writeFloat(msg.slashWidth);
            buf.writeUtf(msg.impactStyle, 32);
            buf.writeVarInt(msg.fissureTicks);
            buf.writeBoolean(msg.forwardWave);
        }

        public static SkillBurstS2CPacket decode(RegistryFriendlyByteBuf buf) {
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

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(SkillBurstS2CPacket msg, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (FMLLoader.getDist() == Dist.CLIENT && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeSkillClient.onSkillBurst(msg);
                }
            });
        }
    }

    public static final class RushTriggerC2SPacket implements CustomPacketPayload {
        public static final RushTriggerC2SPacket INSTANCE = new RushTriggerC2SPacket();
        public static final Type<RushTriggerC2SPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "melee_rush_trigger"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RushTriggerC2SPacket> STREAM_CODEC =
                StreamCodec.unit(INSTANCE);

        private RushTriggerC2SPacket() {}

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(RushTriggerC2SPacket msg, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer sender && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeSkillServer.onRushTriggerRequest(sender);
                }
            });
        }
    }

    public static final class RushSyncS2CPacket implements CustomPacketPayload {
        public static final Type<RushSyncS2CPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "melee_rush_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RushSyncS2CPacket> STREAM_CODEC =
                StreamCodec.of(RushSyncS2CPacket::encode, RushSyncS2CPacket::decode);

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

        public static void encode(RegistryFriendlyByteBuf buf, RushSyncS2CPacket msg) {
            buf.writeResourceLocation(msg.weaponId);
            buf.writeBoolean(msg.triggered);
            buf.writeVarInt(msg.cooldownTicks);
            buf.writeVarInt(msg.activeTicks);
        }

        public static RushSyncS2CPacket decode(RegistryFriendlyByteBuf buf) {
            return new RushSyncS2CPacket(
                    buf.readResourceLocation(),
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readVarInt()
            );
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(RushSyncS2CPacket msg, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (FMLLoader.getDist() == Dist.CLIENT && ModList.get().isLoaded("lrtactical")) {
                    LrMeleeSkillClient.onRushSync(msg);
                }
            });
        }
    }
}
