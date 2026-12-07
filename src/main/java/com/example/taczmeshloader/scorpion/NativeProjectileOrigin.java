package com.example.taczmeshloader.scorpion;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** One frame for every projectile: 0 absent, 1 frozen identity/side/mode. Never consults live data.
 * The enclosing channel and spawn protocol must be upgraded together before this is installed.
 */
public record NativeProjectileOrigin(NativeControlIdentity identity, Side side, Mode mode) {
    public NativeProjectileOrigin {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(mode, "mode");
    }
    public static void write(NativeProjectileOrigin origin, FriendlyByteBuf buffer) {
        buffer.writeByte(origin == null ? 0 : 1);
        if (origin == null) return;
        origin.identity().write(buffer);
        buffer.writeByte(origin.side().ordinal());
        buffer.writeByte(origin.mode().ordinal());
    }
    public static NativeProjectileOrigin read(FriendlyByteBuf buffer) {
        int format = buffer.readUnsignedByte();
        if (format == 0) return null;
        if (format != 1) throw new IllegalArgumentException("Unknown native projectile origin format");
        NativeControlIdentity identity = NativeControlIdentity.read(buffer);
        int side = buffer.readUnsignedByte(), mode = buffer.readUnsignedByte();
        if (side >= Side.values().length || mode >= Mode.values().length)
            throw new IllegalArgumentException("Invalid native projectile side or mode");
        return new NativeProjectileOrigin(identity, Side.values()[side], Mode.values()[mode]);
    }
}
