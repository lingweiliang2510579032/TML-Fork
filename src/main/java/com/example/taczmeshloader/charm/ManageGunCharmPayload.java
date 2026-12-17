package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.compat.TaczAddonCompat;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.util.WeaponIdHelper;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.Collections;

/**
 * C2S payload for equipping, swapping, or unequipping TML charms/dolls and Brainlayers bead artworks
 * on MC 1.21.1 NeoForge.
 */
public record ManageGunCharmPayload(
        int gunSlot,
        String charmId,
        @Nullable CharmTransform initialTransform,
        int externalInvSlot
) implements CustomPacketPayload {

    private static final int MAX_CHARM_ID_LEN = 128;

    public static final Type<ManageGunCharmPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "manage_gun_charm"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManageGunCharmPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> {
                        buf.writeVarInt(msg.gunSlot);
                        buf.writeUtf(msg.charmId == null ? "" : msg.charmId, MAX_CHARM_ID_LEN);
                        buf.writeBoolean(msg.initialTransform != null);
                        if (msg.initialTransform != null) {
                            msg.initialTransform.encode(buf);
                        }
                        buf.writeVarInt(msg.externalInvSlot);
                    },
                    buf -> {
                        int slot = buf.readVarInt();
                        String charm = buf.readUtf(MAX_CHARM_ID_LEN);
                        CharmTransform initial = buf.readBoolean() ? CharmTransform.decode(buf) : null;
                        int extSlot = buf.readVarInt();
                        return new ManageGunCharmPayload(slot, charm, initial, extSlot);
                    }
            );

    public ManageGunCharmPayload(int gunSlot, @Nullable String charmId, @Nullable CharmTransform initialTransform, int externalInvSlot) {
        this.gunSlot = gunSlot;
        this.charmId = charmId == null ? "" : charmId.trim();
        this.initialTransform = initialTransform != null ? initialTransform.sanitize() : null;
        this.externalInvSlot = externalInvSlot;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(ManageGunCharmPayload msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (!player.isAlive() || player.isRemoved()) return;
            if (msg.gunSlot < 0 || msg.gunSlot >= 9 || msg.gunSlot != player.getInventory().selected) return;

            ItemStack weaponStack = player.getInventory().getItem(msg.gunSlot);
            ResourceLocation weaponId = WeaponIdHelper.weaponId(weaponStack);
            if (weaponStack.isEmpty() || weaponId == null) return;

            CharmLogic.SlotInventory inv = CharmLogic.fromPlayerInventory(player.getInventory());
            boolean creative = player.getAbilities().instabuild;
            boolean liberated = TaczAddonCompat.isLiberateAttachmentServer(player);
            CharmLogic.Result result;

            if (msg.externalInvSlot >= 0) {
                ResourceLocation displayId = WeaponIdHelper.displayId(weaponStack);
                if (!CharmCatalog.supportsCharmSlot(weaponId, displayId)) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.no_slot"), true);
                    return;
                }
                ResourceLocation prevId = CharmLogic.readGunCharmId(weaponStack);
                CharmDefinition prevDef = prevId != null ? CharmCatalog.get(prevId) : null;
                String oldMount = prevDef != null ? prevDef.mountType() : CharmDefinition.MOUNT_PENDANT;
                result = CharmLogic.installExternalItemOrSwap(inv, msg.gunSlot, ModItems.WEAPON_CHARM.get(), msg.externalInvSlot, creative, liberated);
                if (result == CharmLogic.Result.SUCCESS) {
                    CharmLogic.applyTransformOnEquip(player.getInventory().getItem(msg.gunSlot), oldMount, CharmDefinition.MOUNT_PENDANT, msg.initialTransform);
                }
            } else if (msg.charmId.isEmpty()) {
                result = CharmLogic.uninstall(inv, msg.gunSlot, ModItems.WEAPON_CHARM.get(), creative, liberated);
            } else {
                ResourceLocation targetId = ResourceLocation.tryParse(msg.charmId);
                CharmDefinition def = CharmCatalog.get(targetId);
                if (targetId == null || def == null) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.unknown"), true);
                    return;
                }
                if (!CharmCatalog.supportsCharmSlot(weaponId, WeaponIdHelper.displayId(weaponStack))) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.no_slot"), true);
                    return;
                }
                if (!CharmLogic.isCompatible(def, weaponId, null, Collections.emptySet())) {
                    player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.incompatible"), true);
                    return;
                }
                ResourceLocation prevId = CharmLogic.readGunCharmId(weaponStack);
                CharmDefinition prevDef = prevId != null ? CharmCatalog.get(prevId) : null;
                String oldMount = prevDef != null ? prevDef.mountType() : null;
                result = CharmLogic.installOrSwap(inv, msg.gunSlot, ModItems.WEAPON_CHARM.get(), targetId, creative, liberated);
                if (result == CharmLogic.Result.SUCCESS) {
                    CharmLogic.applyTransformOnEquip(player.getInventory().getItem(msg.gunSlot), oldMount, def.mountType(), msg.initialTransform);
                }
            }

            switch (result) {
                case SUCCESS -> {
                    player.getInventory().setChanged();
                    player.containerMenu.broadcastChanges();
                    if (IGun.getIGunOrNull(weaponStack) != null) {
                        NetworkHandler.sendToClientPlayer(ServerMessageRefreshRefitScreen.INSTANCE, player);
                    }
                }
                case INVENTORY_FULL -> player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.inventory_full"), true);
                case NO_CHARM_ITEM -> player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.missing_item"), true);
                case INCOMPATIBLE -> player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.incompatible"), true);
                case UNKNOWN_CHARM -> player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.unknown"), true);
                default -> {}
            }
        });
    }
}
