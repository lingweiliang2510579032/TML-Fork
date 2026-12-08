package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.lrtactical.LrMeleeSkillServer;
import me.xjqsh.lrtactical.api.melee.MeleeAction;
import me.xjqsh.lrtactical.capability.CombatProperties;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Hooks LRTactical CombatProperties preAttack / postAttack on server to drive data-driven
 * {@code tml_melee_skill} charging and special attack triggering.
 * Keeps all snapshot helper types out of the mixin package to satisfy Sponge Mixin classloading rules.
 */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.capability.CombatProperties", remap = false)
public abstract class LrMeleeSkillCombatMixin {

    @Shadow @Final private Player entity;

    @Inject(method = "preAttack", at = @At("RETURN"), require = 0)
    private void tml$onPreAttack(MeleeAction action, Vec3 origin, Vec3 direction,
                                 CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) return;
        if (entity instanceof ServerPlayer sp && !sp.level().isClientSide) {
            CombatProperties self = (CombatProperties) (Object) this;
            LrMeleeSkillServer.onPreAttack(sp, sp.getMainHandItem(), self, action);
        }
    }

    @Inject(method = "postAttack", at = @At("HEAD"), require = 0)
    private void tml$capturePostAttackTargets(MeleeAction action, int actionCount, List<Entity> targets,
                                              CallbackInfo ci) {
        LrMeleeSkillServer.capturePostAttackTargets(entity, action, targets);
    }

    @Inject(method = "postAttack", at = @At("RETURN"), require = 0)
    private void tml$countPostAttackHits(MeleeAction action, int actionCount, List<Entity> targets,
                                         CallbackInfo ci) {
        LrMeleeSkillServer.finishPostAttackHits(entity, action);
    }
}
