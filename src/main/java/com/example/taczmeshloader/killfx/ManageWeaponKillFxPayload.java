package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.compat.TaczAddonCompat;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.util.WeaponIdHelper;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S payload to install, swap, or uninstall a weapon KillFX card (MC 1.21.1 NeoForge).
 */
public record ManageWeaponKillFxPayload(
        int weaponSlot,
        String killFxIdRaw,
        int sourceCardSlot
) implements CustomPacketPayload {

    public static final Type<ManageWeaponKillFxPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "manage_weapon_killfx"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManageWeaponKillFxPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> {
                        buf.writeVarInt(msg.weaponSlot);
                        buf.writeUtf(msg.killFxIdRaw == null ? "" : msg.killFxIdRaw, 128);
                        buf.writeVarInt(msg.sourceCardSlot);
                    },
                    buf -> new ManageWeaponKillFxPayload(
                            buf.readVarInt(),
                            buf.readUtf(128),
                            buf.readVarInt()
                    )
            );

    public ManageWeaponKillFxPayload(int weaponSlot, String killFxIdRaw, int sourceCardSlot) {
        this.weaponSlot = weaponSlot;
        this.killFxIdRaw = killFxIdRaw == null ? "" : killFxIdRaw.trim();
        this.sourceCardSlot = sourceCardSlot;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(ManageWeaponKillFxPayload msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (!player.isAlive() || player.isSpectator()) return;
            if (msg.weaponSlot < 0 || msg.weaponSlot >= player.getInventory().items.size()) return;

            ItemStack weapon = player.getInventory().items.get(msg.weaponSlot);
            ResourceLocation weaponId = WeaponIdHelper.weaponId(weapon);
            if (weapon.isEmpty() || weaponId == null) {
                player.displayClientMessage(Component.translatable("message.taczmeshloader.killfx.need_weapon")
                        .withStyle(ChatFormatting.RED), true);
                return;
            }
            if (!KillFxRegistry.supportsKillFxSlot(weaponId, WeaponIdHelper.displayId(weapon))) {
                player.displayClientMessage(Component.translatable("message.taczmeshloader.killfx.no_slot")
                        .withStyle(ChatFormatting.RED), true);
                return;
            }

            Item cardItem = ModItems.KILLFX_CARD.get();
            boolean creative = player.isCreative();
            boolean liberated = TaczAddonCompat.isLiberateAttachmentServer(player);
            var inv = com.example.taczmeshloader.charm.CharmLogic.fromPlayerInventory(player.getInventory());
            KillFxLogic.Result res;

            if (msg.killFxIdRaw.isEmpty()) {
                res = KillFxLogic.uninstall(inv, msg.weaponSlot, cardItem, creative, liberated);
            } else {
                ResourceLocation effectId = ResourceLocation.tryParse(msg.killFxIdRaw);
                KillFxDefinition def = effectId == null ? null : KillFxRegistry.getDefinition(effectId);
                if (def == null) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.killfx.unknown")
                            .withStyle(ChatFormatting.RED), true);
                    return;
                }
                if (!KillFxRegistry.isCompatible(def, weaponId, weapon)) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.killfx.incompatible")
                            .withStyle(ChatFormatting.RED), true);
                    return;
                }
                res = KillFxLogic.installOrSwap(inv, msg.weaponSlot, cardItem, def.id, creative, liberated, msg.sourceCardSlot);
            }

            switch (res) {
                case SUCCESS -> {
                    player.getInventory().setChanged();
                    player.inventoryMenu.broadcastChanges();
                    if (player.containerMenu != player.inventoryMenu) {
                        player.containerMenu.broadcastChanges();
                    }
                    PacketDistributor.sendToPlayer(player, ServerMessageRefreshRefitScreen.INSTANCE);
                }
                case NO_CARD_ITEM -> player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killfx.missing_item").withStyle(ChatFormatting.RED), true);
                case INVENTORY_FULL -> player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killfx.inventory_full").withStyle(ChatFormatting.RED), true);
                case INCOMPATIBLE -> player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killfx.incompatible").withStyle(ChatFormatting.RED), true);
                default -> {}
            }
        });
    }
}
