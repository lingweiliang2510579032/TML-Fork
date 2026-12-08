package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.lrtactical.LrMeleeSkillClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Selects the booming animation trigger ({@code "attack_booming"}) instead of {@code "attack_right"}
 * when a data-driven {@code tml_melee_skill} melee weapon has reached full energy on client.
 */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.client.input.AttackKeys", remap = false)
public abstract class LrMeleeSkillInputMixin {

    @ModifyArg(
            method = "lambda$onSpAttack$2(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;Lme/xjqsh/lrtactical/capability/CombatProperties;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/tacz/guns/client/renderer/item/AnimateGeoItemRenderer;triggerAnimation(Lnet/minecraft/world/item/ItemStack;Ljava/lang/String;)V"
            ),
            index = 1,
            require = 0
    )
    private static String tml$selectSpecialAttackAnim(String originalAnim) {
        return LrMeleeSkillClient.resolveAndConsumeBoomingAnim(originalAnim);
    }
}
