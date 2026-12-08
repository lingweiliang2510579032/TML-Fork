package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.item.SkinWeapon;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * C2S packet that persists a player's customized {@link CharmTransform} onto their held weapon
 * item NBT (or clears it back to weapon defaults) and synchronizes it across multiplayer clients.
 */
public final class UpdateGunCharmTransformC2SPacket {

    private final int gunSlot;
    private final boolean clear;
    @Nullable
    private final CharmTransform transform;

    public UpdateGunCharmTransformC2SPacket(int gunSlot, boolean clear, @Nullable CharmTransform transform) {
        this.gunSlot = gunSlot;
        this.clear = clear;
        this.transform = clear || transform == null ? null : transform.sanitize();
    }

    public static void encode(UpdateGunCharmTransformC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.gunSlot);
        boolean shouldClear = msg.clear || msg.transform == null;
        buf.writeBoolean(shouldClear);
        if (!shouldClear) {
            msg.transform.encode(buf);
        }
    }

    public static UpdateGunCharmTransformC2SPacket decode(FriendlyByteBuf buf) {
        int slot = buf.readVarInt();
        boolean clear = buf.readBoolean();
        CharmTransform transform = clear ? null : CharmTransform.decode(buf);
        return new UpdateGunCharmTransformC2SPacket(slot, clear, transform);
    }

    public static void handle(UpdateGunCharmTransformC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        try {
            if (!ctx.getDirection().getReceptionSide().isServer()) {
                return;
            }
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player == null || !player.isAlive() || player.isRemoved()) return;
                if (msg.gunSlot < 0 || msg.gunSlot >= 9 || msg.gunSlot != player.getInventory().selected) return;

                ItemStack weaponStack = player.getInventory().getItem(msg.gunSlot);
                ResourceLocation weaponId = SkinWeapon.id(weaponStack);
                if (weaponStack.isEmpty() || weaponId == null) return;

                if (CharmLogic.readGunCharmId(weaponStack) == null) {
                    return;
                }

                if (msg.clear || msg.transform == null) {
                    CharmTransform.writeToGun(weaponStack, null);
                } else {
                    CharmTransform.writeToGun(weaponStack, msg.transform.sanitize());
                }

                player.getInventory().setChanged();
                player.containerMenu.broadcastChanges();
                if (IGun.getIGunOrNull(weaponStack) != null) {
                    NetworkHandler.sendToClientPlayer(new ServerMessageRefreshRefitScreen(), player);
                }
            });
        } finally {
            ctx.setPacketHandled(true);
        }
    }
}
