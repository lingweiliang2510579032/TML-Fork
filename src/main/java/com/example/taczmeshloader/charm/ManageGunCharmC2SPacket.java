package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.item.SkinWeapon;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import com.tacz.guns.resource.CommonAssetsManager;
import com.tacz.guns.resource.index.CommonGunIndex;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * C2S network packet to equip, swap, or unequip a weapon charm / doll on the player's held weapon.
 */
public final class ManageGunCharmC2SPacket {

    private static final int MAX_CHARM_ID_LEN = 128;

    private final int gunSlot;
    private final String charmId;
    @Nullable
    private final CharmTransform initialTransform;
    private final int externalInvSlot;

    public ManageGunCharmC2SPacket(int gunSlot, @Nullable String charmId) {
        this(gunSlot, charmId, null, -1);
    }

    public ManageGunCharmC2SPacket(int gunSlot, @Nullable String charmId, @Nullable CharmTransform initialTransform) {
        this(gunSlot, charmId, initialTransform, -1);
    }

    public ManageGunCharmC2SPacket(
            int gunSlot,
            @Nullable String charmId,
            @Nullable CharmTransform initialTransform,
            int externalInvSlot
    ) {
        this.gunSlot = gunSlot;
        this.charmId = charmId == null ? "" : charmId.trim();
        this.initialTransform = initialTransform != null ? initialTransform.sanitize() : null;
        this.externalInvSlot = externalInvSlot;
    }

