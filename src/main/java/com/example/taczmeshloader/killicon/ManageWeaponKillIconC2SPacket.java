package com.example.taczmeshloader.killicon;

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
 * C2S network packet to equip, swap, or unequip a HUD Kill Icon card on the player's held weapon
 * (supports both TaCZ {@code IGun} and LRTactical {@code IMeleeWeapon}).
 */
public final class ManageWeaponKillIconC2SPacket {

    private static final int MAX_KILLICON_ID_LEN = 128;

    private final int weaponSlot;
    private final String killIconId;

    public ManageWeaponKillIconC2SPacket(int weaponSlot, @Nullable String killIconId) {
        this.weaponSlot = weaponSlot;
        this.killIconId = killIconId == null ? "" : killIconId.trim();
    }

    public static void encode(ManageWeaponKillIconC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.weaponSlot);
        buf.writeUtf(msg.killIconId, MAX_KILLICON_ID_LEN);
    }

    public static ManageWeaponKillIconC2SPacket decode(FriendlyByteBuf buf) {
        int slot = buf.readVarInt();
        String id = buf.readUtf(MAX_KILLICON_ID_LEN);
        return new ManageWeaponKillIconC2SPacket(slot, id);
    }

    public static void handle(ManageWeaponKillIconC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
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
                ResourceLocation weaponId = SkinWeapon.killIconWeaponId(weaponStack);
                if (weaponStack.isEmpty() || weaponId == null) return;

                CharmLogic.SlotInventory inv = CharmLogic.fromPlayerInventory(player.getInventory());
                boolean creative = player.getAbilities().instabuild;
                boolean liberated = com.example.taczmeshloader.compat.TaczAddonCompat.isLiberateAttachmentServer(player);

                KillIconLogic.Result result;
                if (msg.killIconId.isEmpty()) {
                    result = KillIconLogic.uninstall(inv, msg.weaponSlot, ModItems.KILLICON_CARD.get(), creative, liberated);
                } else {
                    ResourceLocation targetId = ResourceLocation.tryParse(msg.killIconId);
                    KillIconDefinition def = KillIconRegistry.getDefinition(targetId);
                    if (targetId == null || def == null) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.killicon.unknown"),
                                true
                        );
                        return;
                    }
                    ResourceLocation displayId = resolveDisplayId(weaponStack, weaponId);
                    if (!KillIconRegistry.supportsKillIconSlot(weaponId, displayId)) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.killicon.no_slot"),
                                true
                        );
                        return;
                    }
                    String weaponType = SkinWeapon.isThrowable(weaponStack)
                            ? "throwable"
                            : ManageGunCharmC2SPacket.resolveWeaponType(weaponStack, weaponId);
                    Set<String> weaponTags = ManageGunCharmC2SPacket.collectWeaponTags(weaponStack, weaponId);
                    if (!KillIconLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.killicon.incompatible"),
                                true
                        );
                        return;
                    }
                    result = KillIconLogic.installOrSwap(
                            inv, msg.weaponSlot, ModItems.KILLICON_CARD.get(), targetId, creative, liberated);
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
                            Component.translatable("message.taczmeshloader.killicon.inventory_full"),
                            true
                    );
                    case NO_CARD_ITEM -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.killicon.missing_item"),
                            true
                    );
                    case INCOMPATIBLE -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.killicon.incompatible"),
                            true
                    );
                    case UNKNOWN_KILLICON -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.killicon.unknown"),
                            true
                    );
                    case NO_EQUIPPED_KILLICON, INVALID_WEAPON -> {
                    }
                }
            });
        } finally {
            ctx.setPacketHandled(true);
        }
    }

    @Nullable
    private static ResourceLocation resolveDisplayId(ItemStack weaponStack, ResourceLocation weaponId) {
        if (SkinWeapon.isThrowable(weaponStack)) {
            ResourceLocation thrDisp = ThrowableHelper.resolveDisplayId(weaponStack);
            return thrDisp != null ? thrDisp : weaponId;
        }
        return ManageGunCharmC2SPacket.resolveWeaponDisplayId(weaponStack);
    }

    private static final class ThrowableHelper {
        @Nullable
        static ResourceLocation resolveDisplayId(ItemStack stack) {
            var thr = me.xjqsh.lrtactical.api.item.IThrowable.of(stack);
            if (thr == null) return null;
            ResourceLocation disp = thr.getDisplayId(stack);
            if (disp == null || me.xjqsh.lrtactical.api.item.IThrowable.EMPTY.equals(disp) || disp.getPath().isEmpty()) {
                return null;
            }
            return disp;
        }
    }
}
