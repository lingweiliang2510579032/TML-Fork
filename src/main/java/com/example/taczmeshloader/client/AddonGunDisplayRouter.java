package com.example.taczmeshloader.client;

import com.example.taczmeshloader.util.TmlItemData;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.resource.GunDisplayInstance;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.util.Optional;

/**
 * Pure stateless client router allowing external {@code tml_skin_addons/*.json} entries to declare
 * an optional {@code "display"} ID so full-remodel addon skins can supply an independent
 * {@link GunDisplayInstance} (model, skeleton, animations, state machine, PBR surface, HUD/slot)
 * without embedding any exclusive assets into the base weapon pack.
 */
@OnlyIn(Dist.CLIENT)
public final class AddonGunDisplayRouter {

    private static final ThreadLocal<Boolean> SUPPRESS_REDIRECT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private AddonGunDisplayRouter() {}

    public static Optional<GunDisplayInstance> getBaseGunDisplay(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        Boolean prev = SUPPRESS_REDIRECT.get();
        SUPPRESS_REDIRECT.set(Boolean.TRUE);
        try {
            return TimelessAPI.getGunDisplay(stack);
        } finally {
            SUPPRESS_REDIRECT.set(prev);
        }
    }

    @Nullable
    public static ResourceLocation resolveOverrideId(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || Boolean.TRUE.equals(SUPPRESS_REDIRECT.get())) {
            return null;
        }
        if (!TmlSkinAddonRegistry.hasDisplayOverrides()) {
            return null;
        }
        if (!(stack.getItem() instanceof IGun iGun)) {
            return null;
        }
        CustomData cd = TmlItemData.rawCustomData(stack);
        String skinId = "";
        if (cd != null && !cd.isEmpty() && cd.contains("MeshSkin")) {
            CompoundTag tag = TmlItemData.getTag(stack);
            if (tag != null && tag.contains("MeshSkin", 8)) {
                skinId = tag.getString("MeshSkin");
            }
        }
        if (skinId.isEmpty() || "base".equals(skinId)) {
            return null;
        }
        ResourceLocation gunId = iGun.getGunId(stack);
        ResourceLocation overrideDisplayId = TmlSkinAddonRegistry.findDisplayOverride(gunId, null, skinId);
        if (overrideDisplayId == null) {
            ResourceLocation baseGeo = GunSkinCatalog.baseGeoOfStack(stack);
            overrideDisplayId = TmlSkinAddonRegistry.findDisplayOverride(gunId, baseGeo, skinId);
        }
        return overrideDisplayId;
    }

    @Nullable
    public static Optional<GunDisplayInstance> resolveOverride(@Nullable ItemStack stack) {
        ResourceLocation overrideDisplayId = resolveOverrideId(stack);
        if (overrideDisplayId == null || stack == null || !(stack.getItem() instanceof IGun iGun)) {
            return null;
        }
        ResourceLocation gunId = iGun.getGunId(stack);
        if (TimelessAPI.getCommonGunIndex(gunId).isEmpty()) {
            return null;
        }
        return TimelessAPI.getGunDisplay(overrideDisplayId, gunId);
    }
}