    public static void encode(ManageGunCharmC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.gunSlot);
        buf.writeUtf(msg.charmId, MAX_CHARM_ID_LEN);
        buf.writeBoolean(msg.initialTransform != null);
        if (msg.initialTransform != null) {
            msg.initialTransform.encode(buf);
        }
        buf.writeVarInt(msg.externalInvSlot);
    }

    public static ManageGunCharmC2SPacket decode(FriendlyByteBuf buf) {
        int slot = buf.readVarInt();
        String charm = buf.readUtf(MAX_CHARM_ID_LEN);
        CharmTransform initial = buf.readBoolean() ? CharmTransform.decode(buf) : null;
        int extSlot = buf.readableBytes() > 0 ? buf.readVarInt() : -1;
        return new ManageGunCharmC2SPacket(slot, charm, initial, extSlot);
    }

    public static void handle(ManageGunCharmC2SPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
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

                CharmLogic.SlotInventory inv = CharmLogic.fromPlayerInventory(player.getInventory());
                boolean creative = player.getAbilities().instabuild;
                boolean liberated = com.example.taczmeshloader.compat.TaczAddonCompat.isLiberateAttachmentServer(player);

                CharmLogic.Result result;
                if (msg.externalInvSlot >= 0) {
                    ResourceLocation displayId = resolveWeaponDisplayId(weaponStack);
                    if (!CharmCatalog.supportsCharmSlot(weaponId, displayId)) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.charm.no_slot"),
                                true
                        );
                        return;
                    }
                    ResourceLocation prevCharmId = CharmLogic.readGunCharmId(weaponStack);
                    CharmDefinition prevDef = prevCharmId != null ? CharmCatalog.get(prevCharmId) : null;
                    String oldMount = prevDef != null ? prevDef.mountType() : CharmDefinition.MOUNT_PENDANT;

                    result = CharmLogic.installExternalItemOrSwap(
                            inv, msg.gunSlot, ModItems.WEAPON_CHARM.get(), msg.externalInvSlot, creative, liberated);
                    if (result == CharmLogic.Result.SUCCESS) {
                        CharmLogic.applyTransformOnEquip(
                                player.getInventory().getItem(msg.gunSlot),
                                oldMount,
                                CharmDefinition.MOUNT_PENDANT,
                                msg.initialTransform
                        );
                    }
                } else if (msg.charmId.isEmpty()) {
                    result = CharmLogic.uninstall(inv, msg.gunSlot, ModItems.WEAPON_CHARM.get(), creative, liberated);
                } else {
                    ResourceLocation targetId = ResourceLocation.tryParse(msg.charmId);
                    CharmDefinition def = CharmCatalog.get(targetId);
                    if (targetId == null || def == null) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.charm.unknown"),
                                true
                        );
                        return;
                    }
                    ResourceLocation displayId = resolveWeaponDisplayId(weaponStack);
                    if (!CharmCatalog.supportsCharmSlot(weaponId, displayId)) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.charm.no_slot"),
                                true
                        );
                        return;
                    }
                    String weaponType = resolveWeaponType(weaponStack, weaponId);
                    Set<String> weaponTags = collectWeaponTags(weaponStack, weaponId);
                    if (!CharmLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
                        player.displayClientMessage(
                                Component.translatable("message.taczmeshloader.charm.incompatible"),
                                true
                        );
                        return;
                    }
                    ResourceLocation prevCharmId = CharmLogic.readGunCharmId(weaponStack);
                    CharmDefinition prevDef = prevCharmId != null ? CharmCatalog.get(prevCharmId) : null;
                    String oldMount = prevDef != null ? prevDef.mountType() : null;

                    result = CharmLogic.installOrSwap(inv, msg.gunSlot, ModItems.WEAPON_CHARM.get(), targetId, creative, liberated);
                    if (result == CharmLogic.Result.SUCCESS) {
                        CharmLogic.applyTransformOnEquip(
                                player.getInventory().getItem(msg.gunSlot),
                                oldMount,
                                def.mountType(),
                                msg.initialTransform
                        );
                    }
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
                            Component.translatable("message.taczmeshloader.charm.inventory_full"),
                            true
                    );
                    case NO_CHARM_ITEM -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.charm.missing_item"),
                            true
                    );
                    case INCOMPATIBLE -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.charm.incompatible"),
                            true
                    );
                    case UNKNOWN_CHARM -> player.displayClientMessage(
                            Component.translatable("message.taczmeshloader.charm.unknown"),
                            true
                    );
                    case NO_EQUIPPED_CHARM, INVALID_GUN -> {
                    }
                }
            });
        } finally {
            ctx.setPacketHandled(true);
        }
    }

    @Nullable
    public static ResourceLocation resolveWeaponDisplayId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            ResourceLocation disp = gun.getGunDisplayId(stack);
            if (disp == null || disp.getPath().isEmpty() || "empty".equals(disp.getPath())) {
                return null;
            }
            return disp;
        }
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            return MeleeHelper.resolveDisplayId(stack);
        }
        return null;
    }

    @Nullable
    public static String resolveWeaponType(ItemStack stack, @Nullable ResourceLocation weaponId) {
        if (stack != null && !stack.isEmpty()) {
            if (IGun.getIGunOrNull(stack) != null) {
                return resolveGunType(weaponId);
            }
            if (SkinWeapon.isMelee(stack)) {
                return "melee";
            }
        }
        return resolveGunType(weaponId);
    }

    public static Set<String> collectWeaponTags(ItemStack stack, @Nullable ResourceLocation weaponId) {
        if (stack != null && !stack.isEmpty() && IGun.getIGunOrNull(stack) == null) {
            Set<String> tags = new LinkedHashSet<>();
            stack.getTags().forEach(key -> tags.add("#" + key.location()));
            return tags;
        }
        return collectGunTags(stack, weaponId);
    }

    @Nullable
    public static String resolveGunType(@Nullable ResourceLocation gunId) {
        if (gunId == null) return null;
        return TimelessAPI.getCommonGunIndex(gunId)
                .map(CommonGunIndex::getType)
                .orElse(null);
    }

    public static Set<String> collectGunTags(ItemStack gunStack, @Nullable ResourceLocation gunId) {
        Set<String> tags = new LinkedHashSet<>();
        if (gunStack != null && !gunStack.isEmpty()) {
            gunStack.getTags().forEach(key -> tags.add("#" + key.location()));
        }
        if (gunId != null) {
            try {
                Set<String> allowTags = CommonAssetsManager.get().getAllowAttachmentTags(gunId);
                if (allowTags != null) {
                    tags.addAll(allowTags);
                }
            } catch (Throwable ignored) {
            }
        }
        return tags;
    }

    private static final class MeleeHelper {
        @Nullable
        static ResourceLocation resolveDisplayId(ItemStack stack) {
            me.xjqsh.lrtactical.api.item.IMeleeWeapon melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
            if (melee == null) return null;
            ResourceLocation disp = melee.getDisplayId(stack);
            if (disp == null || me.xjqsh.lrtactical.api.item.IMeleeWeapon.EMPTY.equals(disp) || disp.getPath().isEmpty()) {
                return null;
            }
            return disp;
        }
    }
}
