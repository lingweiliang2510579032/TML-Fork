package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.charm.CharmLogic;
import com.example.taczmeshloader.charm.ManageGunCharmC2SPacket;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.item.SkinWeapon;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.Set;
import java.util.function.Supplier;

/**
 * C2S network packet to equip, swap, or unequip a final KillFX card on the player's held weapon
 * (supports both TaCZ {@code IGun} and LRTactical {@code IMeleeWeapon}).
 */
public final class ManageWeaponKillFxC2SPacket {

    private static final int MAX_KILLFX_ID_LEN = 128;

    private final int weaponSlot;
    private final String killFxId;

    public ManageWeaponKillFxC2SPacket(int weaponSlot, @Nullable String killFxId) {
        this.weaponSlot = weaponSlot;
        this.killFxId = killFxId == null ? "" : killFxId.trim();
    }

    public static void encode(ManageWeaponKillFxC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.weaponSlot);
        buf.writeUtf(msg.killFxId, MAX_KILLFX_ID_LEN);
    }

    public static ManageWeaponKillFxC2SPacket decode(FriendlyByteBuf buf) {
        int slot = buf.readVarInt();
        String id = buf.readUtf(MAX_KILLFX_ID_LEN);
        return new ManageWeaponKillFxC2SPacket(slot, id);
    }

    public static void handle(ManageWeaponKillFxC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        try {
            if (!ctx.getDirection().getReceptionSide().isServer()) {
                return;
            }
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player == null || !player.isAlive() || player.isRemoved()) return;
                if (msg.weaponSlot < 0 || msg.weaponSlot >= 9 || msg.weaponSlot != player.getInventory().selected) return;

                ItemStack weaponStack = player.getInventory().getItem(msg.weaponSlot);
                ResourceLocation weaponId = SkinWeapon.id(weaponStack);
                if (weaponStack.isEmpty() || weaponId == null) return;

                CharmLogic.SlotInventory inv = CharmLogic.fromPlayerInventory(player.getInventory());
                boolean creative = player.getAbilities().instabuild;
                boolean liberated = com.example.taczmeshloader.compat.TaczAddonCompat.isLiberateAttachmentServer(player);

                KillFxLogic.Result result;
                if (msg.killFxId.isEmpty()) {
                    result = KillFxLogic.uninstall(inv, msg.weaponSlot, ModItems.KILLFX_CARD.get(), creative, liberated);
                } else {
                    ResourceLocation targetId = ResourceLocation.tryParse(msg.killFxId);
                    KillFxDefinition def = KillFxRegistry.getDefinition(targetId);
                    if (targetId == null || def == null) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.killfx.unknown"),
                                true
                        );
                        return;
                    }
                    ResourceLocation displayId = ManageGunCharmC2SPacket.resolveWeaponDisplayId(weaponStack);
                    if (!KillFxRegistry.supportsKillFxSlot(weaponId, displayId)) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.killfx.no_slot"),
                                true
                        );
                        return;
                    }
                    String weaponType = ManageGunCharmC2SPacket.resolveWeaponType(weaponStack, weaponId);
                    Set<String> weaponTags = ManageGunCharmC2SPacket.collectWeaponTags(weaponStack, weaponId);
                    if (!KillFxLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.killfx.incompatible"),
                                true
                        );
                        return;
                    }
                    result = KillFxLogic.installOrSwap(
                            inv, msg.weaponSlot, ModItems.KILLFX_CARD.get(), targetId, creative, liberated);
                }

                switch (result) {
                    case SUCCESS -> {
                        player.getInventory().setChanged();
                        player.containerMenu.broadcastChanges();
                        if (IGun.getIGunOrNull(weaponStack) != null) {
                            NetworkHandler.sendToClientPlayer(new ServerMessageRefreshRefitScreen(), player);
                        }
                    }
                    case INVENTORY_FULL -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.killfx.inventory_full"),
                            true
                    );
                    case NO_CARD_ITEM -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.killfx.missing_item"),
                            true
                    );
                    case INCOMPATIBLE -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.killfx.incompatible"),
                            true
                    );
                    case UNKNOWN_KILLFX -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.killfx.unknown"),
                            true
                    );
                    case NO_EQUIPPED_KILLFX, INVALID_WEAPON -> {
                    }
                }
            });
        } finally {
            ctx.setPacketHandled(true);
        }
    }
}
