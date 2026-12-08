package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.lrtactical.MeleeModeRegistry;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.xjqsh.lrtactical.item.index.MeleeWeaponIndex;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Hides secondary melee weapon modes marked {@code hidden_in_creative: true} from the LRTactical creative tab.
 */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.init.ModItems", remap = false)
public abstract class LrMeleeCreativeTabMixin {

    @WrapOperation(
            method = "fillMeleeWeapons",
            at = @At(
                    value = "INVOKE",
                    target = "Lme/xjqsh/lrtactical/api/LrTacticalAPI;getMeleeIndexes()Ljava/util/Collection;"
            ),
            require = 0
    )
    private static Collection<MeleeWeaponIndex<?>> tml$filterHiddenMeleeModes(
            Operation<Collection<MeleeWeaponIndex<?>>> original) {
        Collection<MeleeWeaponIndex<?>> all = original.call();
        if (all == null || all.isEmpty()) return all;
        List<MeleeWeaponIndex<?>> filtered = null;
        for (MeleeWeaponIndex<?> idx : all) {
            if (idx != null && MeleeModeRegistry.isHiddenInCreative(idx.getId())) {
                if (filtered == null) {
                    filtered = new ArrayList<>(all.size());
                    for (MeleeWeaponIndex<?> prev : all) {
                        if (prev == idx) break;
                        filtered.add(prev);
                    }
                }
            } else if (filtered != null) {
                filtered.add(idx);
            }
        }
        return filtered != null ? filtered : all;
    }
}
