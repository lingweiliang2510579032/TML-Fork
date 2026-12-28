package com.example.taczmeshloader.network;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.compat.TaczAddonCompat;
import com.example.taczmeshloader.item.SkinCardItem;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.util.TmlItemData;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S payload applying or resetting a weapon skin in {@code DataComponents.CUSTOM_DATA}.
 */
public record SetGunSkinPayload(
        int inventorySlot,
        String nbtKey,
        String skinId,
        int cardSlot
) implements CustomPacketPayload {

    public static final Type<SetGunSkinPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "set_gun_skin"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetGunSkinPayload> STREAM_CODEC =
            StreamCodec.of(SetGunSkinPayload::encode, SetGunSkinPayload::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void encode(RegistryFriendlyByteBuf buf, SetGunSkinPayload msg) {
        buf.writeVarInt(msg.inventorySlot);
        buf.writeUtf(msg.nbtKey, 64);
        buf.writeUtf(msg.skinId, 64);
        buf.writeVarInt(msg.cardSlot + 1);
    }

    private static SetGunSkinPayload decode(RegistryFriendlyByteBuf buf) {
        return new SetGunSkinPayload(
                buf.readVarInt(),
                buf.readUtf(64),
                buf.readUtf(64),
                buf.readVarInt() - 1
        );
    }

    public static void handle(SetGunSkinPayload msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (msg.inventorySlot < 0 || msg.inventorySlot >= player.getInventory().getContainerSize()) return;
            if (!isLegalToken(msg.nbtKey) || !isLegalToken(msg.skinId)) return;

            ItemStack stack = player.getInventory().getItem(msg.inventorySlot);
            ResourceLocation targetId = SkinWeapon.id(stack);
            if (targetId == null) return;

            boolean liberated = TaczAddonCompat.isLiberateAttachmentServer(player);
            if (SkinWeapon.isMelee(stack)
                    && (!"MeshSkin".equals(msg.nbtKey)
                    || (msg.cardSlot < 0 && !"base".equals(msg.skinId) && !player.getAbilities().instabuild && !liberated))) {
                return;
            }

            if (msg.cardSlot >= 0) {
                if (msg.cardSlot == msg.inventorySlot || msg.cardSlot >= player.getInventory().getContainerSize()) {
                    return;
                }
                ItemStack card = player.getInventory().getItem(msg.cardSlot);
                if (!(card.getItem() instanceof SkinCardItem)
                        || !SkinWeapon.matchesWeaponOrModePartner(SkinCardItem.gunId(card), targetId)
                        || !msg.skinId.equals(SkinCardItem.skinId(card))) {
                    return;
                }
                if (!player.getAbilities().instabuild && !liberated) {
                    card.shrink(1);
                }
            }

            TmlItemData.updateTag(stack, tag -> tag.putString(msg.nbtKey, msg.skinId));
            player.getInventory().setChanged();
            player.containerMenu.broadcastChanges();
            if (IGun.getIGunOrNull(stack) != null) {
                PacketDistributor.sendToPlayer(player, ServerMessageRefreshRefitScreen.INSTANCE);
            }
        });
    }

    public static boolean isLegalToken(String s) {
        if (s == null || s.isEmpty() || s.length() > 64) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '.' || c == '/' || c == ':' || c == '-';
            if (!ok) return false;
        }
        return true;
    }
}
