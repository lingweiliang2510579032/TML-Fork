package com.example.taczmeshloader.scorpion;

import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.UUID;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Separate protocol: adding Scorpion packets does not renumber skin/COP packets. */
public final class ScorpionNetwork {
    public enum Action { HELD, FIRE_LEFT, FIRE_RIGHT, RELOAD, MODE, CANCEL }
    public record Input(ResourceLocation gunId, int slot, UUID instance, UUID token,
                        long sequence, long timestamp, Action action, int heldMask, String profile) {
        public Input {
            new NativeControlIdentity(gunId, profile, instance, token);
            if (slot < 0 || slot > 8 || (heldMask & ~3) != 0 || action == null)
                throw new IllegalArgumentException("Invalid native control input");
        }
        public NativeControlIdentity identity() { return new NativeControlIdentity(gunId, profile, instance, token); }
    }
    public record State(int entityId, UUID ownerUuid, int slot, UUID instance, UUID token, long sequence,
                        long serverTime, Snapshot snapshot, Rules rules, String skin, String reloadSkin,
                        ResourceLocation gunId, String profile, boolean smgNativeClientAutomatic,
                        boolean shotgunNativeClientAutomatic) {
        public State {
            new NativeControlIdentity(gunId, profile, instance, token);
            if (ownerUuid == null || slot < 0 || slot > 8 || snapshot == null || rules == null
                    || skin == null || reloadSkin == null || skin.length() > 64 || reloadSkin.length() > 64)
                throw new IllegalArgumentException("Invalid native control state");
        }
        public NativeControlIdentity identity() { return new NativeControlIdentity(gunId, profile, instance, token); }
        public boolean nativeClientAutomatic(Mode mode) {
            return switch (mode) { case SMG -> smgNativeClientAutomatic; case SHOTGUN -> shotgunNativeClientAutomatic; };
        }
    }
    private static final String VERSION = NativeControlPackets.PROTOCOL_VERSION; // Requires the paired projectile-origin upgrade.
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("taczmeshloader", "scorpion"), () -> VERSION, NativeControlPackets::acceptsVersion, NativeControlPackets::acceptsVersion);

    public static void register() {
        CHANNEL.messageBuilder(Input.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(NativeControlPackets::encodeInput).decoder(NativeControlPackets::decodeInput)
                .consumerMainThread((message, context) -> {
                    var player = context.get().getSender();
                    if (player != null) ScorpionServer.input(player, message);
                    context.get().setPacketHandled(true);
                }).add();
        CHANNEL.messageBuilder(State.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(NativeControlPackets::encodeState).decoder(NativeControlPackets::decodeState)
                .consumerMainThread((message, context) -> {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ScorpionClient.receive(message));
                    context.get().setPacketHandled(true);
                }).add();
    }
    private ScorpionNetwork() {}
}
