package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.render.KnifeMarks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import me.xjqsh.lrtactical.api.melee.MeleeAction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.lang.reflect.Field;
import java.util.List;

/** Observe delayed melee attacks across both LR Tactical 0.4.4 (actionCount) and 1.2.1.1 (combo). */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.capability.CombatProperties$DelayAttack", remap = false)
public class LrKnifeImpactMixin {
    @Unique
    private static volatile Field tml$attackCountField;
    @Unique
    private static volatile boolean tml$attackCountResolved;

    @WrapOperation(
            method = "perform",
            at = @At(
                    value = "INVOKE",
                    target = "Lme/xjqsh/lrtactical/api/item/IMeleeWeapon;collectTargets(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;Lme/xjqsh/lrtactical/api/melee/MeleeAction;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ljava/util/List;"
            ),
            require = 0
    )
    private List<Entity> tml$observeSurface(
            IMeleeWeapon weapon,
            Player player,
            ItemStack stack,
            MeleeAction action,
            Vec3 origin,
            Vec3 direction,
            Operation<List<Entity>> original
    ) {
        List<Entity> targets = original.call(weapon, player, stack, action, origin, direction);
        try {
            KnifeMarks.LrtBridge.onAttack(player, stack, weapon, action, tml$readAttackCount(), targets);
        } catch (Throwable ignored) {
            // Never stall or abort the melee attack request if mark observation fails.
        }
        return targets;
    }

    @Unique
    private int tml$readAttackCount() {
        try {
            Field f = tml$attackCountField;
            if (!tml$attackCountResolved) {
                for (String name : new String[]{"combo", "actionCount"}) {
                    try {
                        Field candidate = getClass().getDeclaredField(name);
                        candidate.setAccessible(true);
                        f = candidate;
                        break;
                    } catch (NoSuchFieldException ignored) {
                    }
                }
                tml$attackCountField = f;
                tml$attackCountResolved = true;
            }
            return f != null ? f.getInt(this) : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
