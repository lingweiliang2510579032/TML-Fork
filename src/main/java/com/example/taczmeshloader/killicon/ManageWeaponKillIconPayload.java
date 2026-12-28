package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.charm.CharmLogic;
import com.example.taczmeshloader.compat.TaczAddonCompat;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.util.WeaponIdHelper;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.Collections;

/**
 * C2S payload equipping, swapping, or removing a weapon's HUD Kill Icon card.
 */
public record ManageWeaponKillIconPayload(
        int weaponSlot,
        String killIconId,
        int preferredCardSlot
) implements CustomPacketPayload {

    private static final int MAX_ID_LEN = 128;

    public static final Type<ManageWeaponKillIconPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "manage_weapon_killicon"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManageWeaponKillIconPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> {
                        buf.writeVarInt(msg.weaponSlot);
                        buf.writeUtf(msg.killIconId == null ? "" : msg.killIconId, MAX_ID_LEN);
                        buf.writeVarInt(msg.preferredCardSlot + 1);
                    },
                    buf -> new ManageWeaponKillIconPayload(
                            buf.readVarInt(),
                            buf.readUtf(MAX_ID_LEN),
                            buf.readVarInt() - 1
                    )
            );

    public ManageWeaponKillIconPayload(int weaponSlot, @Nullable String killIconId, int preferredCardSlot) {
        this.weaponSlot = weaponSlot;
        this.killIconId = killIconId == null ? "" : killIconId.trim();
        this.preferredCardSlot = preferredCardSlot;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(ManageWeaponKillIconPayload msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (!player.isAlive() || player.isRemoved()) return;
            if (msg.weaponSlot < 0 || msg.weaponSlot >= 9 || msg.weaponSlot != player.getInventory().selected) return;

            ItemStack weapon = player.getInventory().getItem(msg.weaponSlot);
            ResourceLocation weaponId = SkinWeapon.killIconWeaponId(weapon);
            if (weapon.isEmpty() || weaponId == null) return;

            CharmLogic.SlotInventory inv = KillIconLogic.playerInventoryWithOffhand(player.getInventory());
            boolean creative = player.getAbilities().instabuild;
            boolean liberated = TaczAddonCompat.isLiberateAttachmentServer(player);
            KillIconLogic.Result result;

            if (msg.killIconId.isEmpty()) {
                result = KillIconLogic.uninstall(inv, msg.weaponSlot, ModItems.KILLICON_CARD.get(), creative, liberated);
            } else {
                ResourceLocation targetId = ResourceLocation.tryParse(msg.killIconId);
                KillIconDefinition def = KillIconRegistry.getDefinition(targetId);
                if (targetId == null || def == null) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.killicon.unknown"), true);
                    return;
                }
                if (!KillIconRegistry.supportsKillIconSlot(weaponId, WeaponIdHelper.displayId(weapon))) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.killicon.no_slot"), true);
                    return;
                }
                if (!KillIconLogic.isCompatible(def, weaponId, null, Collections.emptySet())) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.killicon.incompatible"), true);
                    return;
                }
                result = KillIconLogic.installOrSwap(
                        inv, msg.weaponSlot, ModItems.KILLICON_CARD.get(), targetId, creative, liberated, msg.preferredCardSlot);
            }

            switch (result) {
                case SUCCESS -> {
                    player.getInventory().setChanged();
                    player.containerMenu.broadcastChanges();
                    if (IGun.getIGunOrNull(player.getInventory().getItem(msg.weaponSlot)) != null) {
                        PacketDistributor.sendToPlayer(player, ServerMessageRefreshRefitScreen.INSTANCE);
                    }
                }
                case INVENTORY_FULL -> player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killicon.inventory_full"), true);
                case NO_CARD_ITEM -> player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killicon.missing_item"), true);
                case INCOMPATIBLE -> player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killicon.incompatible"), true);
                case UNKNOWN_KILLICON -> player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killicon.unknown"), true);
                default -> {}
            }
        });
    }
}
