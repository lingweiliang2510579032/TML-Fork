package com.example.taczmeshloader.scorpion;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Immutable wire identity. The authoritative session token must change on resource rebinding. */
public record NativeControlIdentity(ResourceLocation gunId, String profile, UUID instance, UUID token) {
    public static final int MAX_ID_LENGTH = 32767;
    public NativeControlIdentity {
        Objects.requireNonNull(gunId, "gunId");
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(token, "token");
        ResourceLocation parsed = ResourceLocation.tryParse(profile);
        if (gunId.toString().length() > MAX_ID_LENGTH || profile.length() > MAX_ID_LENGTH
                || gunId.getPath().isEmpty() || parsed == null || parsed.getPath().isEmpty() || !profile.equals(parsed.toString()))
            throw new IllegalArgumentException("Invalid native control wire identity");
    }
    public void write(FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(gunId);
        buffer.writeUtf(profile, MAX_ID_LENGTH);
        buffer.writeUUID(instance);
        buffer.writeUUID(token);
    }
    public static NativeControlIdentity read(FriendlyByteBuf buffer) {
        return new NativeControlIdentity(buffer.readResourceLocation(), buffer.readUtf(MAX_ID_LENGTH),
                buffer.readUUID(), buffer.readUUID());
    }
}
