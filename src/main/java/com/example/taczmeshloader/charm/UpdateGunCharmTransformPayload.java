package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.util.WeaponIdHelper;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;

/**
 * C2S payload persisting a customized {@link CharmTransform} on MC 1.21.1 NeoForge.
 */
public record UpdateGunCharmTransformPayload(
        int gunSlot,
        boolean clear,
        @Nullable CharmTransform transform
) implements CustomPacketPayload {

    public static final Type<UpdateGunCharmTransformPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "update_gun_charm_transform"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateGunCharmTransformPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> {
                        buf.writeVarInt(msg.gunSlot);
                        boolean shouldClear = msg.clear || msg.transform == null;
                        buf.writeBoolean(shouldClear);
                        if (!shouldClear) {
                            msg.transform.encode(buf);
                        }
                    },
                    buf -> {
                        int slot = buf.readVarInt();
                        boolean clear = buf.readBoolean();
                        CharmTransform tr = clear ? null : CharmTransform.decode(buf);
                        return new UpdateGunCharmTransformPayload(slot, clear, tr);
                    }
            );

    public UpdateGunCharmTransformPayload(int gunSlot, boolean clear, @Nullable CharmTransform transform) {
        this.gunSlot = gunSlot;
        this.clear = clear;
        this.transform = clear || transform == null ? null : transform.sanitize();
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(UpdateGunCharmTransformPayload msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (!player.isAlive() || player.isRemoved()) return;
            if (msg.gunSlot < 0 || msg.gunSlot >= 9 || msg.gunSlot != player.getInventory().selected) return;

            ItemStack weaponStack = player.getInventory().getItem(msg.gunSlot);
            if (weaponStack.isEmpty() || WeaponIdHelper.weaponId(weaponStack) == null) return;
            if (!CharmLogic.hasGunCharm(weaponStack)) return;

            if (msg.clear || msg.transform == null) {
                CharmTransform.writeToGun(weaponStack, null);
            } else {
                CharmTransform.writeToGun(weaponStack, msg.transform.sanitize());
            }
            player.getInventory().setChanged();
            player.containerMenu.broadcastChanges();
            if (IGun.getIGunOrNull(weaponStack) != null) {
                NetworkHandler.sendToClientPlayer(ServerMessageRefreshRefitScreen.INSTANCE, player);
            }
        });
    }
}
