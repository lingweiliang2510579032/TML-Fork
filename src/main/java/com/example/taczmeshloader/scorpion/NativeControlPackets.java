package com.example.taczmeshloader.scorpion;

import net.minecraft.network.FriendlyByteBuf;
import java.util.UUID;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;
import static com.example.taczmeshloader.scorpion.ScorpionNetwork.*;

/** Complete version-7 payload codec, independent of channel registration and live resources. */
public final class NativeControlPackets {
    public static final String PROTOCOL_VERSION = "7";
    public static boolean acceptsVersion(String remote) { return PROTOCOL_VERSION.equals(remote); }
    public static void encodeInput(Input m, FriendlyByteBuf b) {
        b.writeResourceLocation(m.gunId()); b.writeVarInt(m.slot()); b.writeUUID(m.instance()); b.writeUUID(m.token());
        b.writeLong(m.sequence()); b.writeLong(m.timestamp()); b.writeEnum(m.action()); b.writeByte(m.heldMask());
        b.writeUtf(m.profile(), NativeControlIdentity.MAX_ID_LENGTH);
    }
    public static Input decodeInput(FriendlyByteBuf b) {
        return new Input(b.readResourceLocation(), b.readVarInt(), b.readUUID(), b.readUUID(),
                b.readLong(), b.readLong(), b.readEnum(Action.class), b.readUnsignedByte(),
                b.readUtf(NativeControlIdentity.MAX_ID_LENGTH));
    }
    private static void encodeSpec(ModeSpec s, FriendlyByteBuf b) {
        b.writeVarInt(s.capacity()); b.writeLong(s.intervalMs()); b.writeVarInt(s.pellets()); b.writeVarInt(s.ammoCost());
        b.writeFloat(s.spread()); b.writeFloat(s.damageMultiplier()); b.writeBoolean(s.automatic());
    }
    private static ModeSpec decodeSpec(FriendlyByteBuf b) {
        return new ModeSpec(b.readVarInt(), b.readLong(), b.readVarInt(), b.readVarInt(), b.readFloat(), b.readFloat(), b.readBoolean());
    }
    public static void encodeState(State m, FriendlyByteBuf b) {
        b.writeVarInt(m.entityId()); b.writeUUID(m.ownerUuid()); b.writeVarInt(m.slot()); b.writeUUID(m.instance()); b.writeUUID(m.token());
        b.writeLong(m.sequence()); b.writeLong(m.serverTime());
        Snapshot s = m.snapshot();
        b.writeLong(s.revision()); b.writeEnum(s.mode()); b.writeVarInt(s.leftAmmo()); b.writeVarInt(s.rightAmmo());
        b.writeLong(s.leftShotAt()); b.writeLong(s.rightShotAt()); b.writeLong(s.leftShots()); b.writeLong(s.rightShots());
        b.writeEnum(s.reloadTarget()); b.writeLong(s.reloadStartedAt()); b.writeLong(s.reloadCommitAt());
        b.writeLong(s.reloadEndsAt()); b.writeBoolean(s.reloadCommitted()); b.writeLong(s.modeChangedAt());
        b.writeLong(s.modeChangedRevision()); b.writeLong(s.modeLeftShots()); b.writeLong(s.modeRightShots());
        b.writeBoolean(s.splitReload());
        b.writeLong(s.leftReloadStartedAt()); b.writeLong(s.leftReloadCommitAt()); b.writeLong(s.leftReloadEndsAt()); b.writeBoolean(s.leftReloadCommitted());
        b.writeLong(s.rightReloadStartedAt()); b.writeLong(s.rightReloadCommitAt()); b.writeLong(s.rightReloadEndsAt()); b.writeBoolean(s.rightReloadCommitted());
        encodeSpec(m.rules().smg(), b); encodeSpec(m.rules().shotgun(), b);
        b.writeLong(m.rules().reloadCommitMs()); b.writeLong(m.rules().reloadDurationMs()); b.writeEnum(m.rules().allocation());
        b.writeUtf(m.skin(), 64);
        b.writeUtf(m.reloadSkin(), 64);
        b.writeResourceLocation(m.gunId()); b.writeUtf(m.profile(), NativeControlIdentity.MAX_ID_LENGTH);
        b.writeBoolean(m.smgNativeClientAutomatic()); b.writeBoolean(m.shotgunNativeClientAutomatic());
    }
    public static State decodeState(FriendlyByteBuf b) {
        int entity = b.readVarInt(); UUID owner = b.readUUID();
        int slot = b.readVarInt(); UUID instance = b.readUUID(), token = b.readUUID();
        long sequence = b.readLong(), now = b.readLong();
        Snapshot s = new Snapshot(b.readLong(), b.readEnum(Mode.class), b.readVarInt(), b.readVarInt(),
                b.readLong(), b.readLong(), b.readLong(), b.readLong(), b.readEnum(Target.class),
                b.readLong(), b.readLong(), b.readLong(), b.readBoolean(), b.readLong(),
                b.readLong(), b.readLong(), b.readLong(),
                b.readBoolean(),
                b.readLong(), b.readLong(), b.readLong(), b.readBoolean(),
                b.readLong(), b.readLong(), b.readLong(), b.readBoolean());
        Rules rules = new Rules(decodeSpec(b), decodeSpec(b), b.readLong(), b.readLong(), b.readEnum(Allocation.class));
        return new State(entity, owner, slot, instance, token, sequence, now, s, rules, b.readUtf(64), b.readUtf(64),
                b.readResourceLocation(), b.readUtf(NativeControlIdentity.MAX_ID_LENGTH), b.readBoolean(), b.readBoolean());
    }
    private NativeControlPackets() {}
}
