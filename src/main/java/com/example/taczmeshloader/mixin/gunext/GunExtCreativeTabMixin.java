package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.tacz.guns.api.item.GunTabType;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Hides secondary gun modes configured with {@code tml_mode_switch.hidden_in_creative: true}
 * from TaCZ creative mode tabs.
 */
@Mixin(value = AbstractGunItem.class, remap = false)
public abstract class GunExtCreativeTabMixin {

    @Inject(method = "fillItemCategory", at = @At("RETURN"), require = 0)
    private static void tml$filterHiddenGunModes(GunTabType type, CallbackInfoReturnable<NonNullList<ItemStack>> cir) {
        NonNullList<ItemStack> list = cir.getReturnValue();
        if (list == null || list.isEmpty()) return;
        List<ItemStack> kept = null;
        for (int i = 0; i < list.size(); i++) {
            ItemStack st = list.get(i);
            boolean hide = st.getItem() instanceof IGun gun && GunExtConfig.isHiddenInCreative(gun.getGunId(st));
            if (hide) {
                if (kept == null) {
                    kept = new ArrayList<>(list.size());
                    for (int j = 0; j < i; j++) kept.add(list.get(j));
                }
            } else if (kept != null) {
                kept.add(st);
            }
        }
        if (kept != null) {
            list.clear();
            list.addAll(kept);
        }
    }
}
